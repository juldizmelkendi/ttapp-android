package com.personal.tiktokmp3bot.telegram.render

import org.json.JSONArray
import org.json.JSONObject

/**
 * v1.9.2: чистые построители меню/клавиатур Telegram (вынесены из BotEngine, альманах §15).
 * Без состояния/сети — тестируются на JVM. Поведение 1:1.
 */
object MenuBuilder {

    fun buildMenuText(): String =
        "🎵 TikTok MP3 Bot\n\n" +
            "Пришли ссылку на TikTok — сложу её в очередь с превью.\n" +
            "Выбери действие кнопкой ниже 👇"

    fun buildMenuKeyboard(): JSONObject {
        val row1 = JSONArray()
            .put(JSONObject().put("text", "📊 Статус").put("callback_data", "m:status"))
            .put(JSONObject().put("text", "📥 Очередь").put("callback_data", "m:queue"))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "❓ Помощь").put("callback_data", "m:help"))
            .put(JSONObject().put("text", "⚠️ Ошибки").put("callback_data", "m:errors"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row1).put(row2))
    }

    fun buildBackMenuKeyboard(): JSONObject {
        val row = JSONArray()
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row))
    }

    fun buildStatusKeyboard(): JSONObject {
        val row1 = JSONArray()
            .put(JSONObject().put("text", "🔄 Обновить").put("callback_data", "m:status"))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row1).put(row2))
    }

    fun buildHelpText(): String =
        "❓ Что умею\n" +
            "• Пришли ссылку TikTok — сложу в очередь с превью\n" +
            "• Кнопки под очередью: скачать все / только последний / очистить\n" +
            "• Автопилот — сразу скачивать MP3 без кнопок\n" +
            "• После ссылки показываю статус: читаю ролик → ищу трек → отправляю MP3\n\n" +
            "Кнопка «📊 Статус» покажет, что бот работает."

    fun buildErrorsKeyboard(): JSONObject {
        val row = JSONArray()
            .put(JSONObject().put("text", "⬅️ Очередь").put("callback_data", "m:queue"))
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row))
    }
}
