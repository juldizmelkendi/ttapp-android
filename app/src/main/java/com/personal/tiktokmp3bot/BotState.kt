package com.personal.tiktokmp3bot

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogEntry(val ts: String, val msg: String)

object BotState {
    private const val STATS_PREFS = "tiktok_mp3_stats"
    private var loaded = false

    val running = MutableStateFlow(false)
    val botUsername = MutableStateFlow("")
    val lastActivity = MutableStateFlow("Остановлен")
    val startedAtMs = MutableStateFlow(0L)

    val receivedCount = MutableStateFlow(0)
    val uniqueUsers = MutableStateFlow<Set<String>>(emptySet())
    val sentCount = MutableStateFlow(0)
    val recognizedCount = MutableStateFlow(0)
    val errorCount = MutableStateFlow(0)
    val ignoredCount = MutableStateFlow(0)

    val logs = MutableStateFlow<List<LogEntry>>(emptyList())

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        val sp = ctx.getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE)
        receivedCount.value = sp.getInt("received", 0)
        sentCount.value = sp.getInt("sent", 0)
        recognizedCount.value = sp.getInt("recognized", 0)
        errorCount.value = sp.getInt("errors", 0)
        ignoredCount.value = sp.getInt("ignored", 0)
        uniqueUsers.value = sp.getStringSet("users", emptySet())?.toSet() ?: emptySet()
    }

    private fun persist(ctx: Context) {
        ctx.getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE).edit()
            .putInt("received", receivedCount.value)
            .putInt("sent", sentCount.value)
            .putInt("recognized", recognizedCount.value)
            .putInt("errors", errorCount.value)
            .putInt("ignored", ignoredCount.value)
            .putStringSet("users", uniqueUsers.value)
            .apply()
    }

    @Synchronized
    fun recordMessage(ctx: Context, userId: String) {
        ensureLoaded(ctx)
        receivedCount.value += 1
        if (userId.isNotBlank() && !uniqueUsers.value.contains(userId)) {
            uniqueUsers.value = uniqueUsers.value + userId
        }
        persist(ctx)
    }

    @Synchronized
    fun recordSent(ctx: Context) {
        ensureLoaded(ctx)
        sentCount.value += 1
        persist(ctx)
    }

    @Synchronized
    fun recordRecognized(ctx: Context) {
        ensureLoaded(ctx)
        recognizedCount.value += 1
        persist(ctx)
    }

    @Synchronized
    fun recordError(ctx: Context) {
        ensureLoaded(ctx)
        errorCount.value += 1
        persist(ctx)
    }

    @Synchronized
    fun recordIgnored(ctx: Context) {
        ensureLoaded(ctx)
        ignoredCount.value += 1
        persist(ctx)
    }

    @Synchronized
    fun resetStats(ctx: Context) {
        receivedCount.value = 0
        uniqueUsers.value = emptySet()
        sentCount.value = 0
        recognizedCount.value = 0
        errorCount.value = 0
        ignoredCount.value = 0
        persist(ctx)
        log("Статистика сброшена")
    }

    fun markStarted() {
        running.value = true
        startedAtMs.value = System.currentTimeMillis()
        lastActivity.value = "Ожидаю ссылки TikTok..."
    }

    fun markStopped(reason: String = "Остановлен") {
        running.value = false
        startedAtMs.value = 0L
        lastActivity.value = reason
    }

    fun setActivity(text: String) {
        lastActivity.value = text
    }

    fun log(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val updated = (listOf(LogEntry(ts, msg)) + logs.value).take(120)
        logs.value = updated
    }
}
