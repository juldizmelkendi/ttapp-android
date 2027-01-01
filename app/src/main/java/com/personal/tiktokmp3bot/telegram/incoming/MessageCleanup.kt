package com.personal.tiktokmp3bot.telegram.incoming

import com.personal.tiktokmp3bot.core.BotConfig
import com.personal.tiktokmp3bot.telegram.api.TelegramApi

/**
 * v1.9.2: UX-канон (§19.4, F6) — зачистка сообщения юзера со ссылками,
 * когда ВСЕ ссылки приняты в обработку. Иначе сообщение остаётся.
 * «Принята» = успешно добавлена в очередь; невалидные/нечитаемые — не приняты.
 */
object MessageCleanup {

    fun shouldCleanup(accepted: Int, total: Int): Boolean = total > 0 && accepted >= total

    fun cleanupIfAllAccepted(cfg: BotConfig, chatId: String, messageId: Long, accepted: Int, total: Int) {
        if (shouldCleanup(accepted, total)) {
            runCatching { TelegramApi.tgDeleteMessage(cfg, chatId, messageId) }
        }
    }
}
