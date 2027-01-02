package com.insta360lite.app.core.sdk

import android.Manifest
import android.os.Build

/** Only the BLE-to-hotspot workflow needs runtime permissions. Direct Wi-Fi uses an existing Network. */
fun connectionPermissions(api: Int): List<String> = buildList {
    if (api >= Build.VERSION_CODES.S) {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_CONNECT)
    }
    if (api >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}

/** Android 10–11 suppress BLE results without system location. On 12/12L only the Wi-Fi
 * join may need it. Check that case after a failed automatic join, keeping BLE usable. */
internal fun needsLocationServices(api: Int, scan: Boolean, joinFailed: Boolean = false): Boolean =
    (scan && api < Build.VERSION_CODES.S) || (joinFailed && api < Build.VERSION_CODES.TIRAMISU)
