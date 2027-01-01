package com.personal.tiktokmp3bot.recognize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM-тесты чистой логики матчинга (альманах §37). */
class RecognitionMatchingTest {

    @Test
    fun normTitle_lowercasesAndStrips() {
        assertEquals("hello world", RecognitionMatching.normTitle("Hello, World!"))
        assertEquals("привет мир", RecognitionMatching.normTitle("Привет, Мир!"))
    }

    @Test
    fun titlesMatch_equalAndContains() {
        assertTrue(RecognitionMatching.titlesMatch("Believer", "Believer"))
        assertTrue(RecognitionMatching.titlesMatch("Imagine Dragons Believer", "Believer"))
        assertTrue(RecognitionMatching.titlesMatch("", "anything"))
    }

    @Test
    fun titlesMatch_different() {
        assertFalse(RecognitionMatching.titlesMatch("Believer", "Radioactive"))
    }

    @Test
    fun generic_detected() {
        assertTrue(RecognitionMatching.isLikelyGenericMatch("Various", "White Noise for sleep"))
        assertTrue(RecognitionMatching.isLikelyGenericMatch("", "музыка для сна"))
    }

    @Test
    fun generic_notDetected() {
        assertFalse(RecognitionMatching.isLikelyGenericMatch("Imagine Dragons", "Believer"))
    }
}
