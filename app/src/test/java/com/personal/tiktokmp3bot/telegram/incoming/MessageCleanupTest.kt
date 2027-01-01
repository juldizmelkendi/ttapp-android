package com.personal.tiktokmp3bot.telegram.incoming

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM-тесты решения о зачистке (альманах §19.4, §37). */
class MessageCleanupTest {

    @Test
    fun allAccepted() {
        assertTrue(MessageCleanup.shouldCleanup(3, 3))
        assertTrue(MessageCleanup.shouldCleanup(1, 1))
    }

    @Test
    fun partialNotCleaned() {
        assertFalse(MessageCleanup.shouldCleanup(2, 3))
        assertFalse(MessageCleanup.shouldCleanup(0, 3))
    }

    @Test
    fun emptyNotCleaned() {
        assertFalse(MessageCleanup.shouldCleanup(0, 0))
    }
}
