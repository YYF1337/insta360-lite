package com.insta360lite.app.core.data

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf

object NavBus {
    var selectedMediaKey = mutableStateOf<String?>(null)
    var pendingTemplate = mutableStateOf<String?>(null)
    var editorInitialTab = mutableStateOf("create")
    // Increment to request showing the official "Device found" bottom sheet from any tab.
    val deviceSheetRequests = mutableIntStateOf(0)
}
