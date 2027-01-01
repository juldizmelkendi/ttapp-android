package com.personal.tiktokmp3bot.ingest.resolver

import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * v1.9.2: общий in-memory CookieJar для TikTok web -> CDN (tt_chain_token, ttwid, msToken).
 * Вынесен из BotEngine (альманах §15, ingest/resolver). Поведение 1:1.
 */
object TikTokCookieJar {
    private val cookieStore = ConcurrentHashMap<String, Cookie>()

    val shared: okhttp3.CookieJar = object : okhttp3.CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            for (c in cookies) {
                val key = "${c.domain}|${c.name}"
                if (c.expiresAt < System.currentTimeMillis()) {
                    cookieStore.remove(key)
                } else {
                    cookieStore[key] = c
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val host = url.host.lowercase(Locale.US)
            val isTikTokFamily = host.contains("tiktok") || host.contains("byteoversea") ||
                host.contains("ibyteimg") || host.contains("muscdn") || host.contains("ttwstatic")
            val out = mutableListOf<Cookie>()
            val it = cookieStore.entries.iterator()
            while (it.hasNext()) {
                val (_, c) = it.next()
                if (c.expiresAt < now) { it.remove(); continue }
                val cDom = c.domain.lowercase(Locale.US).trimStart('.')
                val domMatch = c.matches(url) || (isTikTokFamily && cDom.contains("tiktok"))
                if (domMatch) out.add(c)
            }
            return out
        }
    }

    fun cookieHeaderFor(url: String): String {
        val httpUrl = runCatching { url.toHttpUrlOrNull() }.getOrNull() ?: return ""
        return shared.loadForRequest(httpUrl).joinToString("; ") { "${it.name}=${it.value}" }
    }
}
