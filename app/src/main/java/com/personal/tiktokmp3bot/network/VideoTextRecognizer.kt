package com.personal.tiktokmp3bot.network

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.personal.tiktokmp3bot.core.BotState
import com.personal.tiktokmp3bot.ingest.probe.VideoUrlProbe
import com.personal.tiktokmp3bot.ingest.resolver.TikTokCookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * v1.9.0: извлекает текст с кадров видео (подсказки трека на экране) через ML Kit OCR.
 * Работает полностью на устройстве; при любой ошибке возвращает пустую строку.
 *
 * v1.9.1: сначала скачиваем видео во временный файл. MediaMetadataRetriever.setDataSource(url)
 * часто падает на CDN TikTok с status = 0x80000000, поэтому работаем только с локальным файлом.
 *
 * v1.9.2: подключён общий TikTokCookieJar.shared и заголовок Referer для TikTok CDN
 * (исправляет HTTP 403 при скачивании видео для OCR); убраны wildcard-импорты.
 */
object VideoTextRecognizer {
    private const val MAX_BYTES = 24L * 1024L * 1024L
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val http = OkHttpClient.Builder()
        .cookieJar(TikTokCookieJar.shared)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun extractText(ctx: Context, videoUrl: String, jobId: String): String {
        if (videoUrl.isBlank() || !videoUrl.startsWith("http")) return ""
        val videoFile = downloadVideo(ctx, videoUrl, jobId) ?: run {
            BotState.log("[$jobId] OCR: не удалось скачать видео для распознавания")
            return ""
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val positionsMs = linkedSetOf<Long>()
            positionsMs.add(1_000L)
            if (durationMs > 4_000L) positionsMs.add(durationMs / 2)
            if (durationMs > 8_000L) positionsMs.add((durationMs * 3 / 4).coerceAtMost(durationMs - 1_000L))
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val collected = mutableListOf<String>()
            for (pos in positionsMs) {
                var bmp: Bitmap? = null
                try {
                    bmp = retriever.getFrameAtTime(pos * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (bmp == null) continue
                    val input = InputImage.fromBitmap(bmp, 0)
                    val result = Tasks.await(recognizer.process(input), 15, TimeUnit.SECONDS)
                    val t = result.text.trim()
                    if (t.isNotBlank()) collected.add(t)
                } catch (e: Throwable) {
                    BotState.log("[$jobId] OCR кадр ${pos}мс: ${e.javaClass.simpleName}")
                } finally {
                    bmp?.recycle()
                }
            }
            val joined = collected.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            if (joined.isNotBlank()) BotState.log("[$jobId] OCR подсказка: ${joined.take(200)}")
            joined
        } catch (e: Throwable) {
            BotState.log("[$jobId] OCR ошибка: ${e.message?.take(120)}")
            ""
        } finally {
            runCatching { retriever.release() }
            videoFile.delete()
        }
    }

    private fun downloadVideo(ctx: Context, url: String, jobId: String): File? {
        return runCatching {
            val dir = File(ctx.cacheDir, "ocr").apply { mkdirs() }
            val out = File(dir, "video_${jobId}.mp4")
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "*/*")
                .apply {
                    if (VideoUrlProbe.isTikTokCdnUrl(url)) {
                        header("Referer", "https://www.tiktok.com/")
                    }
                }
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                val body = resp.body ?: throw RuntimeException("empty body")
                var total = 0L
                body.byteStream().use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_BYTES) {
                                out.delete()
                                throw RuntimeException("too big")
                            }
                            output.write(buf, 0, n)
                        }
                    }
                }
                if (total < 10_000L) {
                    out.delete()
                    return null
                }
                out
            }
        }.getOrNull()
    }
}