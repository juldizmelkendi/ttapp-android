package com.personal.tiktokmp3bot.media

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * v1.9.2: общие загрузчики (вынесены из BotEngine, альманах §15/§40, media).
 * downloadToTempFile / downloadBytes / downloadPrefixBytes. Поведение 1:1.
 * Клиент и cacheDir передаются вызывающим. Консолидация прочих download-циклов — постепенно.
 */
object Downloader {

    fun downloadToTempFile(
        client: OkHttpClient,
        cacheDir: File,
        url: String,
        jobId: String,
        maxBytes: Long = 49L * 1024L * 1024L,
    ): File {
        val dir = File(cacheDir, "tmp").apply { mkdirs() }
        val tmp = File(dir, "job_${jobId}.mp3")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("HTTP ${resp.code} при скачивании файла")
            }
            val body = resp.body ?: throw RuntimeException("Пустой ответ сервера")
            var total = 0L
            body.byteStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            tmp.delete()
                            throw RuntimeException("too big: $total bytes")
                        }
                        output.write(buf, 0, n)
                    }
                }
            }
            if (total == 0L) {
                tmp.delete()
                throw RuntimeException("Пустой файл")
            }
        }
        return tmp
    }

    fun downloadBytes(client: OkHttpClient, url: String, maxBytes: Long = 49L * 1024L * 1024L): ByteArray {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("HTTP ${resp.code} при скачивании файла")
            }
            val len = resp.body?.contentLength() ?: -1L
            if (len > maxBytes) {
                throw RuntimeException("too big: $len bytes")
            }
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            if (bytes.isEmpty()) throw RuntimeException("Пустой файл")
            if (bytes.size > maxBytes) throw RuntimeException("too big: ${bytes.size} bytes")
            return bytes
        }
    }

    fun downloadPrefixBytes(client: OkHttpClient, url: String, maxBytes: Int): ByteArray? {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            val out = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (total < maxBytes) {
                    val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
            }
            return out.toByteArray()
        }
    }
}
