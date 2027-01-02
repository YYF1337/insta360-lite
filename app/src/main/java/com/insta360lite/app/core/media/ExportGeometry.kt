package com.insta360lite.app.core.media

import kotlin.math.roundToInt

data class ExportSize(val width: Int, val height: Int) {
    override fun toString() = "$width × $height"
}

/** Use the short side for portrait resolutions. Keep every frame within the encoder's long edge. */
fun exportSize(ratio: Pair<Int, Int>, panorama: Boolean, shortEdge: Int, photo: Boolean): ExportSize {
    require(ratio.first > 0 && ratio.second > 0 && shortEdge > 0)
    val maxEdge = if (photo) 3840 else when (shortEdge) {
        720 -> 1280
        1080 -> 1920
        else -> 3840
    }
    if (panorama) return ExportSize(maxEdge, maxEdge / 2)
    val landscape = ratio.first >= ratio.second
    val aspect = maxOf(ratio.first, ratio.second).toDouble() / minOf(ratio.first, ratio.second)
    val long = if (photo) maxEdge else minOf(maxEdge, (shortEdge * aspect).roundToInt()) / 2 * 2
    val short = (long / aspect).roundToInt() / 2 * 2
    require(short >= 2)
    return if (landscape) ExportSize(long, short) else ExportSize(short, long)
}
