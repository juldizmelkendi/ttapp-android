package com.personal.tiktokmp3bot.ingest.sources

import org.json.JSONObject
import java.util.Locale

/**
 * v1.9.2: извлечение кандидатов на видео из TikTok web itemStruct.video
 * (вынесено из BotEngine, альманах §15, ingest/sources).
 * Прямые CDN из bitrateInfo: H264 первыми, HEVC после; затем scalar-поля. Поведение 1:1.
 */
object TikTokWebSource {

    fun extractTikTokVideoPlayUrls(video: JSONObject?): List<String> {
        if (video == null) return emptyList()
        val out = linkedSetOf<String>()
        val infos = video.optJSONArray("bitrateInfo")
        if (infos != null) {
            val h264 = linkedSetOf<String>()
            val other = linkedSetOf<String>()
            for (i in 0 until infos.length()) {
                val info = infos.optJSONObject(i) ?: continue
                val codec = info.optString("CodecType", "").lowercase(Locale.US)
                val isHevc = codec.contains("h265") || codec.contains("hevc") || codec.contains("bytevc1") || codec.contains("265")
                val playAddr = info.optJSONObject("PlayAddr") ?: continue
                val urls = playAddr.optJSONArray("UrlList") ?: continue
                val target = if (isHevc) other else h264
                for (j in 0 until urls.length()) {
                    val u = urls.optString(j, "").trim()
                    if (u.startsWith("http")) target.add(u)
                }
            }
            out.addAll(h264)
            out.addAll(other)
        }
        for (k in listOf("playAddr", "downloadAddr", "playApi", "downloadAddrH265", "playAddrH265")) {
            val u = video.optString(k, "").trim()
            if (u.startsWith("http")) out.add(u)
        }
        return out.toList()
    }
}
