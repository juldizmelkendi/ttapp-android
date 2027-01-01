package com.personal.tiktokmp3bot.ingest.sources

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM-тесты парсеров источников (альманах §37). */
class SourceParsersTest {

    @Test
    fun parseTikwmData_valid() {
        val body = """{"code":0,"data":{"music":"https://x/a.mp3","music_info":{"play":"https://x/a.mp3"}}}"""
        val data = TikwmSource.parseTikwmData(body, 200)
        assertEquals("https://x/a.mp3", data.optString("music"))
    }

    @Test(expected = RuntimeException::class)
    fun parseTikwmData_429() {
        TikwmSource.parseTikwmData("{}", 429)
    }

    @Test(expected = RuntimeException::class)
    fun parseTikwmData_html() {
        TikwmSource.parseTikwmData("<html>cloudflare</html>", 200)
    }

    @Test(expected = RuntimeException::class)
    fun parseTikwmData_noAudio() {
        TikwmSource.parseTikwmData("""{"code":0,"data":{}}""", 200)
    }

    @Test
    fun extractVideo_h264First() {
        val video = JSONObject()
            .put("bitrateInfo", org.json.JSONArray()
                .put(JSONObject().put("CodecType", "h265").put("PlayAddr",
                    JSONObject().put("UrlList", org.json.JSONArray().put("https://x/hevc.mp4"))))
                .put(JSONObject().put("CodecType", "h264").put("PlayAddr",
                    JSONObject().put("UrlList", org.json.JSONArray().put("https://x/h264.mp4")))))
            .put("playAddr", "https://x/play.mp4")
        val urls = TikTokWebSource.extractTikTokVideoPlayUrls(video)
        assertEquals("https://x/h264.mp4", urls.first())
        assertTrue(urls.contains("https://x/hevc.mp4"))
        assertTrue(urls.contains("https://x/play.mp4"))
    }

    @Test
    fun extractVideo_null() {
        assertTrue(TikTokWebSource.extractTikTokVideoPlayUrls(null).isEmpty())
    }
}
