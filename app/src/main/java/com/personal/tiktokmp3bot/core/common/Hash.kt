package com.personal.tiktokmp3bot.core.common

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * v1.9.2: единый SHA-256 (переиспользование, альманах §40).
 * Заменяет 3 копии (BotEngine, FullTrackFinder, LanSyncClient) — подключается постепенно.
 */
object Hash {
    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
