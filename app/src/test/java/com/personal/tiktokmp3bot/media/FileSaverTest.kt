package com.personal.tiktokmp3bot.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM-тесты безопасного имени файла (альманах §37). */
class FileSaverTest {

    @Test
    fun safeFileName_basic() {
        assertEquals("Artist - Title.mp3", FileSaver.safeFileName("Artist", "Title"))
    }

    @Test
    fun safeFileName_stripsIllegal() {
        val name = FileSaver.safeFileName("A<>:\"/\\|?*", "B")
        assertTrue(!name.contains(Regex("[<>:\"/\\\\|?*]")))
        assertTrue(name.endsWith(".mp3"))
    }

    @Test
    fun safeFileName_whitespaceOnly() {
        // разделитель « - » остаётся: поведение 1:1 с оригиналом (ifBlank не срабатывает)
        assertEquals("-.mp3", FileSaver.safeFileName("   ", "   "))
    }

    @Test
    fun safeFileName_truncates() {
        val long = "x".repeat(200)
        assertTrue(FileSaver.safeFileName(long, long).length <= 84)
    }
}
