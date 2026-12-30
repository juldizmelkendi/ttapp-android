package com.personal.tiktokmp3bot

import android.content.Context

enum class AccessMode { ALL, WHITELIST, BLACKLIST }

data class BotConfig(
    val botToken: String = "",
    val saveTreeUri: String = "",
    val autoStart: Boolean = false,
    val queueMode: Boolean = true,
    val accessMode: AccessMode = AccessMode.ALL,
    val accessList: String = "",
    val recognizeTracks: Boolean = true,
    val auddToken: String = DEFAULT_AUDD_TOKEN,
    val replyStatus: Boolean = true,
    val updateRepo: String = "",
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
        const val DEFAULT_AUDD_TOKEN = "04dffa0944b137cd6a224b94947a1d20"

        fun load(ctx: Context): BotConfig {
            val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val mode = runCatching {
                AccessMode.valueOf(sp.getString("accessMode", "ALL") ?: "ALL")
            }.getOrDefault(AccessMode.ALL)
            return BotConfig(
                botToken = sp.getString("botToken", "") ?: "",
                saveTreeUri = sp.getString("saveTreeUri", "") ?: "",
                autoStart = sp.getBoolean("autoStart", false),
                queueMode = sp.getBoolean("queueMode", true),
                accessMode = mode,
                accessList = sp.getString("accessList", "") ?: "",
                recognizeTracks = sp.getBoolean("recognizeTracks", true),
                auddToken = sp.getString("auddToken", "")?.ifBlank { DEFAULT_AUDD_TOKEN } ?: DEFAULT_AUDD_TOKEN,
                replyStatus = sp.getBoolean("replyStatus", true),
                updateRepo = sp.getString("updateRepo", "") ?: "",
            )
        }

        fun save(ctx: Context, cfg: BotConfig) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("botToken", cfg.botToken.trim())
                .putString("saveTreeUri", cfg.saveTreeUri)
                .putBoolean("autoStart", cfg.autoStart)
                .putBoolean("queueMode", cfg.queueMode)
                .putString("accessMode", cfg.accessMode.name)
                .putString("accessList", cfg.accessList.trim())
                .putBoolean("recognizeTracks", cfg.recognizeTracks)
                .putString("auddToken", cfg.auddToken.trim().ifBlank { DEFAULT_AUDD_TOKEN })
                .putBoolean("replyStatus", cfg.replyStatus)
                .putString("updateRepo", cfg.updateRepo.trim())
                .apply()
        }
    }
}
