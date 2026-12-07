package com.music.bitchord.data.canvas.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cellular half of [CanvasPolicy], which every provider — Spotify Canvas,
 * Apple's motion artwork, Tidal, the community index and BitChord's own
 * highlight — answers to through the same call.
 *
 * The rule under test: a fetch over a metered link needs the listener's opt-in
 * *and* Data Saver off; Wi-Fi fetches only need a network. Cached clips are
 * outside the policy by design (the repository answers them before asking
 * whether it may fetch), so nothing here can take a downloaded loop away.
 */
class CanvasPolicyCellularTest {

    private fun input(
        canvasEnabled: Boolean = true,
        online: Boolean = true,
        unmetered: Boolean = false,
        mobileDataOptIn: Boolean = false,
        dataSaver: Boolean = false,
    ) = CanvasPolicyInput(
        canvasEnabled = canvasEnabled,
        online = online,
        unmetered = unmetered,
        mobileDataOptIn = mobileDataOptIn,
        dataSaver = dataSaver,
    )

    @Test
    fun `cellular with the switch off refuses the fetch`() {
        val policy = input(unmetered = false, mobileDataOptIn = false)
        assertEquals(CanvasPolicy.Denial.METERED, CanvasPolicy.denial(policy))
        assertFalse(CanvasPolicy.allowsNetwork(policy))
    }

    @Test
    fun `cellular with the switch on and no data saver allows the fetch`() {
        val policy = input(unmetered = false, mobileDataOptIn = true, dataSaver = false)
        assertNull(CanvasPolicy.denial(policy))
        assertTrue(CanvasPolicy.allowsNetwork(policy))
    }

    @Test
    fun `data saver refuses even with the cellular switch on`() {
        val policy = input(unmetered = false, mobileDataOptIn = true, dataSaver = true)
        assertEquals(CanvasPolicy.Denial.DATA_SAVER, CanvasPolicy.denial(policy))
        assertFalse(CanvasPolicy.allowsNetwork(policy))
    }

    @Test
    fun `wi-fi is never gated by the cellular switch or data saver`() {
        assertTrue(CanvasPolicy.allowsNetwork(input(unmetered = true, mobileDataOptIn = false)))
        assertTrue(
            CanvasPolicy.allowsNetwork(
                input(unmetered = true, dataSaver = true, mobileDataOptIn = false),
            ),
        )
    }

    @Test
    fun `no network is offline whatever the switches say`() {
        val policy = input(online = false, unmetered = true, mobileDataOptIn = true)
        assertEquals(CanvasPolicy.Denial.OFFLINE, CanvasPolicy.denial(policy))
        assertFalse(CanvasPolicy.allowsNetwork(policy))
    }

    @Test
    fun `canvas off wins over every network allowance`() {
        val policy = input(canvasEnabled = false, unmetered = true, mobileDataOptIn = true)
        assertEquals(CanvasPolicy.Denial.DISABLED, CanvasPolicy.denial(policy))
    }
}
