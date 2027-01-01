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

enum class AccessMode { ALL, WHITELIST, BLACKLIST }

data class BotConfig(
    val botToken: String = "",
    val saveTreeUri: String = "",
    val autoStart: Boolean = false,
    val queueMode: Boolean = true,
    val autoProcess: Boolean = false,
    val accessMode: AccessMode = AccessMode.ALL,
    val accessList: String = "",
    val recognizeTracks: Boolean = true,
    val findFullTrack: Boolean = true,
    val auddToken: String = DEFAULT_AUDD_TOKEN,
    val replyStatus: Boolean = true,
    val updateRepo: String = "",
    // v1.3: optional self-hosted cobalt instance (YouTube -> MP3 for full tracks)
    val cobaltApiUrl: String = "",
    val cobaltApiKey: String = "",
    // v1.9.0: optional self-hosted Invidious instance (YouTube search/streams)
    val invidiousApiUrl: String = "",
) {
    fun isAllowed(chatId: String, userId: String, username: String): Boolean {
        if (accessMode == AccessMode.ALL) return true
        val ids = mutableSetOf<String>()
        val usernames = mutableSetOf<String>()
        accessList.split(Regex("[\\s,;]+")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { token ->
            when {
                token.startsWith("@") -> usernames.add(token.drop(1).lowercase())
                token.matches(Regex("-?\\d+")) -> ids.add(token)
                else -> usernames.add(token.lowercase())
            }
        }
        val normUser = username.removePrefix("@").lowercase()
        val matched = (chatId.isNotEmpty() && ids.contains(chatId)) ||
            (userId.isNotEmpty() && ids.contains(userId)) ||
            (normUser.isNotEmpty() && usernames.contains(normUser))
        return if (accessMode == AccessMode.WHITELIST) matched else !matched
    }

    companion object {
        private const val PREFS = "tiktok_mp3_bot_prefs"
        // DevSecOps note: for public repos, move this into GitHub Actions Secrets -> BuildConfig
        val DEFAULT_AUDD_TOKEN: String get() = BuildConfig.AUDD_DEFAULT_TOKEN
        val DEFAULT_COBALT_URL: String get() = BuildConfig.COBALT_API_URL
        val DEFAULT_COBALT_KEY: String get() = BuildConfig.COBALT_API_KEY

        fun load(ctx: Context): BotConfig {
            val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val sec = SecurePrefs.get(ctx)
            val mode = runCatching {
                AccessMode.valueOf(sp.getString("accessMode", "ALL") ?: "ALL")
            }.getOrDefault(AccessMode.ALL)
            return BotConfig(
                botToken = sec.getString("botToken", "") ?: "",
                saveTreeUri = sp.getString("saveTreeUri", "") ?: "",
                autoStart = sp.getBoolean("autoStart", false),
                queueMode = sp.getBoolean("queueMode", true),
                autoProcess = sp.getBoolean("autoProcess", false),
                accessMode = mode,
                accessList = sp.getString("accessList", "") ?: "",
                recognizeTracks = sp.getBoolean("recognizeTracks", true),
                findFullTrack = sp.getBoolean("findFullTrack", true),
                auddToken = sec.getString("auddToken", "")?.ifBlank { DEFAULT_AUDD_TOKEN } ?: DEFAULT_AUDD_TOKEN,
                replyStatus = sp.getBoolean("replyStatus", true),
                updateRepo = sp.getString("updateRepo", "") ?: "",
                cobaltApiUrl = sp.getString("cobaltApiUrl", "")?.ifBlank { DEFAULT_COBALT_URL } ?: DEFAULT_COBALT_URL,
                cobaltApiKey = sec.getString("cobaltApiKey", "")?.ifBlank { DEFAULT_COBALT_KEY } ?: DEFAULT_COBALT_KEY,
                invidiousApiUrl = sp.getString("invidiousApiUrl", "") ?: "",
            )
        }

        fun save(ctx: Context, cfg: BotConfig) {
            SecurePrefs.get(ctx).edit()
                .putString("botToken", cfg.botToken.trim())
                .putString("auddToken", cfg.auddToken.trim().ifBlank { DEFAULT_AUDD_TOKEN })
                .putString("cobaltApiKey", cfg.cobaltApiKey.trim())
                .apply()
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("saveTreeUri", cfg.saveTreeUri)
                .putBoolean("autoStart", cfg.autoStart)
                .putBoolean("queueMode", cfg.queueMode)
                .putBoolean("autoProcess", cfg.autoProcess)
                .putString("accessMode", cfg.accessMode.name)
                .putString("accessList", cfg.accessList.trim())
                .putBoolean("recognizeTracks", cfg.recognizeTracks)
                .putBoolean("findFullTrack", cfg.findFullTrack)
                .putBoolean("replyStatus", cfg.replyStatus)
                .putString("updateRepo", cfg.updateRepo.trim())
                .putString("cobaltApiUrl", cfg.cobaltApiUrl.trim())
                .putString("invidiousApiUrl", cfg.invidiousApiUrl.trim())
                .apply()
        }
    }
}
