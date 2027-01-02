package com.insta360wear.app.core.media

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import com.insta360wear.app.core.camera.attempt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.OutputStream

internal interface CopyFolder {
    val names: Set<String>
    fun create(name: String, type: String): NewDocument

    interface NewDocument {
        fun open(): OutputStream
        fun discard()
    }
}

/** Only the folder returned by the system picker is used. No persistent or broad storage grant. */
internal class PickedFolder(private val resolver: ContentResolver, private val tree: Uri) : CopyFolder {
    private val parentId = DocumentsContract.getTreeDocumentId(tree)
    private val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
    private val existing = mutableSetOf(parentId)
    override val names = buildSet {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        resolver.query(children, columns, null, null, null)?.use { rows ->
            val id = rows.getColumnIndexOrThrow(columns[0])
            val name = rows.getColumnIndexOrThrow(columns[1])
            while (rows.moveToNext()) {
                existing.add(rows.getString(id))
                if (!rows.isNull(name)) add(rows.getString(name))
            }
        } ?: throw IOException("Cannot open this folder")
    }

    override fun create(name: String, type: String): CopyFolder.NewDocument {
        val target = DocumentsContract.createDocument(resolver, parent, type, name)
            ?: throw IOException("Cannot save in this folder")
        check(target.authority == tree.authority && existing.add(DocumentsContract.getDocumentId(target))) {
            "Cannot save in this folder"
        }
        return object : CopyFolder.NewDocument {
            override fun open() = resolver.openOutputStream(target, "w") ?: throw IOException("Cannot save in this folder")
            override fun discard() { DocumentsContract.deleteDocument(resolver, target) }
        }
    }
}

internal object LibraryExport {
    private const val CHANGED = "A source file was changed or removed"

    fun mime(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "jpg", "jpeg", "insp" -> "image/jpeg"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "dng" -> "image/x-adobe-dng"
        "bmp" -> "image/bmp"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp4", "lrv", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "ts" -> "video/mp2t"
        "webm" -> "video/webm"
        else -> "application/octet-stream"
    }

    private fun LocalWork.validate(directory: File) {
        check(file.parentFile == directory && MediaFiles.isMedia(file) && file.length() == size &&
            file.lastModified() == modified) { CHANGED }
    }

    /** A chooser intent, never a direct handoff to a preselected app. */
    fun share(context: Context, directory: File, selected: List<LocalWork>): Intent {
        val works = selected.distinctBy { it.cacheKey }
        require(works.isNotEmpty())
        val types = works.map { mime(it.name) }.distinct()
        val common = when {
            types.size == 1 -> types.first()
            types.all { it.startsWith("image/") } -> "image/*"
            types.all { it.startsWith("video/") } -> "video/*"
            else -> "*/*"
        }
        val uris = arrayListOf<Uri>()
        var bytes = 0
        for (work in works) {
            work.validate(directory)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", work.file)
            // Each Uri travels twice, in EXTRA_STREAM and ClipData. Leave room for the chooser transaction.
            bytes += 256 + uri.toString().length * 4
            check(bytes <= 256 * 1024) { "Too many files to share. Try smaller groups." }
            uris.add(uri)
        }
        return Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
            type = common
            if (uris.size > 1) putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            else putExtra(Intent.EXTRA_STREAM, uris.first())
            clipData = ClipData("Insta360 Wear", types.toTypedArray(), ClipData.Item(uris.first())).also { clip ->
                for (index in 1 until uris.size) clip.addItem(ClipData.Item(uris[index]))
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun copy(directory: File, selected: List<LocalWork>, folder: CopyFolder, progress: (Int) -> Unit): String {
        val works = selected.distinctBy { it.cacheKey }
        require(works.isNotEmpty())
        val names = folder.names.mapTo(mutableSetOf()) { it.lowercase() }
        val context = currentCoroutineContext()
        val buffer = ByteArray(64 * 1024)
        val total = works.sumOf { it.size.toDouble() }.coerceAtLeast(1.0)
        var processed = 0.0
        var count = 0
        var failure: Throwable? = null
        for (work in works) {
            context.ensureActive()
            attempt {
                work.validate(directory)
                val stem = work.file.nameWithoutExtension
                val name = (0..9999).firstNotNullOfOrNull { index ->
                    val next = if (index == 0) work.name else "$stem ($index).${work.file.extension}"
                    next.takeIf { names.add(it.lowercase()) }
                } ?: throw IOException("Too many duplicate names")
                val dest = folder.create(name, mime(name))
                var done = false
                try {
                    var copied = 0L
                    work.file.inputStream().use { input ->
                        dest.open().use { output ->
                            while (true) {
                                context.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                copied += n
                                check(copied <= work.size) { CHANGED }
                                output.write(buffer, 0, n)
                                progress(((processed + copied) * 100 / total).toInt().coerceAtMost(99))
                            }
                        }
                    }
                    context.ensureActive()
                    check(copied == work.size) { CHANGED }
                    work.validate(directory)
                    done = true
                    count++
                } finally {
                    if (!done) runCatching { dest.discard() }
                }
            }.onFailure { failure = it }
            processed += work.size
        }
        context.ensureActive()
        progress(100)
        return when {
            count == works.size -> "Copied $count file(s)"
            count == 0 && failure?.message == CHANGED -> CHANGED
            count == 0 -> "Cannot save in this folder"
            else -> "Copied $count of ${works.size} file(s)"
        }
    }
}
