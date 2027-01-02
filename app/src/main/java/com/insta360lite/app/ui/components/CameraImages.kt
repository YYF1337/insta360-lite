package com.insta360lite.app.ui.components

import androidx.annotation.DrawableRes
import com.arashivision.sdk.camera.core.model.CameraType
import com.insta360lite.app.R
import com.insta360lite.app.core.sdk.CameraIdentity

/**
 * Maps SDK CameraType (or BLE / SSID model string for unscanned models) to official product renders.
 * Official renders come from official APK assets/ins_config_files/phoneApp/<model>/basic/resource/default/main_large.webp.
 */
object CameraImages {

    @DrawableRes
    fun forType(type: CameraType): Int = when (type) {
        CameraType.X5 -> R.drawable.oi_cam_x5
        CameraType.X6 -> R.drawable.oi_cam_x6
        CameraType.X4_AIR -> R.drawable.oi_cam_x4_air
        CameraType.X4 -> R.drawable.oi_cam_x4
        CameraType.X3 -> R.drawable.oi_cam_x3
        CameraType.ONE_X -> R.drawable.oi_cam_one_x
        CameraType.ONE_X2 -> R.drawable.oi_cam_one_x2
        CameraType.ONE_R -> R.drawable.oi_cam_one_r
        CameraType.ONE_RS -> R.drawable.oi_cam_one_rs
        CameraType.GO -> R.drawable.oi_cam_go
        CameraType.GO_2 -> R.drawable.oi_cam_go2
        CameraType.GO_3 -> R.drawable.oi_cam_go3
        CameraType.GO_3S -> R.drawable.oi_cam_go3s
        CameraType.GO_ULTRA -> R.drawable.oi_cam_go_ultra
        CameraType.ACE -> R.drawable.oi_cam_ace
        CameraType.ACE_PRO -> R.drawable.oi_cam_ace_pro
        CameraType.ACE_PRO_2 -> R.drawable.oi_cam_ace_pro2
        CameraType.SPHERE -> R.drawable.oi_cam_sphere
        CameraType.NANO_S -> R.drawable.oi_cam_generic_pano
        else -> if (type.isWideAngleCamera()) R.drawable.oi_cam_generic_action else R.drawable.oi_cam_generic_pano
    }

    @DrawableRes
    fun forModel(type: CameraType?, modelText: String?): Int {
        if (type != null && type != CameraType.UNKNOWN) return forType(type)
        val hint = CameraIdentity.modelHint(modelText.orEmpty())
        if (hint == "Ace Pro 3") return R.drawable.oi_cam_ace_pro3
        val guessed = CameraIdentity.labels.entries.firstOrNull { it.value == hint }?.key
        return guessed?.let { forType(it) } ?: R.drawable.oi_cam_generic_pano
    }

    @DrawableRes
    fun forDeviceLabel(label: String?): Int = forModel(null, label)

    fun modelHintFromRaw(raw: String): String = CameraIdentity.modelHint(raw)
}
