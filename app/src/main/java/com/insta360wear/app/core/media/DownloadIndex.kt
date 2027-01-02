package com.insta360wear.app.core.media

import android.content.SharedPreferences
import androidx.core.content.edit
import com.insta360wear.app.core.data.DeviceUiState
import java.io.File
import java.security.MessageDigest

/** Association only for a complete, versioned original. Identifiers and remote URLs never go to disk. */
internal class DownloadIndex(private val prefs: SharedPreferences) {
    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        val chars = "0123456789abcdef"
        return buildString(64) {
            for (b in bytes) { append(chars[b.toInt() ushr 4 and 15]); append(chars[b.toInt() and 15]) }
        }
    }

    private fun key(camera: String, uri: String) = digest("${camera.length}:$camera$uri")

    fun hasReceipt(camera: String, uri: String) = prefs.contains(key(camera, uri))

    fun save(camera: String?, uri: String, file: File, tag: String?) {
        if (camera == null) return
        val id = key(camera, uri)
        prefs.edit {
            if (tag != null && isStrongETag(tag) && MediaFiles.isMedia(file) && file.lastModified() > 0L) {
                putString(id, "${digest(tag)}:${file.length()}:${file.lastModified()}:${file.name}")
            } else remove(id)
        }
    }

    fun forget(camera: String?, uris: Collection<String>) {
        if (camera != null && uris.isNotEmpty()) prefs.edit { uris.forEach { remove(key(camera, it)) } }
    }

    /** No remote probe without a saved receipt and an unchanged local file. */
    fun restore(camera: String, uri: String, directory: File, http: CameraHttp): LocalWork? {
        val id = key(camera, uri)
        val value = prefs.getString(id, null) ?: return null
        val fields = value.split(':', limit = 4)
        val name = fields.last()
        if (fields.size != 4 || name.isBlank() || '/' in name || '\\' in name) return null
        val file = File(directory, name)
        val size = fields[1].toLongOrNull() ?: return null
        val modified = fields[2].toLongOrNull() ?: return null
        fun valid() = file.parentFile == directory && MediaFiles.isMedia(file) && file.length() == size &&
            file.lastModified() == modified && modified > 0
        if (!valid()) {
            if (prefs.getString(id, null) == value) prefs.edit { remove(id) }
            return null
        }
        val request = http.open(uri, metadataOnly = true)
        try {
            val tag = request.getHeaderField("ETag")?.trim()?.takeIf(::isStrongETag) ?: return null
            if (request.contentLengthLong != size || digest(tag) != fields[0] || !valid()) return null
            if (prefs.getString(id, null) != value) return null
            return LocalWork(file, size, modified, false)
        } finally { request.disconnect() }
    }

    companion object {
        fun identity(state: DeviceUiState): String? = state.cameraIdentity
    }
}
