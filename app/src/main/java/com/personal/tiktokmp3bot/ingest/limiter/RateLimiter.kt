package com.personal.tiktokmp3bot.ingest.limiter

import java.util.Locale
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * v1.9.2: лимитер темпа и адаптивный backoff для TikTok web / tikwm (альманах §15, ingest/limiter).
 * Вынесен из BotEngine. Чистый JVM-класс без Android-зависимостей; время/пауза/джиттер инъектируемы для тестов.
 */
class TikTokRateLimiter(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val sleepFn: (Long) -> Unit = { Thread.sleep(it) },
    private val jitter: (Int) -> Int = { bound -> defaultRandom.nextInt(bound) },
) {
    private val tikTokPaceLock = Any()
    private var lastTikTokNetMs = 0L
    private val tikwmPaceLock = Any()
    private var lastTikwmNetMs = 0L

    private val tikwmCooldownUntilMs = AtomicLong(0L)
    private val tikwmStrikes = AtomicInteger(0)

    fun paceTikTok() {
        synchronized(tikTokPaceLock) {
            val waitMs = (TIKTOK_BASE_INTERVAL_MS + jitter(TIKTOK_JITTER_MS)) - (clockMs() - lastTikTokNetMs)
            if (waitMs > 0) sleepFn(waitMs)
            lastTikTokNetMs = clockMs()
        }
    }

    fun paceTikwm() {
        synchronized(tikwmPaceLock) {
            val waitMs = (TIKWM_BASE_INTERVAL_MS + jitter(TIKWM_JITTER_MS)) - (clockMs() - lastTikwmNetMs)
            if (waitMs > 0) sleepFn(waitMs)
            lastTikwmNetMs = clockMs()
        }
    }

    fun resetTikwmBackoff() {
        tikwmStrikes.set(0)
        tikwmCooldownUntilMs.set(0L)
    }

    /** Увеличивает счётчик блокировок и выставляет паузу (30с -> 60с -> 120с -> 240с -> 300с). */
    fun noteTikwmBlocked(): Pair<Int, Long> {
        val strikes = tikwmStrikes.incrementAndGet().coerceAtMost(5)
        val backoffMs = minOf(TIKWM_BACKOFF_BASE_MS shl (strikes - 1), TIKWM_BACKOFF_MAX_MS)
        tikwmCooldownUntilMs.set(clockMs() + backoffMs)
        return strikes to backoffMs
    }

    fun cooldownLeftSec(): Long = ((tikwmCooldownUntilMs.get() - clockMs()) / 1000L).coerceAtLeast(0L)

    /** v1.9.4: пауза перед повтором запроса (F3: весь сон идёт через инъектируемый sleepFn). */
    fun backoff(ms: Long) {
        if (ms > 0) sleepFn(ms)
    }

    companion object {
        const val TIKTOK_BASE_INTERVAL_MS = 1_500L
        const val TIKTOK_JITTER_MS = 1_000
        const val TIKWM_BASE_INTERVAL_MS = 1_100L
        const val TIKWM_JITTER_MS = 300
        const val TIKWM_BACKOFF_BASE_MS = 30_000L
        const val TIKWM_BACKOFF_MAX_MS = 5 * 60_000L

        private val defaultRandom = Random()

        fun isTikTokBlockMsg(msg: String): Boolean {
            val low = msg.lowercase(Locale.US)
            return listOf("403", "cloudflare", "блокиров", "captcha", "проверк", "429", "rate limit")
                .any { low.contains(it) }
        }

        fun isRateLimitMsg(msg: String): Boolean {
            val low = msg.lowercase(Locale.US)
            return listOf("limit", "1 request", "429", "too many", "rate", "busy")
                .any { low.contains(it) }
        }
    }
}
