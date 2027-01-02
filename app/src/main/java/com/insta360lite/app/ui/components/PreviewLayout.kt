package com.insta360lite.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp

/**
 * Keep the Android player in the same composition slot when rotating or resizing a window.
 * A short, wide screen pins it next to the scrolling controls. Phones scroll as a single page.
 */
@Composable
internal fun PreviewLayout(
    preview: @Composable () -> Unit,
    controls: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        val wide = maxWidth >= 570.dp && (maxWidth > maxHeight || maxWidth >= 800.dp)
        val scroll = rememberScrollState()
        val scrolling = Modifier.verticalScroll(scroll)
        Layout(
            modifier = Modifier.fillMaxSize().then(if (wide) Modifier else scrolling),
            content = {
                Box { preview() }
                Column(if (wide) scrolling else Modifier, content = controls)
            },
        ) { children, constraints ->
            val width = constraints.maxWidth
            val gap = if (wide) 16.dp.roundToPx() else 0
            val panelWidth = if (wide) (width / 2).coerceIn(290.dp.roundToPx(), 520.dp.roundToPx()) else width
            val previewWidth = if (wide) width - panelWidth - gap else width
            val bounds = constraints.copy(minWidth = 0, minHeight = 0)
            val screen = children[0].measure(bounds.copy(maxWidth = previewWidth))
            val panel = children[1].measure(bounds.copy(minWidth = panelWidth, maxWidth = panelWidth))
            val height = if (wide) constraints.maxHeight else maxOf(constraints.minHeight, screen.height + panel.height)
            layout(width, height) {
                if (wide) {
                    screen.placeRelative((previewWidth - screen.width) / 2, (height - screen.height) / 2)
                    panel.placeRelative(previewWidth + gap, 0)
                } else {
                    screen.placeRelative((width - screen.width) / 2, 0)
                    panel.placeRelative(0, screen.height)
                }
            }
        }
    }
}
