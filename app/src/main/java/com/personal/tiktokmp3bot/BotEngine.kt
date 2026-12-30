package com.personal.tiktokmp3bot

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

class BotEngine(private val ctx: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val tiktokRegex = Regex("https?://(?:www\\.|vm\\.|vt\\.|m\\.)?tiktok\\.com/[^\\s<>\\\"']+", RegexOption.IGNORE_CASE)

    // tikwm.com free API strictly limits requests to ~1 req/sec
    private val tikwmLock = Any()
    private var lastTikwmCallMs = 0L

    fun makeJobId(): String = UUID.randomUUID().toString().replace("-", "").take(4).uppercase(Locale.US)

    fun humanizeError(err: Throwable): String {
        val raw = (err.message ?: "").lowercase(Locale.US)
        return when {
            listOf("limit", "1 request", "429", "too many", "rate").any { raw.contains(it) } ->
                "Сервис временно перегружен из-за очереди ссылок. Попробуй через пару секунд."
            listOf("private", "unavailable", "not available", "deleted", "404").any { raw.contains(it) } ->
                "Это видео удалено, скрыто или закрыто настройками приватности."
            listOf("geo", "country", "region").any { raw.contains(it) } ->
                "Ролик недоступен в этом регионе."
            listOf("timeout", "connection", "unknownhost", "ssl").any { raw.contains(it) } ->
                "Пропала связь или сайт отвечает слишком долго. Попробуй чуть позже."
            listOf("too big", "413").any { raw.contains(it) } ->
                "Файл получился слишком большим для отправки в Telegram (лимит 50 МБ)."
            else -> "Не получилось достать музыку из этого ролика. Попробуй прислать ссылку ещё раз."
        }
    }

    fun tgPost(token: String, method: String, body: JSONObject): JSONObject {
        val req = Request.Builder()
            .url("https://api.telegram.org/bot$token/$method")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        client.newCall(req).execute().use { resp ->
            val json = JSONObject(resp.body?.string() ?: "{}")
            if (!json.optBoolean("ok", false)) {
                throw RuntimeException(json.optString("description", "Telegram API error"))
            }
            return json
        }
    }

    private fun isRateLimitMsg(msg: String): Boolean {
        val low = msg.lowercase(Locale.US)
        return listOf("limit", "1 request", "429", "too many", "rate", "busy").any { low.contains(it) }
    }

    fun fetchTikTokAudio(url: String, jobId: String): JSONObject {
        val encoded = URLEncoder.encode(url, "UTF-8")
        var lastErr: Throwable? = null

        for (attempt in 1..3) {
            // Enforce >= 1.5s spacing between tikwm.com calls
            synchronized(tikwmLock) {
                val now = System.currentTimeMillis()
                val waitMs = 1500L - (now - lastTikwmCallMs)
                if (waitMs > 0) {
                    Thread.sleep(waitMs)
                }
                lastTikwmCallMs = System.currentTimeMillis()
            }

            try {
                val req = Request.Builder()
                    .url("https://www.tikwm.com/api/?url=$encoded")
                    .header("User-Agent", "Mozilla/5.0")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val rawBody = resp.body?.string() ?: "{}"
                    if (resp.code == 429) {
                        throw RuntimeException("HTTP 429 rate limit")
                    }
                    val root = JSONObject(rawBody)
                    if (root.optInt("code", -1) != 0) {
                        throw RuntimeException(root.optString("msg", "TikTok API error"))
                    }
                    return root.getJSONObject("data")
                }
            } catch (e: Throwable) {
                lastErr = e
                val msg = e.message ?: ""
                if (attempt < 3 && (isRateLimitMsg(msg) || msg.lowercase(Locale.US).contains("timeout"))) {
                    val backoffMs = 1800L * attempt
                    BotState.log("[#$jobId] Лимит API / таймаут (попытка $attempt/3), жду ${backoffMs}мс: $msg")
                    Thread.sleep(backoffMs)
                } else {
                    throw e
                }
            }
        }
        throw lastErr ?: RuntimeException("TikTok API error")
    }

    fun recognizeWithAudd(audioUrl: String, apiToken: String): JSONObject? {
        val bodyBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("url", audioUrl)
            .addFormDataPart("return", "apple_music,spotify")
        if (apiToken.isNotBlank()) {
            bodyBuilder.addFormDataPart("api_token", apiToken)
        }
        val req = Request.Builder()
            .url("https://api.audd.io/")
            .post(bodyBuilder.build())
            .build()
        client.newCall(req).execute().use { resp ->
            val root = JSONObject(resp.body?.string() ?: "{}")
            if (root.optString("status") != "success") return null
            return root.optJSONObject("result")
        }
    }

    fun buildButtons(artist: String, title: String, appleUrl: String, spotifyUrl: String): JSONObject {
        val full = "$artist $title".trim()
        val enc = URLEncoder.encode(full, "UTF-8")
        val row1 = JSONArray()
            .put(JSONObject().put("text", "🎧 Shazam").put("url", "https://www.shazam.com/search/$enc"))
            .put(JSONObject().put("text", "🍎 Apple Music").put("url", appleUrl.ifBlank { "https://music.apple.com/search?term=$enc" }))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "🟢 Spotify").put("url", spotifyUrl.ifBlank { "https://open.spotify.com/search/$enc" }))
            .put(JSONObject().put("text", "▶️ YouTube Music").put("url", "https://music.youtube.com/search?q=$enc"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row1).put(row2))
    }

    fun saveCopyToFolder(treeUriStr: String, fileName: String, audioBytes: ByteArray, jobId: String) {
        if (treeUriStr.isBlank()) return
        runCatching {
            val treeUri = Uri.parse(treeUriStr)
            val dir = DocumentFile.fromTreeUri(ctx, treeUri) ?: return
            val safe = fileName.replace(Regex("[<>:\"/\\\\|?*]"), "_").take(80) + ".mp3"
            val hash = MessageDigest.getInstance("SHA-256").digest(audioBytes).joinToString("") { "%02x".format(it) }
            val prefs = ctx.getSharedPreferences("tiktok_mp3_saved_hashes", Context.MODE_PRIVATE)
            if (prefs.contains(hash)) {
                BotState.log("[#$jobId] Копия уже сохранена ранее (пропуск дубля)")
                return
            }
            val file = dir.createFile("audio/mpeg", safe) ?: return
            ctx.contentResolver.openOutputStream(file.uri)?.use { it.write(audioBytes) }
            prefs.edit().putString(hash, safe).apply()
            BotState.log("[#$jobId] Сохранено в папку: $safe")
        }.onFailure {
            BotState.log("[#$jobId] Ошибка сохранения копии: ${it.message}")
        }
    }

    fun processMessage(cfg: BotConfig, msg: JSONObject) {
        val chat = msg.optJSONObject("chat") ?: return
        val from = msg.optJSONObject("from")
        val chatId = chat.optLong("id").toString()
        val userId = from?.optLong("id")?.toString() ?: chatId
        val username = from?.optString("username")?.ifBlank { chat.optString("username", "") } ?: ""
        val msgId = msg.optLong("message_id")
        val text = msg.optString("text", "").trim()
        if (text.isEmpty()) return

        BotState.recordMessage(ctx, userId)

        if (!cfg.isAllowed(chatId, userId, username)) {
            BotState.recordIgnored(ctx)
            BotState.log("Игнор (${cfg.accessMode}): ${if (username.isNotBlank()) "@$username" else userId}")
            return
        }

        if (text.startsWith("/start")) {
            tgPost(
                cfg.botToken,
                "sendMessage",
                JSONObject().put("chat_id", chatId).put("text", "Привет! Пришли ссылку на TikTok — вытащу звук и подскажу название трека 🎵")
            )
            return
        }

        val match = tiktokRegex.find(text) ?: return
        val url = match.value
        val jobId = makeJobId()
        BotState.setActivity("Скачиваю звук (#$jobId)...")
        BotState.log("[#$jobId] Обработка ссылки: $url")

        var statusMsgId: Long? = null
        if (cfg.replyStatus) {
            runCatching {
                val res = tgPost(
                    cfg.botToken,
                    "sendMessage",
                    JSONObject()
                        .put("chat_id", chatId)
                        .put("text", "⏳ Скачиваю звук из ролика...")
                        .put("reply_to_message_id", msgId)
                )
                statusMsgId = res.getJSONObject("result").optLong("message_id")
            }
        }

        try {
            val data = fetchTikTokAudio(url, jobId)
            val musicInfo = data.optJSONObject("music_info")
            val audioUrl = data.optString("music").ifBlank { musicInfo?.optString("play") ?: "" }
            if (audioUrl.isBlank()) throw RuntimeException("no audio url")

            var title = musicInfo?.optString("title")?.ifBlank { null } ?: data.optString("title", "TikTok Audio")
            var artist = musicInfo?.optString("author")?.ifBlank { null } ?: "TikTok"
            var markup: JSONObject? = null

            if (cfg.recognizeTracks) {
                BotState.setActivity("Определяю трек (#$jobId)...")
                statusMsgId?.let { sid ->
                    runCatching {
                        tgPost(cfg.botToken, "editMessageText", JSONObject()
                            .put("chat_id", chatId)
                            .put("message_id", sid)
                            .put("text", "🎧 Определяю название трека..."))
                    }
                }
                val rec = runCatching { recognizeWithAudd(audioUrl, cfg.auddToken) }.getOrNull()
                if (rec != null && rec.optString("title").isNotBlank()) {
                    title = rec.optString("title")
                    artist = rec.optString("artist", artist)
                    val apple = rec.optJSONObject("apple_music")?.optString("url") ?: ""
                    val spotify = rec.optJSONObject("spotify")?.optJSONObject("external_urls")?.optString("spotify") ?: ""
                    markup = buildButtons(artist, title, apple, spotify)
                    BotState.recordRecognized(ctx)
                    BotState.log("[#$jobId] Распознано: $artist — $title")
                }
            }

            if (cfg.saveTreeUri.isNotBlank()) {
                runCatching {
                    val dlReq = Request.Builder().url(audioUrl).get().build()
                    client.newCall(dlReq).execute().use { r ->
                        val bytes = r.body?.bytes()
                        if (bytes != null && bytes.isNotEmpty()) {
                            saveCopyToFolder(cfg.saveTreeUri, "$artist - $title", bytes, jobId)
                        }
                    }
                }
            }

            val caption = buildString {
                append("🎵 ").append(artist).append(" — ").append(title).append("\n")
                append("🔗 ").append(url)
                if (markup != null) append("\n\nПолная версия на площадках 👇")
            }

            val payload = JSONObject()
                .put("chat_id", chatId)
                .put("audio", audioUrl)
                .put("title", title.take(64))
                .put("performer", artist.take(64))
                .put("caption", caption.take(1024))
                .put("reply_to_message_id", msgId)
            if (markup != null) payload.put("reply_markup", markup)

            BotState.setActivity("Отправляю MP3 (#$jobId)...")
            tgPost(cfg.botToken, "sendAudio", payload)
            BotState.recordSent(ctx)
            BotState.log("[#$jobId] Отправлено MP3: $title")

            statusMsgId?.let { sid ->
                runCatching {
                    tgPost(cfg.botToken, "deleteMessage", JSONObject().put("chat_id", chatId).put("message_id", sid))
                }
            }
        } catch (err: Throwable) {
            BotState.recordError(ctx)
            BotState.log("[#$jobId] Тех. ошибка: ${err.message}")
            val userMsg = "😔 Не получилось достать музыку.\n${humanizeError(err)}\n\n🔗 $url\nКод обращения: #$jobId"
            runCatching {
                if (statusMsgId != null) {
                    tgPost(cfg.botToken, "editMessageText", JSONObject()
                        .put("chat_id", chatId)
                        .put("message_id", statusMsgId)
                        .put("text", userMsg))
                } else {
                    tgPost(cfg.botToken, "sendMessage", JSONObject()
                        .put("chat_id", chatId)
                        .put("text", userMsg)
                        .put("reply_to_message_id", msgId))
                }
            }
        } finally {
            if (BotState.running.value) {
                BotState.setActivity("Онлайн • жду ссылки TikTok")
            }
        }
    }
}
