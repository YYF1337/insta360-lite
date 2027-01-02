package com.insta360lite.app.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.sdk.connectionPermissions
import com.insta360lite.app.core.i18n.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceFoundSheet(onDismiss: () -> Unit, onConnectedOpenCapture: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val st by CameraSdk.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val required = remember { connectionPermissions(Build.VERSION.SDK_INT) }
    fun granted() = required.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    var allowed by remember { mutableStateOf(granted()) }
    var denied by remember { mutableStateOf(false) }
    var usb by remember { mutableStateOf(CameraSdk.hasUsbCamera(ctx)) }
    var help by remember { mutableStateOf(false) }
    var returning by remember { mutableStateOf(false) }

    fun search() {
        if (CameraSdk.state.value.connected || CameraSdk.state.value.connecting) return
        if (CameraSdk.onCameraHotspot(ctx)) CameraSdk.connectWifi(ctx)
        else if (allowed) CameraSdk.startScan(ctx)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = granted()
        denied = !allowed
        if (allowed) search()
    }
    LaunchedEffect(Unit) { search() }
    LaunchedEffect(st.connected) {
        if (st.connected) {
            onDismiss()
            onConnectedOpenCapture?.invoke()
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                allowed = granted()
                usb = CameraSdk.hasUsbCamera(ctx)
                CameraSdk.recheckRadioIssue(ctx)
                if (returning) {
                    returning = false
                    if (CameraSdk.state.value.radioIssue.isBlank()) search()
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (!CameraSdk.state.value.connected) CameraSdk.cancelConnection()
        }
    }
    fun openSettings(action: String) {
        returning = true
        val intent = Intent(action).apply {
            if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) data = Uri.fromParts("package", ctx.packageName, null)
        }
        runCatching { ctx.startActivity(intent) }.onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = KPanel,
        contentColor = KText,
        dragHandle = { BottomSheetDefaults.DragHandle(color = KDim.copy(alpha = 0.45f)) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Connect Camera"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = KText, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, tr("Close"), tint = KDim) }
            }
            Text(tr("Turn on your camera and keep it nearby."), color = KDim, fontSize = 14.sp)
            Spacer(Modifier.height(14.dp))
            if (st.scanning || st.connecting) {
                LinearProgressIndicator(color = KAccent, trackColor = KPanelHigh, modifier = Modifier.fillMaxWidth())
            }
            if (st.message.isNotBlank()) {
                Text(tr(st.message), color = if (st.connecting || st.scanning) KAction else KText, fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 12.dp))
            }
            if (!allowed && !st.connecting) {
                Text(
                    tr(if (Build.VERSION.SDK_INT < 33) "Bluetooth scanning and camera Wi-Fi require location permission on this Android version."
                        else "Allow nearby devices to find cameras and join their Wi-Fi."),
                    color = KDim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 10.dp),
                )
                KButton("Grant Permissions", Modifier.fillMaxWidth(), primary = true) {
                    permissions.launch(required.toTypedArray())
                }
                if (denied) {
                    TextButton(onClick = { openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }) {
                        Text(tr("Check device permissions in Settings"), color = KAction)
                    }
                }
            } else if (!st.connecting) {
                st.devices.forEachIndexed { index, label ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                            .background(KPanelHigh).clickable { CameraSdk.connectScanned(index) }
                            .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painterResource(CameraImages.forDeviceLabel(label)), contentDescription = null,
                            modifier = Modifier.size(60.dp), contentScale = ContentScale.Fit,
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            val name = CameraImages.modelHintFromRaw(label).ifBlank { "Insta360 Camera" }
                            Text(name, fontSize = 16.sp, color = KText, fontWeight = FontWeight.SemiBold)
                            Text(label, fontSize = 12.sp, color = KDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text(tr("Connect"), color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.background(KAccent, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 9.dp))
                    }
                }
                if (!st.scanning) {
                    KButton("Scan again", Modifier.fillMaxWidth().padding(top = 6.dp), primary = st.devices.isEmpty()) {
                        CameraSdk.startScan(ctx)
                    }
                }
            }
            if (st.connecting) {
                KButton("Cancel", Modifier.fillMaxWidth(), onClick = onDismiss)
            } else {
                KSectionTitle("Other ways to connect")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KButton("Already on Wi-Fi", Modifier.weight(1f)) { CameraSdk.connectWifi(ctx, manual = true) }
                    if (usb || ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) {
                        KButton("USB", Modifier.weight(0.65f), primary = usb) { CameraSdk.connectUsb(ctx) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { help = !help }) { Text(tr("Connection help"), color = KAction) }
                    TextButton(onClick = { openSettings(Settings.ACTION_WIFI_SETTINGS) }) {
                        Text(tr("Wi-Fi settings"), color = KAction)
                    }
                }
                if (help) Text(
                    tr("Enable camera Wi-Fi, then select its hotspot in system Wi-Fi settings. For USB, use a data cable and the camera’s Android mode if available."),
                    color = KDim, fontSize = 13.sp, lineHeight = 20.sp,
                )
            }
        }
    }
    if (st.radioIssue.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = CameraSdk::clearRadioIssue,
            containerColor = KPanel,
            title = { Text(tr(st.message), color = KText) },
            text = { Text(tr(when (st.radioIssue) {
                "location" -> "Enable location services for Bluetooth discovery and Wi-Fi pairing on this Android version. You can also join the camera hotspot manually."
                "bt" -> "Enable Bluetooth to find and connect to the camera."
                "wifi" -> "Enable Wi-Fi to connect to the camera's hotspot."
                else -> "Enable Bluetooth and Wi-Fi to find and connect to the camera."
            }), color = KDim) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (st.radioIssue == "location") TextButton(onClick = { openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) }) {
                        Text(tr("Location settings"), color = KAction)
                    }
                    if (st.radioIssue == "wifi" || st.radioIssue == "both") TextButton(onClick = { openSettings(Settings.ACTION_WIFI_SETTINGS) }) {
                        Text(tr("Turn on Wi-Fi"), color = KAction)
                    }
                    if (st.radioIssue == "bt" || st.radioIssue == "both") TextButton(onClick = { openSettings(Settings.ACTION_BLUETOOTH_SETTINGS) }) {
                        Text(tr("Turn on Bluetooth"), color = KAction)
                    }
                }
            },
            dismissButton = { TextButton(onClick = CameraSdk::clearRadioIssue) { Text(tr("Cancel"), color = KDim) } },
        )
    }
}
