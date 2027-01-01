package com.personal.tiktokmp3bot.recognize

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

/**
 * v1.9.2: официальная длительность трека через iTunes (вынесено из BotEngine, альманах §15).
 * baseUrl параметризован для тестируемости (MockWebServer). Поведение 1:1.
 */
object DurationLookup {

    fun fetchOfficialDurationSec(
        client: OkHttpClient,
        artist: String,
        title: String,
        baseUrl: String = "https://itunes.apple.com",
    ): Int {
        val query = "$artist $title".trim()
        if (query.isBlank() || title.equals("TikTok Audio", ignoreCase = true)) return 0
        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "$baseUrl/search?term=$encoded&media=music&limit=1"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "TikTokMp3Bot-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return 0
                val body = resp.body?.string().orEmpty()
                val arr = JSONObject(body).optJSONArray("results") ?: return 0
                if (arr.length() == 0) return 0
                val ms = arr.getJSONObject(0).optLong("trackTimeMillis", 0L)
                (ms / 1000L).toInt().coerceAtLeast(0)
            }
        }.getOrDefault(0)
    }
}
