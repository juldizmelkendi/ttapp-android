package com.personal.tiktokmp3bot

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
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class FullTrackResult(
    val file: File,
    val sha256: String,
    val source: String,
    val durationSec: Int,
    val bitrate: Int,
)

/**
 * v1.1 Full-track pipeline: after recognition, find the COMPLETE song on MP3 sources
 * (Zaycev JSON API verified end-to-end; Musify/Hitmo best-effort HTML with graceful fallback).
 * Candidates are verified against the recognized artist/title and the official iTunes duration.
 */
object FullTrackFinder {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val MAX_BYTES = 60L * 1024L * 1024L
    private const val MIN_BYTES = 100_000L
    private const val DURATION_TOLERANCE_SEC = 6

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private data class Candidate(
        val id: String,
        val artist: String,
        val title: String,
        val durationSec: Int,
        val bitrate: Int,
        val downloadEnabled: Boolean,
    )

    private class Provider(
        val name: String,
        val search: (String, String) -> List<Candidate>,
        val download: (Candidate) -> Pair<File, String>?,
    )

    fun findAndDownload(
        ctx: Context,
        artist: String,
        title: String,
        officialDurationSec: Int,
        jobId: String,
    ): FullTrackResult? {
        if (title.isBlank()) return null
        val providers = listOf(
            Provider("zaycev", ::searchZaycev) { c -> downloadZaycev(ctx, c, jobId) },
            Provider("musify", ::searchMusify) { c -> downloadGeneric(ctx, "musify", c, jobId) },
            Provider("hitmo", ::searchHitmo) { c -> downloadGeneric(ctx, "hitmo", c, jobId) },
        )
        for (p in providers) {
            val candidates = runCatching { p.search(artist, title) }
                .onFailure { BotState.log("[#$jobId] Full: ${p.name} недоступен: ${it.message?.take(60)}") }
                .getOrDefault(emptyList())
            val good = candidates
                .filter { it.downloadEnabled && matches(it, artist, title, officialDurationSec) }
                .sortedWith(compareByDescending<Candidate> { it.bitrate }.thenByDescending { it.durationSec })
            for (c in good.take(2)) {
                val dl = runCatching { p.download(c) }
                    .onFailure { BotState.log("[#$jobId] Full: ${p.name} скачивание не удалось: ${it.message?.take(60)}") }
                    .getOrNull() ?: continue
                BotState.log("[#$jobId] Full: найден ${c.artist} — ${c.title} (${p.name}, ${c.bitrate}kbps)")
                return FullTrackResult(dl.first, dl.second, p.name, c.durationSec, c.bitrate)
            }
        }
        return null
    }

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-zа-яё0-9]+"), " ").trim()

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
        val artistOk = qa.isEmpty() || ca.isEmpty() || ca.contains(qa) || qa.contains(ca) ||
            qa.split(" ").filter { it.length > 2 }.any { ca.contains(it) }
        if (!artistOk) return false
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
            val enc = URLEncoder.encode(q, "UTF-8")
            val req = Request.Builder()
                .url("https://zaycev.net/api/external/pages/search/tracks?q=$enc&page=1&limit=12")
                .header("User-Agent", UA)
                .header("Accept", "application/json")
                .header("Referer", "https://zaycev.net/")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val root = JSONObject(resp.body?.string() ?: "{}")
                val ids = root.optJSONArray("trackIds") ?: return@use
                val info = root.optJSONObject("tracksInfo") ?: return@use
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
            if (!resp.isSuccessful) return null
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
        val dlReq = Request.Builder()
            .url("https://zaycev.net/api/external/track/download/$hash")
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .header("Referer", "https://zaycev.net/")
            .get()
            .build()
        val cdnUrl = http.newCall(dlReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            (resp.body?.string() ?: "").trim()
        }
        if (!cdnUrl.startsWith("http")) return null
        return downloadToTemp(ctx, cdnUrl, jobId, "zaycev")
    }

    // ── Musify / Hitmo: best-effort HTML (anti-bot may block; graceful fallback) ──

    private fun searchMusify(artist: String, title: String): List<Candidate> =
        searchHtml(
            "https://musify.club/search?text=" + URLEncoder.encode("$artist $title".trim(), "UTF-8"),
            Regex("""href="(/track/(\d+)[^"]*)"[^>]*>([^<]{2,120})</a>"""),
        )

    private fun searchHitmo(artist: String, title: String): List<Candidate> =
        searchHtml(
            "https://hitmo.me/search?q=" + URLEncoder.encode("$artist $title".trim(), "UTF-8"),
            Regex("""href="(/(?:song|track)/(\d+)[^"]*)"[^>]*>([^<]{2,120})</a>"""),
        )

    private fun searchHtml(url: String, anchorRe: Regex): List<Candidate> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
            .get()
            .build()
        val html = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
        val out = mutableListOf<Candidate>()
        val seen = HashSet<String>()
        for (m in anchorRe.findAll(html)) {
            val id = m.groupValues[2]
            if (!seen.add(id)) continue
            val name = m.groupValues[3]
                .replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"")
                .trim()
            val parts = name.split(" - ", limit = 2)
            val (a, t) = if (parts.size == 2) parts[0].trim() to parts[1].trim() else "" to name
            if (t.isBlank()) continue
            out.add(Candidate(id, a, t, 0, 0, true))
        }
        return out
    }

    private fun downloadGeneric(ctx: Context, source: String, c: Candidate, jobId: String): Pair<File, String>? {
        val patterns = when (source) {
            "musify" -> listOf(
                "https://musify.club/track/dl/${c.id}",
                "https://musify.club/track/download/${c.id}",
            )
            else -> listOf(
                "https://hitmo.me/song/dl/${c.id}",
                "https://hitmo.me/track/dl/${c.id}",
            )
        }
        for (url in patterns) {
            val res = runCatching { downloadToTemp(ctx, url, jobId, source) }.getOrNull()
            if (res != null) return res
        }
        return null
    }

    private fun downloadToTemp(ctx: Context, url: String, jobId: String, source: String): Pair<File, String>? {
        val dir = File(ctx.cacheDir, "full").apply { mkdirs() }
        val tmp = File(dir, "full_${jobId}_$source.mp3")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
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
            if (!looksLikeMp3(tmp)) {
                tmp.delete()
                return null
            }
            return tmp to md.digest().joinToString("") { "%02x".format(it) }
        }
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
