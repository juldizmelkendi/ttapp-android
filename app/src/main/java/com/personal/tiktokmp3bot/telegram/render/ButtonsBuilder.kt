package com.personal.tiktokmp3bot.telegram.render

import com.personal.tiktokmp3bot.TrackRecognition
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * v1.9.2: построение inline-клавиатур для трека и очереди (альманах §15, telegram/render).
 * Вынесен из BotEngine. Поведение 1:1.
 */
object ButtonsBuilder {

    fun buildButtons(info: TrackRecognition): JSONObject {
        val full = "${info.artist} ${info.title}".trim()
        val enc = URLEncoder.encode(full, "UTF-8")
        val row1 = JSONArray()
            .put(JSONObject().put("text", "🎧 Shazam").put("url", info.shazamUrl.ifBlank { "https://www.shazam.com/search/$enc" }))
            .put(JSONObject().put("text", "🍎 Apple Music").put("url", info.appleUrl.ifBlank { "https://music.apple.com/search?term=$enc" }))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "🟢 Spotify").put("url", info.spotifyUrl.ifBlank { "https://open.spotify.com/search/$enc" }))
            .put(JSONObject().put("text", "▶️ YouTube Music").put("url", "https://music.youtube.com/search?q=$enc"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row1).put(row2))
    }

    fun appendFeedbackRow(markup: JSONObject?, itemId: String): JSONObject? {
        if (markup == null || itemId.isBlank()) return markup
        val kb = markup.optJSONArray("inline_keyboard") ?: return markup
        val row = JSONArray()
            .put(JSONObject().put("text", "✅ Верно").put("callback_data", "fb:1:$itemId"))
            .put(JSONObject().put("text", "❌ Неверно").put("callback_data", "fb:-1:$itemId"))
        kb.put(row)
        return markup
    }

    fun buildQueueKeyboard(count: Int, errorCount: Int = 0): JSONObject {
        val row1 = JSONArray()
            .put(JSONObject().put("text", "▶️ Скачать все MP3 ($count)").put("callback_data", "q:all"))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "🎵 Только последний").put("callback_data", "q:last"))
            // v1.9.7: раскрываемый список с per-item статусами (§19.9)
            .put(JSONObject().put("text", "📋 Подробнее").put("callback_data", "q:more"))
            .put(JSONObject().put("text", "🗑 Очистить").put("callback_data", "q:clear"))
        val rows = JSONArray().put(row1).put(row2)
        if (errorCount > 0) {
            val rowErr = JSONArray()
                .put(JSONObject().put("text", "⚠️ Ошибки ($errorCount)").put("callback_data", "m:errors"))
            rows.put(rowErr)
        }
        val row3 = JSONArray()
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        rows.put(row3)
        return JSONObject().put("inline_keyboard", rows)
    }

    /** v1.9.7: клавиатура раскрытой очереди (§19.9) — свернуть обратно в сводку. */
    fun buildQueueDetailsKeyboard(count: Int, errorCount: Int = 0): JSONObject {
        val row1 = JSONArray()
            .put(JSONObject().put("text", "▶️ Скачать все MP3 ($count)").put("callback_data", "q:all"))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "🎵 Только последний").put("callback_data", "q:last"))
            .put(JSONObject().put("text", "🗑 Очистить").put("callback_data", "q:clear"))
        val rows = JSONArray().put(row1).put(row2)
        if (errorCount > 0) {
            val rowErr = JSONArray()
                .put(JSONObject().put("text", "⚠️ Ошибки ($errorCount)").put("callback_data", "m:errors"))
            rows.put(rowErr)
        }
        val rowLast = JSONArray()
            .put(JSONObject().put("text", "◀️ Свернуть").put("callback_data", "m:queue"))
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        rows.put(rowLast)
        return JSONObject().put("inline_keyboard", rows)
    }

    fun buildEmptyQueueKeyboard(): JSONObject {
        val row = JSONArray()
            .put(JSONObject().put("text", "🔄 Обновить").put("callback_data", "m:queue"))
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row))
    }
}
