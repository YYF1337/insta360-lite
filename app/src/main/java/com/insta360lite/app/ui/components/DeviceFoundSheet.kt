package com.insta360lite.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360lite.app.R
import com.insta360lite.app.core.sdk.CameraSdk
import com.insta360lite.app.core.i18n.tr

/**
 * 1:1 clean-room replica of official v2.39.0 "Device found" bottom sheet
 * (observed on X5 at 1220x2712 @ 480dpi).
 */
@Composable
fun DeviceFoundSheet(onDismiss: () -> Unit, onConnectedOpenCapture: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val st by CameraSdk.state.collectAsState()
    val busy = st.connecting || st.scanning

    LaunchedEffect(Unit) {
        if (!st.connected) {
            if (CameraSdk.onCameraHotspot(ctx)) CameraSdk.connectWifi(ctx)
            else CameraSdk.startScan(ctx)
        }
    }
    LaunchedEffect(st.connected) {
        if (st.connected) {
            onDismiss()
            onConnectedOpenCapture?.invoke()
        }
    }
    BackHandler(onBack = onDismiss)
    val noIndication = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

    Box(
        Modifier.fillMaxSize().background(Color(0x80000000)).clickable(
            interactionSource = noIndication,
            indication = null,
        ) { onDismiss() },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Color.White)
                .clickable(interactionSource = noIndication, indication = null) {}
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            // Top bar: ? circle | Device found | X
            Box(Modifier.fillMaxWidth().height(56.dp)) {
                Box(
                    Modifier.align(Alignment.CenterStart).padding(start = 18.dp).size(24.dp)
                        .border(1.5.dp, Color(0xFF222222), CircleShape).clickable { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr("?"), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xFF222222))
                }
                Text(tr("Device found"),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF000000),
                    modifier = Modifier.align(Alignment.Center),
                )
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 16.dp).size(32.dp)
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color(0xFF9A9A9A), modifier = Modifier.size(22.dp))
                }
            }

            // Light grey product card
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(8.dp)).background(Color(0xFFFAFAFA))
                    .padding(vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val title = st.devices.firstOrNull()?.let { CameraImages.modelHintFromRaw(it).ifEmpty { cleanDeviceLabel(it) } }
                    ?: (if (st.shortName.isNotEmpty()) st.shortName else "Insta360 Camera")
                val imgRes = if (st.connected) {
                    CameraImages.forModel(st.cameraType, st.model.ifEmpty { st.shortName })
                } else {
                    CameraImages.forDeviceLabel(st.devices.firstOrNull() ?: st.shortName)
                }
                Image(
                    painter = painterResource(id = imgRes),
                    contentDescription = title,
                    modifier = Modifier.height(124.dp).padding(horizontal = 8.dp),
                    contentScale = ContentScale.Fit,
                )
                Spacer(Modifier.height(16.dp))
                Text(tr(title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F0F0D))
                Spacer(Modifier.height(8.dp))
                Text(tr("Ensure the device is turned on"), fontSize = 13.sp, color = Color(0xFF8A8A8A))

                Spacer(Modifier.height(18.dp))
                PressBox(
                    modifier = Modifier.width(128.dp).height(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (busy) OColors.YellowSoft else OColors.Yellow),
                    onClick = {
                        if (st.connecting || st.scanning) return@PressBox
                        if (st.devices.isNotEmpty()) CameraSdk.connectScanned(0)
                        else if (CameraSdk.onCameraHotspot(ctx)) CameraSdk.connectWifi(ctx)
                        else CameraSdk.startScan(ctx)
                    },
                    scaleDown = 0.95f,
                ) {
                    Text(
                        text =tr(when {
                            st.connecting -> "Connecting..."
                            st.scanning -> "Searching."
                            st.devices.isNotEmpty() || CameraSdk.onCameraHotspot(ctx) -> "Connect"
                            else -> "Retry"
                        }),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (busy) Color(0xFF9A8B4F) else Color(0xFF0F0F0D),
                    )
                }
            }

            // Discovered devices label + yellow progress arc
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, top = 20.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("Discovered devices"), fontSize = 14.sp, color = Color(0xFF666666))
                if (busy) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(
                        color = OColors.Yellow,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (st.devices.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                ) {
                    st.devices.forEachIndexed { idx, label ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp)
                                .clip(RoundedCornerShape(10.dp)).background(OColors.CardGrey)
                                .clickable(enabled = !st.connecting) { CameraSdk.connectScanned(idx) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tr(cleanDeviceLabel(label)), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = OColors.TextMain)
                                Text(tr("Tap to connect"), fontSize = 12.sp, color = Color(0xFF8A8A8A))
                            }
                            Text(tr(if (st.connecting) "Connecting" else "Connect"),
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB89600),
                            )
                        }
                    }
                }
            } else if (st.message.isNotBlank()) {
                Text(tr(st.message),
                    fontSize = 12.sp,
                    color = Color(0xFF999999),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                )
            }
        }
    }
}

private fun cleanDeviceLabel(raw: String): String {
    val beforeParen = raw.substringBefore('(').trim()
    return beforeParen.ifBlank { raw }.let { s ->
        if (s.length > 24) s.take(24) else s
    }
}
