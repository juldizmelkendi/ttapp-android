package com.personal.tiktokmp3bot

import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

object ShazamNative {
    @Volatile
    private var loaded: Boolean = false

    init {
        loaded = try {
            System.loadLibrary("shazam_native")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun isAvailable(): Boolean = loaded

    fun signatureOrNull(mp3Bytes: ByteArray): String? {
        if (!loaded || mp3Bytes.isEmpty()) return null
        return runCatching { generateSignature(mp3Bytes) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    @JvmStatic
    private external fun generateSignature(mp3Bytes: ByteArray): String?
}
