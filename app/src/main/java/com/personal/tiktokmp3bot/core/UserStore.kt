package com.personal.tiktokmp3bot.core

import com.personal.tiktokmp3bot.*
import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class BotUser(
    val userId: String,
    val chatId: String = userId,
    val username: String = "",
    val displayName: String = "",
    val lastSeenMs: Long = System.currentTimeMillis(),
    val linksCount: Int = 0,
    val sentCount: Int = 0,
    val errorCount: Int = 0,
    val ignoredCount: Int = 0,
) {
    val label: String
        get() = when {
            displayName.isNotBlank() -> displayName
            username.isNotBlank() -> "@$username"
            else -> "ID $userId"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("userId", userId)
        .put("chatId", chatId)
        .put("username", username)
        .put("displayName", displayName)
        .put("lastSeenMs", lastSeenMs)
        .put("linksCount", linksCount)
        .put("sentCount", sentCount)
        .put("errorCount", errorCount)
        .put("ignoredCount", ignoredCount)

    companion object {
        fun fromJson(o: JSONObject): BotUser = BotUser(
            userId = o.optString("userId"),
            chatId = o.optString("chatId", o.optString("userId")),
            username = o.optString("username", ""),
            displayName = o.optString("displayName", ""),
            lastSeenMs = o.optLong("lastSeenMs", System.currentTimeMillis()),
            linksCount = o.optInt("linksCount", 0),
            sentCount = o.optInt("sentCount", 0),
            errorCount = o.optInt("errorCount", 0),
            ignoredCount = o.optInt("ignoredCount", 0),
        )
    }
}

object UserStore {
    private const val PREFS = "tiktok_mp3_users"
    private const val KEY_LIST = "users"
    private const val MAX_USERS = 500
    private var loaded = false

    val users = MutableStateFlow<List<BotUser>>(emptyList())

    @Synchronized
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LIST, "[]") ?: "[]"
        val out = mutableListOf<BotUser>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val u = BotUser.fromJson(arr.getJSONObject(i))
                if (u.userId.isNotBlank()) out.add(u)
            }
        }
        users.value = out.sortedByDescending { it.lastSeenMs }
    }

    private fun persist(ctx: Context) {
        val trimmed = users.value.sortedByDescending { it.lastSeenMs }.take(MAX_USERS)
        users.value = trimmed
        val arr = JSONArray()
        trimmed.forEach { arr.put(it.toJson()) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LIST, arr.toString())
            .apply()
    }

    @Synchronized
    private fun upsert(ctx: Context, userId: String, transform: (BotUser) -> BotUser) {
        if (userId.isBlank()) return
        ensureLoaded(ctx)
        val cur = users.value.find { it.userId == userId } ?: BotUser(userId = userId)
        val updated = transform(cur)
        users.value = listOf(updated) + users.value.filterNot { it.userId == userId }
        persist(ctx)
    }

    fun recordSeen(ctx: Context, userId: String, chatId: String, username: String, displayName: String) {
        val now = System.currentTimeMillis()
        upsert(ctx, userId) { u ->
            u.copy(
                chatId = chatId.ifBlank { u.chatId },
                username = username.removePrefix("@").ifBlank { u.username },
                displayName = displayName.trim().ifBlank { u.displayName },
                lastSeenMs = now,
            )
        }
    }

    fun recordLinks(ctx: Context, userId: String, count: Int = 1) {
        if (count <= 0) return
        upsert(ctx, userId) { it.copy(linksCount = it.linksCount + count, lastSeenMs = System.currentTimeMillis()) }
    }

    fun recordSent(ctx: Context, userId: String) {
        upsert(ctx, userId) { it.copy(sentCount = it.sentCount + 1, lastSeenMs = System.currentTimeMillis()) }
    }

    fun recordError(ctx: Context, userId: String) {
        upsert(ctx, userId) { it.copy(errorCount = it.errorCount + 1, lastSeenMs = System.currentTimeMillis()) }
    }

    fun recordIgnored(ctx: Context, userId: String) {
        upsert(ctx, userId) { it.copy(ignoredCount = it.ignoredCount + 1, lastSeenMs = System.currentTimeMillis()) }
    }

    /** Parse access list tokens cleanly (no duplicates). */
    fun parseTokens(raw: String): LinkedHashSet<String> {
        val out = LinkedHashSet<String>()
        raw.split(Regex("[\\s,;]+")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) }
        return out
    }

    fun isInList(user: BotUser, rawList: String): Boolean {
        val tokens = parseTokens(rawList)
        val normU = user.username.removePrefix("@").lowercase()
        return tokens.any { tok ->
            val clean = tok.removePrefix("@").lowercase()
            tok == user.userId || tok == user.chatId || (normU.isNotEmpty() && clean == normU)
        }
    }

    fun addUserToAccessList(rawList: String, user: BotUser): String {
        val tokens = parseTokens(rawList)
        if (!isInList(user, rawList)) {
            tokens.add(user.userId)
        }
        return tokens.joinToString("\n")
    }

    fun removeUserFromAccessList(rawList: String, user: BotUser): String {
        val normU = user.username.removePrefix("@").lowercase()
        val kept = parseTokens(rawList).filterNot { tok ->
            val clean = tok.removePrefix("@").lowercase()
            tok == user.userId || tok == user.chatId || (normU.isNotEmpty() && clean == normU)
        }
        return kept.joinToString("\n")
    }
}
