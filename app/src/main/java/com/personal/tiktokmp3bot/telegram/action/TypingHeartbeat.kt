package com.personal.tiktokmp3bot.telegram.action

import com.personal.tiktokmp3bot.core.BotConfig
import com.personal.tiktokmp3bot.telegram.api.TelegramApi
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * v1.9.2: UX-канон (§19.3, F7) — «печатает…» не гаснет через ~5с.
 * Heartbeat шлёт sendChatAction("typing") каждые ~4с, пока идёт обработка.
 * Возвращает AutoCloseable: вызывающий оборачивает обработку в .use { }.
 */
object TypingHeartbeat {

    fun start(cfg: BotConfig, chatId: String): AutoCloseable {
        val stop = CountDownLatch(1)
        val t = Thread {
            while (true) {
                runCatching {
                    TelegramApi.tgPost(
                        cfg.botToken,
                        "sendChatAction",
                        JSONObject().put("chat_id", chatId).put("action", "typing")
                    )
                }
                // v1.9.6: ожидание остановки без опроса Thread.sleep(200)
                val stopped = runCatching { stop.await(4000, TimeUnit.MILLISECONDS) }.getOrDefault(true)
                if (stopped) break
            }
        }
        t.isDaemon = true
        t.start()
        return AutoCloseable { stop.countDown() }
    }
}
