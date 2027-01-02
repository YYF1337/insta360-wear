package com.insta360wear.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.media.LibraryExport
import com.insta360wear.app.core.media.LocalLibrary
import com.insta360wear.app.core.media.LocalWork
import com.insta360wear.app.ui.components.KConfirmDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LocalExportActions(
    works: List<LocalWork>, enabled: Boolean, original: Boolean = false, onCopy: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<LocalWork>?>(null) }
    var preparing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val snapshot = pending
        pending = null
        if (tree != null) {
            if (snapshot != null && !LocalLibrary.state.value.processing) {
                LocalLibrary.copyToFolder(snapshot, tree)
                onCopy()
            } else error = "Select the files again"
        }
    }
    val available = enabled && works.isNotEmpty() && !preparing && pending == null
    AlbumAction(if (original) "Share original" else "Share", enabled = available) {
        preparing = true
        scope.launch {
            attempt {
                val intent = withContext(Dispatchers.IO) { LibraryExport.share(context, LocalLibrary.directory, works) }
                context.startActivity(Intent.createChooser(intent, null))
            }.onFailure {
                error = when (it) {
                    is ActivityNotFoundException -> "No sharing app available"
                    is IllegalStateException -> it.message ?: "No sharing app available"
                    else -> "No sharing app available"
                }
            }
            preparing = false
        }
    }
    AlbumAction(if (original) "Save original to folder" else "Save to folder", enabled = available) {
        pending = works
        runCatching { picker.launch(null) }.onFailure {
            pending = null
            error = "No file picker"
        }
    }
    if (error.isNotEmpty()) KConfirmDialog("Export failed", error, "OK", onConfirm = {}, onDismiss = { error = "" })
}
