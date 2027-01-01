package com.personal.tiktokmp3bot.telegram.api

import com.personal.tiktokmp3bot.core.BotConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * v1.9.2: транспорт Telegram Bot API (вынесен из BotEngine по альманаху §15).
 * Одна ответственность: JSON-методы Bot API (post/typing/edit/delete). Поведение 1:1.
 * Multipart-отправка аудио (tgSendAudioFile) — следующий шаг декомпозиции.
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
}
