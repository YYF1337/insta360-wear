package com.insta360wear.app.core.media

import android.app.Application
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.camera.userMessage
import com.insta360wear.app.core.protocol.CameraCommands
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException

data class LocalWork(val file: File, val size: Long, val modified: Long, val favorite: Boolean) {
    val name = file.name
    val video = CameraCommands.isVideoFile(name)
    val cacheKey = "${file.absolutePath}:$size:$modified"
}

data class LibraryState(
    val works: List<LocalWork> = emptyList(),
    val loading: Boolean = true,
    val freeBytes: Long = -1,
    val message: String = "",
    val processing: Boolean = false,
    val progress: Int = 0,
)

object LocalLibrary {
    private lateinit var app: Application
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(LibraryState())
    val state = mutable.asStateFlow()
    private val favorites get() = app.getSharedPreferences("library", 0)
    private var scan: Job? = null
    private var processing: Job? = null
    internal val directory get() = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir, "camera")
    internal val downloadIndex by lazy { DownloadIndex(app.getSharedPreferences("verified_downloads", 0)) }

    fun init(application: Application) {
        app = application
        refresh()
    }

    fun refresh() {
        scan?.cancel()
        scan = scope.launch {
            val result = attempt {
                withContext(Dispatchers.IO) {
                    val dir = directory
                    check(dir.isDirectory || dir.mkdirs() || dir.isDirectory) { "Storage unavailable" }
                    val starred = favorites.getStringSet("starred", emptySet()).orEmpty()
                    val files = dir.listFiles() ?: throw IOException("Storage unavailable")
                    val works = files.asSequence().filter(MediaFiles::isMedia)
                        .map { LocalWork(it, it.length(), it.lastModified(), it.name in starred) }
                        .sortedByDescending { it.modified }.toList()
                    works to dir.usableSpace
                }
            }
            result.onSuccess { pair ->
                mutable.update { it.copy(works = pair.first, freeBytes = pair.second, loading = false) }
            }.onFailure { e -> mutable.update { it.copy(loading = false, message = e.userMessage()) } }
        }
    }

    fun toggleFavorite(work: LocalWork) {
        setFavorites(listOf(work), !work.favorite)
    }

    fun setFavorites(works: List<LocalWork>, favorite: Boolean) {
        val keys = works.mapTo(mutableSetOf()) { it.cacheKey }
        val updated = mutable.value.works.map { if (it.cacheKey in keys) it.copy(favorite = favorite) else it }
        saveFavorites(updated)
        mutable.update { it.copy(works = updated) }
    }

    private fun saveFavorites(works: List<LocalWork>) {
        favorites.edit { putStringSet("starred", works.filter { it.favorite }.map { it.name }.toSet()) }
    }

    fun delete(works: List<LocalWork>) {
        if (mutable.value.processing) return
        val existing = mutable.value.works.filter { it in works }
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                existing.filter { work ->
                    val file = work.file
                    file.parentFile == directory && MediaFiles.isMedia(file) && file.length() == work.size &&
                        file.lastModified() == work.modified && file.delete()
                }.toSet()
            }
            val remaining = mutable.value.works - removed
            saveFavorites(remaining)
            mutable.update { it.copy(works = remaining, message = if (removed.size == works.size) "File deleted" else "Delete failed") }
            refresh()
        }
    }

    fun share(file: File, mime: String): Intent {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newUri(app.contentResolver, file.name, uri)
        }
    }

    fun copyToFolder(works: List<LocalWork>, tree: Uri) {
        if (works.isEmpty() || tree.scheme != ContentResolver.SCHEME_CONTENT) return
        process { progress ->
            val folder = attempt { PickedFolder(app.contentResolver, tree) }.getOrNull()
                ?: error("Cannot open this folder")
            LibraryExport.copy(directory, works, folder, progress)
        }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val distinctUris = uris.distinct()
        process { progress ->
            val resolver = app.contentResolver
            var failed = 0
            distinctUris.forEachIndexed { index, uri ->
                attempt {
                    check(uri.scheme == "content") { "Unsupported media type" }
                    var name: String? = null
                    var expected = -1L
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                        if (it.moveToFirst()) {
                            val titleColumn = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeColumn = it.getColumnIndex(OpenableColumns.SIZE)
                            if (titleColumn >= 0 && !it.isNull(titleColumn)) name = it.getString(titleColumn)
                            if (sizeColumn >= 0 && !it.isNull(sizeColumn)) expected = it.getLong(sizeColumn)
                        }
                    }
                    MediaFiles.create(directory, name ?: error("Missing file name")) { part ->
                        resolver.openInputStream(uri)?.use { input ->
                            MediaFiles.copy(input, part, expected) { n ->
                                if (expected > 0) progress(((index * 100L + n * 100 / expected) / distinctUris.size).toInt())
                            }
                        } ?: throw IOException("Could not open file")
                    }
                }.onFailure { failed++ }
                progress((index + 1) * 100 / distinctUris.size)
            }
            if (failed == 0) "Import complete" else "Import failed ($failed)"
        }
    }

    fun process(action: suspend ((Int) -> Unit) -> String) {
        // Cancellation is asynchronous. Do not let a previous job's cleanup race the next export.
        if (processing?.isCompleted == false || mutable.value.processing) return
        processing = scope.launch {
            mutable.update { it.copy(processing = true, message = "", progress = 0) }
            try {
                val message = attempt {
                    withContext(Dispatchers.IO) {
                        action { percent -> mutable.update { it.copy(progress = percent.coerceIn(0, 100)) } }
                    }
                }.getOrElse { it.userMessage() }
                mutable.update { it.copy(message = message) }
            } catch (cancelled: CancellationException) {
                mutable.update { it.copy(message = "Cancelled") }
                throw cancelled
            } finally {
                mutable.update { it.copy(processing = false) }
                refresh()
            }
        }
    }

    fun cancel() { processing?.cancel() }
}
