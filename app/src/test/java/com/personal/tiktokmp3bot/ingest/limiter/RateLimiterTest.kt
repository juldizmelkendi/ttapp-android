package com.personal.tiktokmp3bot.ingest.limiter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RateLimiterTest {

    @Test
    fun backoffGrowsAndCapsAtFiveMinutes() {
        var now = 1_000_000L
        val limiter = TikTokRateLimiter(
            clockMs = { now },
            sleepFn = {},
            jitter = { 0 },
        )

        assertEquals(0L, limiter.cooldownLeftSec())
        assertEquals(1 to 30_000L, limiter.noteTikwmBlocked())
        assertEquals(30L, limiter.cooldownLeftSec())

        assertEquals(2 to 60_000L, limiter.noteTikwmBlocked())
        assertEquals(3 to 120_000L, limiter.noteTikwmBlocked())
        assertEquals(4 to 240_000L, limiter.noteTikwmBlocked())
        assertEquals(5 to 300_000L, limiter.noteTikwmBlocked())
        assertEquals(5 to 300_000L, limiter.noteTikwmBlocked())

        now += 120_000L
        assertEquals(180L, limiter.cooldownLeftSec())

        limiter.resetTikwmBackoff()
        assertEquals(0L, limiter.cooldownLeftSec())
    }

    @Test
    fun pacingSleepsOnlyRemainingInterval() {
        var now = 10_000L
        val sleeps = mutableListOf<Long>()
        val limiter = TikTokRateLimiter(
            clockMs = { now },
            sleepFn = { ms ->
                sleeps.add(ms)
                now += ms
            },
            jitter = { 0 },
        )

        limiter.paceTikwm()
        assertTrue(sleeps.isEmpty())

        now += 400L
        limiter.paceTikwm()
        assertEquals(listOf(700L), sleeps)

        sleeps.clear()
        limiter.paceTikTok()
        assertTrue(sleeps.isEmpty())

        now += 500L
        limiter.paceTikTok()
        assertEquals(listOf(1_000L), sleeps)
    }

    @Test
    fun backoffSleepsThroughInjectedFunction() {
        val sleeps = mutableListOf<Long>()
        val limiter = TikTokRateLimiter(sleepFn = { ms -> sleeps.add(ms) })
        limiter.backoff(1_800L)
        limiter.backoff(0L)
        limiter.backoff(-5L)
        assertEquals(listOf(1_800L), sleeps)
    }

    @Test
    fun classifiesBlockAndRateLimitMessages() {
        assertTrue(TikTokRateLimiter.isTikTokBlockMsg("HTTP 403 Forbidden"))
        assertTrue(TikTokRateLimiter.isTikTokBlockMsg("Cloudflare captcha check"))
        assertTrue(TikTokRateLimiter.isTikTokBlockMsg("429 Too Many Requests"))
        assertFalse(TikTokRateLimiter.isTikTokBlockMsg("HTTP 500 Internal Server Error"))

        assertTrue(TikTokRateLimiter.isRateLimitMsg("Free Api Limit: 1 request/second"))
        assertTrue(TikTokRateLimiter.isRateLimitMsg("server busy"))
        assertFalse(TikTokRateLimiter.isRateLimitMsg("empty body"))
    }
}
