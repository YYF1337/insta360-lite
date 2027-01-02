package com.insta360lite.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.IconButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360lite.app.core.data.SettingsPrefs
import com.insta360lite.app.ui.theme.LocalAppPalette
import com.insta360lite.app.core.i18n.tr

val KBg: Color @Composable get() = LocalAppPalette.current.pageBg
val KPanel: Color @Composable get() = LocalAppPalette.current.cardBg
val KPanelHigh: Color @Composable get() = LocalAppPalette.current.cardAltBg
val KAccent = Color(0xFFFFD400)
val KText: Color @Composable get() = LocalAppPalette.current.textPrimary
val KDim: Color @Composable get() = LocalAppPalette.current.textSecondary
val KAction: Color @Composable get() = LocalAppPalette.current.accentText
val KRed: Color @Composable get() = if (LocalAppPalette.current.dark) Color(0xFFFF736E) else Color(0xFFB3261E)

@Composable
fun PageShell(
    title: String,
    onBack: () -> Unit,
    right: (@Composable RowScope.() -> Unit)? = null,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(KBg)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back"), tint = KText)
            }
            Text(
                tr(title), color = KText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (right != null) Row(verticalAlignment = Alignment.CenterVertically) { right() }
        }
        val base = Modifier.weight(1f).fillMaxWidth()
        if (scrollable) {
            Column(base.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(12.dp))
                content()
                Spacer(Modifier.height(24.dp))
            }
        } else {
            Column(base) { content() }
        }
    }
}

@Composable
fun KSectionTitle(text: String) {
    Text(tr(text), color = KDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp),
    )
}

@Composable
fun KNavRow(label: String, subtitle: String = "", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr(label), color = KText, fontSize = 15.sp)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(tr(subtitle), color = KDim, fontSize = 12.sp)
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = KDim)
    }
}

@Composable
fun KKeyValueRow(key: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tr(key), color = KDim, fontSize = 15.sp, modifier = Modifier.weight(0.42f))
        Text(tr(value), color = KText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.58f).padding(start = 8.dp), textAlign = TextAlign.End)
    }
}

@Composable
fun KToggleRow(label: String, subtitle: String = "", checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(KPanel, RoundedCornerShape(12.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr(label), color = KText, fontSize = 15.sp)
            if (subtitle.isNotEmpty()) Text(tr(subtitle), color = KDim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.padding(start = 10.dp),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = KAccent,
                uncheckedThumbColor = if (LocalAppPalette.current.dark) Color(0xFFCCCCD2) else Color(0xFF8E8E93),
                uncheckedTrackColor = LocalAppPalette.current.cardAltBg,
                uncheckedBorderColor = KDim,
            ),
        )
    }
}

@Composable
fun KButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, primary: Boolean = false, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) (if (pal.dark) Color(0xFF3A1515) else Color(0xFFFFE6E4)) else if (primary) KAccent else pal.cardAltBg,
            contentColor = if (danger) KRed else if (primary) pal.onAccent else pal.textPrimary,
            disabledContainerColor = if (pal.dark) Color(0xFF1B1B1E) else Color(0xFFE5E5EA),
            disabledContentColor = pal.textSecondary,
        ),
        modifier = modifier.heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
    ) { Text(tr(label), fontSize = 14.sp, fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center) }
}

@Composable
fun KConfirmDialog(
    title: String, message: String, confirmText: String = "Confirm", danger: Boolean = false,
    onConfirm: () -> Unit, onDismiss: () -> Unit,
    warning: String? = null, confirmEnabled: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KPanel,
        title = { Text(tr(title), color = KText) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(message), color = KDim, fontSize = 14.sp)
                if (!warning.isNullOrEmpty()) {
                    Text(warning, color = if (confirmEnabled) KRed else KDim, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }, enabled = confirmEnabled) {
                Text(tr(confirmText), color = if (!confirmEnabled) KDim else if (danger) KRed else LocalAppPalette.current.accentText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel"), color = KDim) }
        },
    )
}

/**
 * Reusable Light / Dark / Follow System selector with high-contrast pills.
 */
@Composable
fun KThemeSelector() {
    val pal = LocalAppPalette.current
    val settings by SettingsPrefs.state.collectAsState()
    val options = listOf(
        Triple("System", "Follow System", "Matches phone light/dark mode automatically"),
        Triple("Light", "Light", "Light background with dark text and icons"),
        Triple("Dark", "Dark", "Dark background with light text and icons"),
    )
    val currentDesc = options.firstOrNull { it.first == settings.themeMode }?.third ?: options.first().third
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp)
            .background(KPanel, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (key, label, _) ->
                val sel = settings.themeMode == key
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) KAccent else pal.cardAltBg)
                        .clickable { SettingsPrefs.update { s -> s.copy(themeMode = key) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr(label),
                        color = if (sel) pal.onAccent else pal.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(tr(currentDesc), color = pal.textSecondary, fontSize = 12.sp)
    }
}

/**
 * Reusable Follow System / Chinese / English language selector.
 */
@Composable
fun KLanguageSelector() {
    val pal = LocalAppPalette.current
    val settings by SettingsPrefs.state.collectAsState()
    val options = listOf(
        Triple("System", "Follow System", "Matches phone system language automatically"),
        Triple("Chinese", "中文", "UI and prompts in Simplified Chinese"),
        Triple("English", "English", "UI and prompts in English"),
    )
    val currentDesc = options.firstOrNull { it.first == settings.languageMode }?.third ?: options.first().third
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp)
            .background(KPanel, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (key, label, _) ->
                val sel = settings.languageMode == key
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) KAccent else pal.cardAltBg)
                        .clickable { SettingsPrefs.update { s -> s.copy(languageMode = key) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tr(label),
                        color = if (sel) pal.onAccent else pal.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(tr(currentDesc), color = pal.textSecondary, fontSize = 12.sp)
    }
}

@Composable
fun <T> KChoiceRow(
    choices: List<T>,
    selected: T,
    modifier: Modifier = Modifier,
    label: (T) -> String = { it.toString() },
    onSelect: (T) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KPanel).padding(4.dp)) {
        val minWidth = 64.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
        val scroll = maxWidth < (minWidth + 4.dp) * choices.size
        Row(
            Modifier.fillMaxWidth().selectableGroup().then(if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            choices.forEach { value ->
                val active = value == selected
                Box(
                    (if (scroll) Modifier.widthIn(min = minWidth) else Modifier.weight(1f)).clip(RoundedCornerShape(10.dp))
                        .background(if (active) KAccent else Color.Transparent)
                        .selectable(active, role = Role.RadioButton) { onSelect(value) }
                        .heightIn(min = 44.dp).padding(horizontal = 3.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tr(label(value)), color = if (active) Color.Black else KText,
                        fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center, lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}
