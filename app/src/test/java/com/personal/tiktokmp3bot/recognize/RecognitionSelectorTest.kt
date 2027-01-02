package com.personal.tiktokmp3bot.recognize

import com.personal.tiktokmp3bot.TrackRecognition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM-тесты выбора результата Shazam/AudD (альманах §37). */
class RecognitionSelectorTest {

    private fun rec(source: String, artist: String, title: String) =
        TrackRecognition(source = source, title = title, artist = artist)

    @Test
    fun localizedOriginal_acceptsShazamWithoutAudd() {
        val sel = RecognitionSelector.select(
            shazam = rec("Shazam", "Artist", "My Life My Rules"),
            audd = null,
            tiktokTitle = "оригинальный звук",
            tiktokOriginal = true,
        )
        assertEquals("My Life My Rules", sel.chosen?.title)
        assertFalse(sel.confirmed)
        assertEquals(RecognitionSelector.REASON_OK, sel.reason)
    }

    @Test
    fun localizedOriginal_acceptsAuddWithoutShazam() {
        val sel = RecognitionSelector.select(
            shazam = null,
            audd = rec("AudD", "Artist", "My Life My Rules"),
            tiktokTitle = "son original",
            tiktokOriginal = true,
        )
        assertEquals("AudD", sel.chosen?.source)
        assertEquals(RecognitionSelector.REASON_OK, sel.reason)
    }

    @Test
    fun bothAgree_isConfirmedAndPrefersShazam() {
        val sel = RecognitionSelector.select(
            shazam = rec("Shazam", "Artist", "Believer"),
            audd = rec("AudD", "Artist", "Believer (Remastered)"),
            tiktokTitle = "",
            tiktokOriginal = true,
        )
        assertEquals("Shazam", sel.chosen?.source)
        assertTrue(sel.confirmed)
    }

    @Test
    fun disagreement_returnsNull() {
        val sel = RecognitionSelector.select(
            shazam = rec("Shazam", "A", "Believer"),
            audd = rec("AudD", "B", "Radioactive"),
            tiktokTitle = "оригинальный звук",
            tiktokOriginal = true,
        )
        assertNull(sel.chosen)
        assertEquals(RecognitionSelector.REASON_DISAGREED, sel.reason)
    }

    @Test
    fun genericResult_isRejected() {
        val sel = RecognitionSelector.select(
            shazam = rec("Shazam", "Various", "White Noise for sleep"),
            audd = null,
            tiktokTitle = "White Noise",
            tiktokOriginal = false,
        )
        assertNull(sel.chosen)
        assertEquals(RecognitionSelector.REASON_NONE, sel.reason)
    }

    @Test
    fun realTitle_mustMatchTiktokMetadata() {
        val sel = RecognitionSelector.select(
            shazam = rec("Shazam", "A", "Believer"),
            audd = null,
            tiktokTitle = "Radioactive",
            tiktokOriginal = false,
        )
        assertNull(sel.chosen)
        assertEquals(RecognitionSelector.REASON_SHAZAM_MISMATCH, sel.reason)
    }

    @Test
    fun realTitle_matchingTiktokMetadata_isAccepted() {
        val sel = RecognitionSelector.select(
            shazam = rec("Shazam", "Imagine Dragons", "Believer"),
            audd = null,
            tiktokTitle = "Believer",
            tiktokOriginal = false,
        )
        assertEquals("Believer", sel.chosen?.title)
    }

    @Test
    fun auddMismatch_reportsAuddReason() {
        val sel = RecognitionSelector.select(
            shazam = null,
            audd = rec("AudD", "A", "Radioactive"),
            tiktokTitle = "Believer",
            tiktokOriginal = false,
        )
        assertNull(sel.chosen)
        assertEquals(RecognitionSelector.REASON_AUDD_MISMATCH, sel.reason)
    }
}
