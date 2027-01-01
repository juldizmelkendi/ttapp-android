package com.personal.tiktokmp3bot.ingest.sources

import org.json.JSONObject

/**
 * v1.9.2: чистый билдер/парсер self-hosted Cobalt API + TikTok oEmbed payload (альманах §15, ingest/sources).
 * Вынесен из BotEngine. Поведение 1:1.
 */
object CobaltSource {

    fun buildRequestBody(url: String): JSONObject = JSONObject()
        .put("url", url)
        .put("downloadMode", "audio")
        .put("audioFormat", "mp3")
        .put("audioBitrate", "320")

    fun parseCobaltUrl(rawBody: String, httpCode: Int): String {
        val root = runCatching { JSONObject(rawBody.ifBlank { "{}" }) }.getOrNull()
        val apiCode = root?.optJSONObject("error")?.optString("code")?.takeIf { it.isNotBlank() }
        if (httpCode !in 200..299) {
            val detail = apiCode ?: rawBody.trim().replace(Regex("\\s+"), " ").take(120)
            throw RuntimeException(if (detail.isNotBlank()) "HTTP $httpCode: $detail" else "HTTP $httpCode")
        }
        if (root == null) throw RuntimeException("некорректный JSON от cobalt")
        if (root.optString("status") == "error") {
            throw RuntimeException(apiCode ?: "ошибка cobalt")
        }
        val dlUrl = root.optString("url")
        if (dlUrl.isBlank()) throw RuntimeException("пустой ответ")
        return dlUrl
    }

    fun buildAudioPayload(dlUrl: String, oembed: JSONObject?): JSONObject {
        val title = oembed?.optString("title", "")?.ifBlank { null } ?: "TikTok Audio"
        val authorName = oembed?.optString("author_name", "") ?: ""
        val cover = oembed?.optString("thumbnail_url", "") ?: ""
        return JSONObject()
            .put("music", dlUrl)
            .put("duration", 0)
            .put("cover", cover)
            .put("title", title)
            .put("author", JSONObject().put("nickname", authorName))
            .put(
                "music_info",
                JSONObject()
                    .put("title", title)
                    .put("author", authorName)
                    .put("play", dlUrl)
                    .put("cover", cover)
            )
    }
}
