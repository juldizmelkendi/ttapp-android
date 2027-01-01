package com.personal.tiktokmp3bot.ingest.probe

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * v1.9.2: проба видео-ссылок (вынесена из BotEngine, альманах §15, ingest/probe).
 * GET без Range (некоторые CDN режут Range) + причина для лога. Поведение 1:1.
 * Клиент передаётся вызывающим (BotEngine) — сохраняется cookieJar/таймауты.
 */
object VideoUrlProbe {

    fun isTikTokCdnUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase() ?: "" }.getOrDefault("")
        return host.contains("tiktok") || host.contains("tiktokcdn") || host.contains("byteoversea") || host.contains("ibyteimg")
    }

    fun videoCandidatesFrom(data: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val arr = data.optJSONArray("playCandidates")
        if (arr != null) for (i in 0 until arr.length()) out.add(arr.optString(i))
        out.add(data.optString("play"))
        out.add(data.optString("wmplay"))
        return out.map { it.trim() }.filter { it.startsWith("http") }.distinct()
    }

    fun probeVideoDetail(client: OkHttpClient, url: String): Pair<Boolean, String> {
        val host = runCatching { Uri.parse(url).host ?: "?" }.getOrDefault("?")
        if (url.isBlank() || !url.startsWith("http")) return false to "$host: blank"
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .header("Accept", "*/*")
                .apply { if (isTikTokCdnUrl(url)) header("Referer", "https://www.tiktok.com/") }
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val code = resp.code
                if (!resp.isSuccessful) return@runCatching false to "$host: HTTP $code"
                val ct = resp.header("Content-Type") ?: ""
                val head = ByteArray(8)
                var off = 0
                resp.body?.byteStream()?.use { ins ->
                    while (off < 8) { val n = ins.read(head, off, 8 - off); if (n <= 0) break; off += n }
                }
                val mp4 = off >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
                val ok = mp4 || ct.startsWith("video/")
                ok to "$host: HTTP $code ftyp=$mp4 ct=${ct.substringBefore(';')}"
            }
        }.getOrElse { false to "$host: ${it.javaClass.simpleName}" }
    }

    fun isVideoUrlPlayable(client: OkHttpClient, url: String): Boolean = probeVideoDetail(client, url).first
}
