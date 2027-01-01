package com.personal.tiktokmp3bot.telegram.action

import com.personal.tiktokmp3bot.core.BotConfig
import com.personal.tiktokmp3bot.telegram.api.TelegramApi
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * v1.9.2: UX-канон (§19.3, F7) — «печатает…» не гаснет через ~5с.
 * Heartbeat шлёт sendChatAction("typing") каждые ~4с, пока идёт обработка.
 * Возвращает AutoCloseable: вызывающий оборачивает обработку в .use { }.
 */
object TypingHeartbeat {

    fun start(cfg: BotConfig, chatId: String): AutoCloseable {
        val stop = AtomicBoolean(false)
        val t = Thread {
            while (!stop.get()) {
                runCatching {
                    TelegramApi.tgPost(
                        cfg.botToken,
                        "sendChatAction",
                        JSONObject().put("chat_id", chatId).put("action", "typing")
                    )
                }
                var waited = 0
                while (waited < 4000 && !stop.get()) {
                    runCatching { Thread.sleep(200) }
                    waited += 200
                }
            }
        }
        t.isDaemon = true
        t.start()
        return AutoCloseable { stop.set(true) }
    }
}
