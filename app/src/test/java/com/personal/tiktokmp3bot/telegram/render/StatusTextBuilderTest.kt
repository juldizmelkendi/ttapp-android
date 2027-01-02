package com.personal.tiktokmp3bot.telegram.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusTextBuilderTest {

    @Test
    fun fmtUptimeHandlesMinutesHoursAndNegativeValues() {
        assertEquals("0м", StatusTextBuilder.fmtUptime(-5_000L))
        assertEquals("45м", StatusTextBuilder.fmtUptime(45 * 60_000L))
        assertEquals("2ч 5м", StatusTextBuilder.fmtUptime((2 * 60 + 5) * 60_000L))
    }

    @Test
    fun buildStatusTextIncludesGlobalQueueAndUptimeOnlyWhenRelevant() {
        val offline = StatusTextBuilder.buildStatusText(
            running = false,
            pending = 2,
            globalPending = 2,
            sentCount = 10,
            recognizedCount = 8,
            lastActivity = "idle",
            uptimeMs = 0L,
            updatedTime = "12:00:00",
        )
        assertTrue(offline.contains("⏸ остановлен"))
        assertFalse(offline.contains("всего у всех"))
        assertFalse(offline.contains("В сети:"))

        val online = StatusTextBuilder.buildStatusText(
            running = true,
            pending = 2,
            globalPending = 5,
            sentCount = 10,
            recognizedCount = 8,
            lastActivity = "downloading",
            uptimeMs = 90 * 60_000L,
            updatedTime = "12:30:00",
        )
        assertTrue(online.contains("✅ онлайн"))
        assertTrue(online.contains("2 (всего у всех: 5)"))
        assertTrue(online.contains("В сети: 1ч 30м"))
    }

    @Test
    fun buildErrorsTextHandlesEmptyAndCapsList() {
        assertEquals("✅ Ошибок нет.", StatusTextBuilder.buildErrorsText(emptyList()))

        val many = (1..25).map { "https://tiktok.com/v/$it" to "err $it" }
        val text = StatusTextBuilder.buildErrorsText(many)
        assertTrue(text.contains("❌ Ошибки (25)"))
        assertTrue(text.contains("20. https://tiktok.com/v/20"))
        assertFalse(text.contains("21. https://tiktok.com/v/21"))
    }

    @Test
    fun buildQueueSummaryTextFormatsEmptyErrorsAndOverflow() {
        assertEquals("📭 Очередь пуста. Пришли новые ссылки TikTok!", StatusTextBuilder.buildQueueSummaryText(emptyList(), 0, 0))

        val rows = listOf(
            StatusTextBuilder.QueuePreviewRow(false, "https://vt.tiktok.com/1", "Artist A", "Track One", 125),
            StatusTextBuilder.QueuePreviewRow(true, "https://www.tiktok.com/@very_long_username_here/video/1234567890", "", "", 0),
        )
        val summary = StatusTextBuilder.buildQueueSummaryText(rows, totalCount = 7, errorCount = 1)
        assertTrue(summary.contains("📥 В очереди треков: 7"))
        assertTrue(summary.contains("⚠️ Ошибок: 1"))
        assertTrue(summary.contains("1. ⏳ Artist A — Track One (2:05)"))
        assertTrue(summary.contains("2. ❌ "))
        assertTrue(summary.contains("…и ещё 2"))
    }

    @Test
    fun itemStatusTextPrependsFrameOnlyWhenPresent() {
        assertEquals("⠋ ⬇️ Скачиваю звук", StatusTextBuilder.itemStatusText("⬇️ Скачиваю звук", "⠋"))
        assertEquals("⬇️ Скачиваю звук", StatusTextBuilder.itemStatusText("⬇️ Скачиваю звук", ""))
        assertEquals("", StatusTextBuilder.itemStatusText("", "⠋"))
    }

    @Test
    fun buildItemErrorTextIncludesReasonOnlyWhenPresent() {
        assertEquals(
            "❌ Не получилось (#A1B2)\nПричина: нет звука",
            StatusTextBuilder.buildItemErrorText("A1B2", "нет звука")
        )
        assertEquals("❌ Не получилось (#A1B2)", StatusTextBuilder.buildItemErrorText("A1B2", ""))
    }

    @Test
    fun buildQueueSummaryTextShowsLinkPlaceholderBeforePreview() {
        val rows = listOf(
            StatusTextBuilder.QueuePreviewRow(false, "https://vt.tiktok.com/ZS123", "", "", 0),
        )
        val summary = StatusTextBuilder.buildQueueSummaryText(rows, totalCount = 1, errorCount = 0)
        assertTrue(summary.contains("1. ⏳ https://vt.tiktok.com/ZS123"))
    }

    @Test
    fun buildQueueDetailsTextShowsStateLabelsAndCapsList() {
        assertEquals("📭 Очередь пуста. Пришли новые ссылки TikTok!", StatusTextBuilder.buildQueueDetailsText(emptyList(), 0, 0))

        val rows = listOf(
            StatusTextBuilder.QueuePreviewRow(false, "https://vt.tiktok.com/1", "Artist A", "Track One", 125, state = com.personal.tiktokmp3bot.queue.ItemState.RECOGNIZING),
            StatusTextBuilder.QueuePreviewRow(true, "https://vt.tiktok.com/2", "", "", 0),
        )
        val text = StatusTextBuilder.buildQueueDetailsText(rows, totalCount = 25, errorCount = 1, maxShown = 20)
        assertTrue(text.startsWith("📋 Очередь: 25"))
        assertTrue(text.contains("⚠️ Ошибок: 1"))
        assertTrue(text.contains("1. 🔍 Распознаю трек Artist A — Track One (2:05)"))
        assertTrue(text.contains("2. ❌ Ошибка https://vt.tiktok.com/2"))
        assertTrue(text.contains("…и ещё 5"))
    }
}
