package com.music.bitchord.data.listentogether.resume

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ResumeCoordinatorTest {

    private class FakeHooks(
        var party: Boolean = true,
        var connected: Boolean = false,
        var reconnecting: Boolean = false,
    ) : ResumeCoordinator.Hooks {
        val events = mutableListOf<String>()
        var pings = 0
        var pingSucceeds = true
        var lastPong = 0L
        override fun hasParty() = party
        override fun isConnected() = connected
        override fun isReconnecting() = reconnecting
        override fun sendPing(): Boolean {
            pings++
            events += "ping"
            return pingSucceeds
        }
        override fun lastPongAtMs() = lastPong
        override fun forceReconnect() { events += "force" }
        override fun wakeBackoff() { events += "wake" }
    }

    @Test
    fun `no party does nothing`() = runTest {
        val hooks = FakeHooks(party = false, connected = true)
        val coordinator = ResumeCoordinator(this, { 1_000L }, { }, hooks)
        coordinator.onForeground()
        runCurrent()
        assertEquals(0, hooks.pings)
        assertEquals(emptyList<String>(), hooks.events)
    }

    @Test
    fun `reconnecting wakes the backoff once`() = runTest {
        val hooks = FakeHooks(reconnecting = true)
        val coordinator = ResumeCoordinator(this, { 1_000L }, { }, hooks)
        coordinator.onForeground()
        coordinator.onForeground()
        runCurrent()
        assertEquals(1, hooks.events.count { it == "wake" })
        assertEquals(0, hooks.pings)
    }

    @Test
    fun `connected with a pong in time does nothing more`() = runTest {
        val hooks = FakeHooks(connected = true)
        val coordinator = ResumeCoordinator(this, { 1_000L }, { }, hooks)
        coordinator.onForeground()
        hooks.lastPong = 1_001L
        runCurrent()
        assertEquals(1, hooks.pings)
        assertEquals(emptyList<String>(), hooks.events.filter { it != "ping" })
    }

    @Test
    fun `failed ping forces reconnect and wakes immediately`() = runTest {
        var now = 1_000L
        var delays = 0
        val hooks = FakeHooks(connected = true).apply { pingSucceeds = false }
        val coordinator = ResumeCoordinator(this, { now }, { delays++; now += it }, hooks)
        coordinator.onForeground()
        runCurrent()
        assertEquals(0, delays)
        assertEquals(1_000L, now)
        assertEquals(listOf("ping", "force", "wake"), hooks.events)
    }

    @Test
    fun `connected with no pong forces reconnect then wakes after three seconds`() = runTest {
        var now = 1_000L
        val hooks = FakeHooks(connected = true)
        val coordinator = ResumeCoordinator(this, { now }, { now += it }, hooks)
        coordinator.onForeground()
        runCurrent()
        assertEquals(3_000L, now - 1_000L)
        assertEquals(listOf("ping", "force", "wake"), hooks.events)
    }

    @Test
    fun `a second call during verification is ignored`() = runTest {
        var now = 1_000L
        val gate = CompletableDeferred<Unit>()
        var firstDelay = true
        val hooks = FakeHooks(connected = true)
        val coordinator = ResumeCoordinator(this, { now }, { ms ->
            now += ms
            if (firstDelay) {
                firstDelay = false
                gate.await()
            }
        }, hooks)
        coordinator.onForeground()
        runCurrent()
        assertEquals(1, hooks.pings)
        now += 2_500L
        coordinator.onForeground()
        runCurrent()
        assertEquals(1, hooks.pings)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("ping", "force", "wake"), hooks.events)
    }

    @Test
    fun `a call within two seconds of an accepted call is ignored`() = runTest {
        var now = 1_000L
        val hooks = FakeHooks(reconnecting = true)
        val coordinator = ResumeCoordinator(this, { now }, { }, hooks)
        coordinator.onForeground()
        now += 1_999L
        coordinator.onForeground()
        assertEquals(1, hooks.events.count { it == "wake" })
    }

    @Test
    fun `network change wakes reconnecting and verifies connected sockets`() = runTest {
        val reconnecting = FakeHooks(reconnecting = true)
        val c1 = ResumeCoordinator(this, { 1_000L }, { }, reconnecting)
        c1.onNetworkChanged()
        assertEquals(1, reconnecting.events.count { it == "wake" })

        val connected = FakeHooks(connected = true)
        var now = 1_000L
        val c2 = ResumeCoordinator(this, { now }, { now += it }, connected)
        c2.onNetworkChanged()
        runCurrent()
        assertEquals(1, connected.pings)
        assertEquals(listOf("ping", "force", "wake"), connected.events)
    }
}
