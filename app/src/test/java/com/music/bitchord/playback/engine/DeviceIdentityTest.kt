package com.music.bitchord.playback.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceIdentityTest {

    @Test
    fun `bluetooth key is category, normalised name and truncated address hash`() {
        val key = DeviceIdentityFactory.deviceKey(
            DeviceDescriptor(DeviceCategory.BLUETOOTH, "WH-1000XM5", "A4:8B:5F:11:22:33"),
        )
        assertTrue(key.startsWith("bt_wh-1000xm5_"))
        assertEquals(3 + "wh-1000xm5".length + 1 + 6, key.length)
        // The hash is deterministic and never contains the raw MAC.
        assertEquals(key, DeviceIdentityFactory.deviceKey(
            DeviceDescriptor(DeviceCategory.BLUETOOTH, "WH-1000XM5", "a4-8b-5f-11-22-33"),
        ))
        assertFalse(key.contains("A4"))
        assertFalse(key.contains("a4:8b", ignoreCase = true))
        assertFalse(key.contains("112233"))
    }

    @Test
    fun `usb, wired and builtin keys match the documented examples`() {
        val usb = DeviceIdentityFactory.deviceKey(
            DeviceDescriptor(DeviceCategory.USB, "FiiO K7", "1A:2B:3C:4D:5E:6F"),
        )
        assertTrue(usb.startsWith("usb_fiio-k7_"))
        assertEquals("wired_headset", DeviceIdentityFactory.deviceKey(DeviceDescriptor(DeviceCategory.WIRED)))
        assertEquals("builtin_speaker", DeviceIdentityFactory.deviceKey(
            DeviceDescriptor(DeviceCategory.BUILTIN_SPEAKER, "SM-S911B"),
        ))
    }

    @Test
    fun `devices without an address omit the hash and anonymised addresses are ignored`() {
        assertEquals("bt_device", DeviceIdentityFactory.deviceKey(DeviceDescriptor(DeviceCategory.BLUETOOTH)))
        assertEquals("wired_headset", DeviceIdentityFactory.deviceKey(
            DeviceDescriptor(DeviceCategory.WIRED, "Wired headset", "02:00:00:00:00:00"),
        ))
        assertNull(DeviceIdentityFactory.addressHash("02:00:00:00:00:00"))
        assertNull(DeviceIdentityFactory.addressHash(""))
        assertNull(DeviceIdentityFactory.addressHash(null))
    }

    @Test
    fun `normalisation collapses punctuation and case`() {
        assertEquals("sony-wh-1000xm5", DeviceIdentityFactory.normalizeProductName("  Sony   WH-1000XM5!! "))
        assertEquals("fiio-k7", DeviceIdentityFactory.normalizeProductName("FiiO/K7"))
    }

    @Test
    fun `identity exposes display name, key and category`() {
        val identity = DeviceIdentityFactory.identity(
            DeviceDescriptor(DeviceCategory.USB, "FiiO K7", "AA:BB:CC:DD:EE:FF"),
        )
        assertEquals("FiiO K7", identity.displayName)
        assertEquals(DeviceCategory.USB, identity.category)
        assertTrue(identity.deviceKey.startsWith("usb_fiio-k7_"))
    }

    @Test
    fun `different addresses give different keys`() {
        val a = DeviceIdentityFactory.deviceKey(DeviceDescriptor(DeviceCategory.BLUETOOTH, "Buds", "AA:BB:CC:DD:EE:01"))
        val b = DeviceIdentityFactory.deviceKey(DeviceDescriptor(DeviceCategory.BLUETOOTH, "Buds", "AA:BB:CC:DD:EE:02"))
        assertNotEquals(a, b)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `device changes are debounced by about 500 ms`() = runTest {
        val first = DeviceIdentity("First", "usb_first", DeviceCategory.USB)
        val second = DeviceIdentity("Second", "bt_second", DeviceCategory.BLUETOOTH)
        val third = DeviceIdentity("Third", "wired_headset", DeviceCategory.WIRED)
        var current: DeviceIdentity? = first
        var resolved = 0
        val tracker = ActiveDeviceTracker(this) {
            resolved++
            current
        }
        tracker.requestRefresh()
        advanceTimeBy(300)
        runCurrent()
        // A second event inside the window restarts the timer.
        current = second
        tracker.requestRefresh()
        advanceTimeBy(300)
        runCurrent()
        assertNull("nothing should settle 600 ms after the first but 300 ms after the last", tracker.activeDevice.value)
        current = third
        tracker.requestRefresh()
        advanceTimeBy(499)
        runCurrent()
        assertNull(tracker.activeDevice.value)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(third, tracker.activeDevice.value)
        assertEquals(1, resolved)
    }
}
