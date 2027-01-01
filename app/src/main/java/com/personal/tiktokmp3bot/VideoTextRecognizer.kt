package com.personal.tiktokmp3bot

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * v1.9.0: извлекает текст с кадров видео (подсказки трека на экране) через ML Kit OCR.
 * Работает полностью на устройстве; при любой ошибке возвращает пустую строку.
 */
object VideoTextRecognizer {
    fun extractText(ctx: Context, videoUrl: String, jobId: String): String {
        if (videoUrl.isBlank() || !videoUrl.startsWith("http")) return ""
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoUrl, HashMap())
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
                    BotState.log("[#$jobId] OCR кадр ${pos}мс: ${e.javaClass.simpleName}")
                } finally {
                    bmp?.recycle()
                }
            }
            val joined = collected.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            if (joined.isNotBlank()) BotState.log("[#$jobId] OCR подсказка: ${joined.take(200)}")
            joined
        } catch (e: Throwable) {
            BotState.log("[#$jobId] OCR ошибка: ${e.message?.take(120)}")
            ""
        } finally {
            runCatching { retriever.release() }
        }
    }
}