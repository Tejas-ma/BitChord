package com.music.bitchord.gestures

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HeadGestureEngineTest {

    private fun pose(
        timestampMs: Long,
        yaw: Float = 0f,
        pitch: Float = 0f,
        roll: Float = 0f,
    ) = HeadPose(timestampMs, pitchDeg = pitch, yawDeg = yaw, rollDeg = roll)

    /** Sends a neutral first pose, then holds [target] long enough to pass the dwell. */
    private fun HeadGestureEngine.hold(
        startMs: Long,
        target: HeadPose,
        stepMs: Long = 100L,
    ): List<HeadGesture?> {
        val out = mutableListOf<HeadGesture?>()
        var t = startMs + stepMs
        repeat(4) {
            out += onPose(target.copy(timestampMs = t))
            t += stepMs
        }
        return out
    }

    @Test
    fun `first pose is the neutral reference`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0, yaw = 0f, pitch = 0f, roll = 0f)))
        assertNull(engine.onPose(pose(50, yaw = 0f, pitch = 0f, roll = 0f)))
    }

    @Test
    fun `turn right goes to next track once until the head returns to neutral`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0)))
        val events = engine.hold(0, pose(0, yaw = 35f))
        assertEquals(listOf(null, HeadGesture.NEXT, null, null), events)
        // Staying turned must not fire again.
        assertNull(engine.onPose(pose(300, yaw = 38f)))
        assertNull(engine.onPose(pose(700, yaw = 35f)))
        // Returning to neutral re-arms the gesture.
        assertNull(engine.onPose(pose(800)))
        assertNull(engine.onPose(pose(1300)))
        val again = engine.hold(1300, pose(0, yaw = 35f))
        assertEquals(HeadGesture.NEXT, again.filterNotNull().singleOrNull())
    }

    @Test
    fun `turn left goes to previous track`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0)))
        val events = engine.hold(0, pose(0, yaw = -35f))
        assertEquals(HeadGesture.PREVIOUS, events.filterNotNull().singleOrNull())
    }

    @Test
    fun `nod down toggles play and looking up is ignored`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0)))
        assertNull(engine.onPose(pose(50, pitch = -35f)))
        assertNull(engine.onPose(pose(200, pitch = -35f)))
        assertNull(engine.onPose(pose(300)))
        assertNull(engine.onPose(pose(900)))
        val events = engine.hold(900, pose(0, pitch = 35f))
        assertEquals(HeadGesture.TOGGLE_PLAY, events.filterNotNull().singleOrNull())
    }

    @Test
    fun `tilt toward a shoulder changes volume and repeats while held`() {
        val engine = HeadGestureEngine(volumeRepeatMs = 400L)
        assertNull(engine.onPose(pose(0)))
        val events = engine.hold(0, pose(0, roll = 35f))
        assertEquals(HeadGesture.VOLUME_UP, events.filterNotNull().singleOrNull())
        assertNull(engine.onPose(pose(300, roll = 35f)))
        assertEquals(HeadGesture.VOLUME_UP, engine.onPose(pose(650, roll = 35f)))
        assertNull(engine.onPose(pose(800, roll = 35f)))
        assertEquals(HeadGesture.VOLUME_UP, engine.onPose(pose(1100, roll = 35f)))
        // A left tilt needs a return to neutral first.
        assertNull(engine.onPose(pose(1200, roll = -35f)))
        assertNull(engine.onPose(pose(1300)))
        assertNull(engine.onPose(pose(1800)))
        val down = engine.hold(1800, pose(0, roll = -35f))
        assertEquals(HeadGesture.VOLUME_DOWN, down.filterNotNull().singleOrNull())
    }

    @Test
    fun `ambiguous diagonal movement fires nothing`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0)))
        val events = engine.hold(0, pose(0, yaw = 30f, roll = 27f))
        assertEquals(emptyList(), events.filterNotNull())
    }

    @Test
    fun `small movement near neutral fires nothing and tracks drift`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0)))
        repeat(20) { i ->
            assertNull(engine.onPose(pose((i + 1) * 50L, yaw = 5f, pitch = 4f, roll = 3f)))
        }
        assertNull(engine.onPose(pose(2000, yaw = 7f, pitch = 4f, roll = 3f)))
    }

    @Test
    fun `a gap in the stream makes the next pose a new neutral reference`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0)))
        assertNull(engine.onPose(pose(50, yaw = 35f)))
        assertNull(engine.onPose(pose(120, yaw = 35f)))
        assertEquals(HeadGesture.NEXT, engine.onPose(pose(170, yaw = 35f)))
        // Long gap while still turned: the same angle becomes the new neutral.
        assertNull(engine.onPose(pose(2000, yaw = 35f)))
        assertNull(engine.onPose(pose(2050, yaw = 35f)))
        assertNull(engine.onPose(pose(2200, yaw = 35f)))
        // Only a new move from that reference fires.
        assertNull(engine.onPose(pose(2300, yaw = 35f)))
        assertNull(engine.onPose(pose(2800, yaw = 70f)))
        assertNull(engine.onPose(pose(2870, yaw = 70f)))
        assertEquals(HeadGesture.NEXT, engine.onPose(pose(2940, yaw = 70f)))
    }

    @Test
    fun `repeated or older timestamps are ignored`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(100)))
        assertNull(engine.onPose(pose(100, yaw = 35f)))
        assertNull(engine.onPose(pose(50, yaw = 35f)))
        assertNull(engine.onPose(pose(150, yaw = 35f)))
    }

    @Test
    fun `reset forgets the neutral reference and active gesture`() {
        val engine = HeadGestureEngine()
        assertNull(engine.onPose(pose(0)))
        assertEquals(HeadGesture.NEXT, engine.hold(0, pose(0, yaw = 35f)).filterNotNull().single())
        engine.reset()
        assertNull(engine.onPose(pose(1000, yaw = 35f)))
        assertNull(engine.onPose(pose(1050, yaw = 0f)))
    }
}
