package com.personal.tiktokmp3bot.core.common

import java.util.Locale

/**
 * v1.9.2: каталог ошибок (вынесен из BotEngine по альманаху §15, core/common).
 * Одна ответственность: перевод сырых ошибок в человекочитаемые причины.
 * Тестируется на JVM. Поведение сохранено 1:1.
 */
class ScanException(message: String, val human: String) : RuntimeException(message)

object ErrorCatalog {

    fun humanizeError(err: Throwable): String {
        if (err is ScanException) return err.human
        return humanFromRaw((err.message ?: "").lowercase(Locale.US))
    }

    fun humanFromRaw(rawLower: String): String {
        val raw = rawLower.lowercase(Locale.US)
        return when {
            listOf("cloudflare", "captcha", "403", "html", "блокир").any { raw.contains(it) } ->
                "Сервис TikTok временно блокирует запросы с этого подключения. Попробуй через минуту или переключись на Wi-Fi."
            listOf("cross_border", "10231").any { raw.contains(it) } ->
                "TikTok закрыл этот ролик для нашего региона."
            listOf("limit", "1 request", "429", "too many", "rate", "перегруж").any { raw.contains(it) } ->
                "Сервис временно перегружен из-за очереди ссылок. Попробуй через пару секунд."
            listOf("private", "unavailable", "not available", "deleted", "404", "удал").any { raw.contains(it) } ->
                "Это видео удалено, скрыто или закрыто настройками приватности."
            listOf("geo", "country", "region", "регион").any { raw.contains(it) } ->
                "Ролик недоступен в этом регионе."
            listOf("timeout", "connection", "unknownhost", "ssl", "связ", "сет").any { raw.contains(it) } ->
                "Пропала связь или сайт отвечает слишком долго. Проверь интернет и попробуй ещё раз."
            listOf("too big", "413").any { raw.contains(it) } ->
                "Файл получился слишком большим для отправки в Telegram (лимит 50 МБ)."
            else -> "Не получилось достать музыку из этого ролика. Попробуй прислать ссылку ещё раз."
        }
    }
}
