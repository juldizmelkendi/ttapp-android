package com.personal.tiktokmp3bot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class BotForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private lateinit var engine: BotEngine

    override fun onCreate() {
        super.onCreate()
        engine = BotEngine(applicationContext)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBot()
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(101, buildNotification("TikTok MP3 Bot работает в фоне"))
        startBot()
        return START_STICKY
    }

    private fun startBot() {
        if (pollJob?.isActive == true) return
        val cfg = BotConfig.load(applicationContext)
        if (cfg.botToken.isBlank()) {
            BotState.log("Ошибка: не указан токен от @BotFather")
            stopSelf()
            return
        }
        BotState.running.value = true
        pollJob = scope.launch {
            runCatching {
                val me = engine.tgPost(cfg.botToken, "getMe", JSONObject()).getJSONObject("result")
                BotState.botUsername.value = me.optString("username", "")
                BotState.log("Бот запущен: @${me.optString("username", "bot")}")
            }.onFailure {
                BotState.log("Токен не принят: ${it.message}")
                BotState.running.value = false
                stopSelf()
                return@launch
            }

            val prefs = getSharedPreferences("tiktok_mp3_state", MODE_PRIVATE)
            var offset = prefs.getLong("offset", 0L)

            while (isActive) {
                val liveCfg = BotConfig.load(applicationContext)
                runCatching {
                    val body = JSONObject()
                        .put("offset", offset)
                        .put("timeout", 20)
                        .put("allowed_updates", JSONArray().put("message"))
                    val res = engine.tgPost(liveCfg.botToken, "getUpdates", body)
                    val arr = res.optJSONArray("result") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val upd = arr.getJSONObject(i)
                        val updId = upd.optLong("update_id")
                        if (updId + 1 > offset) {
                            offset = updId + 1
                        }
                        val msg = upd.optJSONObject("message")
                        if (msg != null) {
                            launch {
                                engine.processMessage(liveCfg, msg)
                                prefs.edit().putLong("offset", offset).apply()
                            }
                        }
                    }
                }.onFailure {
                    BotState.log("Сбой сети: ${it.message}")
                    delay(3000)
                }
            }
        }
    }

    private fun stopBot() {
        pollJob?.cancel()
        pollJob = null
        BotState.running.value = false
        BotState.log("Бот остановлен.")
    }

    override fun onDestroy() {
        stopBot()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel("bot_channel", "TikTok MP3 Bot", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, "bot_channel")
            .setContentTitle("TikTok MP3 Bot")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()

    companion object {
        const val ACTION_STOP = "com.personal.tiktokmp3bot.STOP"
    }
}
