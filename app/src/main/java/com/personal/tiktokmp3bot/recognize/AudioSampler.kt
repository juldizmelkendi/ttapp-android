package com.personal.tiktokmp3bot.recognize

import java.io.File
import java.io.FileInputStream

/**
 * v1.9.2: сэмплирование аудио для распознавания (вынесено из BotEngine, альманах §15).
 * readPrefixBytes / readSampleWindow (выравнивание по MP3 frame sync). Поведение 1:1.
 */
object AudioSampler {

    fun readPrefixBytes(file: File, maxBytes: Int): ByteArray {
        val len = file.length().coerceAtMost(maxBytes.toLong()).toInt()
        val out = ByteArray(len)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < len) {
                val n = input.read(out, offset, len - offset)
                if (n <= 0) break
                offset += n
            }
            return if (offset == len) out else out.copyOf(offset)
        }
    }

    /** Reads a slice starting around [offsetFraction] of the file, aligned to an MP3 frame sync header. */
    fun readSampleWindow(file: File, maxBytes: Int, offsetFraction: Double): ByteArray {
        val fileLen = file.length()
        if (fileLen <= 0L) return ByteArray(0)
        if (offsetFraction <= 0.0 || fileLen <= maxBytes.toLong() + 8192L) {
            return readPrefixBytes(file, maxBytes)
        }
        val startTarget = (fileLen * offsetFraction.coerceIn(0.0, 0.7)).toLong()
            .coerceAtMost((fileLen - maxBytes.toLong()).coerceAtLeast(0L))
        FileInputStream(file).use { input ->
            var skipped = 0L
            while (skipped < startTarget) {
                val n = input.skip(startTarget - skipped)
                if (n <= 0L) break
                skipped += n
            }
            val readLen = (fileLen - skipped).coerceAtMost(maxBytes.toLong()).toInt()
            val raw = ByteArray(readLen)
            var off = 0
            while (off < readLen) {
                val n = input.read(raw, off, readLen - off)
                if (n <= 0) break
                off += n
            }
            val data = if (off == readLen) raw else raw.copyOf(off)
            val scanLimit = (data.size - 1).coerceAtMost(4096)
            for (i in 0 until scanLimit) {
                if ((data[i].toInt() and 0xFF) == 0xFF && (data[i + 1].toInt() and 0xE0) == 0xE0) {
                    return if (i == 0) data else data.copyOfRange(i, data.size)
                }
            }
            return data
        }
    }
}
