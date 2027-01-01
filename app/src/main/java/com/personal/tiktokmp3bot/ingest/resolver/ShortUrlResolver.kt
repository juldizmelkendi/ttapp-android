package com.personal.tiktokmp3bot.ingest.resolver

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections
import java.util.Locale

/**
 * v1.9.2: раскрытие сокращённых ссылок TikTok (vt./vm., /t/CODE/) в канонический URL.
 * Вынесен из BotEngine (альманах §15, ingest/resolver). Поведение 1:1.
 */
object ShortUrlResolver {
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val shortPathRegex = Regex("^[a-z0-9]{6,12}/?$")
    private val cache = Collections.synchronizedMap(HashMap<String, String>())

    fun isShortTikTokUrl(url: String): Boolean {
        val clean = url.trim()
        val afterScheme = clean.substringAfter("://", clean).lowercase(Locale.US)
        val host = afterScheme.substringBefore('/')
        val path = afterScheme.substringAfter('/', "")
        return host.startsWith("vt.") ||
            host.startsWith("vm.") ||
            path.startsWith("t/") ||
            shortPathRegex.matches(path)
    }

    fun normalizeResolvedUrl(raw: String): String =
        raw.substringBefore('?').trimEnd('/')

    fun clearCacheForTest() {
        cache.clear()
    }

    fun resolve(
        client: OkHttpClient,
        url: String,
        pace: () -> Unit = {},
        onResolved: (String) -> Unit = {},
    ): String {
        val clean = url.trim()
        cache[clean]?.let { return it }
        if (!isShortTikTokUrl(clean)) return clean
        val resolved = runCatching {
            pace()
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", USER_AGENT)
                .head()
                .build()
            client.newCall(req).execute().use { resp ->
                normalizeResolvedUrl(resp.request.url.toString())
            }
        }.getOrNull()
        if (!resolved.isNullOrBlank() && resolved.contains("/video/") && resolved != clean) {
            cache[clean] = resolved
            onResolved(resolved)
            return resolved
        }
        return clean
    }
}
