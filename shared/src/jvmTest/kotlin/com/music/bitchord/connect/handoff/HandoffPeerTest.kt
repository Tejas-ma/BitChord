/*
 * Tests for the handoff protocol adapted from Prism Connect
 * (https://github.com/Yigder/Prism), GPL-3.0.
 */
package com.music.bitchord.connect.handoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class HandoffPeerTest {
    private fun song(id: String, title: String) = HandoffSong(videoId = id, title = title, artist = "Artist")

    private class FakeLocal(
        override val device: String,
        override val name: String,
        private val snap: HandoffSnapshot? = null,
        private val failTakeOver: String? = null,
    ) : HandoffLocal {
        val secrets = HashMap<String, String>()
        val names = HashMap<String, String>()
        @Volatile var shownCode: String? = null
        @Volatile var incomingCode: String? = null
        @Volatile var tookOver: HandoffSnapshot? = null
        @Volatile var steppedAside = false
        val stepLatch = CountDownLatch(1)
        val takeLatch = CountDownLatch(1)
        override fun secretFor(device: String) = secrets[device]
        override fun savePairing(device: String, name: String, secret: String) { secrets[device] = secret; names[device] = name }
        override fun forget(device: String) { secrets.remove(device) }
        override fun showCode(code: String?, from: String) { shownCode = code }
        override fun pairingCode(from: String): String? {
            val c = HandoffKeys.newCode()
            incomingCode = c
            shownCode = c
            return c
        }
        override fun codeDone(code: String, from: String) { shownCode = null }
        @Volatile var since: Long? = null
        override fun snapshot(): HandoffSnapshot? = snap
        override fun playingSince(): Long? = if (snap?.playing == true) since else null
        override fun takeOver(s: HandoffSnapshot, from: String): String? {
            tookOver = s
            takeLatch.countDown()
            return failTakeOver
        }
        override fun stepAside() { steppedAside = true; stepLatch.countDown() }
    }

    private fun linkPair(sender: HandoffPeer, receiver: HandoffPeer, receiverSocket: (HLink) -> Unit, caller: (HLink) -> Unit) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val t = Thread {
                Socket().use { }
                server.accept().use { s -> receiverSocket(HLink(s)) }
            }.apply { isDaemon = true; start() }
            Socket().use { s ->
                s.connect(server.localSocketAddress, 2_000)
                caller(HLink(s))
            }
            t.join(5_000)
        }
    }

    @Test
    fun cryptoRoundTripAndPasskey() {
        val a = X25519.newPrivateKey()
        val b = X25519.newPrivateKey()
        val aPub = X25519.publicKey(a)
        val bPub = X25519.publicKey(b)
        assertTrue(X25519.shared(a, bPub)!!.contentEquals(X25519.shared(b, aPub)!!))
        val sendKey = ByteArray(32) { 1 }
        val recvKey = ByteArray(32) { 2 }
        val sender = SealedChannel(sendKey, recvKey)
        val receiver = SealedChannel(recvKey, sendKey)
        val plain = "hello".toByteArray()
        assertTrue(receiver.open(sender.seal(plain))!!.contentEquals(plain))
        val tampered = sender.seal(plain)
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
        assertTrue(receiver.open(tampered) == null)
        val n = LinkKeys.nonce()
        val c = Passkey.commit(n, "c", aPub, bPub, 1)
        assertTrue(Passkey.opens(c, n, "c", aPub, bPub, 1))
        assertFalse(Passkey.opens(c, n, "c", aPub, bPub, 0))
    }

    @Test
    fun snapshotCleansPortableSongsOnly() {
        val s = HandoffSnapshot(
            songs = listOf(song("dQw4w9WgXcQ", "One"), HandoffSong("local-file", "Local", "Artist"), song("9bZkp7q19f0", "Two")),
            index = 2,
            positionMs = 1234,
            playing = true,
        )
        val c = s.cleaned()!!
        assertEquals(listOf("dQw4w9WgXcQ", "9bZkp7q19f0"), c.songs.map { it.videoId })
        assertEquals(1, c.index)
        assertEquals(1, s.leftOut(c))
    }

    @Test
    fun pairingMoveStepsAsideOnlyAfterReceiverTakesOver() {
        val snap = HandoffSnapshot(listOf(song("dQw4w9WgXcQ", "One"), song("9bZkp7q19f0", "Two")), index = 1, positionMs = 500, playing = true, repeat = 2)
        val senderLocal = FakeLocal("sender-id", "Sender", snap)
        val receiverLocal = FakeLocal("receiver-id", "Receiver")
        val sender = HandoffPeer(senderLocal)
        val receiver = HandoffPeer(receiverLocal)
        val result = AtomicReference<HandoffResult>()
        var answer = ""
        linkPair(sender, receiver, { link -> receiver.serve(link) }, { link ->
            result.set(sender.request(link, HandoffRequest.Move, askCode = { answer = receiverLocal.incomingCode ?: ""; answer }))
        })
        val r = result.get()
        assertTrue("result was $r", r is HandoffResult.Done)
        assertNotNull(receiverLocal.tookOver)
        assertEquals(1, receiverLocal.tookOver!!.index)
        assertEquals(2, receiverLocal.tookOver!!.repeat)
        assertEquals(500L, receiverLocal.tookOver!!.positionMs)
        assertTrue(receiverLocal.secrets.containsKey("sender-id"))
        assertTrue(senderLocal.secrets.containsKey("receiver-id"))
        assertTrue(senderLocal.steppedAside)
        assertTrue(receiverLocal.shownCode == null)
    }

    @Test
    fun failedTakeOverDoesNotStopSender() {
        val snap = HandoffSnapshot(listOf(song("dQw4w9WgXcQ", "One")), index = 0, positionMs = 0, playing = true)
        val senderLocal = FakeLocal("sender-id", "Sender", snap)
        val receiverLocal = FakeLocal("receiver-id", "Receiver", failTakeOver = "Cannot play here")
        val sender = HandoffPeer(senderLocal)
        val receiver = HandoffPeer(receiverLocal)
        val result = AtomicReference<HandoffResult>()
        linkPair(sender, receiver, { link -> receiver.serve(link) }, { link ->
            result.set(sender.request(link, HandoffRequest.Move, askCode = { receiverLocal.incomingCode ?: "" }))
        })
        assertTrue(result.get() is HandoffResult.Failed)
        assertFalse(senderLocal.steppedAside)
    }

    @Test
    fun statusRequestIsReadOnlyAndRequiresPairing() {
        val snap = HandoffSnapshot(listOf(song("dQw4w9WgXcQ", "One")), index = 0, positionMs = 10, playing = true)
        val remote = FakeLocal("remote-id", "Remote", snap).apply { since = 12345L }
        val local = FakeLocal("local-id", "Local")
        val key = LinkKeys.hex(LinkKeys.hkdf(ByteArray(32) { 7 }, ByteArray(0), "test", 32))
        remote.secrets["local-id"] = key
        local.secrets["remote-id"] = key
        val remotePeer = HandoffPeer(remote)
        val localPeer = HandoffPeer(local)
        val result = AtomicReference<HandoffResult>()
        linkPair(remotePeer, localPeer, { link -> remotePeer.serve(link) }, { link ->
            result.set(localPeer.request(link, HandoffRequest.Status, HandoffExpect(device = "remote-id", allowPairing = false)) { null })
        })
        val r = result.get()
        assertTrue("result was $r", r is HandoffResult.Status)
        assertTrue((r as HandoffResult.Status).playing)
        assertEquals(12345L, r.since)
        assertFalse(remote.steppedAside)
        assertEquals(null, remote.tookOver)

        val stranger = FakeLocal("stranger-id", "Stranger")
        val strangerPeer = HandoffPeer(stranger)
        val unpairedResult = AtomicReference<HandoffResult>()
        linkPair(remotePeer, strangerPeer, { link -> remotePeer.serve(link) }, { link ->
            unpairedResult.set(strangerPeer.request(link, HandoffRequest.Status, HandoffExpect(device = "remote-id", allowPairing = false)) { "000000" })
        })
        assertTrue("unpaired status was ${unpairedResult.get()}", unpairedResult.get() is HandoffResult.Unpaired)
        assertFalse(remote.secrets.containsKey("stranger-id"))
    }

    @Test
    fun autoContinueChoosesMostRecentPairedPlayingPeer() {
        val chosen = AutoContinuePolicy.chooseMostRecent(listOf(
            PeerPlaybackStatus("a", "A", paired = true, playing = true, since = 100L),
            PeerPlaybackStatus("b", "B", paired = false, playing = true, since = 999L),
            PeerPlaybackStatus("c", "C", paired = true, playing = false, since = 900L),
            PeerPlaybackStatus("d", "D", paired = true, playing = true, since = 300L),
        ))
        assertEquals("d", chosen?.deviceId)
        assertFalse(AutoContinuePolicy.shouldAttempt(attempted = true, localPlaying = false, inCall = false, manualPlayObserved = false, discoveryDone = true))
        assertFalse(AutoContinuePolicy.shouldAttempt(attempted = false, localPlaying = true, inCall = false, manualPlayObserved = false, discoveryDone = true))
        assertFalse(AutoContinuePolicy.shouldAttempt(attempted = false, localPlaying = false, inCall = true, manualPlayObserved = false, discoveryDone = true))
        assertFalse(AutoContinuePolicy.shouldAttempt(attempted = false, localPlaying = false, inCall = false, manualPlayObserved = true, discoveryDone = true))
        assertTrue(AutoContinuePolicy.shouldAttempt(attempted = false, localPlaying = false, inCall = false, manualPlayObserved = false, discoveryDone = true))
    }

    @Test
    fun pairedPullTransfersAndStopsSender() {
        val snap = HandoffSnapshot(listOf(song("dQw4w9WgXcQ", "One"), song("9bZkp7q19f0", "Two")), index = 1, positionMs = 4321, playing = true, shuffle = true, order = listOf(1, 0), repeat = 1)
        val remote = FakeLocal("remote-id", "Remote", snap)
        val local = FakeLocal("local-id", "Local")
        val key = LinkKeys.hex(LinkKeys.hkdf(ByteArray(32) { 7 }, ByteArray(0), "test", 32))
        remote.secrets["local-id"] = key
        local.secrets["remote-id"] = key
        val remotePeer = HandoffPeer(remote)
        val localPeer = HandoffPeer(local)
        val result = AtomicReference<HandoffResult>()
        linkPair(remotePeer, localPeer, { link -> remotePeer.serve(link) }, { link ->
            result.set(localPeer.request(link, HandoffRequest.Pull, askCode = { null }))
        })
        val r = result.get()
        assertTrue("result was $r", r is HandoffResult.Done)
        val got = local.tookOver!!
        assertEquals(1, got.index)
        assertEquals(listOf(1, 0), got.order)
        assertEquals(4321L, got.positionMs)
        assertTrue(got.shuffle)
        assertTrue(remote.steppedAside)
    }
}
