package com.personal.tiktokmp3bot.ingest.sources

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CobaltSourceTest {

    @Test
    fun buildRequestBodySetsAudioMp3Defaults() {
        val body = CobaltSource.buildRequestBody("https://www.tiktok.com/@u/video/123")
        assertEquals("https://www.tiktok.com/@u/video/123", body.getString("url"))
        assertEquals("audio", body.getString("downloadMode"))
        assertEquals("mp3", body.getString("audioFormat"))
        assertEquals("320", body.getString("audioBitrate"))
    }

    @Test
    fun parseCobaltUrlReturnsUrlAndReportsErrors() {
        val ok = CobaltSource.parseCobaltUrl("""{"status":"stream","url":"https://cdn.example/a.mp3"}""", 200)
        assertEquals("https://cdn.example/a.mp3", ok)

        val errCode = runCatching { CobaltSource.parseCobaltUrl("{}", 502) }.exceptionOrNull()
        assertEquals("HTTP 502: {}", errCode?.message)

        val err400Json = runCatching {
            CobaltSource.parseCobaltUrl("""{"status":"error","error":{"code":"error.api.content.video.unavailable"}}""", 400)
        }.exceptionOrNull()
        assertEquals("HTTP 400: error.api.content.video.unavailable", err400Json?.message)

        val err400Plain = runCatching {
            CobaltSource.parseCobaltUrl("bad request", 400)
        }.exceptionOrNull()
        assertEquals("HTTP 400: bad request", err400Plain?.message)

        val apiErr = runCatching {
            CobaltSource.parseCobaltUrl("""{"status":"error","error":{"code":"error.api.link.invalid"}}""", 200)
        }.exceptionOrNull()
        assertEquals("error.api.link.invalid", apiErr?.message)

        val emptyErr = runCatching { CobaltSource.parseCobaltUrl("""{"status":"stream","url":""}""", 200) }.exceptionOrNull()
        assertTrue(emptyErr?.message?.contains("пустой") == true)
    }

    @Test
    fun buildAudioPayloadUsesOembedOrFallback() {
        val fallback = CobaltSource.buildAudioPayload("https://cdn.example/a.mp3", null)
        assertEquals("TikTok Audio", fallback.getString("title"))
        assertEquals("", fallback.getJSONObject("author").getString("nickname"))
        assertEquals("https://cdn.example/a.mp3", fallback.getJSONObject("music_info").getString("play"))

        val oembed = JSONObject()
            .put("title", "Test Track")
            .put("author_name", "DJ Test")
            .put("thumbnail_url", "https://img.example/cover.jpg")
        val full = CobaltSource.buildAudioPayload("https://cdn.example/b.mp3", oembed)
        assertEquals("Test Track", full.getString("title"))
        assertEquals("DJ Test", full.getJSONObject("author").getString("nickname"))
        assertEquals("https://img.example/cover.jpg", full.getString("cover"))
        assertEquals("DJ Test", full.getJSONObject("music_info").getString("author"))
    }
}
