package com.personal.tiktokmp3bot.telegram.action

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditThrottleTest {

    @Test
    fun sendsFirstTextImmediately() {
        val sent = mutableListOf<String>()
        var now = 0L
        val throttle = EditThrottle(1000L, { now }, { sent.add(it) })
        throttle.offer("a")
        assertEquals(listOf("a"), sent)
        assertEquals("a", throttle.lastSent())
    }

    @Test
    fun coalescesRapidTextsAndFlushesLast() {
        val sent = mutableListOf<String>()
        var now = 0L
        val throttle = EditThrottle(1000L, { now }, { sent.add(it) })
        throttle.offer("a")
        now = 100L
        throttle.offer("b")
        now = 200L
        throttle.offer("c")
        assertEquals(listOf("a"), sent)
        assertEquals("c", throttle.pending())
        now = 1000L
        assertTrue(throttle.flush())
        assertEquals(listOf("a", "c"), sent)
        assertNull(throttle.pending())
    }

    @Test
    fun skipsDuplicateTextsAndEmptyFlush() {
        val sent = mutableListOf<String>()
        var now = 0L
        val throttle = EditThrottle(1000L, { now }, { sent.add(it) })
        throttle.offer("a")
        throttle.offer("a")
        assertFalse(throttle.flush())
        assertEquals(listOf("a"), sent)
    }

    @Test
    fun flushSkipsPendingEqualToLastSent() {
        val sent = mutableListOf<String>()
        var now = 0L
        val throttle = EditThrottle(1000L, { now }, { sent.add(it) })
        throttle.offer("a")
        now = 100L
        throttle.offer("b")
        now = 200L
        throttle.offer("a")
        assertFalse(throttle.flush())
        assertEquals(listOf("a"), sent)
    }
}
