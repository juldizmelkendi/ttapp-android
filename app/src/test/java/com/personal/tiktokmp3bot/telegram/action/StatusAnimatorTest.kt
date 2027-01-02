package com.personal.tiktokmp3bot.telegram.action

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusAnimatorTest {

    @Test
    fun cyclesThroughAllFrames() {
        for (i in StatusAnimator.FRAMES.indices) {
            assertEquals(StatusAnimator.FRAMES[i], StatusAnimator.frameAt(i.toLong()))
        }
        assertEquals(StatusAnimator.FRAMES[0], StatusAnimator.frameAt(StatusAnimator.FRAMES.size.toLong()))
    }

    @Test
    fun handlesNegativeAndFractionalTime() {
        assertEquals(StatusAnimator.FRAMES[0], StatusAnimator.frameAt(-1L))
        assertEquals(StatusAnimator.FRAMES[0], StatusAnimator.frameAtMs(-500L))
        assertEquals(StatusAnimator.FRAMES[0], StatusAnimator.frameAtMs(999L))
        assertEquals(StatusAnimator.FRAMES[1], StatusAnimator.frameAtMs(1000L))
    }

    @Test
    fun frameIntervalIsOneSecond() {
        assertEquals(1000L, StatusAnimator.FRAME_INTERVAL_MS)
    }
}
