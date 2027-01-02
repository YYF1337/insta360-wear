package com.insta360wear.app.core.media

import com.insta360wear.app.core.data.CameraFileUi
import com.insta360wear.app.core.protocol.*

internal data class CameraPage(
    val files: List<CameraFileUi> = emptyList(),
    val nextOffset: Int = 0,
    val total: Int = 0,
    val hasMore: Boolean = false,
)

internal class CameraCatalog(private val channel: CameraChannel, private val http: CameraHttp) {
    /** A single mutable index for a series of pages. Readers only see immutable snapshots. */
    inner class Listing(previous: CameraPage) {
        private val items = previous.files.associateByTo(LinkedHashMap()) { it.uri }
        private var offset = previous.nextOffset
        private var total = previous.total
        val count get() = items.size
        var completed = 0
            private set
        var hasMore = true
            private set

        suspend fun read() {
            check(hasMore)
            val response = channel.command(
                MessageCode.GET_FILE_LIST, CameraCommands.buildGetFileList(start = offset, limit = PAGE_SIZE), 8000,
            ).getOrThrow()
            val (raw, reported) = CameraCommands.parseGetFileList(response.payload)
            val before = count
            for (file in raw) {
                if (file.uri !in items && runCatching { http.url(file.uri) }.isSuccess) {
                    items[file.uri] = CameraFileUi(file.uri, file.name, file.isVideo)
                }
            }
            offset += raw.size
            total = maxOf(reported, count)
            hasMore = count > before && (if (reported > 0) offset < reported else raw.size >= PAGE_SIZE)
            completed++
        }

        fun snapshot() = CameraPage(items.values.toList(), offset, total, hasMore)
    }

    suspend fun delete(uris: List<String>): Set<String> {
        require(uris.isNotEmpty() && uris.size <= DELETE_BATCH)
        val response = channel.command(MessageCode.DELETE_FILES, CameraCommands.buildDeleteFiles(uris), 12000)
            .getOrThrow()
        val failures = CameraCommands.parseDeleteFilesResp(response.payload).toSet()
        // An unknown failure identifier gives us no proof of which files remain.
        return if (uris.containsAll(failures)) uris.toSet() - failures else emptySet()
    }

    companion object {
        const val PAGE_SIZE = 50
        const val PAGES_PER_SCAN = 100
        const val DELETE_BATCH = 20
    }
}
