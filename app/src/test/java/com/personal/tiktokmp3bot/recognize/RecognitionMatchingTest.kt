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
    fun originalSound_localized() {
        assertTrue(RecognitionMatching.isOriginalSoundTitle("оригинальный звук"))
        assertTrue(RecognitionMatching.isOriginalSoundTitle("Оригінальний аудіозапис"))
        assertTrue(RecognitionMatching.isOriginalSoundTitle("son original - mic42800"))
        assertTrue(RecognitionMatching.isOriginalSoundTitle("original sound"))
        assertTrue(RecognitionMatching.isOriginalSoundTitle("sonido original"))
        assertTrue(RecognitionMatching.isOriginalSoundTitle("Origineel geluid"))
        assertTrue(RecognitionMatching.isOriginalSoundTitle("Původní zvuk"))
        assertTrue(RecognitionMatching.isOriginalSoundTitle("Alkuperäinen ääni"))
        assertFalse(RecognitionMatching.isOriginalSoundTitle("Believer"))
        assertFalse(RecognitionMatching.isOriginalSoundTitle("Ma Chanson Originale"))
        assertFalse(RecognitionMatching.isOriginalSoundTitle("Original Soundtrack"))
        assertFalse(RecognitionMatching.isOriginalSoundTitle(""))
    }

    @Test
    fun generic_notDetected() {
        assertFalse(RecognitionMatching.isLikelyGenericMatch("Imagine Dragons", "Believer"))
    }
}
