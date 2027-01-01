package com.personal.tiktokmp3bot.ui

import com.personal.tiktokmp3bot.*
import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v1.6.0: резервный модуль записи звука с микрофона (AAC в .m4a).
 * Нужен, если полную версию трека не удалось найти в сети: можно записать трек,
 * который играет рядом (колонка/другое устройство), и отправить файл из приложения.
 */
object TrackRecorder {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    val isRecording: Boolean get() = recorder != null

    fun recordingsDir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: ctx.filesDir
        return File(base, "recordings").apply { mkdirs() }
    }

    fun start(ctx: Context): Result<File> = runCatching {
        if (recorder != null) error("Запись уже идёт")
        val name = "recording_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.m4a"
        val file = File(recordingsDir(ctx), name)
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(ctx)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(44_100)
            mr.setAudioEncodingBitRate(192_000)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()
        } catch (e: Throwable) {
            runCatching { mr.release() }
            file.delete()
            throw e
        }
        recorder = mr
        currentFile = file
        file
    }

    fun stop(): File? {
        val mr = recorder ?: return null
        recorder = null
        val file = currentFile
        currentFile = null
        var ok = true
        runCatching { mr.stop() }.onFailure { ok = false }
        runCatching { mr.release() }
        if (!ok || file == null || !file.exists() || file.length() == 0L) {
            file?.delete()
            return null
        }
        return file
    }

    fun latest(ctx: Context): File? =
        recordingsDir(ctx).listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.maxByOrNull { it.lastModified() }
}
