package com.personal.tiktokmp3bot.media

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** JVM-тесты загрузчиков (MockWebServer, альманах §37). */
class DownloaderTest {

    @Test
    fun downloadBytes_returnsBody() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("hello"))
        server.start()
        val bytes = Downloader.downloadBytes(OkHttpClient(), server.url("/a.mp3").toString())
        assertArrayEquals("hello".toByteArray(), bytes)
        server.shutdown()
    }

    @Test(expected = RuntimeException::class)
    fun downloadBytes_tooBig() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("x".repeat(100)))
        server.start()
        Downloader.downloadBytes(OkHttpClient(), server.url("/a.mp3").toString(), maxBytes = 10)
        server.shutdown()
    }

    @Test
    fun downloadPrefixBytes_limits() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("x".repeat(100)))
        server.start()
        val prefix = Downloader.downloadPrefixBytes(OkHttpClient(), server.url("/a.mp3").toString(), 10)
        assertEquals(10, prefix!!.size)
        server.shutdown()
    }

    @Test
    fun downloadToTempFile_writesFile() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(Buffer().writeUtf8("audio-data")))
        server.start()
        val cache = File.createTempFile("cache", "").apply { delete(); mkdirs(); deleteOnExit() }
        val f = Downloader.downloadToTempFile(OkHttpClient(), cache, server.url("/a.mp3").toString(), "JOB1")
        assertEquals("audio-data", f.readText())
        server.shutdown()
    }
}
