package com.insta360lite.app.core.sdk

import android.net.Network

/** Keep the callback's exact network for SDK sockets and loss detection, even on devices
 * that decline to change the process-wide default network. */
internal class CameraWifiRoute(private val bindProcess: (Network?) -> Boolean) {
    var network: Network? = null
        private set
    private var bound = false

    fun attach(camera: Network): Long {
        network = camera
        bound = try {
            bindProcess(camera)
        } catch (_: SecurityException) {
            false
        }
        return camera.networkHandle
    }

    fun connectionFailure(fallback: String, vpnActive: () -> Boolean): String =
        if (network != null && !bound && runCatching(vpnActive).getOrDefault(false)) {
            "Can't reach the camera. Check whether your VPN allows local network access."
        } else fallback

    fun release() {
        network = null
        if (!bound) return
        bound = false
        runCatching { bindProcess(null) }
    }
}
