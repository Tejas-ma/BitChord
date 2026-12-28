package com.music.bitchord.lansync

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * LAN sync transport, end to end over real sockets: a host serves signed out, a
 * new device asks with the host's code, the host approves it, and it gets state
 * and a private token. Wrong codes are limited, removing a device revokes its
 * token, and an older protocol 1 same-account peer still works.
 */
class LanSyncTransportTest {

    private val account = LanSyncIdentity.accountHash("account-1")
    private val stranger = LanSyncIdentity.accountHash("account-2")

    private fun port() = 48_100 + Random.nextInt(300)

    private fun session(position: Long = 42_000L, playing: Boolean = true) = LanSyncSession(
        deviceId = "host-1",
        deviceName = "Phone",
        songs = listOf(
            LanSyncSong("v1", "First", "Artist", durationMs = 200_000),
            LanSyncSong("v2", "Second", "Artist", durationMs = 180_000),
        ),
        index = 1,
        positionMs = position,
        isPlaying = playing,
        positionAtEpochMs = System.currentTimeMillis(),
        updatedAtEpochMs = System.currentTimeMillis(),
    )

    private fun peer(port: Int) = LanSyncPeer(
        id = "host-1", name = "Phone", host = "127.0.0.1", port = port, accountKey = null,
    )

    private suspend fun pairAndFollow(
        host: LanSyncHost,
        bound: Int,
        receiver: LanSyncReceiver,
        publish: LanSyncSession? = session(),
    ): LanSyncReceived {
        receiver.pair(peer(bound), host.code.value)
        val pending = withTimeout(15_000) {
            host.pending.first { list -> list.any { it.deviceId == "bitchord-receiver" } }
        }
        assertTrue(pending.any { it.deviceId == "bitchord-receiver" })
        assertNotNull(host.approve("bitchord-receiver"))
        publish?.let(host::publish)
        return withTimeout(15_000) { receiver.state.first { it != null } }!!
    }

    @Test
    fun `a host works signed out and a new device is approved once`() = runBlocking {
        val host = LanSyncHost("host-1", "Phone", accountHash = null, port = port())
        val bound = assertNotNull(host.start(), "signed-out host must serve")
        val store = LanSyncMemoryTokenStore()
        val receiver = LanSyncReceiver(accountHash = null, tokenStore = store, scope = this)
        try {
            val received = pairAndFollow(host, bound, receiver)
            assertEquals("host-1", received.session.deviceId)
            assertEquals("v2", received.session.current?.videoId)
            assertTrue(received.positionAtReceivedMs >= 42_000L)
            assertTrue(received.live)
            assertNotNull(store.tokenFor("host-1"), "approved device must get a token")
            assertEquals(1, host.devices.value.size)
            assertTrue(host.devices.value.single().token.length >= 32)
            assertEquals(LanSyncPairingState.APPROVED, receiver.pairing.value)
        } finally {
            receiver.stop()
            host.stop()
        }
    }

    @Test
    fun `state is not sent before approval and wrong codes are refused`() = runBlocking {
        val host = LanSyncHost("host-2", "Phone", accountHash = null, port = port())
        val bound = assertNotNull(host.start())
        val receiver = LanSyncReceiver(accountHash = null, scope = this)
        try {
            host.publish(session())
            receiver.pair(peer(bound), "000000".takeUnless { it == host.code.value } ?: "111111")
            val first = withTimeout(15_000) { receiver.pairing.first { it == LanSyncPairingState.DENIED } }
            assertEquals(LanSyncPairingState.DENIED, first)
            assertNull(receiver.state.value, "wrong code must not receive state")
            assertTrue(host.devices.value.isEmpty())
        } finally {
            receiver.stop()
            host.stop()
        }
    }

    @Test
    fun `an unapproved HTTP state request is refused, an approved one works`() = runBlocking {
        val host = LanSyncHost("host-3", "Phone", accountHash = null, port = port())
        val bound = assertNotNull(host.start())
        val anonymous = HttpClient(OkHttp)
        val store = LanSyncMemoryTokenStore()
        val receiver = LanSyncReceiver(accountHash = null, tokenStore = store, scope = this)
        try {
            host.publish(session(position = 12_000L))
            val refused = anonymous.get("http://127.0.0.1:$bound$LAN_SYNC_STATE_PATH")
            assertEquals(HttpStatusCode.Unauthorized, refused.status)
            assertTrue(!Json.decodeFromString<LanSyncState>(refused.bodyAsText()).ok)

            pairAndFollow(host, bound, receiver)
            val state = assertNotNull(receiver.snapshot(peer(bound)))
            assertTrue(state.ok)
            assertEquals("v2", state.session?.current?.videoId)
        } finally {
            anonymous.close()
            receiver.stop()
            host.stop()
        }
    }

    @Test
    fun `removing a device revokes its token`() = runBlocking {
        val host = LanSyncHost("host-4", "Phone", accountHash = null, port = port())
        val bound = assertNotNull(host.start())
        val store = LanSyncMemoryTokenStore()
        val receiver = LanSyncReceiver(accountHash = null, tokenStore = store, scope = this)
        try {
            pairAndFollow(host, bound, receiver)
            host.removeDevice("bitchord-receiver")
            assertTrue(host.devices.value.isEmpty())
            receiver.disconnect()
            receiver.connect(peer(bound))
            withTimeout(15_000) { receiver.pairing.first { it == LanSyncPairingState.CODE_REQUIRED } }
            assertNull(receiver.state.value)
        } finally {
            receiver.stop()
            host.stop()
        }
    }

    @Test
    fun `a receiver that joins late is sent the state already published`() = runBlocking {
        val host = LanSyncHost("host-5", "Phone", accountHash = null, port = port())
        val bound = assertNotNull(host.start())
        val receiver = LanSyncReceiver(accountHash = null, scope = this)
        try {
            host.publish(session(position = 5_000L, playing = false))
            pairAndFollow(host, bound, receiver, publish = null)
            val received = withTimeout(15_000) { receiver.state.first { it != null } }!!
            assertEquals("v2", received.session.current?.videoId)
            assertEquals(5_000L, received.positionAtReceivedMs)
        } finally {
            receiver.stop()
            host.stop()
        }
    }

    @Test
    fun `handoff is recorded by the host and marked on the session`() = runBlocking {
        val host = LanSyncHost("host-6", "Phone", accountHash = null, port = port())
        val bound = assertNotNull(host.start())
        val store = LanSyncMemoryTokenStore()
        val receiver = LanSyncReceiver(
            accountHash = null, deviceId = "desktop-1", deviceName = "Desktop",
            tokenStore = store, scope = this,
        )
        try {
            receiver.pair(peer(bound), host.code.value)
            withTimeout(15_000) { host.pending.first { it.isNotEmpty() } }
            assertNotNull(host.approve("desktop-1"))
            host.publish(session())
            withTimeout(15_000) { receiver.state.first { it != null } }
            val answer = assertNotNull(receiver.requestHandoff(peer(bound)))
            assertTrue(answer.ok)
            assertEquals("desktop-1", host.handoffTarget.value)
            assertEquals("desktop-1", answer.session?.handoffTo)
        } finally {
            receiver.stop()
            host.stop()
        }
    }

    @Test
    fun `an older protocol 1 same-account peer still works`() = runBlocking {
        val host = LanSyncHost("host-7", "Phone", accountHash = account, port = port())
        val bound = assertNotNull(host.start())
        val client = HttpClient(OkHttp) { install(WebSockets) }
        try {
            host.publish(session())
            client.webSocket("ws://127.0.0.1:$bound$LAN_SYNC_WS_PATH") {
                send(Frame.Text(LanSyncJson.encodeToString<LanSyncMessage>(
                    LanSyncMessage.Hello(
                        protocol = LAN_SYNC_PROTOCOL_LEGACY,
                        deviceId = "old-phone",
                        deviceName = "Old phone",
                        accountHash = account,
                    ),
                )))
                val greeting = (incoming.receive() as Frame.Text).readText()
                assertTrue(greeting.contains("hello"))
                val sessionFrame = (incoming.receive() as Frame.Text).readText()
                val decoded = Json.decodeFromString<LanSyncMessage>(sessionFrame)
                assertTrue(decoded is LanSyncMessage.Session)
                assertEquals("v2", (decoded as LanSyncMessage.Session).session.current?.videoId)
            }
        } finally {
            client.close()
            host.stop()
        }
    }

    @Test
    fun `old host refusal with a different account is final when there is no account`() = runBlocking {
        val host = LanSyncHost("host-8", "Phone", accountHash = account, port = port())
        val bound = assertNotNull(host.start())
        val client = HttpClient(OkHttp) { install(WebSockets) }
        try {
            client.webSocket("ws://127.0.0.1:$bound$LAN_SYNC_WS_PATH") {
                send(Frame.Text(LanSyncJson.encodeToString<LanSyncMessage>(
                    LanSyncMessage.Hello(
                        protocol = LAN_SYNC_PROTOCOL_LEGACY,
                        deviceId = "old-stranger",
                        deviceName = "Stranger",
                        accountHash = stranger,
                    ),
                )))
                (incoming.receive() as Frame.Text) // hello
                val rejection = (incoming.receive() as Frame.Text).readText()
                assertTrue(rejection.contains("not the same account"))
            }
        } finally {
            client.close()
            host.stop()
        }
    }

    @Test
    fun `two devices with clocks five seconds apart agree on position over a real socket`() = runBlocking {
        val shiftMs = 5_000L
        val hostNow = { System.currentTimeMillis() + shiftMs }
        val host = LanSyncHost("host-clock", "Phone", accountHash = null, port = port(), now = hostNow)
        val bound = assertNotNull(host.start())
        val receiver = LanSyncReceiver(accountHash = null, scope = this)
        try {
            val published = session(position = 42_000L, playing = false).copy(
                positionAtEpochMs = hostNow(),
                updatedAtEpochMs = hostNow(),
            )
            receiver.pair(peer(bound), host.code.value)
            withTimeout(15_000) { host.pending.first { it.any { p -> p.deviceId == "bitchord-receiver" } } }
            assertNotNull(host.approve("bitchord-receiver"))
            host.publish(published)
            val received = withTimeout(15_000) { receiver.state.first { it != null } }!!
            // The host clock is five seconds ahead; ping/pong must discover that
            // instead of aging the position by five seconds.
            withTimeout(15_000) {
                while (!receiver.clockReady()) kotlinx.coroutines.delay(50)
            }
            val offset = assertNotNull(receiver.estimatedClockOffsetMs())
            assertTrue(kotlin.math.abs(offset - shiftMs) <= 400.0, "estimated offset was $offset")
            assertEquals(42_000L, received.positionAtReceivedMs)
            assertTrue(kotlin.math.abs(receiver.positionNow() - 42_000L) <= 100L)
        } finally {
            receiver.stop()
            host.stop()
        }
    }

    @Test
    fun `clock offset is estimated from low-round-trip samples despite a five second difference`() {
        val clock = LanSyncClock()
        val receiverBase = 1_000_000L
        val hostOffset = 5_400L
        // Five samples with varied delay; the fastest ones carry the true offset.
        val delays = listOf(140L, 20L, 90L, 8L, 55L, 12L, 200L, 30L, 10L, 75L)
        delays.forEachIndexed { index, rtt ->
            val sent = receiverBase + index * 1000L
            val hostReceive = sent + hostOffset + rtt / 2
            val hostSend = hostReceive + 2
            val received = sent + rtt + 2
            clock.addSample(sent, hostReceive, hostSend, received, atNanos = index * 50_000_000L)
        }
        val offset = assertNotNull(clock.estimateMs())
        assertTrue(kotlin.math.abs(offset - hostOffset) <= 25.0, "offset was $offset")
        assertTrue(clock.isReady())
        // hostToLocal subtracts the offset: a host time maps back to local time.
        assertEquals(receiverBase, clock.hostToLocal(receiverBase + hostOffset))
        assertTrue(clock.addSample(0, 0, 0, -5) == null, "impossible negative RTT is dropped")
    }

    @Test
    fun `received position ages on a monotonic clock with speed, pause and seek`() {
        val session = LanSyncSession(
            deviceId = "h", deviceName = "Phone", positionMs = 30_000,
            isPlaying = true, positionAtEpochMs = 500_002_000L,
            songs = listOf(LanSyncSong("v", "T", "A", durationMs = 300_000)),
            speed = 1.5f,
        )
        // Local monotonic reading at receipt; host wall clock was 5s ahead, so the
        // receiver already placed the session at the right track position.
        val received = LanSyncReceived(
            session = session,
            receivedAtEpochMs = 10_000_000L,
            positionAtReceivedMs = session.positionAt(10_000_000L + 5_000L),
            live = true,
            receivedAtNanos = 100_000_000_000L,
        )
        assertEquals(30_000L, received.positionAtReceivedMs)
        assertEquals(31_500L, received.positionNow(101_000_000_000L))
        assertEquals(30_000L, received.copy(session = session.copy(isPlaying = false)).positionNow(120_000_000_000L))
        val searched = received.copy(session = session.copy(positionMs = 90_000L, positionAtEpochMs = 500_002_000L), positionAtReceivedMs = 90_000L)
        assertEquals(91_500L, searched.positionNow(101_000_000_000L))
    }

    @Test
    fun `small drift gets a slight speed correction and large drift seeks`() {
        val follower = LanSyncFollower()
        val same = follower.decide(10_000, 10_000)
        assertEquals(LanSyncFollowAction.NONE, same.action)
        val ahead = follower.decide(10_000, 11_000)
        assertEquals(LanSyncFollowAction.SEEK, ahead.action)
        assertEquals(11_000L, ahead.seekToMs)
        val small = follower.decide(10_000, 10_200)
        assertEquals(LanSyncFollowAction.SPEED, small.action)
        assertTrue(small.speed > 1f && small.speed <= 1.05f)
        val behind = follower.decide(10_000, 9_800)
        assertEquals(LanSyncFollowAction.SPEED, behind.action)
        assertTrue(behind.speed < 1f && behind.speed >= 0.95f)
    }

    @Test
    fun `wrong code attempts are limited per address and rotate after too many`() {
        var now = 1_000_000L
        val limiter = LanSyncAttemptLimiter { now }
        assertTrue(limiter.allows("1.2.3.4"))
        repeat(4) { assertTrue(!limiter.recordWrong("1.2.3.4")) }
        limiter.recordWrong("1.2.3.4") // fifth wrong code blocks this address
        assertTrue(!limiter.allows("1.2.3.4"))
        assertTrue(limiter.allows("5.6.7.8"))
        now += 61_000
        assertTrue(limiter.allows("1.2.3.4"))
        var rotated = false
        repeat(20) {
            if (limiter.recordWrong("10.0.0.${it % 5}")) rotated = true
        }
        assertTrue(rotated, "too many total wrong codes must rotate the host code")
        assertTrue(!limiter.allows("5.6.7.8"))
        now += 31_000
        assertTrue(limiter.allows("5.6.7.8"))
    }

    @Test
    fun `tokens and pairing codes are random and compared safely`() {
        val a = LanSyncTokens.newToken()
        val b = LanSyncTokens.newToken()
        assertTrue(a != b && a.length == 64)
        val code = LanSyncTokens.newPairingCode()
        assertEquals(6, code.length)
        assertTrue(LanSyncTokens.matches(code, code))
        assertTrue(!LanSyncTokens.matches(code, "000000".takeUnless { it == code } ?: "111111"))
        assertTrue(LanSyncTokens.matches(" abc ", "ABC") == false)
    }

    @Test
    fun `the legacy account hash helpers are still stable and absent when signed out`() {
        assertEquals(account, LanSyncIdentity.accountHash("account-1"))
        assertEquals(account, LanSyncIdentity.accountHash("  ACCOUNT-1 "))
        assertTrue(account != stranger)
        assertNull(LanSyncIdentity.accountHash(null))
        assertNull(LanSyncIdentity.accountHash("   "))
        val hash = assertNotNull(account)
        assertEquals(64, hash.length)
        assertEquals(hash.take(16), LanSyncIdentity.advertisementKey(hash))
        assertTrue(LanSyncIdentity.matches(hash, account))
        assertTrue(!LanSyncIdentity.matches(stranger, account))
    }
}
