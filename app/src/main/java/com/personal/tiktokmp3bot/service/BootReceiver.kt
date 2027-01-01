package com.personal.tiktokmp3bot.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.personal.tiktokmp3bot.core.BotConfig
import com.personal.tiktokmp3bot.core.BotState

/**
 * Starts the bot foreground service after device boot when autoStart is enabled.
 * Almanac F17.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val cfg = BotConfig.load(context)
        if (!cfg.autoStart || cfg.botToken.isBlank()) return
        runCatching {
            val svcIntent = Intent(context, BotForegroundService::class.java)
            ContextCompat.startForegroundService(context, svcIntent)
            BotState.log("Автозапуск после перезагрузки выполнен")
        }.onFailure { e ->
            BotState.log("Автозапуск после перезагрузки не удался: ${e.message}")
        }
    }
}
