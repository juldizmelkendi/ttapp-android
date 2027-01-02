package com.personal.tiktokmp3bot.telegram.render

import com.personal.tiktokmp3bot.TrackRecognition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ButtonsBuilderTest {

    @Test
    fun buildButtonsUsesFallbackSearchUrlsWhenBlank() {
        val info = TrackRecognition(source = "test", title = "My Song", artist = "Cool Artist")
        val kb = ButtonsBuilder.buildButtons(info).getJSONArray("inline_keyboard")
        assertEquals(2, kb.length())

        val row1 = kb.getJSONArray(0)
        assertEquals("https://www.shazam.com/search/Cool+Artist+My+Song", row1.getJSONObject(0).getString("url"))
        assertEquals("https://music.apple.com/search?term=Cool+Artist+My+Song", row1.getJSONObject(1).getString("url"))

        val row2 = kb.getJSONArray(1)
        assertEquals("https://open.spotify.com/search/Cool+Artist+My+Song", row2.getJSONObject(0).getString("url"))
        assertEquals("https://music.youtube.com/search?q=Cool+Artist+My+Song", row2.getJSONObject(1).getString("url"))
    }

    @Test
    fun buildButtonsPrefersExplicitTrackUrls() {
        val info = TrackRecognition(
            source = "shazam",
            title = "Song",
            artist = "Artist",
            shazamUrl = "https://www.shazam.com/track/123",
            appleUrl = "https://music.apple.com/album/456",
            spotifyUrl = "https://open.spotify.com/track/789",
        )
        val kb = ButtonsBuilder.buildButtons(info).getJSONArray("inline_keyboard")
        assertEquals("https://www.shazam.com/track/123", kb.getJSONArray(0).getJSONObject(0).getString("url"))
        assertEquals("https://music.apple.com/album/456", kb.getJSONArray(0).getJSONObject(1).getString("url"))
        assertEquals("https://open.spotify.com/track/789", kb.getJSONArray(1).getJSONObject(0).getString("url"))
    }

    @Test
    fun appendFeedbackRowAddsCallbacksAndHandlesBlankItemId() {
        assertNull(ButtonsBuilder.appendFeedbackRow(null, "abc"))

        val base = ButtonsBuilder.buildButtons(TrackRecognition(source = "test", title = "T", artist = "A"))
        assertSame(base, ButtonsBuilder.appendFeedbackRow(base, ""))
        assertEquals(2, base.getJSONArray("inline_keyboard").length())

        val withFb = ButtonsBuilder.appendFeedbackRow(base, "item-42")!!
        val kb = withFb.getJSONArray("inline_keyboard")
        assertEquals(3, kb.length())
        val fbRow = kb.getJSONArray(2)
        assertEquals("fb:1:item-42", fbRow.getJSONObject(0).getString("callback_data"))
        assertEquals("fb:-1:item-42", fbRow.getJSONObject(1).getString("callback_data"))
    }

    @Test
    fun buildQueueKeyboardIncludesErrorRowOnlyWhenErrorsPresent() {
        val noErrors = ButtonsBuilder.buildQueueKeyboard(count = 3, errorCount = 0).getJSONArray("inline_keyboard")
        assertEquals(3, noErrors.length())
        assertEquals("q:all", noErrors.getJSONArray(0).getJSONObject(0).getString("callback_data"))
        assertEquals("m:menu", noErrors.getJSONArray(2).getJSONObject(0).getString("callback_data"))

        val withErrors = ButtonsBuilder.buildQueueKeyboard(count = 3, errorCount = 2).getJSONArray("inline_keyboard")
        assertEquals(4, withErrors.length())
        assertEquals("m:errors", withErrors.getJSONArray(2).getJSONObject(0).getString("callback_data"))
        assertEquals("m:menu", withErrors.getJSONArray(3).getJSONObject(0).getString("callback_data"))
    }

    @Test
    fun buildQueueKeyboardHasDetailsButton() {
        val kb = ButtonsBuilder.buildQueueKeyboard(count = 2, errorCount = 0).getJSONArray("inline_keyboard")
        val row2 = kb.getJSONArray(1)
        assertEquals("q:more", row2.getJSONObject(1).getString("callback_data"))
    }

    @Test
    fun buildQueueDetailsKeyboardHasCollapseAndErrors() {
        val noErrors = ButtonsBuilder.buildQueueDetailsKeyboard(count = 2, errorCount = 0).getJSONArray("inline_keyboard")
        assertEquals(3, noErrors.length())
        val last = noErrors.getJSONArray(2)
        assertEquals("m:queue", last.getJSONObject(0).getString("callback_data"))
        assertEquals("m:menu", last.getJSONObject(1).getString("callback_data"))

        val withErrors = ButtonsBuilder.buildQueueDetailsKeyboard(count = 2, errorCount = 1).getJSONArray("inline_keyboard")
        assertEquals(4, withErrors.length())
        assertEquals("m:errors", withErrors.getJSONArray(2).getJSONObject(0).getString("callback_data"))
    }

    @Test
    fun buildEmptyQueueKeyboardHasRefreshAndMenuButtons() {
        val kb = ButtonsBuilder.buildEmptyQueueKeyboard().getJSONArray("inline_keyboard")
        assertEquals(1, kb.length())
        val row = kb.getJSONArray(0)
        assertEquals("m:queue", row.getJSONObject(0).getString("callback_data"))
        assertEquals("m:menu", row.getJSONObject(1).getString("callback_data"))
    }
}
