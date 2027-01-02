package com.insta360lite.app.core.sdk

import org.junit.Assert.*
import org.junit.Test

class LiveSessionTest {
    @Test fun urlNeedsAnRtmpHostPortAndStreamPath() {
        assertTrue(validLiveUrl("rtmp://stream.example/live/key"))
        assertTrue(validLiveUrl("rtmp://192.0.2.1:1935/live?id=42"))
        assertFalse(validLiveUrl("rtmp://"))
        assertFalse(validLiveUrl("rtmp://stream.example/"))
        assertFalse(validLiveUrl("rtmp://stream.example:65536/live/key"))
        assertFalse(validLiveUrl("rtmp://stream.example:0/live/key"))
        assertFalse(validLiveUrl("http://stream.example/live/key"))
        assertFalse(validLiveUrl("rtmp://stream.example/live/key with spaces"))
        assertFalse(validLiveUrl("rtmp://user:pass@stream.example/live/key"))
        assertFalse(validLiveUrl("rtmp://stream.example/live/key#fragment"))
    }

    @Test fun activeAndStoppingStatesNeverAllowReentry() {
        val ready = LiveUiState(phase = LivePhase.READY, previewReady = true)
        assertTrue(ready.canEdit)
        for (phase in listOf(LivePhase.STARTING, LivePhase.LIVE, LivePhase.STOPPING)) {
            val state = ready.copy(phase = phase)
            assertTrue(state.active)
            assertFalse(state.canEdit)
        }
        assertFalse(LiveUiState().canEdit)
        assertTrue(ready.copy(phase = LivePhase.FAILED).canEdit)
    }
}
