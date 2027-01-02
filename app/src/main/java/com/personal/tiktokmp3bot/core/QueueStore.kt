package com.personal.tiktokmp3bot.core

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
    // Phase 1 LAN Sync fields (exact parity with Windows Rust QueueItem)
    val normUrl: String = tiktokUrl.substringBefore('?').trimEnd('/').lowercase(),
    val sha256: String = "",
    val localPath: String = "",
    val updatedAtMs: Long = addedAtMs,
    val deletedAtMs: Long = 0L,
    val originDevice: String = "android",
    // Step 2: History & safe file opening fields
    val downloadedAtMs: Long = 0L,
    val fileUri: String = "",
    val sentMessageId: Long = 0L,
    // v1.1 Full-track pipeline (camelCase parity with Windows full_track.rs)
    val officialDurationSec: Int = 0,
    val fullTrackStatus: String = "",
    val fullTrackSource: String = "",
    val fullTrackSha256: String = "",
    val fullTrackPath: String = "",
    val fullTrackDurationSec: Int = 0,
    val fullTrackNote: String = "",
    val recognized: Boolean = false,
    // v1.7.1: TikTok пометил звук как оригинальный (не внешний трек)
    val musicOriginal: Boolean = false,
    // v1.3 per-source full-track status: "zaycev:absent;soundcloud:ok;..."
    val fullTrackAttempts: String = "",
    // v1.9.0: текст, распознанный на кадрах видео (подсказка для поиска)
    val videoTextHint: String = "",
    // v1.9.0: фидбэк пользователя по распознаванию: 0=нет, 1=верно, -1=неверно
    val recognitionFeedback: Int = 0,
    // v1.9.5: ссылка принята без сети; превью и распознавание будут в обработке (§19.1)
    val needsScan: Boolean = false,
    // v1.9.7: богатое состояние пункта (§19.3), пусто = ещё не записано
    val itemState: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("jobId", jobId)
        .put("chatId", chatId)
        .put("userId", userId)
        .put("messageId", messageId)
        .put("tiktokUrl", tiktokUrl)
        .put("normUrl", normUrl)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("durationSec", durationSec)
        .put("coverUrl", coverUrl)
        .put("audioUrl", audioUrl)
        .put("videoUrl", videoUrl)
        .put("status", status.name)
        .put("errorNote", errorNote)
        .put("sha256", sha256)
        .put("localPath", localPath)
        .put("addedAtMs", addedAtMs)
        .put("updatedAtMs", updatedAtMs)
        .put("deletedAtMs", deletedAtMs)
        .put("originDevice", originDevice)
        .put("downloadedAtMs", downloadedAtMs)
        .put("fileUri", fileUri)
        .put("sentMessageId", sentMessageId)
        .put("officialDurationSec", officialDurationSec)
        .put("fullTrackStatus", fullTrackStatus)
        .put("fullTrackSource", fullTrackSource)
        .put("fullTrackSha256", fullTrackSha256)
        .put("fullTrackPath", fullTrackPath)
        .put("fullTrackDurationSec", fullTrackDurationSec)
        .put("fullTrackNote", fullTrackNote)
        .put("recognized", recognized)
        .put("musicOriginal", musicOriginal)
        .put("fullTrackAttempts", fullTrackAttempts)
        .put("videoTextHint", videoTextHint)
        .put("recognitionFeedback", recognitionFeedback)
        .put("needsScan", needsScan)
        .put("itemState", itemState)

    companion object {
        fun fromJson(o: JSONObject): QueueItem {
            val url = o.optString("tiktokUrl")
            val added = o.optLong("addedAtMs", System.currentTimeMillis())
            return QueueItem(
                id = o.optString("id"),
                jobId = o.optString("jobId"),
                chatId = o.optString("chatId"),
                userId = o.optString("userId"),
                messageId = o.optLong("messageId"),
                tiktokUrl = url,
                normUrl = o.optString("normUrl").ifBlank { url.substringBefore('?').trimEnd('/').lowercase() },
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
                sha256 = o.optString("sha256", ""),
                localPath = o.optString("localPath", ""),
                addedAtMs = added,
                updatedAtMs = o.optLong("updatedAtMs", added),
                deletedAtMs = o.optLong("deletedAtMs", 0L),
                originDevice = o.optString("originDevice", "android"),
                downloadedAtMs = o.optLong("downloadedAtMs", 0L),
                fileUri = o.optString("fileUri", ""),
                sentMessageId = o.optLong("sentMessageId", 0L),
                officialDurationSec = o.optInt("officialDurationSec", 0),
                fullTrackStatus = o.optString("fullTrackStatus", ""),
                fullTrackSource = o.optString("fullTrackSource", ""),
                fullTrackSha256 = o.optString("fullTrackSha256", ""),
                fullTrackPath = o.optString("fullTrackPath", ""),
                fullTrackDurationSec = o.optInt("fullTrackDurationSec", 0),
                fullTrackNote = o.optString("fullTrackNote", ""),
                recognized = o.optBoolean("recognized", false),
                musicOriginal = o.optBoolean("musicOriginal", false),
                fullTrackAttempts = o.optString("fullTrackAttempts", ""),
                videoTextHint = o.optString("videoTextHint", ""),
                recognitionFeedback = o.optInt("recognitionFeedback", 0),
                needsScan = o.optBoolean("needsScan", false),
                itemState = o.optString("itemState", ""),
            )
        }
    }
}

object QueueStore {
    private const val PREFS = "tiktok_mp3_queue"
    private const val KEY_ITEMS = "items"
    private var loaded = false

    // Raw list including tombstones (for LAN sync merge)
    private var allItems: List<QueueItem> = emptyList()
    // Active items exposed to UI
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
        allItems = list
        publishActive()
    }

    private fun publishActive() {
        items.value = allItems.filter { it.deletedAtMs == 0L }.sortedByDescending { it.addedAtMs }
    }

    private fun persist(ctx: Context) {
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        allItems = allItems
            .filter { it.deletedAtMs == 0L || it.deletedAtMs >= cutoff }
            .sortedByDescending { it.addedAtMs }
            .take(200)
        val arr = JSONArray()
        allItems.forEach { arr.put(it.toJson()) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
        publishActive()
    }

    @Synchronized
    fun snapshotAll(ctx: Context): List<QueueItem> {
        ensureLoaded(ctx)
        return allItems
    }

    @Synchronized
    fun mergeFromRemote(ctx: Context, remoteItems: List<QueueItem>): Int {
        ensureLoaded(ctx)
        val map = LinkedHashMap<String, QueueItem>(allItems.size + remoteItems.size)
        for (it in allItems) {
            if (it.id.isNotBlank()) map[it.id] = it
        }
        var changed = 0
        for (rem in remoteItems) {
            if (rem.id.isBlank()) continue
            val cur = map[rem.id]
            if (cur == null) {
                map[rem.id] = rem
                changed++
            } else if (
                rem.updatedAtMs > cur.updatedAtMs ||
                (rem.updatedAtMs == cur.updatedAtMs && rem.deletedAtMs > cur.deletedAtMs)
            ) {
                // Keep device-local content:// URI when remote PC sends an empty fileUri
                val keepFileUri = if (rem.fileUri.isBlank() && cur.fileUri.isNotBlank()) cur.fileUri else rem.fileUri
                // Same for the device-local full-track path (content:// on phone, disk path on PC)
                val keepFullPath = if (rem.fullTrackPath.isBlank() && cur.fullTrackPath.isNotBlank()) cur.fullTrackPath else rem.fullTrackPath
                map[rem.id] = rem.copy(fileUri = keepFileUri, fullTrackPath = keepFullPath)
                changed++
            }
        }
        if (changed > 0) {
            allItems = map.values.toList()
            persist(ctx)
        }
        return changed
    }

    @Synchronized
    fun add(ctx: Context, item: QueueItem) {
        ensureLoaded(ctx)
        allItems = listOf(item) + allItems
        persist(ctx)
    }

    @Synchronized
    fun update(ctx: Context, id: String, transform: (QueueItem) -> QueueItem) {
        ensureLoaded(ctx)
        val now = System.currentTimeMillis()
        allItems = allItems.map {
            if (it.id == id) transform(it).copy(updatedAtMs = now) else it
        }
        persist(ctx)
    }

    @Synchronized
    fun remove(ctx: Context, id: String) {
        ensureLoaded(ctx)
        val now = System.currentTimeMillis()
        allItems = allItems.map {
            if (it.id == id) it.copy(deletedAtMs = now, updatedAtMs = now) else it
        }
        persist(ctx)
    }

    @Synchronized
    fun clearAll(ctx: Context) {
        ensureLoaded(ctx)
        val now = System.currentTimeMillis()
        allItems = allItems.map {
            if (it.deletedAtMs == 0L) it.copy(deletedAtMs = now, updatedAtMs = now) else it
        }
        persist(ctx)
    }

    @Synchronized
    fun clearPendingForChat(ctx: Context, chatId: String): Int {
        ensureLoaded(ctx)
        val now = System.currentTimeMillis()
        var count = 0
        allItems = allItems.map {
            if (it.deletedAtMs == 0L && it.chatId == chatId && it.status != QueueStatus.DONE) {
                count++
                it.copy(deletedAtMs = now, updatedAtMs = now)
            } else it
        }
        persist(ctx)
        return count
    }

    fun pendingForChat(chatId: String): List<QueueItem> =
        items.value.filter { it.chatId == chatId && (it.status == QueueStatus.QUEUED || it.status == QueueStatus.ERROR) }

    fun pendingAll(): List<QueueItem> =
        items.value.filter { it.status == QueueStatus.QUEUED || it.status == QueueStatus.ERROR }
}
