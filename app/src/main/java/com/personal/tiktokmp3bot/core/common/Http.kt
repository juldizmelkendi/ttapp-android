package com.personal.tiktokmp3bot.core.common

/**
 * v1.9.2: общие HTTP-константы (переиспользование, альманах §40).
 * UA-строки дублировались в 4 файлах (13 вхождений) — единый источник.
 * Фабрика клиентов и консолидация OkHttp — следующий шаг.
 */
object Http {
    const val UA_BROWSER =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val UA_BOT = "TikTokMp3Bot-Android"
}
