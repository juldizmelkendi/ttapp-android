package com.personal.tiktokmp3bot.recognize

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

/** JVM-тесты DurationLookup (MockWebServer, альманах §37). */
class DurationLookupTest {

    @Test
    fun returnsDuration() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"results":[{"trackTimeMillis":212000}]}"""))
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val d = DurationLookup.fetchOfficialDurationSec(OkHttpClient(), "Artist", "Title", base)
        assertEquals(212, d)
        server.shutdown()
    }

    @Test
    fun emptyResults() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        assertEquals(0, DurationLookup.fetchOfficialDurationSec(OkHttpClient(), "A", "T", base))
        server.shutdown()
    }

    @Test
    fun tiktokAudioSkips() {
        assertEquals(0, DurationLookup.fetchOfficialDurationSec(OkHttpClient(), "A", "TikTok Audio", "http://localhost:1"))
    }
}
