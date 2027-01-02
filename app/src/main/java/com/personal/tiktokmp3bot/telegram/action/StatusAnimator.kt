package com.personal.tiktokmp3bot.telegram.action

/**
 * v1.9.6: UX-канон (§19.3, F7) — кадры анимации статуса пункта очереди.
 * Один кадр в секунду; кадры — символы Брайля (⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏).
 */
object StatusAnimator {
    const val FRAME_INTERVAL_MS = 1000L

    val FRAMES: List<String> = listOf("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

    fun frameAt(tick: Long): String = FRAMES[(tick.coerceAtLeast(0L) % FRAMES.size).toInt()]

    fun frameAtMs(elapsedMs: Long): String = frameAt(elapsedMs.coerceAtLeast(0L) / FRAME_INTERVAL_MS)
}
