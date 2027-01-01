package com.personal.tiktokmp3bot.service

import com.personal.tiktokmp3bot.*
import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

class BotForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var notifJob: Job? = null
    private lateinit var engine: BotEngine
    private lateinit var notificationManager: NotificationManager

    // One ordered FIFO worker per user (prevents blocking other users while keeping each user's links sequential)
    private val queueMutex = Mutex()
    private val userQueues = mutableMapOf<String, ArrayDeque<JSONObject>>()
    private val activeWorkers = mutableMapOf<String, Job>()

    // At-least-once offset tracker across concurrent per-user workers
    private val offsetLock = Any()
    private val inflightUpdateIds = sortedSetOf<Long>()
    private var committedOffset = 0L
    private val processedIds = java.util.Collections.synchronizedSet(LinkedHashSet<Long>())

    override fun onCreate() {
        super.onCreate()
        BotState.ensureLoaded(applicationContext)
        QueueStore.ensureLoaded(applicationContext)
        notificationManager = getSystemService(NotificationManager::class.java)
        engine = BotEngine(applicationContext)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBot("Остановлен пользователем")
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground(buildNotification("Запуск...", "Подключаюсь к Telegram"))
        startBot()
        return START_STICKY
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private suspend fun enqueueForUser(userKey: String, msg: JSONObject, updateId: Long) {
        msg.put("_update_id", updateId)
        synchronized(offsetLock) {
            inflightUpdateIds.add(updateId)
        }
        BotState.incQueue()

        queueMutex.withLock {
            val deque = userQueues.getOrPut(userKey) { ArrayDeque() }
            deque.addLast(msg)

            // Spawn a dedicated worker for this user if one isn't already running
            if (activeWorkers[userKey]?.isActive != true) {
                activeWorkers[userKey] = scope.launch {
                    runUserWorker(userKey)
                }
            }
        }
    }

    private suspend fun runUserWorker(userKey: String) {
        val prefs = getSharedPreferences("tiktok_mp3_state", MODE_PRIVATE)
        while (true) {
            val nextMsg = queueMutex.withLock {
                val deque = userQueues[userKey]
                if (deque == null || deque.isEmpty()) {
                    userQueues.remove(userKey)
                    activeWorkers.remove(userKey)
                    null
                } else {
                    deque.removeFirst()
                }
            } ?: break

            val updateId = nextMsg.optLong("_update_id", -1L)
            val liveCfg = BotConfig.load(applicationContext)
            try {
                if (nextMsg.has("_callback_query")) {
                    engine.processCallback(liveCfg, nextMsg.getJSONObject("_callback_query"))
                } else {
                    engine.processMessage(liveCfg, nextMsg)
                }
            } catch (t: Throwable) {
                BotState.log("Сбой воркера ($userKey): ${t.message}")
            } finally {
                BotState.decQueue()
                if (updateId >= 0L) {
                    val safeToCommit = synchronized(offsetLock) {
                        inflightUpdateIds.remove(updateId)
                        val minInflight = inflightUpdateIds.firstOrNull()
                        val newCommit = if (minInflight != null) {
                            minInflight
                        } else {
                            maxOf(committedOffset, updateId + 1)
                        }
                        if (newCommit > committedOffset) {
                            committedOffset = newCommit
                            newCommit
                        } else {
                            null
                        }
                    }
                    if (safeToCommit != null) {
                        prefs.edit().putLong("offset", safeToCommit).apply()
                    }
                    val idsSnapshot = synchronized(processedIds) {
                        processedIds.add(updateId)
                        while (processedIds.size > 400) {
                            val iter = processedIds.iterator()
                            if (iter.hasNext()) { iter.next(); iter.remove() } else break
                        }
                        processedIds.joinToString(",")
                    }
                    prefs.edit().putString("processed_ids", idsSnapshot).apply()
                }
            }
        }
    }

    private fun startBot() {
        if (pollJob?.isActive == true) return
        val cfg = BotConfig.load(applicationContext)
        if (cfg.botToken.isBlank()) {
            BotState.markStopped("Не указан токен бота")
            BotState.log("Ошибка: не указан токен от @BotFather")
            stopSelf()
            return
        }
        BotState.markStarted()
        BotState.setActivity("Подключаюсь к Telegram...")
        startNotificationObserver()

        val prefs = getSharedPreferences("tiktok_mp3_state", MODE_PRIVATE)
        committedOffset = prefs.getLong("offset", 0L)
        processedIds.clear()
        prefs.getString("processed_ids", "")!!.split(",").mapNotNull { it.trim().toLongOrNull() }.forEach { processedIds.add(it) }

        pollJob = scope.launch {
            runCatching {
                val me = engine.tgPost(cfg.botToken, "getMe", JSONObject()).getJSONObject("result")
                val uname = me.optString("username", "")
                BotState.botUsername.value = uname
                BotState.setActivity("Онлайн • жду ссылки TikTok")
                BotState.log("Бот запущен: @${uname.ifBlank { "bot" }}")
            }.onFailure {
                BotState.markStopped("Ошибка токена")
                BotState.log("Токен не принят: ${it.message}")
                stopSelf()
                return@launch
            }

            var fetchOffset = committedOffset

            while (isActive) {
                val liveCfg = BotConfig.load(applicationContext)
                runCatching {
                    val body = JSONObject()
                        .put("offset", fetchOffset)
                        .put("timeout", 20)
                        .put("allowed_updates", JSONArray().put("message").put("callback_query"))
                    val res = engine.tgPost(liveCfg.botToken, "getUpdates", body)
                    val arr = res.optJSONArray("result") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val upd = arr.getJSONObject(i)
                        val updId = upd.optLong("update_id")
                        val already = processedIds.contains(updId) || synchronized(offsetLock) { inflightUpdateIds.contains(updId) }
                        if (already) continue
                        if (updId + 1 > fetchOffset) {
                            fetchOffset = updId + 1
                        }
                        val msg = upd.optJSONObject("message")
                        val cb = upd.optJSONObject("callback_query")
                        if (msg != null) {
                            val fromId = msg.optJSONObject("from")?.optLong("id")?.toString()
                            val chatId = msg.optJSONObject("chat")?.optLong("id")?.toString() ?: "unknown"
                            val userKey = if (!fromId.isNullOrBlank()) fromId else chatId
                            enqueueForUser(userKey, msg, updId)
                        } else if (cb != null) {
                            val fromId = cb.optJSONObject("from")?.optLong("id")?.toString()
                            val chatId = cb.optJSONObject("message")?.optJSONObject("chat")?.optLong("id")?.toString() ?: "unknown"
                            val userKey = if (!fromId.isNullOrBlank()) fromId else chatId
                            val wrapper = JSONObject().put("_callback_query", cb)
                            enqueueForUser(userKey, wrapper, updId)
                        }
                    }
                }.onFailure {
                    BotState.setActivity("Переподключение после сбоя сети...")
                    BotState.log("Сбой сети: ${it.message}")
                    delay(3000)
                    if (isActive) BotState.setActivity("Онлайн • жду ссылки TikTok")
                }
            }
        }
    }

    private fun startNotificationObserver() {
        if (notifJob?.isActive == true) return
        notifJob = scope.launch {
            combine(
                BotState.botUsername,
                BotState.sentCount,
                BotState.receivedCount,
                BotState.uniqueUsers,
                BotState.lastActivity,
            ) { uname, sent, recv, users, activity ->
                val title = if (uname.isNotBlank()) "@$uname • Онлайн" else "TikTok MP3 Bot • Онлайн"
                val stats = "MP3: $sent • Сообщ.: $recv • Юзеров: ${users.size}"
                val text = if (activity.startsWith("Онлайн")) stats else "$activity • $stats"
                title to text
            }.collectLatest { (title, text) ->
                if (BotState.running.value) {
                    notificationManager.notify(NOTIF_ID, buildNotification(title, text))
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        BotState.log("Достигнут системный лимит фоновой работы Android (dataSync) — корректная остановка")
        stopBot("Остановлен системой (лимит времени)")
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (BotState.running.value) {
            BotState.log("Приложение смахнуто из Недавних — продолжаю работу в фоне")
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun stopBot(reason: String = "Остановлен") {
        notifJob?.cancel()
        notifJob = null
        pollJob?.cancel()
        pollJob = null
        activeWorkers.values.forEach { it.cancel() }
        activeWorkers.clear()
        userQueues.clear()
        synchronized(offsetLock) { inflightUpdateIds.clear() }
        BotState.markStopped(reason)
        BotState.log("Бот остановлен ($reason).")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        stopBot()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Фоновая работа бота",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Показывает статус и статистику работающего TikTok MP3 Bot"
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(ch)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, BotForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Остановить", stopPending)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.personal.tiktokmp3bot.STOP"
        private const val CHANNEL_ID = "bot_channel"
        private const val NOTIF_ID = 101
    }
}
