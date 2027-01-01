package com.personal.tiktokmp3bot.recognize

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** JVM-тесты сэмплирования аудио (альманах §37). */
class AudioSamplerTest {

    private fun tempFile(bytes: ByteArray): File {
        val f = File.createTempFile("sampler", ".bin")
        f.writeBytes(bytes)
        f.deleteOnExit()
        return f
    }

    @Test
    fun readPrefixBytes_returnsPrefix() {
        val bytes = ByteArray(100) { it.toByte() }
        val f = tempFile(bytes)
        assertArrayEquals(bytes.copyOf(10), AudioSampler.readPrefixBytes(f, 10))
    }

    @Test
    fun readPrefixBytes_smallFile() {
        val bytes = ByteArray(5) { it.toByte() }
        val f = tempFile(bytes)
        assertArrayEquals(bytes, AudioSampler.readPrefixBytes(f, 10))
    }

    @Test
    fun readSampleWindow_zeroFractionIsPrefix() {
        val bytes = ByteArray(100) { it.toByte() }
        val f = tempFile(bytes)
        assertArrayEquals(bytes.copyOf(10), AudioSampler.readSampleWindow(f, 10, 0.0))
    }

    @Test
    fun readSampleWindow_emptyFile() {
        val f = tempFile(ByteArray(0))
        assertEquals(0, AudioSampler.readSampleWindow(f, 10, 0.3).size)
    }

    @Test
    fun readSampleWindow_alignsToFrameSync() {
        // большой файл: мусор, затем MP3 sync 0xFF 0xFB в середине
        val size = 40000
        val bytes = ByteArray(size) { 0x11 }
        val marker = 20000
        bytes[marker] = 0xFF.toByte()
        bytes[marker + 1] = 0xFB.toByte()
        val f = tempFile(bytes)
        val window = AudioSampler.readSampleWindow(f, 4096, 0.5)
        assertEquals(0xFF, window[0].toInt() and 0xFF)
        assertEquals(0xFB, window[1].toInt() and 0xFF)
    }
}
