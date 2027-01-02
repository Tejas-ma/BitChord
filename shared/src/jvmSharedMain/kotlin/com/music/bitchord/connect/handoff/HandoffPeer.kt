/*
 * This file is adapted from Prism Connect (https://github.com/Yigder/Prism),
 * app/src/main/java/com/prism/music/connect/HandoffPeer.kt, licensed under
 * GPL-3.0. Credit to the Prism project.
 */
package com.music.bitchord.connect.handoff

/** This device's side of a link: who it is, its pairings, and what it does when asked. */
interface HandoffLocal {
    val name: String
    val device: String
    val tv: Boolean get() = false
    val kind: String get() = if (tv) "tv" else "phone"

    fun secretFor(device: String): String?
    fun savePairing(device: String, name: String, secret: String)
    fun forget(device: String)
    fun kindOf(device: String): String? = null
    fun pairedKind(device: String, kind: String) = Unit

    /** Shows [code] on this device for [from] to type in (null: put it away). */
    fun showCode(code: String?, from: String)

    /** The code [from] has to type to pair, or null when this device is not taking pairings now. */
    fun pairingCode(from: String): String? = HandoffKeys.newCode().also { showCode(it, from) }
    fun codeDone(code: String, from: String) = showCode(null, from)
    fun takesPairing(): Boolean = true
    fun pairingEnded(code: String, matched: Boolean): Boolean = matched

    /** What is playing here, or null. */
    fun snapshot(): HandoffSnapshot?

    /** Plays [s] here; null once playing, else why it could not. */
    fun takeOver(s: HandoffSnapshot, from: String): String?

    /** The other device has it now: fade out and pause. */
    fun stepAside()

    /** When playback started here, or null when this device is not actively playing. */
    fun playingSince(): Long? = null

    /** Failure and lifecycle messages for the platform log. */
    fun log(message: String) {}
}

data class LinkPeer(val device: String, val name: String, val tv: Boolean = false)

sealed interface HandoffResult {
    data class Done(val note: String? = null, val peer: LinkPeer? = null) : HandoffResult
    data class Status(
        val playing: Boolean,
        val since: Long,
        val peer: LinkPeer? = null,
    ) : HandoffResult
    data class Failed(val reason: String) : HandoffResult
    data object Unpaired : HandoffResult
    data object Cancelled : HandoffResult
}

sealed interface HandoffRequest {
    data object Move : HandoffRequest
    data object Pull : HandoffRequest
    data object Status : HandoffRequest
    data object Pair : HandoffRequest
}

enum class HandoffCommand { MOVE, PULL }

data class HandoffExpect(
    val device: String? = null,
    val repair: Boolean = false,
    val allowPairing: Boolean = true,
)

/**
 * The two ends of a link over one connection. Both say hello with a fresh
 * X25519 key. A paired caller proves it holds the pairing's key; a new caller
 * pairs by typing the code shown on the receiver. Then every message is sealed.
 * For a move, the sender steps aside only once the receiver says it is playing.
 */
class HandoffPeer(
    private val local: HandoffLocal,
    private val handshakeMs: Long = HANDSHAKE_MS,
    private val codeAnswerMs: Int = CODE_ANSWER_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val pairAsks = HashMap<String, java.util.ArrayDeque<Long>>()

    private fun pairAllowed(from: String): Boolean = synchronized(pairAsks) {
        val now = clock()
        val it = pairAsks.values.iterator()
        while (it.hasNext()) {
            val q = it.next()
            while (q.isNotEmpty() && q.first < now - 60_000) q.removeFirst()
            if (q.isEmpty()) it.remove()
        }
        val mine = pairAsks[from]
        if ((mine?.size ?: 0) >= PAIR_ASKS_PER_MINUTE || pairAsks.values.sumOf { it.size } >= PAIR_ASKS_PER_MINUTE_ALL) return false
        pairAsks.getOrPut(from) { java.util.ArrayDeque() }.addLast(now)
        true
    }

    internal fun transcript(
        callerDevice: String, receiverDevice: String,
        callerKey: String, receiverKey: String,
        callerNonce: String, receiverNonce: String,
        callerTv: Boolean, receiverTv: Boolean,
        callerKind: String = "", receiverKind: String = "",
    ) = "v${Handoff.VERSION}|$callerDevice|$receiverDevice|$callerKey|$receiverKey|$callerNonce|$receiverNonce|${if (callerTv) 1 else 0}${if (receiverTv) 1 else 0}" +
        if (callerKind.isNotEmpty() && receiverKind.isNotEmpty()) "|k:$callerKind,$receiverKind" else ""

    /** The receiving side, for one connection. Blocking. */
    fun serve(link: HLink) {
        link.deadline(handshakeMs)
        link.timeout(8_000)
        val hello = link.read() as? HMsg.Hello ?: return
        val theirKey = LinkKeys.unhex(hello.key)
        if (hello.version != Handoff.VERSION || theirKey?.size != 32 || hello.nonce.length != 32) {
            local.log("rejected link from ${link.remote}: unsupported hello v${hello.version}")
            link.send(HMsg.Denied("Both devices need the latest BitChord")); return
        }
        val them = hello.name.trim().take(60).ifBlank { "Another device" }
        val mine = X25519.newPrivateKey()
        val myKey = LinkKeys.hex(X25519.publicKey(mine))
        val nonce = LinkKeys.hex(LinkKeys.nonce())
        link.send(HMsg.Challenge(local.name, local.device, nonce, myKey, local.tv, local.kind))
        val shared = X25519.shared(mine, theirKey) ?: return
        val t = transcript(hello.device, local.device, hello.key, myKey, hello.nonce, nonce, hello.tv, local.tv, hello.kind, local.kind)
        val pairingKey: ByteArray = when (val m = link.read()) {
            is HMsg.Auth -> {
                val key = local.secretFor(hello.device)?.let(LinkKeys::unhex)
                val other = contradicts(local.kindOf(hello.device), hello.tv, hello.kind)
                if (key == null || other || !LinkKeys.same(LinkKeys.proof(key, "c", t).toByteArray(), m.mac.toByteArray())) {
                    local.log("auth failed from $them: ${if (key == null) "not paired" else "bad proof"}")
                    Thread.sleep(400)
                    link.send(HMsg.Denied("${them} is not paired with ${local.name} any more", unpaired = true))
                    return
                }
                key
            }
            HMsg.PairRequest -> {
                val closed = HMsg.Denied("Pairing is closed on ${local.name}")
                if (!local.takesPairing()) { local.log("pairing request from $them refused: closed"); link.send(closed); return }
                if (!pairAllowed(link.remote)) { local.log("pairing request from $them refused: rate limit"); link.send(HMsg.Denied("Too many pairing tries. Wait a minute.")); return }
                val code = local.pairingCode(them) ?: run {
                    link.send(if (local.tv) closed else HMsg.Denied("Too many pairing tries. Wait a minute.")); return
                }
                var ended = false
                try {
                    link.send(HMsg.EnterCode)
                    link.deadline(PAIR_WAIT_MS + handshakeMs)
                    link.timeout(PAIR_WAIT_MS)
                    val matched = confirmCode(link, code, caller = false, own = X25519.publicKey(mine), other = theirKey) == CodeCheck.MATCHED
                    ended = true
                    if (!local.pairingEnded(code, matched)) {
                        local.log("pairing with $them failed: wrong or expired code")
                        Thread.sleep(700)
                        link.send(HMsg.Denied("That code didn't match. Try again."))
                        return
                    }
                    val key = LinkKeys.pairingKey(shared, t)
                    local.log("pairing with $them succeeded")
                    local.savePairing(hello.device, them, LinkKeys.hex(key))
                    local.pairedKind(hello.device, kindToken(hello.tv, hello.kind))
                    link.send(HMsg.Paired)
                    link.deadline(handshakeMs)
                    link.timeout(10_000)
                    val proof = link.read() as? HMsg.Auth ?: return
                    if (!LinkKeys.same(LinkKeys.proof(key, "c", t).toByteArray(), proof.mac.toByteArray())) return
                    key
                } finally {
                    if (!ended) local.pairingEnded(code, false)
                    local.codeDone(code, them)
                }
            }
            else -> return
        }
        link.deadline(0)
        link.send(HMsg.AuthOk(LinkKeys.proof(pairingKey, "s", t)))
        val (toReceiver, toCaller) = LinkKeys.sessionKeys(shared, pairingKey, t)
        link.channel = SealedChannel(sendKey = toCaller, receiveKey = toReceiver)
        link.timeout(20_000)
        when (val cmd = link.read()) {
            is HMsg.Move -> {
                val s = cmd.snapshot.cleaned()
                if (s == null) {
                    local.log("move from $them failed: queue not playable here")
                    link.send(HMsg.Denied("What is playing on ${them} can't play here"))
                } else {
                    val err = local.takeOver(s, them)
                    if (err != null) local.log("take over from $them failed: $err")
                    link.send(err?.let { HMsg.Denied(it) } ?: HMsg.Moved)
                }
            }
            HMsg.Pull -> {
                val s = local.snapshot()
                if (s == null) { local.log("pull from $them failed: nothing playing"); link.send(HMsg.Denied("Nothing is playing on ${local.name}")); return }
                val clean = s.cleaned() ?: run {
                    local.log("pull from $them failed: queue not portable")
                    link.send(HMsg.Denied("What is playing on ${local.name} can't play there")); return
                }
                link.send(HMsg.Snap(clean.copy(left = s.leftOut(clean))))
                if (link.read() == HMsg.Moved) local.stepAside() else local.log("pull from $them: receiver did not confirm")
            }
            HMsg.Status -> {
                val since = local.playingSince()
                link.send(HMsg.StatusInfo(playing = since != null, since = since ?: 0L))
            }
            HMsg.Ok -> Unit
            else -> Unit
        }
    }

    /** The calling side of a move or a pull. */
    fun call(link: HLink, command: HandoffCommand, askCode: (String) -> String?): HandoffResult =
        request(link, if (command == HandoffCommand.MOVE) HandoffRequest.Move else HandoffRequest.Pull, askCode = askCode)

    /** The calling side. [askCode] is called (blocking) when pairing is needed; null cancels. */
    fun request(
        link: HLink,
        request: HandoffRequest,
        expect: HandoffExpect = HandoffExpect(),
        askCode: (String) -> String?,
    ): HandoffResult {
        link.deadline(PAIR_WAIT_MS + REQUEST_MS)
        link.timeout(8_000)
        val mine = X25519.newPrivateKey()
        val myKey = LinkKeys.hex(X25519.publicKey(mine))
        val nonce = LinkKeys.hex(LinkKeys.nonce())
        if (!link.send(HMsg.Hello(local.name, local.device, Handoff.VERSION, myKey, nonce, local.tv, local.kind))) {
            return HandoffResult.Failed("Couldn't reach it")
        }
        val ch = when (val m = link.read()) {
            is HMsg.Challenge -> m
            is HMsg.Denied -> return HandoffResult.Failed(m.reason)
            else -> return HandoffResult.Failed("It didn't answer")
        }
        val them = ch.name.trim().take(60).ifBlank { "The other device" }
        val theirKey = LinkKeys.unhex(ch.key)?.takeIf { it.size == 32 }
            ?: return HandoffResult.Failed("Both devices need the latest BitChord")
        val shared = X25519.shared(mine, theirKey) ?: return HandoffResult.Failed("It didn't answer")
        if (expect.device != null && ch.device != expect.device) return HandoffResult.Failed("It didn't answer as $them")
        val t = transcript(local.device, ch.device, myKey, ch.key, nonce, ch.nonce, local.tv, ch.tv, local.kind, ch.kind)
        var pairingKey = if (expect.repair) null else local.secretFor(ch.device)?.let(LinkKeys::unhex)
        if (pairingKey != null && contradicts(local.kindOf(ch.device), ch.tv, ch.kind)) {
            return HandoffResult.Failed("It didn't answer as $them")
        }
        if (pairingKey == null) {
            if (!expect.allowPairing) return HandoffResult.Unpaired
            link.send(HMsg.PairRequest)
            when (val r = link.read()) {
                HMsg.EnterCode -> Unit
                is HMsg.Denied -> return HandoffResult.Failed(r.reason)
                else -> return HandoffResult.Failed("It didn't answer")
            }
            link.timeout(PAIR_WAIT_MS)
            val code = askCode(them)?.filter { it.isDigit() }?.takeIf { it.length == 6 } ?: return HandoffResult.Cancelled
            link.timeout(codeAnswerMs)
            when (confirmCode(link, code, caller = true, own = X25519.publicKey(mine), other = theirKey)) {
                CodeCheck.MATCHED -> Unit
                CodeCheck.WRONG -> return HandoffResult.Failed("That code didn't match. Try again.")
                CodeCheck.NO_ANSWER -> return HandoffResult.Failed("It didn't answer")
            }
            link.timeout(20_000)
            when (val r = link.read()) {
                HMsg.Paired -> Unit
                is HMsg.Denied -> return HandoffResult.Failed(r.reason)
                else -> return HandoffResult.Failed("It didn't answer")
            }
            pairingKey = LinkKeys.pairingKey(shared, t)
            local.savePairing(ch.device, them, LinkKeys.hex(pairingKey))
            local.pairedKind(ch.device, kindToken(ch.tv, ch.kind))
        }
        link.send(HMsg.Auth(LinkKeys.proof(pairingKey, "c", t)))
        when (val r = link.read()) {
            is HMsg.AuthOk -> if (!LinkKeys.same(LinkKeys.proof(pairingKey, "s", t).toByteArray(), r.mac.toByteArray())) {
                return HandoffResult.Failed("It didn't answer as $them")
            }
            is HMsg.Denied -> {
                if (r.unpaired && !expect.repair) return HandoffResult.Unpaired
                return HandoffResult.Failed(r.reason)
            }
            else -> return HandoffResult.Failed("It didn't answer")
        }
        val (toReceiver, toCaller) = LinkKeys.sessionKeys(shared, pairingKey, t)
        link.channel = SealedChannel(sendKey = toReceiver, receiveKey = toCaller)
        link.timeout(20_000)
        return when (request) {
            HandoffRequest.Pair -> {
                link.send(HMsg.Ok)
                HandoffResult.Done(peer = LinkPeer(ch.device, them, ch.tv))
            }
            HandoffRequest.Move -> {
                val s = local.snapshot() ?: return HandoffResult.Failed("Nothing is playing here")
                val clean = s.cleaned() ?: return HandoffResult.Failed("This song is a file on this device")
                link.send(HMsg.Move(clean))
                when (val r = link.read()) {
                    HMsg.Moved -> {
                        local.stepAside()
                        HandoffResult.Done(s.leftOut(clean).takeIf { it > 0 }?.let { "$it songs stayed behind" })
                    }
                    is HMsg.Denied -> HandoffResult.Failed(r.reason)
                    else -> HandoffResult.Failed("It didn't start playing on $them")
                }
            }
            HandoffRequest.Pull -> {
                link.send(HMsg.Pull)
                when (val r = link.read()) {
                    is HMsg.Snap -> {
                        val clean = r.snapshot.cleaned() ?: return HandoffResult.Failed("What is playing on $them can't play here")
                        local.takeOver(clean, them)?.let { return HandoffResult.Failed(it) }
                        link.send(HMsg.Moved)
                        HandoffResult.Done(r.snapshot.leftOut(clean).takeIf { it > 0 }?.let { "$it songs stayed on $them" })
                    }
                    is HMsg.Denied -> HandoffResult.Failed(r.reason)
                    else -> HandoffResult.Failed("It didn't answer")
                }
            }
            HandoffRequest.Status -> {
                link.send(HMsg.Status)
                when (val r = link.read()) {
                    is HMsg.StatusInfo -> HandoffResult.Status(
                        playing = r.playing,
                        since = r.since,
                        peer = LinkPeer(ch.device, them, ch.tv),
                    )
                    is HMsg.Denied -> HandoffResult.Failed(r.reason)
                    else -> HandoffResult.Failed("It didn't answer")
                }
            }
        }
    }

    private fun confirmCode(link: HLink, code: String, caller: Boolean, own: ByteArray, other: ByteArray): CodeCheck {
        val me = if (caller) "c" else "s"
        val they = if (caller) "s" else "c"
        for (round in 0 until Passkey.ROUNDS) {
            val bit = Passkey.bit(code, round)
            val n = LinkKeys.nonce()
            val myCommit = Passkey.commit(n, me, own, other, bit)
            val theirCommit: String
            if (caller) {
                link.send(HMsg.Commit(myCommit))
                theirCommit = ((link.read() ?: return CodeCheck.NO_ANSWER) as? HMsg.Commit)?.c ?: return CodeCheck.WRONG
                link.send(HMsg.Reveal(LinkKeys.hex(n)))
                val revealed = ((link.read() ?: return CodeCheck.NO_ANSWER) as? HMsg.Reveal)?.n?.let(LinkKeys::unhex) ?: return CodeCheck.WRONG
                if (!Passkey.opens(theirCommit, revealed, they, other, own, bit)) return CodeCheck.WRONG
            } else {
                theirCommit = ((link.read() ?: return CodeCheck.NO_ANSWER) as? HMsg.Commit)?.c ?: return CodeCheck.WRONG
                link.send(HMsg.Commit(myCommit))
                val revealed = ((link.read() ?: return CodeCheck.NO_ANSWER) as? HMsg.Reveal)?.n?.let(LinkKeys::unhex) ?: return CodeCheck.WRONG
                if (!Passkey.opens(theirCommit, revealed, they, other, own, bit)) return CodeCheck.WRONG
                link.send(HMsg.Reveal(LinkKeys.hex(n)))
            }
        }
        return CodeCheck.MATCHED
    }

    private enum class CodeCheck { MATCHED, WRONG, NO_ANSWER }

    companion object {
        const val KIND_COMPUTER = "computer"
        fun kindToken(tv: Boolean, kind: String): String = if (tv) "tv" else kind.filter { it in 'a'..'z' }.take(16)
        fun contradicts(stored: String?, tv: Boolean, kind: String): Boolean =
            (tv && kind == KIND_COMPUTER) || (!stored.isNullOrEmpty() && stored != kindToken(tv, kind))
        const val PAIR_WAIT_MS = 180_000
        const val HANDSHAKE_MS = 15_000L
        const val CODE_ANSWER_MS = 30_000
        private const val REQUEST_MS = 60_000L
        const val PAIR_ASKS_PER_MINUTE = 5
        const val PAIR_ASKS_PER_MINUTE_ALL = 20
    }
}
