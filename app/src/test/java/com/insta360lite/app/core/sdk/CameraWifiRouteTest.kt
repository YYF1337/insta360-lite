package com.insta360lite.app.core.sdk

import android.net.Network
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraWifiRouteTest {
    private val camera = ShadowNetwork.newInstance(156)

    @Test fun deniedProcessBindingStillProvidesTheExactCameraHandle() {
        val calls = mutableListOf<Network?>()
        val route = CameraWifiRoute { calls.add(it); false }
        assertNotEquals(0L, camera.networkHandle)
        assertEquals(camera.networkHandle, route.attach(camera))
        assertSame(camera, route.network)
        route.release()
        assertNull(route.network)
        assertEquals(listOf(camera), calls)
    }

    @Test fun securityExceptionDoesNotDiscardTheRequestedNetworkOrClearAnotherBinding() {
        val calls = mutableListOf<Network?>()
        val route = CameraWifiRoute {
            calls.add(it)
            throw SecurityException("Process binding unavailable")
        }
        assertEquals(camera.networkHandle, route.attach(camera))
        assertSame(camera, route.network)
        route.release()
        assertEquals(listOf(camera), calls)
    }

    @Test fun successfulBindingIsReleasedOnlyOnceAndReconnectUsesTheNewHandle() {
        val calls = mutableListOf<Network?>()
        val route = CameraWifiRoute { calls.add(it); true }
        assertEquals(camera.networkHandle, route.attach(camera))
        route.release()
        route.release()
        val next = ShadowNetwork.newInstance(284)
        assertEquals(next.networkHandle, route.attach(next))
        assertNotSame(camera, route.network)
        route.release()
        assertEquals(listOf(camera, null, next, null), calls)
    }

    @Test fun onlyFailedBindingOnAnActiveVpnSuggestsCheckingLocalAccess() {
        val route = CameraWifiRoute { false }
        val original = "Camera Wi-Fi connection failed"
        assertEquals(original, route.connectionFailure(original) { true })
        route.attach(camera)
        assertTrue(route.connectionFailure(original) { true }.contains("VPN"))
        assertEquals(original, route.connectionFailure(original) { false })
        assertEquals(original, route.connectionFailure(original) { throw SecurityException() })
        route.release()
        assertEquals(original, route.connectionFailure(original) { true })
        val bound = CameraWifiRoute { true }
        bound.attach(camera)
        assertEquals(original, bound.connectionFailure(original) { true })
    }
}
