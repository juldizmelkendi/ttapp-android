package com.personal.tiktokmp3bot.network

import com.personal.tiktokmp3bot.*
import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class FullTrackResult(
    val file: File,
    val sha256: String,
    val source: String,
    val durationSec: Int,
    val bitrate: Int,
    val attempts: String = "",
)

data class FullTrackOutcome(
    val result: FullTrackResult?,
    val attempts: String,
)

/**
 * v1.4 Full-track pipeline: parallel search across sources, per-source status,
 * verification by artist/title, remix filter and official iTunes duration.
 * Sources: zaycev, soundcloud, archive, musify, piped (YouTube), cobalt (YouTube via cobalt).
 */
object FullTrackFinder {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MAX_BYTES = 60L * 1024L * 1024L
    private const val MIN_BYTES = 100_000L
    private const val DURATION_TOLERANCE_SEC = 6
    private const val SEARCH_TIMEOUT_SEC = 25L
    private const val DOWNLOAD_TIMEOUT_SEC = 45L
    private val SOURCE_ORDER = listOf("zaycev", "soundcloud", "archive", "musify", "piped", "invidious", "cobalt")

    // Public Piped API instances (YouTube): each is tried in order until one answers.
    private val PIPED_INSTANCES = listOf(
        "https://api.piped.private.coffee",
        "https://pipedapi.ducks.party",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.reallyaweso.me",
        "https://pipedapi.leptons.xyz",
    )

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var scClientIdCache = ""

    class HttpError(val code: Int, message: String) : RuntimeException(message)

    private data class Candidate(
        val id: String,
        val artist: String,
        val title: String,
        val durationSec: Int,
        val bitrate: Int,
        val downloadEnabled: Boolean,
        val url: String = "",
        val extra: String = "",
        val yt: Boolean = false,
    )

    private data class SearchOutcome(
        val source: String,
        val status: String,
        val candidates: List<Candidate>,
    )

    fun findAndDownload(
        ctx: Context,
        artist: String,
        title: String,
        officialDurationSec: Int,
        jobId: String,
        cobaltApiUrl: String = "",
        cobaltApiKey: String = "",
        invidiousApiUrl: String = "",
    ): FullTrackOutcome {
        if (title.isBlank()) return FullTrackOutcome(null, "")
        val cobaltReady = cobaltApiUrl.isNotBlank()

        // Phase 1: search all sources in parallel
        val pool = Executors.newFixedThreadPool(SOURCE_ORDER.size)
        val futures = SOURCE_ORDER.map { src ->
            src to pool.submit(Callable {
                if (src == "cobalt" && !cobaltReady) {
                    return@Callable SearchOutcome(src, "skip", emptyList())
                }
                try {
                    val all = searchProvider(src, artist, title, officialDurationSec, cobaltApiUrl, cobaltApiKey, invidiousApiUrl)
                    val good = all
                        .filter { it.downloadEnabled && matches(it, artist, title, officialDurationSec) }
                        .sortedWith(compareByDescending<Candidate> { it.bitrate }.thenByDescending { it.durationSec })
                    SearchOutcome(src, if (good.isEmpty()) "absent" else "found", good)
                } catch (e: Throwable) {
                    val st = statusOf(e)
                    BotState.log("[#$jobId] Full: $src — $st (${e.message?.take(80)})")
                    SearchOutcome(src, st, emptyList())
                }
            })
        }
        val outcomes = futures.map { (src, f) ->
            try {
                f.get(SEARCH_TIMEOUT_SEC, TimeUnit.SECONDS)
            } catch (e: Throwable) {
                f.cancel(true)
                SearchOutcome(src, "timeout", emptyList())
            }
        }
        pool.shutdownNow()

        // Phase 2: download from sources that found candidates, by priority order
        val statusBySource = LinkedHashMap<String, String>()
        outcomes.forEach { statusBySource[it.source] = it.status }

        var chosen: FullTrackResult? = null
        for (src in SOURCE_ORDER) {
            val outcome = outcomes.firstOrNull { it.source == src } ?: continue
            if (outcome.status != "found") continue
            var done = false
            for (c in outcome.candidates.take(2)) {
                val dl = try {
                    downloadProvider(src, ctx, c, jobId, cobaltApiUrl, cobaltApiKey, invidiousApiUrl)
                } catch (e: Throwable) {
                    statusBySource[src] = statusOf(e)
                    BotState.log("[#$jobId] Full: $src скачивание не удалось: ${e.message?.take(80)}")
                    null
                }
                if (dl != null) {
                    statusBySource[src] = "ok"
                    chosen = FullTrackResult(dl.first, dl.second, src, c.durationSec, c.bitrate)
                    BotState.log("[#$jobId] Full: найден ${c.artist} — ${c.title} ($src, ${c.bitrate}kbps)")
                    done = true
                    break
                }
            }
            if (done) break
        }

        val attempts = SOURCE_ORDER.joinToString(";") { "$it:${statusBySource[it] ?: "skip"}" }
        BotState.log("[#$jobId] Full источники: $attempts")
        return FullTrackOutcome(chosen, attempts)
    }

    private fun statusOf(e: Throwable): String = when {
        e is HttpError && (e.code == 401 || e.code == 403 || e.code == 429) -> "blocked"
        e is HttpError -> "error"
        else -> "error"
    }

    private fun searchProvider(
        source: String,
        artist: String,
        title: String,
        officialSec: Int,
        cobaltApiUrl: String,
        cobaltApiKey: String,
        invidiousApiUrl: String = "",
    ): List<Candidate> = when (source) {
        "zaycev" -> searchZaycev(artist, title)
        "musify" -> searchMusify(artist, title)
        "soundcloud" -> searchSoundcloud(artist, title)
        "archive" -> searchArchive(artist, title)
        "piped" -> searchPiped(artist, title)
        "invidious" -> searchInvidious(artist, title, invidiousApiUrl)
        "cobalt" -> searchYouTube(artist, title)
        else -> emptyList()
    }

    private fun downloadProvider(
        source: String,
        ctx: Context,
        c: Candidate,
        jobId: String,
        cobaltApiUrl: String,
        cobaltApiKey: String,
        invidiousApiUrl: String = "",
    ): Pair<File, String>? = when (source) {
        "zaycev" -> downloadZaycev(ctx, c, jobId)
        "musify" -> downloadWithCobaltFallback(ctx, c, jobId, cobaltApiUrl, cobaltApiKey) {
            downloadMusify(ctx, c, jobId)
        }
        "soundcloud" -> downloadWithCobaltFallback(ctx, c, jobId, cobaltApiUrl, cobaltApiKey) {
            downloadSoundcloud(ctx, c, jobId)
        }
        "archive" -> downloadToTemp(ctx, c.url, jobId, "archive")
        "piped" -> downloadWithCobaltFallback(ctx, c, jobId, cobaltApiUrl, cobaltApiKey) {
            downloadPiped(ctx, c, jobId)
        }
        "invidious" -> downloadInvidious(ctx, c, jobId, invidiousApiUrl)
        "cobalt" -> downloadCobalt(ctx, c, jobId, cobaltApiUrl, cobaltApiKey)
        else -> null
    }

    /** v1.6.0: SoundCloud и Piped часто не отдают прямой поток — пробуем скачать через Cobalt по ссылке кандидата. */
    private fun downloadWithCobaltFallback(
        ctx: Context,
        c: Candidate,
        jobId: String,
        cobaltApiUrl: String,
        cobaltApiKey: String,
        primary: () -> Pair<File, String>?,
    ): Pair<File, String>? {
        val direct = try {
            primary()
        } catch (e: Throwable) {
            if (cobaltApiUrl.isBlank()) throw e
            BotState.log("[#$jobId] Full: прямое скачивание не удалось (${e.message?.take(60)}), пробую cobalt")
            null
        }
        if (direct != null) return direct
        if (cobaltApiUrl.isBlank()) return null
        val srcUrl = when {
            c.url.startsWith("http") -> c.url
            c.yt -> "https://www.youtube.com/watch?v=${c.id}"
            else -> return null
        }
        return downloadCobalt(ctx, c.copy(url = srcUrl), jobId, cobaltApiUrl, cobaltApiKey)
    }

    // ── Shared helpers ───────────────────────────────────────────────────────

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun getText(url: String, ua: String = UA, extraHeaders: Map<String, String> = emptyMap()): String {
        val rb = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
        extraHeaders.forEach { (k, v) -> rb.header(k, v) }
        http.newCall(rb.get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpError(resp.code, "HTTP ${resp.code}")
            return resp.body?.string() ?: ""
        }
    }

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-zа-яёіїєґ0-9]+"), " ").trim()

    private fun parseDur(s: String): Int {
        val parts = s.trim().split(":").map { it.toIntOrNull() ?: 0 }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    private fun remixish(s: String): Boolean {
        val l = s.lowercase(Locale.US)
        return listOf(
            "speed version", "speed up", "sped up", "slowed", "reverb", "8d", "bass boosted",
            "рингтон", "ringtone", "remix", "ремикс", "дпс", "acoustic", "акустик",
            "live", "лайв", "cover", "кавер", "instrumental", "минус", "karaoke", "караоке",
        ).any { l.contains(it) }
    }

    private fun matches(c: Candidate, artist: String, title: String, officialSec: Int): Boolean {
        val ct = norm(c.title)
        val ca = norm(c.artist)
        val qt = norm(title)
        val qa = norm(artist)
        if (ct.isEmpty() || qt.isEmpty()) return false
        val titleOk = ct == qt || ct.contains(qt) || qt.contains(ct)
        if (!titleOk) return false
        if (!c.yt) {
            val artistOk = qa.isEmpty() || ca.isEmpty() || ca.contains(qa) || qa.contains(ca) ||
                qa.split(" ").filter { it.length > 2 }.any { ca.contains(it) } ||
                qt.split(" ").filter { it.length > 2 }.any { ca.contains(it) }
            if (!artistOk) return false
        }
        if (remixish(c.title) && !remixish(title)) return false
        if (officialSec > 0 && c.durationSec > 0 && abs(c.durationSec - officialSec) > DURATION_TOLERANCE_SEC) return false
        return true
    }

    // ── Zaycev: verified JSON API chain ──────────────────────────────────────
    // 1) GET /api/external/pages/search/tracks?q=&page=&limit=  -> trackIds + tracksInfo
    // 2) POST /api/external/track/filezmeta {trackIds,subscription:false} -> download hash
    // 3) GET /api/external/track/download/{hash} -> plain-text CDN URL (302 -> audio/mpeg)

    private fun searchZaycev(artist: String, title: String): List<Candidate> {
        val out = mutableListOf<Candidate>()
        for (q in listOf("$artist $title".trim(), title)) {
            if (q.isBlank()) continue
            val raw = getText(
                "https://zaycev.net/api/external/pages/search/tracks?q=${encode(q)}&page=1&limit=12",
                extraHeaders = mapOf("Accept" to "application/json", "Referer" to "https://zaycev.net/"),
            )
            val root = JSONObject(raw)
            val ids = root.optJSONArray("trackIds") ?: continue
            val info = root.optJSONObject("tracksInfo") ?: continue
            for (i in 0 until ids.length()) {
                val id = ids.optLong(i).toString()
                val t = info.optJSONObject(id) ?: continue
                out.add(
                    Candidate(
                        id = id,
                        artist = t.optString("artistName"),
                        title = t.optString("track"),
                        durationSec = parseDur(t.optString("duration")),
                        bitrate = t.optInt("bitrate", 0),
                        downloadEnabled = t.optBoolean("downloadEnabled", false),
                    )
                )
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    private fun downloadZaycev(ctx: Context, c: Candidate, jobId: String): Pair<File, String>? {
        val trackId = c.id.toLongOrNull() ?: return null
        val metaBody = JSONObject()
            .put("trackIds", JSONArray().put(trackId))
            .put("subscription", false)
        val metaReq = Request.Builder()
            .url("https://zaycev.net/api/external/track/filezmeta")
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .header("Referer", "https://zaycev.net/")
            .post(metaBody.toString().toRequestBody(jsonType))
            .build()
        val hash = http.newCall(metaReq).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpError(resp.code, "HTTP ${resp.code}")
            val arr = JSONObject(resp.body?.string() ?: "{}").optJSONArray("tracks") ?: return null
            var h = ""
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optLong("id") == trackId) {
                    h = o.optString("download")
                    break
                }
            }
            h
        }
        if (hash.isBlank()) return null
        val cdnUrl = getText(
            "https://zaycev.net/api/external/track/download/$hash",
            extraHeaders = mapOf("Accept" to "application/json", "Referer" to "https://zaycev.net/"),
        ).trim()
        if (!cdnUrl.startsWith("http")) return null
        return downloadToTemp(ctx, cdnUrl, jobId, "zaycev")
    }

    // ── Musify: HTML search (searchText=) + direct /track/dl/{id}/{slug}.mp3 ──

    private fun searchMusify(artist: String, title: String): List<Candidate> {
        val url = "https://musify.club/search?searchText=" + encode("$artist $title".trim())
        val html = getText(
            url,
            ua = BROWSER_UA,
            extraHeaders = mapOf("Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"),
        )
        val out = mutableListOf<Candidate>()
        val seen = HashSet<String>()
        // Main results list: <a itemprop="url" href="/track/{slug}-{id}">Title</a> ... tracklist__artist data-duration="MM:SS"> <a>Artist</a>
        val rowRe = Regex("""<a itemprop="url" href="/track/([a-z0-9-]+)-(\d+)"[^>]*>([^<]+)</a>[\s\S]{0,300}?tracklist__artist" data-duration="([0-9:]+)">\s*<a[^>]*>([^<]*)</a>""")
        for (m in rowRe.findAll(html)) {
            val slug = m.groupValues[1]
            val id = m.groupValues[2]
            if (!seen.add(id)) continue
            val t = unescapeHtml(m.groupValues[3]).trim()
            if (t.isBlank()) continue
            val a = unescapeHtml(m.groupValues[5]).trim()
            out.add(
                Candidate(
                    id = id,
                    artist = a,
                    title = t,
                    durationSec = parseDur(m.groupValues[4]),
                    bitrate = 0,
                    downloadEnabled = true,
                    url = "https://musify.club/track/$slug-$id",
                    extra = slug,
                )
            )
        }
        val cardRe = Regex("""<a\b[^>]*?href="/track/([a-z0-9-]+)-(\d+)"[^>]*>([\s\S]{0,1500}?)</a>""")
        val titleRe = Regex("""text-text-primary truncate">\s*([^<]+?)\s*<""")
        val mutedRe = Regex("""block text-xs text-text-muted truncate">\s*([^<]+?)\s*<""")
        for (m in cardRe.findAll(html)) {
            val slug = m.groupValues[1]
            val id = m.groupValues[2]
            if (!seen.add(id)) continue
            val tag = m.value.substringBefore('>')
            val attrTitle = Regex("""\btitle="([^"]+)"""").find(tag)?.groupValues?.get(1) ?: ""
            val inner = m.groupValues[3]
            val t = unescapeHtml(titleRe.find(inner)?.groupValues?.get(1)?.trim().orEmpty())
                .ifBlank { unescapeHtml(attrTitle).trim() }
            if (t.isBlank()) continue
            val muted = mutedRe.findAll(inner).map { it.groupValues[1].trim() }.toList()
            val a = unescapeHtml(muted.getOrNull(1) ?: "").trim()
            out.add(
                Candidate(
                    id = id,
                    artist = a,
                    title = t,
                    durationSec = 0,
                    bitrate = 0,
                    downloadEnabled = true,
                    url = "https://musify.club/track/$slug-$id",
                    extra = slug,
                )
            )
        }
        return out
    }

    private fun unescapeHtml(s: String): String = s
        .replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")

    private fun downloadMusify(ctx: Context, c: Candidate, jobId: String): Pair<File, String>? {
        val patterns = mutableListOf<String>()
        if (c.extra.isNotBlank()) {
            patterns.add("https://musify.club/track/dl/${c.id}/${encode(c.extra)}.mp3")
        }
        patterns.add("https://musify.club/track/dl/${c.id}")
        for (url in patterns) {
            val res = runCatching {
                downloadToTemp(ctx, url, jobId, "musify", mapOf("Referer" to "https://musify.club/"))
            }.getOrNull()
            if (res != null) return res
        }
        return null
    }

    // ── SoundCloud: public client_id from web JS assets, no account needed ──

    private fun soundcloudClientId(): String {
        val cached = scClientIdCache
        if (cached.isNotBlank()) return cached
        // Desktop UA: the mobile page (m.soundcloud.com) has no a-v2 assets with client_id
        val html = getText("https://soundcloud.com/", ua = BROWSER_UA)
        val scripts = Regex("""https://(?:a-v2|m)\.sndcdn\.com/assets/[^"'\s]+\.js""")
            .findAll(html).map { it.value }.distinct().take(20).toList()
        for (s in scripts) {
            val js = runCatching { getText(s) }.getOrNull() ?: continue
            val m = Regex("client_id\\s*[:=]\\s*\"([A-Za-z0-9]{32})\"").find(js)
            if (m != null) {
                scClientIdCache = m.groupValues[1]
                return scClientIdCache
            }
        }
        throw RuntimeException("soundcloud: client_id не найден")
    }

    private fun searchSoundcloud(artist: String, title: String): List<Candidate> {
        val cid = soundcloudClientId()
        val q = encode("$artist $title".trim())
        val raw = getText(
            "https://api-v2.soundcloud.com/search/tracks?q=$q&client_id=$cid&limit=10",
            extraHeaders = mapOf("Accept" to "application/json"),
        )
        val arr = JSONObject(raw).optJSONArray("collection") ?: return emptyList()
        val out = mutableListOf<Candidate>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val permalink = t.optString("permalink_url")
            if (permalink.isBlank()) continue
            val transcodings = t.optJSONObject("media")?.optJSONArray("transcodings") ?: continue
            var streamApi = ""
            for (j in 0 until transcodings.length()) {
                val tr = transcodings.optJSONObject(j) ?: continue
                val fmt = tr.optJSONObject("format")
                val proto = fmt?.optString("protocol") ?: ""
                val mime = fmt?.optString("mime_type") ?: ""
                if (proto == "progressive" && mime.startsWith("audio/mpeg")) {
                    streamApi = tr.optString("url")
                    if (streamApi.isNotBlank()) break
                }
            }
            if (streamApi.isBlank()) continue
            val user = t.optJSONObject("user")
            out.add(
                Candidate(
                    id = permalink,
                    artist = user?.optString("username") ?: "",
                    title = t.optString("title"),
                    durationSec = (t.optLong("duration", 0L) / 1000L).toInt(),
                    bitrate = 0,
                    downloadEnabled = true,
                    url = permalink,
                    extra = streamApi,
                )
            )
        }
        return out
    }

    private fun downloadSoundcloud(ctx: Context, c: Candidate, jobId: String): Pair<File, String>? {
        val cid = soundcloudClientId()
        val sep = if (c.extra.contains("?")) "&" else "?"
        val raw = getText(
            "${c.extra}${sep}client_id=$cid",
            extraHeaders = mapOf("Accept" to "application/json"),
        )
        val streamUrl = JSONObject(raw).optString("url")
        if (streamUrl.isBlank()) return null
        return downloadToTemp(ctx, streamUrl, jobId, "soundcloud", mapOf("Accept" to "audio/mpeg,*/*"))
    }

    // ── Internet Archive: open API, no token ────────────────────────────────

    private fun searchArchive(artist: String, title: String): List<Candidate> {
        val q = encode("$artist $title".trim())
        val raw = getText(
            "https://archive.org/advancedsearch.php?q=$q&fl%5B%5D=identifier&rows=8&output=json",
            extraHeaders = mapOf("Accept" to "application/json"),
        )
        val docs = JSONObject(raw).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        val out = mutableListOf<Candidate>()
        for (i in 0 until minOf(docs.length(), 5)) {
            val id = docs.optJSONObject(i)?.optString("identifier") ?: continue
            if (id.isBlank()) continue
            val meta = runCatching {
                JSONObject(getText("https://archive.org/metadata/$id", extraHeaders = mapOf("Accept" to "application/json")))
            }.getOrNull() ?: continue
            val md = meta.optJSONObject("metadata")
            val creator = when (val cr = md?.opt("creator")) {
                is JSONArray -> cr.optString(0)
                is String -> cr
                else -> ""
            }
            val files = meta.optJSONArray("files") ?: continue
            var taken = 0
            for (j in 0 until files.length()) {
                if (taken >= 2) break
                val f = files.optJSONObject(j) ?: continue
                val name = f.optString("name")
                if (!name.lowercase(Locale.US).endsWith(".mp3")) continue
                val fTitle = f.optString("title").ifBlank { name.substringBeforeLast('.').replace('_', ' ') }
                val dur = f.optString("length").substringBefore('.').toIntOrNull() ?: 0
                val encName = encode(name)
                out.add(
                    Candidate(
                        id = "$id/$name",
                        artist = creator,
                        title = fTitle,
                        durationSec = dur,
                        bitrate = f.optInt("bitrate", 0),
                        downloadEnabled = true,
                        url = "https://archive.org/download/$id/$encName",
                    )
                )
                taken++
            }
        }
        return out
    }

    // ── Piped (YouTube): public API instances, audio stream without transcoding ──

    private fun searchPiped(artist: String, title: String): List<Candidate> {
        val q = encode("$artist $title".trim())
        var lastErr = ""
        for (base in PIPED_INSTANCES) {
            try {
                val raw = getText(
                    "$base/search?q=$q&filter=videos",
                    ua = BROWSER_UA,
                    extraHeaders = mapOf("Accept" to "application/json"),
                )
                val items = JSONObject(raw).optJSONArray("items") ?: continue
                val out = mutableListOf<Candidate>()
                for (i in 0 until items.length()) {
                    val it = items.optJSONObject(i) ?: continue
                    val url = it.optString("url")
                    val vid = Regex("""[?&]v=([A-Za-z0-9_-]{11})""").find(url)?.groupValues?.get(1) ?: continue
                    val t = it.optString("title").trim()
                    if (t.isBlank()) continue
                    out.add(
                        Candidate(
                            id = vid,
                            artist = it.optString("uploaderName"),
                            title = t,
                            durationSec = it.optInt("duration", 0),
                            bitrate = 0,
                            downloadEnabled = true,
                            url = "https://www.youtube.com/watch?v=$vid",
                            extra = base,
                            yt = true,
                        )
                    )
                }
                if (out.isNotEmpty()) return out
            } catch (e: Throwable) {
                lastErr = e.message?.take(60) ?: e.javaClass.simpleName
            }
        }
        if (lastErr.isNotBlank()) throw RuntimeException("piped: недоступен ($lastErr)")
        return emptyList()
    }

    private fun downloadPiped(ctx: Context, c: Candidate, jobId: String): Pair<File, String>? {
        val bases = (listOf(c.extra) + PIPED_INSTANCES).filter { it.isNotBlank() }.distinct()
        var lastErr: Throwable? = null
        for (base in bases) {
            try {
                val raw = getText(
                    "$base/streams/${c.id}",
                    ua = BROWSER_UA,
                    extraHeaders = mapOf("Accept" to "application/json"),
                )
                val root = JSONObject(raw)
                if (root.optString("error").isNotBlank()) {
                    lastErr = RuntimeException("piped: ${root.optString("error").take(60)}")
                    continue
                }
                val streams = root.optJSONArray("audioStreams") ?: continue
                var best: JSONObject? = null
                var bestScore = -1
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    val u = s.optString("url")
                    if (u.isBlank()) continue
                    val mime = s.optString("mimeType").lowercase(Locale.US)
                    val br = s.optInt("bitrate", 0)
                    val kindScore = when {
                        mime.contains("audio/mp4") -> 2
                        mime.contains("audio/webm") -> 1
                        else -> 0
                    }
                    val score = kindScore * 1_000_000 + br
                    if (score > bestScore) {
                        bestScore = score
                        best = s
                    }
                }
                val url = best?.optString("url").orEmpty()
                if (url.isBlank()) continue
                val mime = best?.optString("mimeType") ?: ""
                val headers = mapOf(
                    "Accept" to "*/*",
                    "Origin" to "https://www.youtube.com",
                )
                val res = runCatching {
                    downloadToTemp(ctx, url, jobId, "piped", headers, acceptAnyAudio = true)
                }.getOrNull()
                if (res != null) {
                    BotState.log("[#" + jobId + "] Piped: скачано аудио YouTube (" + mime + ")")
                    return res
                }
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        if (lastErr != null) throw lastErr
        return null
    }

    // ── Invidious (YouTube frontend): REST search + adaptive audio ───────────

    private fun searchInvidious(artist: String, title: String, baseUrl: String): List<Candidate> {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank()) return emptyList()
        val q = encode("$artist $title".trim())
        val raw = getText(
            "$base/api/v1/search?q=$q&type=video",
            ua = BROWSER_UA,
            extraHeaders = mapOf("Accept" to "application/json"),
        )
        val arr = if (raw.trim().startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("items") ?: JSONArray()
        val out = mutableListOf<Candidate>()
        for (i in 0 until minOf(arr.length(), 8)) {
            val it = arr.optJSONObject(i) ?: continue
            val vid = it.optString("videoId").ifBlank { it.optString("id") }
            if (vid.isBlank()) continue
            val t = it.optString("title").trim()
            if (t.isBlank()) continue
            val author = it.optString("author").ifBlank { it.optString("uploader") }
            val dur = it.optInt("lengthSeconds", it.optInt("duration", 0))
            out.add(
                Candidate(
                    id = vid,
                    artist = author,
                    title = t,
                    durationSec = dur,
                    bitrate = 0,
                    downloadEnabled = true,
                    url = "https://www.youtube.com/watch?v=$vid",
                    yt = true,
                )
            )
        }
        return out
    }

    private fun downloadInvidious(ctx: Context, c: Candidate, jobId: String, baseUrl: String): Pair<File, String>? {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank()) return null
        val raw = getText(
            "$base/api/v1/videos/${c.id}",
            ua = BROWSER_UA,
            extraHeaders = mapOf("Accept" to "application/json"),
        )
        val root = JSONObject(raw)
        val formats = root.optJSONArray("adaptiveFormats")
            ?: root.optJSONArray("formatStreams")
            ?: return null
        var bestUrl = ""
        var bestBitrate = -1
        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            val mime = (f.optString("type").ifBlank { f.optString("mimeType") }).lowercase(Locale.US)
            if (!mime.startsWith("audio/")) continue
            val u = f.optString("url")
            if (u.isBlank()) continue
            val br = f.optInt("bitrate", 0)
            if (br > bestBitrate) {
                bestBitrate = br
                bestUrl = u
            }
        }
        if (bestUrl.isBlank()) return null
        return downloadToTemp(ctx, bestUrl, jobId, "invidious", mapOf("Accept" to "*/*"), acceptAnyAudio = true)
    }

    // ── Cobalt (YouTube → MP3) + YouTube search scrape ──────────────────────

    private fun searchYouTube(artist: String, title: String): List<Candidate> {
        val q = encode("$artist $title".trim())
        val html = getText("https://www.youtube.com/results?search_query=$q", ua = BROWSER_UA)
        val chunks = html.split("\"videoRenderer\":{").drop(1).take(8)
        val out = mutableListOf<Candidate>()
        for (chunk in chunks) {
            val vid = Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(chunk)?.groupValues?.get(1) ?: continue
            val titleM = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(chunk)
            val vTitle = unescapeJson(titleM?.groupValues?.get(1) ?: "").trim()
            if (vTitle.isBlank()) continue
            val durM = Regex("\"lengthText\":\\{.*?\"simpleText\":\"([0-9:]+)\"").find(chunk)
            val dur = durM?.let { parseDur(it.groupValues[1]) } ?: 0
            val ownerM = Regex("\"ownerText\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(chunk)
            val owner = unescapeJson(ownerM?.groupValues?.get(1) ?: "").trim()
            out.add(
                Candidate(
                    id = vid,
                    artist = owner,
                    title = vTitle,
                    durationSec = dur,
                    bitrate = 0,
                    downloadEnabled = true,
                    url = "https://www.youtube.com/watch?v=$vid",
                    yt = true,
                )
            )
        }
        return out
    }

    private fun downloadCobalt(ctx: Context, c: Candidate, jobId: String, apiUrl: String, apiKey: String): Pair<File, String>? {
        if (apiUrl.isBlank()) return null
        val base = apiUrl.trim().trimEnd('/') + "/"
        val body = JSONObject()
            .put("url", c.url)
            .put("downloadMode", "audio")
            .put("audioFormat", "mp3")
            .put("audioBitrate", "320")
        val rb = Request.Builder()
            .url(base)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("User-Agent", BROWSER_UA)
        if (apiKey.isNotBlank()) rb.header("Authorization", "Api-Key ${apiKey.trim()}")
        val req = rb.post(body.toString().toRequestBody(jsonType)).build()
        val dlUrl = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpError(resp.code, "cobalt HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string() ?: "{}")
            val st = root.optString("status")
            if (st == "error") {
                val code = root.optJSONObject("error")?.optString("code") ?: "error"
                throw RuntimeException("cobalt: $code")
            }
            root.optString("url")
        }
        if (dlUrl.isBlank()) throw RuntimeException("cobalt: пустой ответ")
        return downloadToTemp(ctx, dlUrl, jobId, "cobalt", mapOf("Accept" to "*/*"))
            ?: throw RuntimeException("cobalt: файл не скачался")
    }

    private fun unescapeJson(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                when (n) {
                    'u' -> {
                        if (i + 6 <= s.length) {
                            val code = s.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(n)
                        i += 2
                    }
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    else -> { sb.append(n); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun downloadToTemp(
        ctx: Context,
        url: String,
        jobId: String,
        source: String,
        headers: Map<String, String> = emptyMap(),
        acceptAnyAudio: Boolean = false,
    ): Pair<File, String>? {
        val dir = File(ctx.cacheDir, "full").apply { mkdirs() }
        val tmp = File(dir, "full_${jobId}_$source.mp3")
        val rb = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
        headers.forEach { (k, v) -> rb.header(k, v) }
        http.newCall(rb.get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpError(resp.code, "HTTP ${resp.code}")
            val body = resp.body ?: return null
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            body.byteStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_BYTES) {
                            tmp.delete()
                            return null
                        }
                        md.update(buf, 0, n)
                        output.write(buf, 0, n)
                    }
                }
            }
            if (total < MIN_BYTES) {
                tmp.delete()
                return null
            }
            if (!looksLikeMp3(tmp) && !(acceptAnyAudio && looksLikeAudio(tmp))) {
                tmp.delete()
                return null
            }
            return tmp to md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    private fun looksLikeAudio(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { input ->
                val head = ByteArray(4)
                val n = input.read(head)
                if (n < 4) return false
                // M4A/MP4: "....ftyp"
                if (head[0] == 0.toByte() && head[1] == 0.toByte() && head[2] == 0.toByte() && head[3] == 'f'.code.toByte()) return true
                // WebM/Matroska: EBML header 0x1A45DFA3
                if ((head[0].toInt() and 0xFF) == 0x1A && (head[1].toInt() and 0xFF) == 0x45 && (head[2].toInt() and 0xFF) == 0xDF && (head[3].toInt() and 0xFF) == 0xA3) return true
                (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0
            }
        }.getOrDefault(false)
    }

    private fun looksLikeMp3(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { input ->
                val head = ByteArray(3)
                val n = input.read(head)
                if (n < 3) return false
                if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) return true
                (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0
            }
        }.getOrDefault(false)
    }
}
