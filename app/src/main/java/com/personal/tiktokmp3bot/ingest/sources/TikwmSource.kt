package com.personal.tiktokmp3bot.ingest.sources

import org.json.JSONObject

/**
 * v1.9.2: парсер ответа tikwm (вынесен из BotEngine, альманах §15, ingest/sources).
 * Чистая логика: валидация HTTP-кода и JSON, извлечение data. Поведение 1:1.
 */
object TikwmSource {

    fun parseTikwmData(rawBody: String, httpCode: Int): JSONObject {
        if (httpCode == 429) throw RuntimeException("HTTP 429 rate limit")
        if (httpCode == 403) throw RuntimeException("HTTP 403 (блокировка/Cloudflare)")
        val trimmed = rawBody.trim()
        if (trimmed.startsWith("<")) {
            throw RuntimeException("вернул HTML вместо JSON (блокировка/Cloudflare, HTTP $httpCode)")
        }
        val root = try {
            JSONObject(trimmed)
        } catch (e: Throwable) {
            throw RuntimeException("некорректный ответ сервера: ${trimmed.take(80)}")
        }
        if (root.optInt("code", -1) != 0) {
            throw RuntimeException("ошибка API: ${root.optString("msg", "code ${root.optInt("code", -1)}")}")
        }
        val data = root.optJSONObject("data") ?: throw RuntimeException("пустой ответ API")
        val mi = data.optJSONObject("music_info")
        val audio = data.optString("music").ifBlank { mi?.optString("play") ?: "" }
        if (audio.isBlank()) throw RuntimeException("в ответе нет ссылки на звук")
        return data
    }
}
