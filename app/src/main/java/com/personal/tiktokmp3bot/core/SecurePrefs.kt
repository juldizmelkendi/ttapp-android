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
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Hardware-backed encrypted storage (Android Keystore AES-256-GCM) for API & sync tokens.
 * Falls back cleanly to private SharedPreferences only if the device Keystore is unavailable.
 */
object SecurePrefs {
    private const val SECURE_NAME = "tiktok_mp3_secure_prefs"
    private const val MIGRATED_KEY = "_migrated_v1"

    @Volatile
    private var cached: SharedPreferences? = null

    fun get(ctx: Context): SharedPreferences {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val appCtx = ctx.applicationContext
            val sp = runCatching {
                val masterKey = MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appCtx,
                    SECURE_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }.getOrElse {
                BotState.log("DevSecOps: Keystore недоступен, используется приватное хранилище")
                appCtx.getSharedPreferences(SECURE_NAME, Context.MODE_PRIVATE)
            }
            migrateLegacyTokensIfNeeded(appCtx, sp)
            cached = sp
            return sp
        }
    }

    private fun migrateLegacyTokensIfNeeded(ctx: Context, secure: SharedPreferences) {
        if (secure.getBoolean(MIGRATED_KEY, false)) return
        val editor = secure.edit()

        val legacyBot = ctx.getSharedPreferences("tiktok_mp3_bot_prefs", Context.MODE_PRIVATE)
        val oldBotTok = legacyBot.getString("botToken", "") ?: ""
        val oldAuddTok = legacyBot.getString("auddToken", "") ?: ""
        if (oldBotTok.isNotBlank()) editor.putString("botToken", oldBotTok)
        if (oldAuddTok.isNotBlank()) editor.putString("auddToken", oldAuddTok)

        val legacyLan = ctx.getSharedPreferences("tiktok_mp3_lan_sync", Context.MODE_PRIVATE)
        val oldLanTok = legacyLan.getString("token", "") ?: ""
        if (oldLanTok.isNotBlank()) editor.putString("lanToken", oldLanTok)

        editor.putBoolean(MIGRATED_KEY, true).apply()

        // Wipe migrated plaintext copies from legacy prefs
        legacyBot.edit().remove("botToken").remove("auddToken").apply()
        legacyLan.edit().remove("token").apply()
    }
}
