package com.insta360lite.app.core.sdk

import com.arashivision.sdk.camera.api.CameraCapture
import com.arashivision.sdk.camera.api.param.CameraParam
import com.arashivision.sdk.camera.core.model.ControlMode
import com.arashivision.sdk.camera.core.model.FunctionMode
import com.arashivision.sdk.camera.core.model.photography.Exposure
import com.arashivision.sdk.camera.core.model.photography.ExposureMode
import com.arashivision.sdk.camera.core.model.photography.PanoExposureMode
import com.arashivision.sdk.camera.core.model.photography.RawType
import kotlinx.coroutines.CancellationException
import java.util.Locale
import kotlin.math.roundToInt

fun FunctionMode.hasManualStop() = controlMode == ControlMode.MANUAL_START_STOP_TIMED ||
    controlMode == ControlMode.MANUAL_START_STOP_COUNT

fun FunctionMode.canCapture() = this != FunctionMode.NONE && this != FunctionMode.VIDEO_LIVE &&
    this != FunctionMode.VIDEO_CAMERA_LIVE && controlMode != ControlMode.MANUAL_NONE && isCaptureSupported

internal fun selectMode(available: List<FunctionMode>, current: FunctionMode?, requested: FunctionMode? = null): FunctionMode? {
    val modes = available.filter { it.canCapture() }
    return requested?.takeIf { it in modes } ?: current?.takeIf { it.canCapture() && (modes.isEmpty() || it in modes) }
        ?: modes.firstOrNull()
}

data class CaptureOption(val key: String, val current: Any, val values: List<Any>) {
    val label get() = when (key) {
        "exposure_program" -> "Exposure"
        "exposure_bias" -> "EV"
        "white_balance" -> "WB"
        "exposure_iso" -> "ISO"
        "exposure_shutter_speed" -> "Shutter"
        "photography_self_timer" -> "Timer"
        "fov_type" -> "FOV"
        "flowstate_level" -> "Stab"
        "color_mode" -> "Color"
        "exposure_individual" -> "Lens exposure"
        "hdr_switch" -> "HDR"
        "hdr_photo_mode" -> "HDR Photo"
        "aeb_capture_num" -> "AEB"
        "raw_capture_type" -> "RAW"
        "video_iso_top_limit" -> "ISO limit"
        "lapse_time" -> "Interval"
        "burst_capture_params" -> "Burst"
        "record_duration" -> "Duration"
        "living_bitrate" -> "Bitrate"
        "accelerate_frequency" -> "Speed"
        "live_photo_switch" -> "Live Photo"
        "p3_switch" -> "P3"
        "i_log_switch" -> "I-Log"
        "pure_video_enhance_switch" -> "PureVideo+"
        "splicing_base_enable" -> "Stitching"
        "undamage_zoom" -> "Zoom"
        "lens_accessory_type" -> "Lens accessory"
        "video_selfie_type" -> "Selfie"
        "export_type" -> "Format"
        "filter_mode" -> "Filter"
        "iq_3a_mode" -> "Pro exposure"
        else -> key.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
    }

    fun display(value: Any): String = when {
        value is Boolean -> if (value) "On" else "Off"
        value is ExposureMode -> if (value == ExposureMode.AUTO) "Auto" else "Manual"
        value is RawType -> value.displayName
        key == "exposure_iso" || key == "video_iso_top_limit" -> if (value == 0) "Auto" else "ISO $value"
        key == "white_balance" -> if (value == 0) "Auto" else "${value}K"
        key == "photography_self_timer" -> if (value == 0) "Off" else "${value}s"
        key == "exposure_bias" && value is Double -> if (value > 0) "+%.1f".format(Locale.ROOT, value) else "%.1f".format(Locale.ROOT, value)
        key == "exposure_shutter_speed" && value is Pair<*, *> -> {
            val n = (value.first as? Number)?.toDouble() ?: 0.0
            val d = (value.second as? Number)?.toDouble() ?: 0.0
            when {
                value == Exposure.AUTO_SHUTTER_SPEED || n <= 0 || d <= 0 -> "Auto"
                d > n -> "1/${(d / n).roundToInt()}"
                else -> "${(n / d).toString().removeSuffix(".0")}s"
            }
        }
        value is Pair<*, *> -> "${value.first} / ${value.second}"
        value is Enum<*> -> value.name.replace('_', ' ')
        else -> value.toString()
    }
}

private val mainControls = setOf("capture_function_mode", "focus_sensor", "record_resolution", "photo_size_id", "photo_resolution")
private val paramOrder = listOf(
    "exposure_program", "exposure_bias", "white_balance", "exposure_iso", "exposure_shutter_speed",
    "photography_self_timer", "fov_type", "flowstate_level", "color_mode", "hdr_switch", "raw_capture_type",
)

internal fun visibleOptions(rows: List<CaptureOption>, pro: Boolean): List<CaptureOption> {
    val byKey = rows.associate { it.key to it.current }
    val manual = byKey["exposure_program"] == ExposureMode.MANUAL
    val auto = byKey["exposure_program"] == ExposureMode.AUTO
    val fixedIso = (byKey["exposure_iso"] as? Int)?.let { it > 0 } == true
    val shutter = byKey["exposure_shutter_speed"]
    val fixedShutter = shutter != null && shutter != Exposure.AUTO_SHUTTER_SPEED
    val independent = (byKey["exposure_individual"] as? PanoExposureMode)?.let { it != PanoExposureMode.OFF } == true
    return rows.filter { row ->
        row.values.size > 1 && row.key !in mainControls && (pro || when (row.key) {
            "exposure_program" -> !independent
            "exposure_iso", "exposure_shutter_speed", "video_iso_top_limit" -> !auto
            "exposure_bias" -> !manual || !fixedIso || !fixedShutter
            else -> true
        })
    }.distinctBy { it.key }.sortedBy { paramOrder.indexOf(it.key).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
}

internal fun CameraCapture.availableParams(): List<CameraParam<*>> {
    val provided = getSupportParam()
    if (provided.isNotEmpty()) return provided.filterNot { it.getName() in mainControls }
    // Older firmware may omit the table. Each typed parameter still has to report its own choices.
    return listOf(exposureProgram, exposureBias, whiteBalance, exposureISO, exposureShutterSpeed,
        photographySelfTimer, fovType, flowStateLevel, colorMode, hdrSwitch)
}

internal suspend fun CameraCapture.readOptions(): List<CaptureOption> {
    val params = availableParams()
    val rows = params.mapNotNull { param ->
        try {
            val values = param.getSupported().getOrNull()?.filterNotNull()?.distinct().orEmpty()
            if (values.isEmpty()) return@mapNotNull null
            val current = param.getValue().getOrNull() ?: return@mapNotNull null
            CaptureOption(param.getName(), current, values)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    return visibleOptions(rows, params.any { it.getName() == "iq_3a_mode" })
}
