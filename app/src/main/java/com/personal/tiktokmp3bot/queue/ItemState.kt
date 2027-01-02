package com.personal.tiktokmp3bot.queue

import com.personal.tiktokmp3bot.core.QueueStatus

/**
 * v1.9.7: альманах §19.3 — богатое состояние пункта очереди (F5/F7).
 * Хранится отдельно от [QueueStatus], чтобы не ломать LAN-паритет (§18).
 */
enum class ItemState(val emoji: String, val label: String) {
    QUEUED("⏳", "В очереди"),
    RESOLVING("🔗", "Раскрываю ссылку"),
    FETCHING("⬇️", "Скачиваю аудио"),
    RECOGNIZING("🔍", "Распознаю трек"),
    FULLTRACK("💿", "Ищу полную версию"),
    SENDING("📤", "Отправляю"),
    DONE("✅", "Готово"),
    FAILED("❌", "Ошибка"),
    NOT_FOUND("🚫", "Не найдено"),
    DUPLICATE("♻️", "Уже в очереди"),
    CANCELED("⛔", "Отменена");

    companion object {
        fun parse(raw: String?): ItemState? = values().firstOrNull { it.name == raw }

        /** Откат к простому [QueueStatus], если богатое состояние ещё не записано. */
        fun fromQueueStatus(status: QueueStatus): ItemState = when (status) {
            QueueStatus.QUEUED -> QUEUED
            QueueStatus.WORKING -> FETCHING
            QueueStatus.DONE -> DONE
            QueueStatus.ERROR -> FAILED
        }

        fun of(raw: String?, status: QueueStatus): ItemState =
            parse(raw) ?: fromQueueStatus(status)

        /** Ошибка «видео удалено/недоступно» — это NOT_FOUND, остальные — FAILED. */
        fun fromError(human: String): ItemState {
            val text = human.lowercase()
            val missing = text.contains("удалено") || text.contains("недоступен") ||
                text.contains("скрыто") || text.contains("закрыл этот ролик")
            return if (missing) {
                NOT_FOUND
            } else {
                FAILED
            }
        }
    }
}
