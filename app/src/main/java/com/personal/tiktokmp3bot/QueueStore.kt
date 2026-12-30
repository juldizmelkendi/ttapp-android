package com.personal.tiktokmp3bot

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class QueueStatus(val label: String) {
    QUEUED("В очереди"),
    WORKING("Загрузка..."),
    DONE("Готово"),
    ERROR("Ошибка"),
}

data class QueueItem(
    val id: String,
    val jobId: String,
    val chatId: String,
    val userId: String,
    val messageId: Long,
    val tiktokUrl: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Int = 0,
    val coverUrl: String = "",
    val audioUrl: String = "",
    val videoUrl: String = "",
    val status: QueueStatus = QueueStatus.QUEUED,
    val errorNote: String = "",
    val addedAtMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("jobId", jobId)
        .put("chatId", chatId)
        .put("userId", userId)
        .put("messageId", messageId)
        .put("tiktokUrl", tiktokUrl)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("durationSec", durationSec)
        .put("coverUrl", coverUrl)
        .put("audioUrl", audioUrl)
        .put("videoUrl", videoUrl)
        .put("status", status.name)
        .put("errorNote", errorNote)
        .put("addedAtMs", addedAtMs)

    companion object {
        fun fromJson(o: JSONObject): QueueItem = QueueItem(
            id = o.optString("id"),
            jobId = o.optString("jobId"),
            chatId = o.optString("chatId"),
            userId = o.optString("userId"),
            messageId = o.optLong("messageId"),
            tiktokUrl = o.optString("tiktokUrl"),
            title = o.optString("title", "TikTok Audio"),
            artist = o.optString("artist", "TikTok"),
            album = o.optString("album", ""),
            durationSec = o.optInt("durationSec", 0),
            coverUrl = o.optString("coverUrl", ""),
            audioUrl = o.optString("audioUrl", ""),
            videoUrl = o.optString("videoUrl", ""),
            status = runCatching { QueueStatus.valueOf(o.optString("status", "QUEUED")) }
                .getOrDefault(QueueStatus.QUEUED),
            errorNote = o.optString("errorNote", ""),
            addedAtMs = o.optLong("addedAtMs", System.currentTimeMillis()),
        )
    }
}

object QueueStore {
    private const val PREFS = "tiktok_mp3_queue"
    private const val KEY_ITEMS = "items"
    private var loaded = false

    val items = MutableStateFlow<List<QueueItem>>(emptyList())

    @Synchronized
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ITEMS, "[]") ?: "[]"
        val list = mutableListOf<QueueItem>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(QueueItem.fromJson(arr.getJSONObject(i)))
            }
        }
        items.value = list
    }

    private fun persist(ctx: Context) {
        val arr = JSONArray()
        items.value.take(150).forEach { arr.put(it.toJson()) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }

    @Synchronized
    fun add(ctx: Context, item: QueueItem) {
        ensureLoaded(ctx)
        items.value = listOf(item) + items.value
        persist(ctx)
    }

    @Synchronized
    fun update(ctx: Context, id: String, transform: (QueueItem) -> QueueItem) {
        ensureLoaded(ctx)
        items.value = items.value.map { if (it.id == id) transform(it) else it }
        persist(ctx)
    }

    @Synchronized
    fun remove(ctx: Context, id: String) {
        ensureLoaded(ctx)
        items.value = items.value.filterNot { it.id == id }
        persist(ctx)
    }

    @Synchronized
    fun clearAll(ctx: Context) {
        ensureLoaded(ctx)
        items.value = emptyList()
        persist(ctx)
    }

    @Synchronized
    fun clearPendingForChat(ctx: Context, chatId: String): Int {
        ensureLoaded(ctx)
        val before = items.value.size
        items.value = items.value.filterNot { it.chatId == chatId && it.status != QueueStatus.DONE }
        persist(ctx)
        return (before - items.value.size).coerceAtLeast(0)
    }

    fun pendingForChat(chatId: String): List<QueueItem> =
        items.value.filter { it.chatId == chatId && (it.status == QueueStatus.QUEUED || it.status == QueueStatus.ERROR) }

    fun pendingAll(): List<QueueItem> =
        items.value.filter { it.status == QueueStatus.QUEUED || it.status == QueueStatus.ERROR }
}
