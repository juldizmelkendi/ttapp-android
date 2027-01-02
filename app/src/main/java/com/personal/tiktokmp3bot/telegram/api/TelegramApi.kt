package com.personal.tiktokmp3bot.telegram.api

import com.personal.tiktokmp3bot.core.BotConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * v1.9.2: транспорт Telegram Bot API (вынесен из BotEngine по альманаху §15).
 * Одна ответственность: методы Bot API (JSON post/typing/edit/delete и multipart sendAudio).
 */
object TelegramApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun tgPost(token: String, method: String, body: JSONObject): JSONObject {
        val req = Request.Builder()
            .url("https://api.telegram.org/bot$token/$method")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        client.newCall(req).execute().use { resp ->
            val json = JSONObject(resp.body?.string() ?: "{}")
            if (!json.optBoolean("ok", false)) {
                throw RuntimeException(json.optString("description", "Telegram API error"))
            }
            return json
        }
    }

    fun tgTyping(cfg: BotConfig, chatId: String, action: String = "typing") {
        if (cfg.botToken.isBlank() || chatId.isBlank()) return
        runCatching {
            tgPost(
                cfg.botToken,
                "sendChatAction",
                JSONObject().put("chat_id", chatId).put("action", action)
            )
        }
    }

    fun tgEditStatus(
        cfg: BotConfig,
        chatId: String,
        messageId: Long,
        text: String,
        removeKeyboard: Boolean = false,
    ): Boolean {
        if (cfg.botToken.isBlank() || chatId.isBlank() || messageId <= 0L) return false
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("message_id", messageId)
            .put("text", text)
        if (removeKeyboard) {
            body.put("reply_markup", JSONObject().put("inline_keyboard", JSONArray()))
        }
        return runCatching { tgPost(cfg.botToken, "editMessageText", body) }.isSuccess
    }

    fun tgDeleteMessage(cfg: BotConfig, chatId: String, messageId: Long) {
        if (cfg.botToken.isBlank() || chatId.isBlank() || messageId <= 0L) return
        runCatching {
            tgPost(
                cfg.botToken,
                "deleteMessage",
                JSONObject().put("chat_id", chatId).put("message_id", messageId)
            )
        }
    }

    /** v1.9.4: multipart sendAudio вынесен из BotEngine (альманах §15, telegram/api). Возвращает message_id. */
    fun sendAudioFile(
        client: OkHttpClient,
        token: String,
        chatId: String,
        audioFile: File,
        fileName: String,
        title: String,
        performer: String,
        caption: String,
        replyToMsgId: Long,
        replyMarkup: JSONObject?,
        thumbBytes: ByteArray?,
    ): Long {
        val audioMime = "audio/mpeg".toMediaType()
        val imageMime = "image/jpeg".toMediaType()
        val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart("title", title.take(64))
            .addFormDataPart("performer", performer.take(64))
            .addFormDataPart("caption", caption.take(1024))
            .addFormDataPart("audio", fileName, audioFile.asRequestBody(audioMime))
        if (replyToMsgId > 0L) {
            mp.addFormDataPart("reply_to_message_id", replyToMsgId.toString())
            mp.addFormDataPart("allow_sending_without_reply", "true")
        }
        if (replyMarkup != null) {
            mp.addFormDataPart("reply_markup", replyMarkup.toString())
        }
        if (thumbBytes != null && thumbBytes.isNotEmpty() && thumbBytes.size <= 200 * 1024) {
            mp.addFormDataPart("thumbnail", "cover.jpg", thumbBytes.toRequestBody(imageMime))
        }
        val req = Request.Builder()
            .url("https://api.telegram.org/bot$token/sendAudio")
            .post(mp.build())
            .build()
        return client.newCall(req).execute().use { resp ->
            val json = JSONObject(resp.body?.string() ?: "{}")
            if (!json.optBoolean("ok", false)) {
                throw RuntimeException(json.optString("description", "Telegram sendAudio error"))
            }
            json.optJSONObject("result")?.optLong("message_id", 0L) ?: 0L
        }
    }
}
