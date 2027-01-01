package com.personal.tiktokmp3bot.recognize

import com.personal.tiktokmp3bot.ShazamNative
import com.personal.tiktokmp3bot.TrackRecognition
import com.personal.tiktokmp3bot.core.BotState
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * v1.9.2: движки распознавания (вынесены из BotEngine, альманах §15, recognize).
 * Состояние кулдауна AudD живёт в классе. Поведение 1:1.
 */
class RecognitionEngines(private val client: OkHttpClient) {

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val audioMime = "audio/mpeg".toMediaType()

    // AudD circuit breaker (1 hour cooldown on quota/auth errors)
    @Volatile
    private var auddCooldownUntilMs = 0L

    fun recognizeWithShazamNative(audioBytes: ByteArray, jobId: String): TrackRecognition? {
        if (!ShazamNative.isAvailable()) return null
        val sigUri = ShazamNative.signatureOrNull(audioBytes)
        if (sigUri.isNullOrBlank()) {
            BotState.log("[#$jobId] Shazam JNI: не удалось построить сигнатуру")
            return null
        }

        val uuid1 = UUID.randomUUID().toString().uppercase(Locale.US)
        val uuid2 = UUID.randomUUID().toString().uppercase(Locale.US)
        val payload = JSONObject()
            .put("timezone", "Europe/Kyiv")
            .put("signature", JSONObject().put("uri", sigUri).put("samplems", 12000))
            .put("timestamp", System.currentTimeMillis())
            .put("context", JSONObject())
            .put("geolocation", JSONObject())

        val req = Request.Builder()
            .url("https://amp.shazam.com/discovery/v5/en/US/android/-/tag/$uuid1/$uuid2")
            .header("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 13)")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(jsonType))
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                BotState.log("[#$jobId] Shazam API HTTP ${resp.code}, пробую AudD")
                return null
            }
            val root = JSONObject(resp.body?.string() ?: "{}")
            val track = root.optJSONObject("track") ?: return null
            val title = track.optString("title").trim()
            if (title.isBlank()) return null
            val artist = track.optString("subtitle").trim()
            val shazamUrl = track.optString("url").trim()
            val coverUrl = track.optJSONObject("images")?.optString("coverart")?.trim() ?: ""

            var appleUrl = ""
            var spotifyUrl = ""
            val hub = track.optJSONObject("hub")
            val options = hub?.optJSONArray("options")
            if (options != null) {
                for (i in 0 until options.length()) {
                    val acts = options.getJSONObject(i).optJSONArray("actions") ?: continue
                    for (j in 0 until acts.length()) {
                        val uri = acts.getJSONObject(j).optString("uri")
                        if (uri.startsWith("https://music.apple.com")) {
                            appleUrl = uri
                            break
                        }
                    }
                    if (appleUrl.isNotBlank()) break
                }
            }
            val providers = hub?.optJSONArray("providers")
            if (providers != null) {
                for (i in 0 until providers.length()) {
                    val p = providers.getJSONObject(i)
                    if (p.optString("type").equals("SPOTIFY", ignoreCase = true)) {
                        val acts = p.optJSONArray("actions") ?: continue
                        for (j in 0 until acts.length()) {
                            val uri = acts.getJSONObject(j).optString("uri")
                            if (uri.startsWith("http")) {
                                spotifyUrl = uri
                                break
                            }
                        }
                    }
                }
            }

            var album = ""
            val sections = track.optJSONArray("sections")
            if (sections != null) {
                for (i in 0 until sections.length()) {
                    val sec = sections.getJSONObject(i)
                    if (sec.optString("type") == "SONG") {
                        val meta = sec.optJSONArray("metadata") ?: continue
                        for (j in 0 until meta.length()) {
                            val m = meta.getJSONObject(j)
                            val t = m.optString("title").lowercase(Locale.US)
                            if (t == "album" || t == "альбом") {
                                album = m.optString("text").trim()
                                break
                            }
                        }
                    }
                }
            }

            return TrackRecognition(
                source = "Shazam (Rust JNI)",
                title = title,
                artist = artist,
                album = album,
                shazamUrl = shazamUrl,
                appleUrl = appleUrl,
                spotifyUrl = spotifyUrl,
                coverUrl = coverUrl,
            )
        }
    }

    fun recognizeWithAudd(
        audioBytes: ByteArray,
        fileName: String,
        apiToken: String,
        jobId: String,
    ): TrackRecognition? {
        val now = System.currentTimeMillis()
        if (now < auddCooldownUntilMs) {
            val minsLeft = ((auddCooldownUntilMs - now) / 60000L).coerceAtLeast(1L)
            BotState.log("[#$jobId] AudD на паузе (ещё ~${minsLeft} мин из-за лимита/ключа)")
            return null
        }

        val sampleBytes = if (audioBytes.size > 1_200_000) audioBytes.copyOfRange(0, 1_200_000) else audioBytes

        val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("return", "apple_music,spotify")
            .addFormDataPart("file", fileName, sampleBytes.toRequestBody(audioMime))
        if (apiToken.isNotBlank()) {
            mp.addFormDataPart("api_token", apiToken.trim())
        }

        val req = Request.Builder()
            .url("https://api.audd.io/")
            .post(mp.build())
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string() ?: "{}"
            val root = JSONObject(raw)
            if (root.optString("status") != "success") {
                val errMsg = root.optJSONObject("error")?.optString("error_message")
                    ?: "HTTP ${resp.code}: $raw".take(160)
                val low = errMsg.lowercase(Locale.US)
                val isAuthErr = listOf("invalid", "token", "authorized", "900", "910").any { low.contains(it) }
                val isQuotaErr = listOf("limit", "quota", "daily", "901", "429").any { low.contains(it) }
                if (isAuthErr || isQuotaErr) {
                    // v1.5.0: лимит/частота — короткая пауза 5 мин; ошибка ключа — 1 час
                    val cooldownMs = if (isAuthErr) 3600_000L else 5 * 60_000L
                    auddCooldownUntilMs = System.currentTimeMillis() + cooldownMs
                    BotState.auddCooldownUntilMs.value = auddCooldownUntilMs
                    BotState.log("[#$jobId] AudD на паузе ${cooldownMs / 60_000} мин (${if (isAuthErr) "ключ" else "лимит"}): $errMsg")
                } else {
                    BotState.log("[#$jobId] AudD ошибка: $errMsg")
                }
                return null
            }

            val res = root.optJSONObject("result")
            if (res == null || res.optString("title").isBlank()) {
                BotState.log("[#$jobId] AudD: трек не распознан (нет совпадений)")
                return null
            }

            val apple = res.optJSONObject("apple_music")
            val spotify = res.optJSONObject("spotify")
            val spExt = spotify?.optJSONObject("external_urls")
            val coverUrl = spotify?.optJSONObject("album")
                ?.optJSONArray("images")
                ?.optJSONObject(0)
                ?.optString("url")
                ?.ifBlank { null }
                ?: apple?.optJSONObject("artwork")?.optString("url")
                    ?.replace("{w}", "300")?.replace("{h}", "300")
                ?: ""

            return TrackRecognition(
                source = "AudD",
                title = res.optString("title").trim(),
                artist = res.optString("artist").trim(),
                album = res.optString("album").trim(),
                appleUrl = apple?.optString("url") ?: "",
                spotifyUrl = spExt?.optString("spotify") ?: "",
                coverUrl = coverUrl,
            )
        }
    }
}
