package com.insta360lite.app.ui.screens

import androidx.compose.runtime.*
import com.insta360lite.app.core.edit.EditUsage
import com.insta360lite.app.core.edit.VideoEditEngine
import com.insta360lite.app.core.i18n.LocalIsZh
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.media.SourceAccess
import com.insta360lite.app.ui.components.KConfirmDialog

@Composable
private fun EditUsage.warning(replace: Boolean): String {
    val uses = when {
        current && drafts > 0 -> tr("Used by the current project and $drafts " + if (drafts == 1) "draft." else "drafts.")
        current -> tr("Used by the current project.")
        drafts > 0 -> tr("Used by $drafts " + if (drafts == 1) "draft." else "drafts.")
        else -> ""
    }
    val effect = if (uses.isEmpty()) "" else if (replace) tr("Replacing files may change playback and exports.")
        else tr("Deleting files may prevent playback or export.")
    val unknown = if (incomplete) tr("Some drafts could not be checked.") else ""
    return listOf(uses, effect, unknown).filter(String::isNotEmpty).joinToString(if (LocalIsZh.current) "" else " ")
}

/** Inspect only the affected local files and only while the confirmation dialog is visible. */
@Composable
internal fun MediaChangeDialog(
    title: String, message: String, sources: Set<String>, replace: Boolean = false,
    onConfirm: () -> Unit, onDismiss: () -> Unit,
) {
    var warning: String? = null
    var ready = true
    if (sources.isNotEmpty()) {
        val project by VideoEditEngine.project.collectAsState()
        val busy by SourceAccess.busy.collectAsState()
        val inUse = sources.any(busy::contains)
        val usage = key(sources, project) {
            produceState<EditUsage?>(null) { value = VideoEditEngine.mediaUsage(sources, project) }.value
        }
        ready = !inUse && usage != null
        warning = when {
            inUse -> tr("File in use")
            usage == null -> tr("Checking projects…")
            else -> usage.warning(replace)
        }
    }
    KConfirmDialog(
        title = title, message = message, confirmText = if (replace) "Download" else "Delete",
        danger = true, warning = warning, confirmEnabled = ready, onConfirm = onConfirm, onDismiss = onDismiss,
    )
}
