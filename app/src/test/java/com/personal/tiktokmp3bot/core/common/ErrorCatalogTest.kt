package com.personal.tiktokmp3bot.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM-тесты каталога ошибок (альманах §37). */
class ErrorCatalogTest {

    @Test
    fun humanFromRaw_categories() {
        assertTrue(ErrorCatalog.humanFromRaw("http 403 cloudflare").contains("блокирует"))
        assertTrue(ErrorCatalog.humanFromRaw("cross_border_violation code 10231").contains("региона"))
        assertTrue(ErrorCatalog.humanFromRaw("429 too many requests").contains("перегружен"))
        assertTrue(ErrorCatalog.humanFromRaw("video deleted").contains("удалено"))
        assertTrue(ErrorCatalog.humanFromRaw("socket timeout").contains("связь"))
        assertTrue(ErrorCatalog.humanFromRaw("too big: 999").contains("большим"))
    }

    @Test
    fun humanFromRaw_fallback() {
        assertTrue(ErrorCatalog.humanFromRaw("something unknown").contains("Не получилось"))
    }

    @Test
    fun humanizeError_scanExceptionUsesHuman() {
        val e = ScanException("raw detail", "Человекочитаемая причина")
        assertEquals("Человекочитаемая причина", ErrorCatalog.humanizeError(e))
    }

    @Test
    fun humanizeError_genericMaps() {
        assertTrue(ErrorCatalog.humanizeError(RuntimeException("HTTP 403")).contains("блокирует"))
    }
}
