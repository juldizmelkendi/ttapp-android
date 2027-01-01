package com.personal.tiktokmp3bot.telegram.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM-тесты построителей меню (альманах §37). */
class MenuBuilderTest {

    @Test
    fun menuText_hasTitle() {
        assertTrue(MenuBuilder.buildMenuText().contains("TikTok MP3 Bot"))
    }

    @Test
    fun menuKeyboard_hasFourButtons() {
        val kb = MenuBuilder.buildMenuKeyboard().getJSONArray("inline_keyboard")
        assertEquals(2, kb.length())
        assertEquals(2, kb.getJSONArray(0).length())
        assertEquals("m:status", kb.getJSONArray(0).getJSONObject(0).getString("callback_data"))
    }

    @Test
    fun backKeyboard_hasMenu() {
        val kb = MenuBuilder.buildBackMenuKeyboard().getJSONArray("inline_keyboard")
        assertEquals("m:menu", kb.getJSONArray(0).getJSONObject(0).getString("callback_data"))
    }

    @Test
    fun helpText_hasCapabilities() {
        assertTrue(MenuBuilder.buildHelpText().contains("Что умею"))
    }
}
