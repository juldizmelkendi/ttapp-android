package com.personal.tiktokmp3bot.media

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.personal.tiktokmp3bot.core.BotState
import com.personal.tiktokmp3bot.core.common.Hash
import java.io.File
import java.io.FileInputStream

/**
 * v1.9.2: сохранение аудио в папку (SAF) + безопасное имя (вынесено из BotEngine, альманах §15/§40).
 * SHA-256 через общий core/common/Hash (reuse §40). Поведение 1:1.
 */
object FileSaver {

    fun safeFileName(artist: String, title: String): String {
        val clean = "$artist - $title"
            .replace(Regex("[<>:\"/\\\\|?*\r\n]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
            .ifBlank { "tiktok_audio" }
        return "$clean.mp3"
    }

    fun saveFileCopyToFolder(ctx: Context, treeUriStr: String, fileName: String, audioFile: File, jobId: String): String {
        if (treeUriStr.isBlank()) return ""
        runCatching {
            val treeUri = Uri.parse(treeUriStr)
            val dir = DocumentFile.fromTreeUri(ctx, treeUri) ?: return ""
            val hash = Hash.sha256(audioFile)
            val prefs = ctx.getSharedPreferences("tiktok_mp3_saved_hashes", Context.MODE_PRIVATE)
            if (prefs.contains(hash)) {
                BotState.log("[#$jobId] Копия уже сохранена ранее (пропуск дубля)")
                return prefs.getString("${hash}_uri", "") ?: ""
            }
            val file = dir.createFile("audio/mpeg", fileName) ?: return ""
            ctx.contentResolver.openOutputStream(file.uri)?.use { output ->
                FileInputStream(audioFile).use { input -> input.copyTo(output) }
            }
            val uriStr = file.uri.toString()
            prefs.edit().putString(hash, fileName).putString("${hash}_uri", uriStr).apply()
            BotState.log("[#$jobId] Сохранено в папку: $fileName")
            return uriStr
        }.onFailure {
            BotState.log("[#$jobId] Ошибка сохранения копии: ${it.message}")
        }
        return ""
    }
}
