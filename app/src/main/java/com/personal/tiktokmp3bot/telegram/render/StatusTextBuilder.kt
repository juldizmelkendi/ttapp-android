package com.personal.tiktokmp3bot.telegram.render

/**
 * v1.9.2: чистый форматтер экранов статуса и ошибок Telegram (альманах §15, telegram/render).
 * Вынесен из BotEngine. Поведение 1:1.
 */
object StatusTextBuilder {

    fun fmtUptime(ms: Long): String {
        val totalMin = (ms / 60_000L).coerceAtLeast(0L)
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h}ч ${m}м" else "${m}м"
    }

    fun buildStatusText(
        running: Boolean,
        pending: Int,
        globalPending: Int,
        sentCount: Int,
        recognizedCount: Int,
        lastActivity: String,
        uptimeMs: Long,
        updatedTime: String,
    ): String = buildString {
        append("📊 Статус бота\n")
        append("• Состояние: ").append(if (running) "✅ онлайн" else "⏸ остановлен")
        append("\n• В очереди: ").append(pending)
        if (globalPending > pending) append(" (всего у всех: ").append(globalPending).append(")")
        append("\n• Отправлено MP3: ").append(sentCount)
        append("\n• Распознано треков: ").append(recognizedCount)
        append("\n• Сейчас: ").append(lastActivity)
        if (uptimeMs > 0L) append("\n• В сети: ").append(fmtUptime(uptimeMs))
        append("\n• Обновлено: ").append(updatedTime)
    }

    fun buildErrorsText(errors: List<Pair<String, String>>, maxShown: Int = 20): String {
        if (errors.isEmpty()) return "✅ Ошибок нет."
        val sb = StringBuilder("❌ Ошибки (${errors.size})\n\n")
        errors.take(maxShown).forEachIndexed { idx, (url, note) ->
            sb.append("${idx + 1}. $url\n   Причина: $note\n\n")
        }
        return sb.toString().trim()
    }

    /** v1.9.6: кадр анимации перед текстом статуса пункта (§19.3, F7). */
    fun itemStatusText(text: String, frame: String): String =
        if (frame.isBlank() || text.isBlank()) text else "$frame $text"

    /** v1.9.6: финальный текст ошибки пункта — остаётся в чате с кнопкой «Повторить» (§19.2). */
    fun buildItemErrorText(jobId: String, reason: String): String =
        "❌ Не получилось (#$jobId)" + if (reason.isNotBlank()) "\nПричина: $reason" else ""

    data class QueuePreviewRow(
        val isError: Boolean,
        val tiktokUrl: String,
        val artist: String,
        val title: String,
        val durationSec: Int,
    )

    fun buildQueueSummaryText(rows: List<QueuePreviewRow>, totalCount: Int, errorCount: Int): String {
        if (totalCount == 0) return "📭 Очередь пуста. Пришли новые ссылки TikTok!"
        val preview = rows.take(5).mapIndexed { idx, it ->
            if (it.isError) {
                val short = it.tiktokUrl.take(40) + if (it.tiktokUrl.length > 40) "…" else ""
                "${idx + 1}. ❌ $short"
            } else if (it.artist.isBlank() && it.title.isBlank()) {
                // v1.9.5: ссылка принята, превью ещё не готово
                val short = it.tiktokUrl.take(40) + if (it.tiktokUrl.length > 40) "…" else ""
                "${idx + 1}. 🔗 $short"
            } else {
                val d = if (it.durationSec > 0) " (${it.durationSec / 60}:%02d)".format(it.durationSec % 60) else ""
                "${idx + 1}. ${it.artist} — ${it.title}$d"
            }
        }.joinToString("\n")
        val more = if (totalCount > 5) "\n…и ещё ${totalCount - 5}" else ""
        val errLine = if (errorCount > 0) "\n⚠️ Ошибок: $errorCount" else ""
        return "📥 В очереди треков: $totalCount$errLine\n\n$preview$more\n\nНажми кнопку ниже или открой вкладку «Очередь» в приложении:"
    }
}
