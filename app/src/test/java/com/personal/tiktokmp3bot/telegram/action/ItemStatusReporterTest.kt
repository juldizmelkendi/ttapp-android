package com.personal.tiktokmp3bot.telegram.action

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemStatusReporterTest {

    private class FakeTelegram {
        val sends = mutableListOf<String>()
        val edits = mutableListOf<Pair<Long, String>>()
        val deletes = mutableListOf<Long>()
        val errors = mutableListOf<Pair<Long, String>>()
        var nextId = 100L
        var now = 0L

        fun reporter(now: () -> Long, frameIntervalMs: Long = 60_000L): ItemStatusReporter =
            ItemStatusReporter(
                send = { text -> sends.add(text); nextId++ },
                edit = { id, text -> edits.add(id to text) },
                delete = { id -> deletes.add(id) },
                onError = { id, text -> errors.add(id to text) },
                clock = now,
                frameIntervalMs = frameIntervalMs,
            )
    }

    @Test
    fun createsMessageOnFirstTextAndDeletesOnSuccess() {
        val tg = FakeTelegram()
        val reporter = tg.reporter({ tg.now })
        reporter.start()
        reporter.setText("⬇️ Скачиваю звук (#A1B2)…")
        assertEquals(listOf("⠋ ⬇️ Скачиваю звук (#A1B2)…"), tg.sends)
        // Первая правка отправляется сразу, частые — схлопываются (EditThrottle)
        reporter.setText("🎧 Определяю трек (#A1B2)…")
        assertEquals(100L to "⠋ 🎧 Определяю трек (#A1B2)…", tg.edits.last())
        tg.now = 100L
        reporter.setText("💿 Ищу полную версию (#A1B2)…")
        assertEquals(1, tg.edits.size)
        tg.now = 1000L
        reporter.setText("📤 Отправляю (#A1B2)…")
        assertEquals(100L to "⠙ 📤 Отправляю (#A1B2)…", tg.edits.last())
        reporter.finishSuccess()
        assertEquals(listOf(100L), tg.deletes)
        reporter.close()
    }

    @Test
    fun keepsMessageWithRetryOnErrorAndIgnoresLateText() {
        val tg = FakeTelegram()
        val reporter = tg.reporter({ tg.now })
        reporter.start()
        reporter.setText("⬇️ Скачиваю звук (#A1B2)…")
        reporter.finishError("❌ Не получилось (#A1B2)")
        assertEquals(listOf(100L to "❌ Не получилось (#A1B2)"), tg.errors)
        assertTrue(tg.deletes.isEmpty())
        reporter.setText("поздний текст")
        assertTrue(tg.edits.isEmpty())
        reporter.close()
    }

    @Test
    fun secondStartDoesNotThrow() {
        val tg = FakeTelegram()
        val reporter = tg.reporter({ tg.now })
        reporter.start()
        reporter.start()
        reporter.setText("⏳ В очереди")
        assertEquals(1, tg.sends.size)
        reporter.close()
    }
}
