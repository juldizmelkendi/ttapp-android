package com.personal.tiktokmp3bot

import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileInputStream
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class TrackRecognition(
    val source: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val shazamUrl: String = "",
    val appleUrl: String = "",
    val spotifyUrl: String = "",
    val coverUrl: String = "",
)

class ScanException(message: String, val human: String) : RuntimeException(message)

class BotEngine(private val ctx: Context) {
    companion object {
        /** v1.4.6: общий in-memory CookieJar для TikTok web -> CDN (tt_chain_token, ttwid, msToken). */
        private val cookieStore = java.util.concurrent.ConcurrentHashMap<String, okhttp3.Cookie>()

        val sharedCookieJar: okhttp3.CookieJar = object : okhttp3.CookieJar {
            override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
                for (c in cookies) {
                    val key = "${c.domain}|${c.name}"
                    if (c.expiresAt < System.currentTimeMillis()) {
                        cookieStore.remove(key)
                    } else {
                        cookieStore[key] = c
                    }
                }
            }

            override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> {
                val now = System.currentTimeMillis()
                val host = url.host.lowercase(Locale.US)
                val isTikTokFamily = host.contains("tiktok") || host.contains("byteoversea") ||
                    host.contains("ibyteimg") || host.contains("muscdn") || host.contains("ttwstatic")
                val out = mutableListOf<okhttp3.Cookie>()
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
            return sharedCookieJar.loadForRequest(httpUrl).joinToString("; ") { "${it.name}=${it.value}" }
        }
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(sharedCookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val audioMime = "audio/mpeg".toMediaType()
    private val imageMime = "image/jpeg".toMediaType()
    private val tiktokRegex = Regex("https?://(?:[a-z0-9-]+\\.)*tiktok\\.com/[^\\s<>\\\"']+", RegexOption.IGNORE_CASE)

    // v1.5.0: быстрый, но безопасный темп: tikwm ~1.2/с (лимит API ~1 req/s), TikTok web ~2/с
    private val tikTokPaceLock = Any()
    private var lastTikTokNetMs = 0L
    private val tikwmPaceLock = Any()
    private var lastTikwmNetMs = 0L
    private val rnd = java.util.Random()
    private val resolveCache = java.util.Collections.synchronizedMap(HashMap<String, String>())

    // v1.5.0: адаптивный кулдаун tikwm: 30с -> 60с -> 120с -> 300с (макс), сброс после успеха
    private val tikwmCooldownUntilMs = AtomicLong(0L)
    private val tikwmStrikes = AtomicInteger(0)
    private val TIKWM_BACKOFF_BASE_MS = 30_000L
    private val TIKWM_BACKOFF_MAX_MS = 5 * 60_000L

    private fun paceTikTok() {
        synchronized(tikTokPaceLock) {
            val waitMs = (1500L + rnd.nextInt(1000)) - (System.currentTimeMillis() - lastTikTokNetMs)
            if (waitMs > 0) Thread.sleep(waitMs)
            lastTikTokNetMs = System.currentTimeMillis()
        }
    }

    private fun paceTikwm() {
        synchronized(tikwmPaceLock) {
            val waitMs = (1100L + rnd.nextInt(300)) - (System.currentTimeMillis() - lastTikwmNetMs)
            if (waitMs > 0) Thread.sleep(waitMs)
            lastTikwmNetMs = System.currentTimeMillis()
        }
    }

    private fun resetTikwmBackoff() {
        tikwmStrikes.set(0)
        tikwmCooldownUntilMs.set(0L)
    }

    private fun noteTikwmBlocked(jobId: String, msg: String) {
        val strikes = tikwmStrikes.incrementAndGet().coerceAtMost(5)
        val backoffMs = minOf(TIKWM_BACKOFF_BASE_MS shl (strikes - 1), TIKWM_BACKOFF_MAX_MS)
        tikwmCooldownUntilMs.set(System.currentTimeMillis() + backoffMs)
        BotState.log("[#$jobId] tikwm блокирует ($msg) — пауза ${backoffMs / 1000}с (попытка $strikes)")
    }

    private fun isTikTokBlockMsg(msg: String): Boolean {
        val low = msg.lowercase(Locale.US)
        return listOf("403", "cloudflare", "блокиров", "captcha", "проверк", "429", "rate limit").any { low.contains(it) }
    }

    /** v1.4.1: сокращённые ссылки (vt./vm., /t/CODE/) -> канонический адрес www.tiktok.com/@user/video/ID. */
    private fun resolveTikTokUrl(url: String, jobId: String): String {
        val clean = url.trim()
        resolveCache[clean]?.let { return it }
        val afterScheme = clean.substringAfter("://", clean).lowercase(Locale.US)
        val host = afterScheme.substringBefore('/')
        val path = afterScheme.substringAfter('/', "")
        val isShort = host.startsWith("vt.") || host.startsWith("vm.") ||
            path.startsWith("t/") || Regex("^[a-z0-9]{6,12}/?$").matches(path)
        if (!isShort) return clean
        val resolved = runCatching {
            paceTikTok()
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .head()
                .build()
            client.newCall(req).execute().use { resp ->
                resp.request.url.toString().substringBefore('?').trimEnd('/')
            }
        }.getOrNull()
        if (!resolved.isNullOrBlank() && resolved.contains("/video/") && resolved != clean) {
            resolveCache[clean] = resolved
            BotState.log("[#$jobId] Ссылка раскрыта: $resolved")
            return resolved
        }
        return clean
    }

    // AudD circuit breaker (1 hour cooldown on quota/auth errors)
    @Volatile
    private var auddCooldownUntilMs = 0L

    // One summary message ID per chat so queue updates edit in place (zero chat spam)
    private val summaryPrefs by lazy { ctx.getSharedPreferences("tiktok_mp3_summary_ids", Context.MODE_PRIVATE) }

    fun makeJobId(): String = UUID.randomUUID().toString().replace("-", "").take(4).uppercase(Locale.US)

    fun humanizeError(err: Throwable): String {
        if (err is ScanException) return err.human
        return humanFromRaw((err.message ?: "").lowercase(Locale.US))
    }

    fun humanFromRaw(rawLower: String): String {
        val raw = rawLower.lowercase(Locale.US)
        return when {
            listOf("cloudflare", "captcha", "403", "html", "блокир").any { raw.contains(it) } ->
                "Сервис TikTok временно блокирует запросы с этого подключения. Попробуй через минуту или переключись на Wi-Fi."
            listOf("cross_border", "10231").any { raw.contains(it) } ->
                "TikTok закрыл этот ролик для нашего региона."
            listOf("limit", "1 request", "429", "too many", "rate", "перегруж").any { raw.contains(it) } ->
                "Сервис временно перегружен из-за очереди ссылок. Попробуй через пару секунд."
            listOf("private", "unavailable", "not available", "deleted", "404", "удал").any { raw.contains(it) } ->
                "Это видео удалено, скрыто или закрыто настройками приватности."
            listOf("geo", "country", "region", "регион").any { raw.contains(it) } ->
                "Ролик недоступен в этом регионе."
            listOf("timeout", "connection", "unknownhost", "ssl", "связ", "сет").any { raw.contains(it) } ->
                "Пропала связь или сайт отвечает слишком долго. Проверь интернет и попробуй ещё раз."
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

    /** v1.5.0: «печатает…» в Telegram, чтобы было видно, что бот жив. */
    private fun tgTyping(cfg: BotConfig, chatId: String, action: String = "typing") {
        if (cfg.botToken.isBlank() || chatId.isBlank()) return
        runCatching {
            tgPost(
                cfg.botToken,
                "sendChatAction",
                JSONObject().put("chat_id", chatId).put("action", action)
            )
        }
    }

    /** v1.5.0: редактировать статус-сообщение; removeKeyboard=true убирает кнопки. */
    private fun tgEditStatus(
        cfg: BotConfig,
        chatId: String,
        messageId: Long,
        text: String,
        removeKeyboard: Boolean = false,
    ): Boolean {
        if (cfg.botToken.isBlank() || chatId.isBlank() || messageId <= 0L) return false
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("message_id", messageId)
            .put("text", text)
        if (removeKeyboard) {
            body.put("reply_markup", JSONObject().put("inline_keyboard", JSONArray()))
        }
        return runCatching { tgPost(cfg.botToken, "editMessageText", body) }.isSuccess
    }

    private fun tgDeleteMessage(cfg: BotConfig, chatId: String, messageId: Long) {
        if (cfg.botToken.isBlank() || chatId.isBlank() || messageId <= 0L) return
        runCatching {
            tgPost(
                cfg.botToken,
                "deleteMessage",
                JSONObject().put("chat_id", chatId).put("message_id", messageId)
            )
        }
    }

    private fun fmtUptime(ms: Long): String {
        val totalMin = (ms / 60_000L).coerceAtLeast(0L)
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h}ч ${m}м" else "${m}м"
    }

    // v1.5.0: меню в Telegram вместо команд
    private fun buildMenuText(): String =
        "🎵 TikTok MP3 Bot\n\n" +
            "Пришли ссылку на TikTok — сложу её в очередь с превью.\n" +
            "Выбери действие кнопкой ниже 👇"

    private fun buildMenuKeyboard(): JSONObject {
        val row1 = JSONArray()
            .put(JSONObject().put("text", "📊 Статус").put("callback_data", "m:status"))
            .put(JSONObject().put("text", "📥 Очередь").put("callback_data", "m:queue"))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "❓ Помощь").put("callback_data", "m:help"))
            .put(JSONObject().put("text", "⚠️ Ошибки").put("callback_data", "m:errors"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row1).put(row2))
    }

    private fun buildBackMenuKeyboard(): JSONObject {
        val row = JSONArray()
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row))
    }

    private fun buildStatusKeyboard(): JSONObject {
        val row1 = JSONArray()
            .put(JSONObject().put("text", "🔄 Обновить").put("callback_data", "m:status"))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row1).put(row2))
    }

    private fun buildStatusText(chatId: String): String {
        val pending = QueueStore.pendingForChat(chatId).size
        val globalPending = QueueStore.pendingAll().size
        val uptimeMs = BotState.startedAtMs.value.let { if (it > 0L) System.currentTimeMillis() - it else 0L }
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        return buildString {
            append("📊 Статус бота\n")
            append("• Состояние: ").append(if (BotState.running.value) "✅ онлайн" else "⏸ остановлен")
            append("\n• В очереди: ").append(pending)
            if (globalPending > pending) append(" (всего у всех: ").append(globalPending).append(")")
            append("\n• Отправлено MP3: ").append(BotState.sentCount.value)
            append("\n• Распознано треков: ").append(BotState.recognizedCount.value)
            append("\n• Сейчас: ").append(BotState.lastActivity.value)
            if (uptimeMs > 0L) append("\n• В сети: ").append(fmtUptime(uptimeMs))
            append("\n• Обновлено: ").append(time)
        }
    }

    private fun buildHelpText(): String =
        "❓ Что умею\n" +
            "• Пришли ссылку TikTok — сложу в очередь с превью\n" +
            "• Кнопки под очередью: скачать все / только последний / очистить\n" +
            "• Автопилот — сразу скачивать MP3 без кнопок\n" +
            "• После ссылки показываю статус: читаю ролик → ищу трек → отправляю MP3\n\n" +
            "Кнопка «📊 Статус» покажет, что бот работает."

    private fun buildErrorsText(chatId: String): String {
        val errors = QueueStore.pendingForChat(chatId).filter { it.status == QueueStatus.ERROR }
        if (errors.isEmpty()) return "✅ Ошибок нет."
        val sb = StringBuilder("❌ Ошибки (${errors.size})\n\n")
        errors.take(20).forEachIndexed { idx, it ->
            sb.append("${idx + 1}. ${it.tiktokUrl}\n   Причина: ${it.errorNote}\n\n")
        }
        return sb.toString().trim()
    }

    private fun buildErrorsKeyboard(): JSONObject {
        val row = JSONArray()
            .put(JSONObject().put("text", "⬅️ Очередь").put("callback_data", "m:queue"))
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row))
    }

    /** v1.5.0: показать экран меню в том же сообщении; если не вышло — прислать новое. */
    private fun showMenuScreen(
        cfg: BotConfig,
        chatId: String,
        messageId: Long,
        text: String,
        keyboard: JSONObject,
        replyToMsgId: Long = 0L,
    ) {
        if (cfg.botToken.isBlank() || chatId.isBlank()) return
        if (messageId > 0L) {
            val res = runCatching {
                tgPost(
                    cfg.botToken,
                    "editMessageText",
                    JSONObject()
                        .put("chat_id", chatId)
                        .put("message_id", messageId)
                        .put("text", text)
                        .put("reply_markup", keyboard)
                )
            }
            if (res.isSuccess || res.exceptionOrNull()?.message?.contains("not modified", ignoreCase = true) == true) return
        }
        runCatching {
            val body = JSONObject()
                .put("chat_id", chatId)
                .put("text", text)
                .put("reply_markup", keyboard)
            if (replyToMsgId > 0L) body.put("reply_to_message_id", replyToMsgId)
            tgPost(cfg.botToken, "sendMessage", body)
        }
    }

    private fun readPrefixBytes(file: File, maxBytes: Int): ByteArray {
        val len = file.length().coerceAtMost(maxBytes.toLong()).toInt()
        val out = ByteArray(len)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < len) {
                val n = input.read(out, offset, len - offset)
                if (n <= 0) break
                offset += n
            }
            return if (offset == len) out else out.copyOf(offset)
        }
    }

    /** Reads a slice starting around [offsetFraction] of the file, aligned to an MP3 frame sync header. */
    private fun readSampleWindow(file: File, maxBytes: Int, offsetFraction: Double): ByteArray {
        val fileLen = file.length()
        if (fileLen <= 0L) return ByteArray(0)
        if (offsetFraction <= 0.0 || fileLen <= maxBytes.toLong() + 8192L) {
            return readPrefixBytes(file, maxBytes)
        }
        val startTarget = (fileLen * offsetFraction.coerceIn(0.0, 0.7)).toLong()
            .coerceAtMost((fileLen - maxBytes.toLong()).coerceAtLeast(0L))
        FileInputStream(file).use { input ->
            var skipped = 0L
            while (skipped < startTarget) {
                val n = input.skip(startTarget - skipped)
                if (n <= 0L) break
                skipped += n
            }
            val readLen = (fileLen - skipped).coerceAtMost(maxBytes.toLong()).toInt()
            val raw = ByteArray(readLen)
            var off = 0
            while (off < readLen) {
                val n = input.read(raw, off, readLen - off)
                if (n <= 0) break
                off += n
            }
            val data = if (off == readLen) raw else raw.copyOf(off)
            // Align to nearest MP3 frame sync (0xFF followed by 0xE0..0xFF) within first 4 KB
            val scanLimit = (data.size - 1).coerceAtMost(4096)
            for (i in 0 until scanLimit) {
                if ((data[i].toInt() and 0xFF) == 0xFF && (data[i + 1].toInt() and 0xE0) == 0xE0) {
                    return if (i == 0) data else data.copyOfRange(i, data.size)
                }
            }
            return data
        }
    }

    private fun isLikelyGenericMatch(artist: String, title: String): Boolean {
        val combined = "$artist $title".lowercase()
        val keywords = listOf(
            "sleep music", "музыка для сна", "для сна", "white noise", "белый шум",
            "brown noise", "pink noise", "rain sounds", "звуки дождя", "relaxing rain",
            "deep sleep", "meditation music", "звуки природы", "nature sounds",
            "study music", "focus music", "spa music"
        )
        return keywords.any { combined.contains(it) }
    }

    private fun titlesMatch(a: String, b: String): Boolean {
        val na = normTitle(a)
        val nb = normTitle(b)
        if (na.isBlank() || nb.isBlank()) return true
        if (na == nb) return true
        if (na.contains(nb) || nb.contains(na)) return true
        val ta = na.split(" ").filter { it.length > 2 }.toSet()
        val tb = nb.split(" ").filter { it.length > 2 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return true
        val inter = ta.intersect(tb).size
        return inter >= maxOf(1, minOf(ta.size, tb.size) / 2)
    }

    private fun normTitle(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-zа-яёіїєґ0-9]+"), " ").trim()

    private fun fetchOfficialDurationSec(artist: String, title: String): Int {
        val query = "$artist $title".trim()
        if (query.isBlank() || title.equals("TikTok Audio", ignoreCase = true)) return 0
        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://itunes.apple.com/search?term=$encoded&media=music&limit=1"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "TikTokMp3Bot-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return 0
                val body = resp.body?.string().orEmpty()
                val arr = JSONObject(body).optJSONArray("results") ?: return 0
                if (arr.length() == 0) return 0
                val ms = arr.getJSONObject(0).optLong("trackTimeMillis", 0L)
                (ms / 1000L).toInt().coerceAtLeast(0)
            }
        }.getOrDefault(0)
    }

    private fun fmtDur(sec: Int): String {
        if (sec <= 0) return ""
        return "%d:%02d".format(sec / 60, sec % 60)
    }

    private fun saveFileCopyToFolder(treeUriStr: String, fileName: String, audioFile: File, jobId: String): String {
        if (treeUriStr.isBlank()) return ""
        runCatching {
            val treeUri = Uri.parse(treeUriStr)
            val dir = DocumentFile.fromTreeUri(ctx, treeUri) ?: return ""
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(audioFile).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            val hash = md.digest().joinToString("") { "%02x".format(it) }
            val prefs = ctx.getSharedPreferences("tiktok_mp3_saved_hashes", Context.MODE_PRIVATE)
            if (prefs.contains(hash)) {
                BotState.log("[#$jobId] Копия уже сохранена ранее (пропуск дубля)")
                return prefs.getString("${hash}_uri", "") ?: ""
            }
            val file = dir.createFile("audio/mpeg", fileName) ?: return ""
            ctx.contentResolver.openOutputStream(file.uri)?.use { output ->
                FileInputStream(audioFile).use { input -> input.copyTo(output) }
            }
            val uriStr = file.uri.toString()
            prefs.edit().putString(hash, fileName).putString("${hash}_uri", uriStr).apply()
            BotState.log("[#$jobId] Сохранено в папку: $fileName")
            return uriStr
        }.onFailure {
            BotState.log("[#$jobId] Ошибка сохранения копии: ${it.message}")
        }
        return ""
    }

    private fun tgSendAudioFile(
        token: String,
        chatId: String,
        audioFile: File,
        fileName: String,
        title: String,
        performer: String,
        caption: String,
        replyToMsgId: Long,
        replyMarkup: JSONObject?,
        thumbBytes: ByteArray?,
    ): Long {
        val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart("title", title.take(64))
            .addFormDataPart("performer", performer.take(64))
            .addFormDataPart("caption", caption.take(1024))
            .addFormDataPart("audio", fileName, audioFile.asRequestBody(audioMime))
        if (replyToMsgId > 0L) {
            mp.addFormDataPart("reply_to_message_id", replyToMsgId.toString())
        }
        if (replyMarkup != null) {
            mp.addFormDataPart("reply_markup", replyMarkup.toString())
        }
        if (thumbBytes != null && thumbBytes.isNotEmpty() && thumbBytes.size <= 200 * 1024) {
            mp.addFormDataPart("thumbnail", "cover.jpg", thumbBytes.toRequestBody(imageMime))
        }
        val req = Request.Builder()
            .url("https://api.telegram.org/bot$token/sendAudio")
            .post(mp.build())
            .build()
        return client.newCall(req).execute().use { resp ->
            val json = JSONObject(resp.body?.string() ?: "{}")
            if (!json.optBoolean("ok", false)) {
                throw RuntimeException(json.optString("description", "Telegram sendAudio error"))
            }
            json.optJSONObject("result")?.optLong("message_id", 0L) ?: 0L
        }
    }

    private fun downloadToTempFile(url: String, jobId: String, maxBytes: Long = 49L * 1024L * 1024L): java.io.File {
        val dir = java.io.File(ctx.cacheDir, "tmp").apply { mkdirs() }
        val tmp = java.io.File(dir, "job_${jobId}.mp3")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("HTTP ${resp.code} при скачивании файла")
            }
            val body = resp.body ?: throw RuntimeException("Пустой ответ сервера")
            var total = 0L
            body.byteStream().use { input ->
                java.io.FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            tmp.delete()
                            throw RuntimeException("too big: $total bytes")
                        }
                        output.write(buf, 0, n)
                    }
                }
            }
            if (total == 0L) {
                tmp.delete()
                throw RuntimeException("Пустой файл")
            }
        }
        return tmp
    }

    private fun downloadBytes(url: String, maxBytes: Long = 49L * 1024L * 1024L): ByteArray {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("HTTP ${resp.code} при скачивании файла")
            }
            val len = resp.body?.contentLength() ?: -1L
            if (len > maxBytes) {
                throw RuntimeException("too big: $len bytes")
            }
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            if (bytes.isEmpty()) throw RuntimeException("Пустой файл")
            if (bytes.size > maxBytes) throw RuntimeException("too big: ${bytes.size} bytes")
            return bytes
        }
    }

    private fun isRateLimitMsg(msg: String): Boolean {
        val low = msg.lowercase(Locale.US)
        return listOf("limit", "1 request", "429", "too many", "rate", "busy").any { low.contains(it) }
    }

    private fun parseTikwmData(rawBody: String, httpCode: Int): JSONObject {
        if (httpCode == 429) throw RuntimeException("HTTP 429 rate limit")
        if (httpCode == 403) throw RuntimeException("HTTP 403 (блокировка/Cloudflare)")
        val trimmed = rawBody.trim()
        if (trimmed.startsWith("<")) {
            throw RuntimeException("вернул HTML вместо JSON (блокировка/Cloudflare, HTTP $httpCode)")
        }
        val root = try {
            JSONObject(trimmed)
        } catch (e: Throwable) {
            throw RuntimeException("некорректный ответ сервера: ${trimmed.take(80)}")
        }
        if (root.optInt("code", -1) != 0) {
            throw RuntimeException("ошибка API: ${root.optString("msg", "code ${root.optInt("code", -1)}")}")
        }
        val data = root.optJSONObject("data") ?: throw RuntimeException("пустой ответ API")
        val mi = data.optJSONObject("music_info")
        val audio = data.optString("music").ifBlank { mi?.optString("play") ?: "" }
        if (audio.isBlank()) throw RuntimeException("в ответе нет ссылки на звук")
        return data
    }

    private fun fetchTikwmHost(host: String, url: String, jobId: String, maxAttempts: Int): JSONObject {
        val encoded = URLEncoder.encode(url, "UTF-8")
        var lastErr: Throwable? = null
        for (attempt in 1..maxAttempts) {
            paceTikwm()
            try {
                val req = Request.Builder()
                    .url("https://$host/api/?url=$encoded")
                    .header("User-Agent", "Mozilla/5.0")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val rawBody = resp.body?.string() ?: ""
                    return parseTikwmData(rawBody, resp.code)
                }
            } catch (e: Throwable) {
                lastErr = e
                val msg = e.message ?: ""
                val low = msg.lowercase(Locale.US)
                if (attempt < maxAttempts && (isRateLimitMsg(msg) || low.contains("timeout") || low.contains("html"))) {
                    val backoffMs = 1800L * attempt
                    BotState.log("[#$jobId] $host: повтор $attempt/$maxAttempts через ${backoffMs}мс: $msg")
                    Thread.sleep(backoffMs)
                } else {
                    throw e
                }
            }
        }
        throw lastErr ?: RuntimeException("ошибка API")
    }

    /** v1.3 fallback: direct TikTok web page (no third-party API). Parses __UNIVERSAL_DATA_FOR_REHYDRATION__. */
    private fun fetchViaTikTokWeb(url: String, jobId: String): JSONObject {
        paceTikTok()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9,ru;q=0.8")
            .get()
            .build()
        val html = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
        val m = Regex("<script id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL).find(html)
        if (m == null) {
            val low = html.lowercase(Locale.US)
            if (low.contains("captcha") || low.contains("verify")) throw RuntimeException("показывает проверку (captcha)")
            throw RuntimeException("страница без данных ролика")
        }
        val scope = JSONObject(m.groupValues[1]).optJSONObject("__DEFAULT_SCOPE__")
        val vd = scope?.optJSONObject("webapp.video-detail")
        val item = vd?.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
            ?: run {
                val code = vd?.optInt("statusCode", 0) ?: 0
                val msg = (vd?.optString("statusMsg", "") ?: "").lowercase(Locale.US)
                when {
                    code == 10231 || msg.contains("cross_border") ->
                        throw RuntimeException("TikTok закрыл ролик по региону (cross_border_violation, code $code)")
                    code != 0 -> throw RuntimeException("ролик удалён или закрыт (statusCode $code)")
                    else -> throw RuntimeException("ролик удалён или закрыт (нет itemStruct)")
                }
            }
        val music = item.optJSONObject("music")
        val playUrl = music?.optString("playUrl", "") ?: ""
        if (playUrl.isBlank()) throw RuntimeException("в ролике нет дорожки музыки")
        val video = item.optJSONObject("video")
        val videoPlays = extractTikTokVideoPlayUrls(video)
        val videoPlay = videoPlays.firstOrNull() ?: ""
        val author = item.optJSONObject("author")
        BotState.log("[#$jobId] Аудио получено напрямую со страницы TikTok")
        return JSONObject()
            .put("music", playUrl)
            .put("play", videoPlay)
            .put("wmplay", videoPlay)
            .put("playCandidates", JSONArray(videoPlays))
            .put("duration", video?.optInt("duration", 0) ?: 0)
            .put("cover", video?.optString("cover", "") ?: "")
            .put("title", item.optString("desc", ""))
            .put("author", JSONObject().put("nickname", author?.optString("nickname", "") ?: ""))
            .put(
                "music_info",
                JSONObject()
                    .put("title", music?.optString("title", "") ?: "")
                    .put("author", music?.optString("authorName", "") ?: "")
                    .put("play", playUrl)
                    .put("cover", music?.optString("coverLarge", "") ?: "")
                    .put("duration", music?.optInt("duration", 0) ?: 0)
            )
    }

    /** v1.4.4: все кандидаты на видео. Прямые CDN из bitrateInfo — первыми: playAddr (aweme/v1/play) почти всегда 403. */
    private fun extractTikTokVideoPlayUrls(video: JSONObject?): List<String> {
        if (video == null) return emptyList()
        val out = linkedSetOf<String>()
        val infos = video.optJSONArray("bitrateInfo")
        if (infos != null) {
            val h264 = linkedSetOf<String>()
            val other = linkedSetOf<String>()
            for (i in 0 until infos.length()) {
                val info = infos.optJSONObject(i) ?: continue
                val codec = info.optString("CodecType", "").lowercase(Locale.US)
                val isHevc = codec.contains("h265") || codec.contains("hevc") || codec.contains("bytevc1") || codec.contains("265")
                val playAddr = info.optJSONObject("PlayAddr") ?: continue
                val urls = playAddr.optJSONArray("UrlList") ?: continue
                val target = if (isHevc) other else h264
                for (j in 0 until urls.length()) {
                    val u = urls.optString(j, "").trim()
                    if (u.startsWith("http")) target.add(u)
                }
            }
            out.addAll(h264)
            out.addAll(other)
        }
        for (k in listOf("playAddr", "downloadAddr", "playApi", "downloadAddrH265", "playAddrH265")) {
            val u = video.optString(k, "").trim()
            if (u.startsWith("http")) out.add(u)
        }
        return out.toList()
    }

    /** v1.3 fallback: self-hosted cobalt (audio) + TikTok oEmbed for metadata. */
    private fun fetchViaCobalt(url: String, jobId: String, cfg: BotConfig): JSONObject {
        val apiUrl = cfg.cobaltApiUrl.trim()
        if (apiUrl.isBlank()) throw RuntimeException("не настроен (укажи Cobalt URL в настройках)")
        val base = apiUrl.trimEnd('/') + "/"
        val body = JSONObject()
            .put("url", url)
            .put("downloadMode", "audio")
            .put("audioFormat", "mp3")
            .put("audioBitrate", "320")
        val rb = Request.Builder()
            .url(base)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
        if (cfg.cobaltApiKey.isNotBlank()) rb.header("Authorization", "Api-Key ${cfg.cobaltApiKey.trim()}")
        val dlUrl = client.newCall(rb.post(body.toString().toRequestBody(jsonType)).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string() ?: "{}")
            if (root.optString("status") == "error") {
                throw RuntimeException(root.optJSONObject("error")?.optString("code") ?: "ошибка cobalt")
            }
            root.optString("url")
        }
        if (dlUrl.isBlank()) throw RuntimeException("пустой ответ")
        val oembed = runCatching {
            val enc = URLEncoder.encode(url, "UTF-8")
            val req = Request.Builder()
                .url("https://www.tiktok.com/oembed?url=$enc")
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build()
            client.newCall(req).execute().use { it.body?.string() ?: "{}" }
        }.getOrNull()?.let { runCatching { JSONObject(it) }.getOrNull() }
        val title = oembed?.optString("title", "")?.ifBlank { null } ?: "TikTok Audio"
        val authorName = oembed?.optString("author_name", "") ?: ""
        val cover = oembed?.optString("thumbnail_url", "") ?: ""
        BotState.log("[#$jobId] Аудио получено через cobalt")
        return JSONObject()
            .put("music", dlUrl)
            .put("duration", 0)
            .put("cover", cover)
            .put("title", title)
            .put("author", JSONObject().put("nickname", authorName))
            .put(
                "music_info",
                JSONObject().put("title", title).put("author", authorName).put("play", dlUrl).put("cover", cover)
            )
    }

    /** v1.4.1: TikTok audio chain с троттлингом: tikwm (2 хоста, пауза после 403) -> прямое TikTok -> cobalt. */
    fun fetchTikTokAudio(url: String, jobId: String, cfgOverride: BotConfig? = null): JSONObject {
        val cfg = cfgOverride ?: BotConfig.load(ctx)
        val reasons = mutableListOf<String>()
        val resolved = resolveTikTokUrl(url, jobId)
        val cooldownLeftSec = ((tikwmCooldownUntilMs.get() - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
        if (cooldownLeftSec > 0) {
            reasons.add("tikwm: пауза после блокировки (ещё ${cooldownLeftSec}с)")
        } else {
            var blockedMsg: String? = null
            for (host in listOf("www.tikwm.com", "tikwm.com")) {
                try {
                    val data = fetchTikwmHost(host, resolved, jobId, 1)
                    resetTikwmBackoff()
                    if (reasons.isNotEmpty()) {
                        BotState.log("[#$jobId] Аудио получено через запасной источник tikwm ($host). До этого: ${reasons.joinToString("; ")}")
                    }
                    return data
                } catch (e: Throwable) {
                    val msg = (e.message ?: e.javaClass.simpleName).take(120)
                    reasons.add("tikwm ($host): $msg")
                    BotState.log("[#$jobId] Источник tikwm ($host) не сработал: $msg")
                    if (isTikTokBlockMsg(msg)) blockedMsg = msg
                }
            }
            if (blockedMsg != null) noteTikwmBlocked(jobId, blockedMsg)
        }
        try {
            val data = fetchViaTikTokWeb(resolved, jobId)
            if (reasons.isNotEmpty()) {
                BotState.log("[#$jobId] Аудио получено через запасной источник tiktok-web. До этого: ${reasons.joinToString("; ")}")
            }
            return data
        } catch (e: Throwable) {
            val msg = (e.message ?: "ошибка").take(120)
            reasons.add("tiktok-web: $msg")
            BotState.log("[#$jobId] Источник tiktok-web не сработал: $msg")
        }
        if (cfg.cobaltApiUrl.isNotBlank()) {
            try {
                val data = fetchViaCobalt(url, jobId, cfg)
                BotState.log("[#$jobId] Аудио получено через запасной источник cobalt. До этого: ${reasons.joinToString("; ")}")
                return data
            } catch (e: Throwable) {
                val msg = (e.message ?: "ошибка").take(120)
                reasons.add("cobalt: $msg")
                BotState.log("[#$jobId] Источник cobalt не сработал: $msg")
            }
        } else {
            reasons.add("cobalt: не настроен")
        }
        val detail = reasons.joinToString("; ")
        throw ScanException(detail, humanFromRaw(detail))
    }

    private fun recognizeWithShazamNative(audioBytes: ByteArray, jobId: String): TrackRecognition? {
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

        private fun recognizeWithAudd(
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

    private fun buildButtons(info: TrackRecognition): JSONObject {
        val full = "${info.artist} ${info.title}".trim()
        val enc = URLEncoder.encode(full, "UTF-8")
        val row1 = JSONArray()
            .put(JSONObject().put("text", "🎧 Shazam").put("url", info.shazamUrl.ifBlank { "https://www.shazam.com/search/$enc" }))
            .put(JSONObject().put("text", "🍎 Apple Music").put("url", info.appleUrl.ifBlank { "https://music.apple.com/search?term=$enc" }))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "🟢 Spotify").put("url", info.spotifyUrl.ifBlank { "https://open.spotify.com/search/$enc" }))
            .put(JSONObject().put("text", "▶️ YouTube Music").put("url", "https://music.youtube.com/search?q=$enc"))
        return JSONObject().put("inline_keyboard", JSONArray().put(row1).put(row2))
    }

    private fun appendFeedbackRow(markup: JSONObject?, itemId: String): JSONObject? {
        if (markup == null || itemId.isBlank()) return markup
        val kb = markup.optJSONArray("inline_keyboard") ?: return markup
        val row = JSONArray()
            .put(JSONObject().put("text", "✅ Верно").put("callback_data", "fb:1:$itemId"))
            .put(JSONObject().put("text", "❌ Неверно").put("callback_data", "fb:-1:$itemId"))
        kb.put(row)
        return markup
    }

    private fun buildQueueKeyboard(count: Int, errorCount: Int = 0): JSONObject {
        val row1 = JSONArray()
            .put(JSONObject().put("text", "▶️ Скачать все MP3 ($count)").put("callback_data", "q:all"))
        val row2 = JSONArray()
            .put(JSONObject().put("text", "🎵 Только последний").put("callback_data", "q:last"))
            .put(JSONObject().put("text", "🗑 Очистить").put("callback_data", "q:clear"))
        val rows = JSONArray().put(row1).put(row2)
        if (errorCount > 0) {
            val rowErr = JSONArray()
                .put(JSONObject().put("text", "⚠️ Ошибки ($errorCount)").put("callback_data", "m:errors"))
            rows.put(rowErr)
        }
        val row3 = JSONArray()
            .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
        rows.put(row3)
        return JSONObject().put("inline_keyboard", rows)
    }

    private fun sendOrUpdateQueueSummary(cfg: BotConfig, chatId: String, replyToMsgId: Long, editMessageId: Long = 0L) {
        val pending = QueueStore.pendingForChat(chatId)
        if (pending.isEmpty()) {
            val emptyText = "📭 Очередь пуста. Пришли новые ссылки TikTok!"
            val row = JSONArray()
                .put(JSONObject().put("text", "🔄 Обновить").put("callback_data", "m:queue"))
                .put(JSONObject().put("text", "⬅️ Меню").put("callback_data", "m:menu"))
            val emptyKb = JSONObject().put("inline_keyboard", JSONArray().put(row))
            val target = editMessageId.takeIf { it > 0L } ?: summaryPrefs.getLong(chatId, 0L)
            showMenuScreen(cfg, chatId, target, emptyText, emptyKb, replyToMsgId)
            summaryPrefs.edit().remove(chatId).apply()
            return
        }
        val errorCount = pending.count { it.status == QueueStatus.ERROR }
        val preview = pending.take(5).mapIndexed { idx, it ->
            if (it.status == QueueStatus.ERROR) {
                val short = it.tiktokUrl.take(40) + if (it.tiktokUrl.length > 40) "…" else ""
                "${idx + 1}. ❌ $short"
            } else {
                val d = if (it.durationSec > 0) " (${it.durationSec / 60}:%02d)".format(it.durationSec % 60) else ""
                "${idx + 1}. ${it.artist} — ${it.title}$d"
            }
        }.joinToString("\n")
        val more = if (pending.size > 5) "\n…и ещё ${pending.size - 5}" else ""
        val errLine = if (errorCount > 0) "\n⚠️ Ошибок: $errorCount" else ""
        val text = "📥 В очереди треков: ${pending.size}$errLine\n\n$preview$more\n\nНажми кнопку ниже или открой вкладку «Очередь» в приложении:"
        val kb = buildQueueKeyboard(pending.size, errorCount)

        val oldId = editMessageId.takeIf { it > 0L } ?: summaryPrefs.getLong(chatId, 0L)
        if (oldId > 0L) {
            val res = runCatching {
                tgPost(
                    cfg.botToken,
                    "editMessageText",
                    JSONObject()
                        .put("chat_id", chatId)
                        .put("message_id", oldId)
                        .put("text", text)
                        .put("reply_markup", kb)
                )
            }
            if (res.isSuccess || res.exceptionOrNull()?.message?.contains("not modified", ignoreCase = true) == true) {
                summaryPrefs.edit().putLong(chatId, oldId).apply()
                return
            }
        }

        runCatching {
            val res = tgPost(
                cfg.botToken,
                "sendMessage",
                JSONObject()
                    .put("chat_id", chatId)
                    .put("text", text)
                    .put("reply_to_message_id", replyToMsgId)
                    .put("reply_markup", kb)
            )
            val newId = res.getJSONObject("result").optLong("message_id")
            if (newId > 0L) summaryPrefs.edit().putLong(chatId, newId).apply()
        }
    }

    private fun safeFileName(artist: String, title: String): String {
        val clean = "$artist - $title"
            .replace(Regex("[<>:\"/\\\\|?*\\r\\n]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
            .ifBlank { "tiktok_audio" }
        return "$clean.mp3"
    }

    fun saveCopyToFolder(treeUriStr: String, fileName: String, audioBytes: ByteArray, jobId: String) {
        if (treeUriStr.isBlank()) return
        runCatching {
            val treeUri = Uri.parse(treeUriStr)
            val dir = DocumentFile.fromTreeUri(ctx, treeUri) ?: return
            val hash = MessageDigest.getInstance("SHA-256").digest(audioBytes).joinToString("") { "%02x".format(it) }
            val prefs = ctx.getSharedPreferences("tiktok_mp3_saved_hashes", Context.MODE_PRIVATE)
            if (prefs.contains(hash)) {
                BotState.log("[#$jobId] Копия уже сохранена ранее (пропуск дубля)")
                return
            }
            val file = dir.createFile("audio/mpeg", fileName) ?: return
            ctx.contentResolver.openOutputStream(file.uri)?.use { it.write(audioBytes) }
            prefs.edit().putString(hash, fileName).apply()
            BotState.log("[#$jobId] Сохранено в папку: $fileName")
        }.onFailure {
            BotState.log("[#$jobId] Ошибка сохранения копии: ${it.message}")
        }
    }

    fun scanToQueue(
        url: String,
        chatId: String,
        userId: String,
        msgId: Long,
        onProgress: ((String) -> Unit)? = null,
    ): QueueItem {
        val jobId = makeJobId()
        val cfg = BotConfig.load(ctx)
        BotState.setActivity("Сканирую превью (#$jobId)...")
        onProgress?.invoke("🔍 Читаю данные ролика (#$jobId)…")
        val data = fetchTikTokAudio(url, jobId, cfg)
        val musicInfo = data.optJSONObject("music_info")
        val audioUrl = data.optString("music").ifBlank { musicInfo?.optString("play") ?: "" }
        // v1.4.5: пробуем кандидатов обычным GET, логируем причину по каждому (диагностика)
        onProgress?.invoke("🎬 Проверяю видео (#$jobId)…")
        val videoCands = videoCandidatesFrom(data)
        var playableVideo: String? = null
        val probeDetails = mutableListOf<String>()
        for (c in videoCands) {
            val (ok, detail) = probeVideoDetail(c)
            if (probeDetails.size < 4) probeDetails.add(detail)
            if (ok) { playableVideo = c; break }
        }
        if (videoCands.isNotEmpty()) {
            BotState.log("[#$jobId] Видео-кандидатов: ${videoCands.size}; играбельная: " + (playableVideo?.let { runCatching { Uri.parse(it).host }.getOrNull() } ?: "нет") + "; пробы: " + probeDetails.joinToString(" | "))
        }
        val videoUrl = playableVideo ?: ""
        val coverUrl = musicInfo?.optString("cover")?.ifBlank { null }
            ?: data.optString("cover", "")
        val musicTitle = musicInfo?.optString("title")?.trim().orEmpty()
        val musicAuthor = musicInfo?.optString("author")?.trim().orEmpty()
        val musicOriginal = musicInfo?.optBoolean("original", false) == true
            || musicTitle.lowercase(Locale.US).contains("original sound")
        // Для оригинальных звуков используем описание ролика, а не «original sound»
        val title = if (musicTitle.isNotBlank() && !musicTitle.lowercase(Locale.US).contains("original sound"))
            musicTitle
        else
            data.optString("title", "TikTok Audio").ifBlank { "TikTok Audio" }
        val artist = if (musicAuthor.isNotBlank())
            musicAuthor
        else
            data.optJSONObject("author")?.optString("nickname")?.ifBlank { null }
                ?: "TikTok"
        val duration = data.optInt("duration", musicInfo?.optInt("duration", 0) ?: 0)

        val norm = url.substringBefore('?').trimEnd('/').lowercase()
        val existing = QueueStore.snapshotAll(ctx).firstOrNull { it.deletedAtMs == 0L && it.normUrl == norm }
        if (existing != null) {
            BotState.log("[#$jobId] Уже в очереди: ${existing.artist} — ${existing.title}")
            return existing
        }

        var recTitle = title.trim()
        var recArtist = artist.trim()
        var recAlbum = ""
        var recCover = coverUrl
        var recognized = false
        var officialSec = 0
        if (cfg.recognizeTracks && audioUrl.isNotBlank() && ShazamNative.isAvailable()) {
            BotState.setActivity("Определяю трек (#$jobId)...")
            onProgress?.invoke("🎧 Определяю трек (#$jobId)…")
            val prefix = runCatching { downloadPrefixBytes(audioUrl, 1_800_000) }.getOrNull()
            if (prefix != null && prefix.isNotEmpty()) {
                val shazamRec = runCatching { recognizeWithShazamNative(prefix, jobId) }.getOrNull()
                // v1.9.0: двойная проверка — AudD должен подтвердить Shazam (если доступен)
                val auddRec = runCatching { recognizeWithAudd(prefix, "audio.mp3", cfg.auddToken, jobId) }.getOrNull()
                val shazamGeneric = shazamRec != null && isLikelyGenericMatch(shazamRec.artist, shazamRec.title)
                val auddGeneric = auddRec != null && isLikelyGenericMatch(auddRec.artist, auddRec.title)
                val disagreed = shazamRec != null && auddRec != null &&
                    !shazamGeneric && !auddGeneric &&
                    !titlesMatch(shazamRec.title, auddRec.title)
                val matchesTiktok = shazamRec != null && shazamRec.title.isNotBlank() &&
                    (musicTitle.isBlank() || musicTitle.lowercase(Locale.US).contains("original sound") || titlesMatch(shazamRec.title, musicTitle))
                val useShazam = shazamRec != null && shazamRec.title.isNotBlank() && !shazamGeneric &&
                    (auddRec == null || auddRec.title.isBlank() || auddGeneric || titlesMatch(shazamRec.title, auddRec.title)) &&
                    matchesTiktok
                if (useShazam) {
                    recTitle = shazamRec!!.title
                    recArtist = shazamRec.artist.ifBlank { recArtist }
                    recAlbum = shazamRec.album
                    if (shazamRec.coverUrl.isNotBlank()) recCover = shazamRec.coverUrl
                    recognized = true
                    officialSec = runCatching { fetchOfficialDurationSec(recArtist, recTitle) }.getOrDefault(0)
                    BotState.log("[#$jobId] Распознано при сканировании: $recArtist — $recTitle" +
                        if (auddRec != null && !auddGeneric) " (AudD подтвердил)" else "")
                } else if (shazamRec != null && shazamRec.title.isNotBlank()) {
                    if (disagreed) {
                        BotState.log("[#$jobId] Shazam и AudD не совпали (${shazamRec.artist} — ${shazamRec.title} vs ${auddRec?.artist} — ${auddRec?.title}), использую метаданные TikTok")
                    } else {
                        BotState.log("[#$jobId] Shazam не совпал с TikTok (${shazamRec.artist} — ${shazamRec.title}), использую метаданные TikTok")
                    }
                }
            }
        }

        if (musicOriginal && !recognized) {
            // Оригинальный звук TikTok без распознавания: полный оригинал уже в TikTok
            officialSec = duration
            BotState.log("[#$jobId] TikTok: оригинальный звук (длит. ${fmtDur(duration)}) — поиск полной версии не нужен")
        }

        val videoHint = runCatching { VideoTextRecognizer.extractText(ctx, videoUrl, jobId) }.getOrDefault("")
        val item = QueueItem(
            id = UUID.randomUUID().toString(),
            jobId = jobId,
            chatId = chatId,
            userId = userId,
            messageId = msgId,
            tiktokUrl = url,
            normUrl = norm,
            title = recTitle,
            artist = recArtist,
            album = recAlbum,
            durationSec = duration,
            coverUrl = recCover,
            audioUrl = audioUrl,
            videoUrl = videoUrl,
            status = QueueStatus.QUEUED,
            recognized = recognized,
            officialDurationSec = officialSec,
            musicOriginal = musicOriginal,
            videoTextHint = videoHint,
        )
        QueueStore.add(ctx, item)
        BotState.log("[#$jobId] Добавлено в очередь: ${item.artist} — ${item.title}")
        return item
    }

    /** v1.4.2: ссылка на видео из tiktok-web (playAddr) почти всегда отдаёт 403 на CDN. Проверяем коротким Range-запросом. */
    /** v1.4.5: проверка видео обычным GET (без Range — некоторые CDN режут Range) + причина для лога. */
    private fun probeVideoDetail(url: String): Pair<Boolean, String> {
        val host = runCatching { Uri.parse(url).host ?: "?" }.getOrDefault("?")
        if (url.isBlank() || !url.startsWith("http")) return false to "$host: blank"
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .header("Accept", "*/*")
                .apply { if (isTikTokCdnUrl(url)) header("Referer", "https://www.tiktok.com/") }
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val code = resp.code
                if (!resp.isSuccessful) return@runCatching false to "$host: HTTP $code"
                val ct = resp.header("Content-Type") ?: ""
                val head = ByteArray(8)
                var off = 0
                resp.body?.byteStream()?.use { ins ->
                    while (off < 8) { val n = ins.read(head, off, 8 - off); if (n <= 0) break; off += n }
                }
                val mp4 = off >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
                val ok = mp4 || ct.startsWith("video/")
                ok to "$host: HTTP $code ftyp=$mp4 ct=${ct.substringBefore(';')}"
            }
        }.getOrElse { false to "$host: ${it.javaClass.simpleName}" }
    }

    fun isVideoUrlPlayable(url: String): Boolean = probeVideoDetail(url).first

    /** v1.4.3: Referer TikTok нужен только CDN TikTok; ссылкам tikwm он мешает и может давать 403. */
    private fun isTikTokCdnUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase() ?: "" }.getOrDefault("")
        return host.contains("tiktok") || host.contains("tiktokcdn") || host.contains("byteoversea") || host.contains("ibyteimg")
    }

    /** v1.4.4: все кандидаты на видео из ответа источника (playCandidates + play/wmplay), без дублей. */
    private fun videoCandidatesFrom(data: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val arr = data.optJSONArray("playCandidates")
        if (arr != null) for (i in 0 until arr.length()) out.add(arr.optString(i))
        out.add(data.optString("play"))
        out.add(data.optString("wmplay"))
        return out.map { it.trim() }.filter { it.startsWith("http") }.distinct()
    }

    fun refreshStreamUrls(item: QueueItem): QueueItem {
        val data = fetchTikTokAudio(item.tiktokUrl, item.jobId, BotConfig.load(ctx))
        val musicInfo = data.optJSONObject("music_info")
        val audioUrl = data.optString("music").ifBlank { musicInfo?.optString("play") ?: item.audioUrl }
        // v1.4.4: все кандидаты, берём первый играбельный, иначе оставляем прежнюю ссылку
        val freshVideo = videoCandidatesFrom(data).firstOrNull { isVideoUrlPlayable(it) }
        val videoUrl = freshVideo ?: item.videoUrl
        val coverUrl = musicInfo?.optString("cover")?.ifBlank { null }
            ?: data.optString("cover", item.coverUrl)
        val updated = item.copy(audioUrl = audioUrl, videoUrl = videoUrl, coverUrl = coverUrl, updatedAtMs = System.currentTimeMillis())
        QueueStore.update(ctx, item.id) { updated }
        return updated
    }

    private data class FullStageResult(
        val note: String = "",
        val fullFile: File? = null,
        val source: String = "",
    )

    /** Shared full-track stage: hand off to PC when online, otherwise search+download locally. */
    private fun fullTrackStage(cfg: BotConfig, item: QueueItem, artist: String, title: String, officialSec: Int, jobId: String, fileName: String): FullStageResult {
        if (!cfg.findFullTrack || artist.isBlank() || title.isBlank()) return FullStageResult()
        if (LanSyncClient.peerOnline.value) {
            QueueStore.update(ctx, item.id) {
                it.copy(fullTrackStatus = "pending", officialDurationSec = officialSec, fullTrackNote = "Задача передана ПК")
            }
            BotState.log("[#$jobId] Полная версия: задача передана ПК")
            return FullStageResult("💿 Полная версия: задача передана ПК")
        }
        BotState.setActivity("Ищу полную версию (#$jobId)...")
        val outcome = runCatching {
            FullTrackFinder.findAndDownload(
                ctx, artist, title, officialSec, jobId,
                cobaltApiUrl = cfg.cobaltApiUrl,
                cobaltApiKey = cfg.cobaltApiKey,
                invidiousApiUrl = cfg.invidiousApiUrl,
            )
        }.onFailure { e ->
            BotState.log("[#$jobId] Full поиск сбой: ${e.message}")
        }.getOrNull()
        val full = outcome?.result
        val attempts = outcome?.attempts ?: ""
        return if (full != null) {
            val fullUri = saveFileCopyToFolder(cfg.saveTreeUri, "Full - $fileName", full.file, jobId)
            QueueStore.update(ctx, item.id) {
                it.copy(
                    fullTrackStatus = "done",
                    fullTrackSource = full.source,
                    fullTrackSha256 = full.sha256,
                    fullTrackPath = if (fullUri.isNotBlank()) fullUri else full.file.absolutePath,
                    fullTrackDurationSec = full.durationSec,
                    officialDurationSec = officialSec,
                    fullTrackNote = "",
                    fullTrackAttempts = attempts,
                )
            }
            BotState.log("[#$jobId] Полная версия готова (${full.source}): ${full.durationSec}с. Источники: $attempts")
            FullStageResult("💿 Полная версия (${full.source})", full.file, full.source)
        } else {
            val note = if (attempts.isBlank()) "Полная версия не найдена" else "Полная версия не найдена: $attempts"
            QueueStore.update(ctx, item.id) {
                it.copy(
                    fullTrackStatus = "not_found",
                    officialDurationSec = officialSec,
                    fullTrackNote = note,
                    fullTrackAttempts = attempts,
                )
            }
            BotState.log("[#$jobId] Полная версия не найдена. Источники: $attempts")
            FullStageResult("💿 $note")
        }
    }

    /** v1.2: retry full-track search for a recognized item (UI button). */
    fun retryFullTrack(item: QueueItem) {
        if (item.artist.isBlank() || item.title.isBlank()) {
            BotState.log("Full: нет названия трека для поиска")
            return
        }
        val cfg = BotConfig.load(ctx)
        val officialSec = if (item.officialDurationSec > 0) item.officialDurationSec
            else runCatching { fetchOfficialDurationSec(item.artist, item.title) }.getOrDefault(0)
        val stage = fullTrackStage(cfg, item, item.artist, item.title, officialSec, item.jobId, safeFileName(item.artist, item.title))
        stage.fullFile?.delete()
        BotState.log("[#${item.jobId}] Full retry: ${stage.note}")
    }

    /** v1.2: stream only the first [maxBytes] of a remote audio file (for scan-time recognition). */
    private fun downloadPrefixBytes(url: String, maxBytes: Int): ByteArray? {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            val out = java.io.ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (total < maxBytes) {
                    val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
            }
            return out.toByteArray()
        }
    }

    fun processQueueItem(cfg: BotConfig, item: QueueItem, sendToTelegram: Boolean = true, statusMsgId: Long = 0L): Boolean {
        val jobId = item.jobId
        val canStatus = sendToTelegram && cfg.botToken.isNotBlank() && item.chatId.isNotBlank() && statusMsgId > 0L
        fun setStatus(text: String) {
            if (canStatus) tgEditStatus(cfg, item.chatId, statusMsgId, text)
        }
        QueueStore.update(ctx, item.id) { it.copy(status = QueueStatus.WORKING, errorNote = "") }
        BotState.setActivity("Скачиваю звук (#$jobId)...")
        setStatus("⬇️ Скачиваю звук (#$jobId)…")
        if (sendToTelegram) tgTyping(cfg, item.chatId)
        var ok = false

        try {
            // v1.5.0: обновляем ссылку по последнему обновлению, а не по времени добавления
            val lastRefresh = maxOf(item.updatedAtMs, item.addedAtMs)
            val fresh = if (item.audioUrl.isBlank() || System.currentTimeMillis() - lastRefresh > 15 * 60_000L) {
                setStatus("🔄 Обновляю ссылку (#$jobId)…")
                refreshStreamUrls(item)
            } else {
                item
            }
            if (fresh.audioUrl.isBlank()) throw RuntimeException("no audio url")

            var title = fresh.title.ifBlank { "TikTok Audio" }
            var artist = fresh.artist.ifBlank { "TikTok" }
            var album = fresh.album
            var coverUrl = fresh.coverUrl
            var markup: JSONObject? = null
            var savedFileUri = ""
            var sentMsgId = 0L

            val tmpAudioFile = downloadToTempFile(fresh.audioUrl, jobId)
            var fullTrackFile: File? = null
            var fullTrackSource = ""
            var fullStageCalled = false
            try {
                var fileName = safeFileName(artist, title)

                var altMatchNote = ""
                var fragmentNote = ""
                var fullTrackNote = ""
                var officialSec = 0

                if (cfg.recognizeTracks && !fresh.recognized) {
                    BotState.setActivity("Определяю трек (#$jobId)...")
                    setStatus("🎧 Определяю трек (#$jobId)…")
                    // Multi-window sampling: start at 30% (hook/chorus), fallback to 0% (beginning)
                    val midSample = readSampleWindow(tmpAudioFile, 1_800_000, 0.30)
                    val headSample = readPrefixBytes(tmpAudioFile, 1_800_000)

                    var shazamRec = runCatching {
                        recognizeWithShazamNative(midSample, jobId)
                    }.onFailure { e ->
                        BotState.log("[#$jobId] Shazam (середина) сбой: ${e.message}")
                    }.getOrNull()

                    if (shazamRec == null && tmpAudioFile.length() > 1_800_000L) {
                        shazamRec = runCatching {
                            recognizeWithShazamNative(headSample, jobId)
                        }.onFailure { e ->
                            BotState.log("[#$jobId] Shazam (начало) сбой: ${e.message}")
                        }.getOrNull()
                    }

                    val shazamLooksGeneric = shazamRec != null && isLikelyGenericMatch(shazamRec.artist, shazamRec.title)
                    // v1.9.0: AudD всегда вызывается для двойной проверки (если Shazam что-то нашёл)
                    var auddRec: TrackRecognition? = null
                    if (shazamRec != null && !shazamLooksGeneric) {
                        BotState.log("[#$jobId] Проверяю Shazam через AudD...")
                    } else if (shazamLooksGeneric) {
                        BotState.log("[#$jobId] Shazam дал подозрительный тег (${shazamRec?.title}), перепроверяю AudD...")
                    }
                    auddRec = runCatching {
                        recognizeWithAudd(midSample, fileName, cfg.auddToken, jobId)
                    }.onFailure { e ->
                        BotState.log("[#$jobId] AudD (середина) ошибка: ${e.message}")
                    }.getOrNull()
                    if (auddRec == null && tmpAudioFile.length() > 1_800_000L) {
                        auddRec = runCatching {
                            recognizeWithAudd(headSample, fileName, cfg.auddToken, jobId)
                        }.onFailure { e ->
                            BotState.log("[#$jobId] AudD (начало) ошибка: ${e.message}")
                        }.getOrNull()
                    }

                    val auddLooksGeneric = auddRec != null && isLikelyGenericMatch(auddRec.artist, auddRec.title)
                    val disagreed = shazamRec != null && auddRec != null &&
                        !shazamLooksGeneric && !auddLooksGeneric &&
                        !titlesMatch(shazamRec.title, auddRec.title)
                    val rec = if (disagreed) null else when {
                        shazamRec != null && !shazamLooksGeneric &&
                            (auddRec == null || auddRec.title.isBlank() || auddLooksGeneric || titlesMatch(shazamRec.title, auddRec.title)) -> shazamRec
                        auddRec != null && !auddLooksGeneric -> auddRec
                        else -> shazamRec ?: auddRec
                    }

                    if (shazamRec != null && auddRec != null &&
                        !shazamRec.title.equals(auddRec.title, ignoreCase = true)
                    ) {
                        val other = if (rec === shazamRec) auddRec else shazamRec
                        if (!isLikelyGenericMatch(other.artist, other.title)) {
                            altMatchNote = "Также похоже на (${other.source}): ${other.artist} — ${other.title}"
                        }
                    }

                    val recMatchesTiktok = if (fresh.musicOriginal) {
                        rec != null && rec.title.isNotBlank() && !isLikelyGenericMatch(rec.artist, rec.title)
                    } else {
                        rec != null && rec.title.isNotBlank() &&
                            (fresh.title.isBlank() || fresh.title.lowercase(Locale.US).contains("original sound") || titlesMatch(rec.title, fresh.title))
                    }
                    val useRec = rec != null && rec.title.isNotBlank() && recMatchesTiktok
                    if (useRec) {
                        title = rec!!.title
                        artist = rec.artist.ifBlank { artist }
                        album = rec.album
                        if (rec.coverUrl.isNotBlank()) coverUrl = rec.coverUrl
                        fileName = safeFileName(artist, title)
                        markup = appendFeedbackRow(buildButtons(rec), item.id)
                        BotState.recordRecognized(ctx)
                        BotState.log("[#$jobId] Распознано (${rec.source}): $artist — $title")

                        officialSec = fetchOfficialDurationSec(artist, title)
                        val tikTokHasFull = officialSec > 0 && fresh.durationSec > 0 && fresh.durationSec >= officialSec - 6
                        if (tikTokHasFull) {
                            BotState.log("[#$jobId] TikTok содержит полный оригинал (${fmtDur(fresh.durationSec)} ≥ ${fmtDur(officialSec)}) — используем его")
                        } else if (fresh.durationSec > 0 && officialSec > 0 && officialSec - fresh.durationSec >= 18) {
                            fragmentNote = "⏱ Фрагмент TikTok (${fmtDur(fresh.durationSec)} из ${fmtDur(officialSec)})"
                            BotState.log("[#$jobId] $fragmentNote")
                        }

                        if (!tikTokHasFull) {
                            setStatus("💿 Ищу полную версию (#$jobId)…")
                            val stage = fullTrackStage(cfg, item, artist, title, officialSec, jobId, fileName)
                            fullTrackNote = stage.note
                            fullTrackFile = stage.fullFile
                            fullTrackSource = stage.source
                            fullStageCalled = true
                        }
                    }
                }

                if (fresh.musicOriginal && officialSec <= 0) {
                    officialSec = if (fresh.officialDurationSec > 0) fresh.officialDurationSec else fresh.durationSec
                }

                if (cfg.recognizeTracks && fresh.recognized) {
                    officialSec = fresh.officialDurationSec
                    val tikTokHasFull = officialSec > 0 && fresh.durationSec > 0 && fresh.durationSec >= officialSec - 6
                    if (tikTokHasFull) {
                        BotState.log("[#$jobId] TikTok содержит полный оригинал (${fmtDur(fresh.durationSec)} ≥ ${fmtDur(officialSec)}) — используем его")
                    } else if (fresh.durationSec > 0 && officialSec > 0 && officialSec - fresh.durationSec >= 18) {
                        fragmentNote = "⏱ Фрагмент TikTok (${fmtDur(fresh.durationSec)} из ${fmtDur(officialSec)})"
                    }
                    markup = appendFeedbackRow(buildButtons(TrackRecognition(source = "scan", title = title, artist = artist, album = album, coverUrl = coverUrl)), item.id)
                    if (!tikTokHasFull) {
                        setStatus("💿 Ищу полную версию (#$jobId)…")
                        val stage = fullTrackStage(cfg, item, artist, title, officialSec, jobId, fileName)
                        fullTrackNote = stage.note
                        fullTrackFile = stage.fullFile
                        fullTrackSource = stage.source
                        fullStageCalled = true
                    }
                }

                // Fallback: если трек не распознан, но есть метаданные TikTok — пробуем найти полную версию по ним
                if (!fullStageCalled && !fresh.musicOriginal && cfg.findFullTrack && !fresh.recognized &&
                    artist.isNotBlank() && title.isNotBlank() && !title.equals("TikTok Audio", ignoreCase = true)) {
                    if (officialSec <= 0) officialSec = fetchOfficialDurationSec(artist, title)
                    val tikTokHasFull = officialSec > 0 && fresh.durationSec > 0 && fresh.durationSec >= officialSec - 6
                    if (tikTokHasFull) {
                        BotState.log("[#$jobId] TikTok содержит полный оригинал (${fmtDur(fresh.durationSec)} ≥ ${fmtDur(officialSec)}) — используем его")
                    } else {
                        if (fresh.durationSec > 0 && officialSec > 0 && officialSec - fresh.durationSec >= 18) {
                            fragmentNote = "⏱ Фрагмент TikTok (${fmtDur(fresh.durationSec)} из ${fmtDur(officialSec)})"
                            BotState.log("[#$jobId] $fragmentNote")
                        }
                        setStatus("💿 Ищу полную версию (#$jobId)…")
                        val stage = fullTrackStage(cfg, item, artist, title, officialSec, jobId, fileName)
                        fullTrackNote = stage.note
                        fullTrackFile = stage.fullFile
                        fullTrackSource = stage.source
                        fullStageCalled = true
                    }
                }

                // v1.6.0: если полная версия найдена — отправляем в Telegram её, а не фрагмент TikTok
                val fullFile = fullTrackFile
                val usingFull = fullFile != null && fullFile.length() > 0L && fullFile.length() <= 50_000_000L
                if (!usingFull && cfg.saveTreeUri.isNotBlank()) {
                    savedFileUri = saveFileCopyToFolder(cfg.saveTreeUri, fileName, tmpAudioFile, jobId)
                }

                if (sendToTelegram && cfg.botToken.isNotBlank() && fresh.chatId.isNotBlank()) {
                    val thumbBytes = if (coverUrl.isNotBlank()) {
                        runCatching { downloadBytes(coverUrl, maxBytes = 200L * 1024L) }.getOrNull()
                    } else null

                    val caption = buildString {
                        append("🎵 ").append(artist).append(" — ").append(title)
                        if (album.isNotBlank()) append("\n💿 Альбом: ").append(album)
                        if (usingFull) {
                            if (fullTrackNote.isNotBlank()) append("\n").append(fullTrackNote)
                        } else {
                            if (fragmentNote.isNotBlank()) append("\n").append(fragmentNote)
                            if (fullTrackNote.isNotBlank()) append("\n").append(fullTrackNote)
                        }
                        if (altMatchNote.isNotBlank()) append("\n").append(altMatchNote)
                        if (fresh.videoTextHint.isNotBlank()) append("\n📝 Подсказка с видео: ").append(fresh.videoTextHint.take(120))
                        append("\n🔗 ").append(fresh.tiktokUrl)
                        if (markup != null) append("\n\nПолная версия на площадках 👇")
                    }

                    BotState.setActivity("Отправляю MP3 (#$jobId)...")
                    setStatus("📤 Отправляю ${if (usingFull) "полную версию" else "MP3"} (#$jobId)…")
                    tgTyping(cfg, fresh.chatId, "upload_document")
                    sentMsgId = tgSendAudioFile(
                        token = cfg.botToken,
                        chatId = fresh.chatId,
                        audioFile = if (usingFull) fullFile!! else tmpAudioFile,
                        fileName = fileName,
                        title = title,
                        performer = artist,
                        caption = caption,
                        replyToMsgId = fresh.messageId,
                        replyMarkup = markup,
                        thumbBytes = thumbBytes,
                    )
                    BotState.recordSent(ctx)
                    UserStore.recordSent(ctx, fresh.userId)
                    BotState.log("[#$jobId] Отправлено MP3: $fileName" + if (usingFull) " (полная версия, $fullTrackSource)" else "")
                }
            } finally {
                tmpAudioFile.delete()
                fullTrackFile?.delete()
            }

            QueueStore.update(ctx, item.id) {
                it.copy(
                    title = title,
                    artist = artist,
                    album = album,
                    coverUrl = coverUrl,
                    downloadedAtMs = System.currentTimeMillis(),
                    fileUri = if (savedFileUri.isNotBlank()) savedFileUri else it.fileUri,
                    sentMessageId = if (sentMsgId > 0L) sentMsgId else it.sentMessageId,
                    status = QueueStatus.DONE,
                    errorNote = "",
                )
            }
            ok = true
        } catch (err: Throwable) {
            BotState.recordError(ctx)
            val human = humanizeError(err)
            setStatus("😔 Не получилось (#$jobId)")
            BotState.log("[#$jobId] Тех. ошибка: ${err.message}")
            QueueStore.update(ctx, item.id) {
                it.copy(status = QueueStatus.ERROR, errorNote = human)
            }

        } finally {
            if (BotState.running.value) {
                BotState.setActivity("Онлайн • жду ссылки TikTok")
            }
        }
        return ok
    }

    /** v1.5.0: после пакетной загрузки — либо обновить очередь с кнопками, либо показать итог. */
    private fun finishQueueBatch(cfg: BotConfig, chatId: String, replyToMsgId: Long, statusMsgId: Long, sent: Int, total: Int) {
        val left = QueueStore.pendingForChat(chatId)
        if (left.isNotEmpty()) {
            sendOrUpdateQueueSummary(cfg, chatId, replyToMsgId)
            return
        }
        summaryPrefs.edit().remove(chatId).apply()
        val failed = (total - sent).coerceAtLeast(0)
        val text = if (failed == 0) "✅ Готово: отправлено $sent" else "✅ Готово: отправлено $sent из $total, ошибок: $failed"
        showMenuScreen(cfg, chatId, statusMsgId, text, buildBackMenuKeyboard(), replyToMsgId)
    }

    fun processCallback(cfg: BotConfig, cb: JSONObject) {
        val cbId = cb.optString("id")
        val data = cb.optString("data")
        val from = cb.optJSONObject("from")
        val msg = cb.optJSONObject("message") ?: return
        val chat = msg.optJSONObject("chat") ?: return
        val chatId = chat.optLong("id").toString()
        val msgId = msg.optLong("message_id")
        val userId = from?.optLong("id")?.toString() ?: chatId
        val username = from?.optString("username")?.ifBlank { chat.optString("username", "") } ?: ""

        fun answer(text: String = "") {
            runCatching {
                val body = JSONObject().put("callback_query_id", cbId)
                if (text.isNotBlank()) body.put("text", text)
                tgPost(cfg.botToken, "answerCallbackQuery", body)
            }
        }

        if (!cfg.isAllowed(chatId, userId, username)) {
            runCatching {
                tgPost(cfg.botToken, "answerCallbackQuery", JSONObject().put("callback_query_id", cbId))
            }
            return
        }

        if (data.startsWith("fb:")) {
            answer(if (data.startsWith("fb:1")) "Спасибо!" else "Учтём.")
            val parts = data.split(":")
            val value = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val itemId = parts.getOrNull(2).orEmpty()
            if (itemId.isNotBlank()) {
                QueueStore.update(ctx, itemId) { it.copy(recognitionFeedback = value) }
                BotState.log("[feedback] item=$itemId value=$value")
            }
            return
        }

        when (data) {
            "m:menu" -> {
                answer()
                showMenuScreen(cfg, chatId, msgId, buildMenuText(), buildMenuKeyboard())
            }
            "m:status" -> {
                answer()
                showMenuScreen(cfg, chatId, msgId, buildStatusText(chatId), buildStatusKeyboard())
            }
            "m:queue" -> {
                answer()
                sendOrUpdateQueueSummary(cfg, chatId, msgId, msgId)
            }
            "m:help" -> {
                answer()
                showMenuScreen(cfg, chatId, msgId, buildHelpText(), buildBackMenuKeyboard())
            }
            "m:errors" -> {
                answer()
                showMenuScreen(cfg, chatId, msgId, buildErrorsText(chatId), buildErrorsKeyboard())
            }
            "q:all" -> {
                val pending = QueueStore.pendingForChat(chatId).reversed()
                val statusMsgId = msg.optLong("message_id")
                runCatching {
                    tgPost(
                        cfg.botToken,
                        "answerCallbackQuery",
                        JSONObject()
                            .put("callback_query_id", cbId)
                            .put("text", if (pending.isEmpty()) "Очередь пуста" else "Начинаю загрузку (${pending.size})...")
                    )
                }
                if (pending.isEmpty()) {
                    summaryPrefs.edit().remove(chatId).apply()
                    sendOrUpdateQueueSummary(cfg, chatId, statusMsgId, statusMsgId)
                    return
                }
                tgTyping(cfg, chatId)
                var sent = 0
                pending.forEachIndexed { index, item ->
                    tgEditStatus(
                        cfg,
                        chatId,
                        statusMsgId,
                        "⏳ Скачиваю ${index + 1} из ${pending.size}: ${item.artist} — ${item.title}",
                        removeKeyboard = true
                    )
                    if (processQueueItem(cfg, item, sendToTelegram = true, statusMsgId = statusMsgId)) sent++
                }
                finishQueueBatch(cfg, chatId, statusMsgId, statusMsgId, sent, pending.size)
            }
            "q:last" -> {
                val latest = QueueStore.pendingForChat(chatId).firstOrNull()
                val statusMsgId = msg.optLong("message_id")
                runCatching {
                    tgPost(
                        cfg.botToken,
                        "answerCallbackQuery",
                        JSONObject()
                            .put("callback_query_id", cbId)
                            .put("text", if (latest == null) "Очередь пуста" else "Загружаю последний трек...")
                    )
                }
                if (latest == null) {
                    summaryPrefs.edit().remove(chatId).apply()
                    sendOrUpdateQueueSummary(cfg, chatId, statusMsgId, statusMsgId)
                    return
                }
                tgTyping(cfg, chatId)
                tgEditStatus(cfg, chatId, statusMsgId, "⏳ Скачиваю: ${latest.artist} — ${latest.title}", removeKeyboard = true)
                val ok = processQueueItem(cfg, latest, sendToTelegram = true, statusMsgId = statusMsgId)
                finishQueueBatch(cfg, chatId, statusMsgId, statusMsgId, if (ok) 1 else 0, 1)
            }
            "q:clear" -> {
                val removed = QueueStore.clearPendingForChat(ctx, chatId)
                answer("Очередь очищена ($removed)")
                summaryPrefs.edit().remove(chatId).apply()
                sendOrUpdateQueueSummary(cfg, chatId, msgId, msgId)
            }
            else -> answer()
        }
    }

    fun processMessage(cfg: BotConfig, msg: JSONObject) {
        val chat = msg.optJSONObject("chat") ?: return
        val from = msg.optJSONObject("from")
        val chatId = chat.optLong("id").toString()
        val userId = from?.optLong("id")?.toString() ?: chatId
        val username = from?.optString("username")?.ifBlank { chat.optString("username", "") } ?: ""
        val msgId = msg.optLong("message_id")
        val text = msg.optString("text", msg.optString("caption", "")).trim()
        if (text.isEmpty()) return

        val displayName = listOf(
            from?.optString("first_name").orEmpty(),
            from?.optString("last_name").orEmpty(),
        ).filter { it.isNotBlank() }.joinToString(" ").ifBlank { chat.optString("title", "") }
        UserStore.recordSeen(ctx, userId, chatId, username, displayName)
        BotState.recordMessage(ctx, userId)

        if (!cfg.isAllowed(chatId, userId, username)) {
            BotState.recordIgnored(ctx)
            UserStore.recordIgnored(ctx, userId)
            BotState.log("Игнор (${cfg.accessMode}): ${if (username.isNotBlank()) "@$username" else userId}")
            return
        }

        val chatType = chat.optString("type", "private")
        val cmd = text.substringBefore(' ').substringBefore('@').lowercase(Locale.US)
        if (cmd == "/start") {
            // v1.5.0: вместо команд — кнопочное меню
            runCatching {
                tgPost(
                    cfg.botToken,
                    "sendMessage",
                    JSONObject()
                        .put("chat_id", chatId)
                        .put("text", "Привет! Присылай ссылки на TikTok — я сложу их в очередь с превью, а ты сможешь скачать MP3 кнопкой ниже или прямо в приложении 🎵")
                        .put("reply_to_message_id", msgId)
                        .put("reply_markup", buildMenuKeyboard())
                )
            }
            return
        }

        val rawUrls = LinkedHashSet<String>()
        val seenNorm = HashSet<String>()
        fun addCandidate(raw: String) {
            val cleaned = raw.trim().trimEnd('.', ',', ';', ')', ']', '!', '?', '>', '"', '\'', '»')
            if (cleaned.isBlank() || !tiktokRegex.containsMatchIn(cleaned)) return
            val norm = cleaned.substringBefore('?').trimEnd('/').lowercase()
            if (seenNorm.add(norm)) rawUrls.add(cleaned)
        }
        tiktokRegex.findAll(text).forEach { addCandidate(it.value) }
        // Also extract hidden hyperlinks (text_link) from text & caption entities
        listOf("entities", "caption_entities").forEach { key ->
            val arr = msg.optJSONArray(key) ?: return@forEach
            for (i in 0 until arr.length()) {
                val ent = arr.optJSONObject(i) ?: continue
                if (ent.optString("type") == "text_link") {
                    addCandidate(ent.optString("url"))
                }
            }
        }
        val urls = rawUrls.toList()
        if (urls.isEmpty()) {
            // v1.5.0: в личке подсказываем и даём меню, в группах молчим, чтобы не спамить
            if (chatType == "private") {
                runCatching {
                    tgPost(
                        cfg.botToken,
                        "sendMessage",
                        JSONObject()
                            .put("chat_id", chatId)
                            .put("text", "Пришли ссылку на TikTok 🎵\n\nКнопки ниже — статус бота, очередь и помощь.")
                            .put("reply_to_message_id", msgId)
                            .put("reply_markup", buildMenuKeyboard())
                    )
                }
            }
            return
        }

        UserStore.recordLinks(ctx, userId, urls.size)
        if (urls.size > 1) {
            BotState.log("Найдено ссылок в одном сообщении: ${urls.size}")
        }
        tgTyping(cfg, chatId)

        // v1.5.0: мгновенный отклик в Telegram — статус-сообщение, которое правится по ходу
        var statusMsgId = 0L
        if (cfg.replyStatus) {
            val ack = if (urls.size > 1) "⏳ Принял ссылок: ${urls.size}. Разбираю…" else "⏳ Принял ссылку. Разбираю…"
            runCatching {
                val res = tgPost(
                    cfg.botToken,
                    "sendMessage",
                    JSONObject()
                        .put("chat_id", chatId)
                        .put("text", ack)
                        .put("reply_to_message_id", msgId)
                )
                statusMsgId = res.optJSONObject("result")?.optLong("message_id") ?: 0L
            }
        }
        fun setStatus(text: String) {
            if (cfg.replyStatus && statusMsgId > 0L) tgEditStatus(cfg, chatId, statusMsgId, text)
        }

        var addedCount = 0
        try {
            for ((idx, url) in urls.withIndex()) {
                if (urls.size > 1) setStatus("🔍 Сканирую ${idx + 1} из ${urls.size}…")
                try {
                    val item = scanToQueue(url, chatId, userId, msgId) { progress ->
                        setStatus(if (urls.size > 1) "$progress (${idx + 1}/${urls.size})" else progress)
                    }
                    addedCount++
                    if (!cfg.queueMode || cfg.autoProcess) {
                        processQueueItem(cfg, item, sendToTelegram = true, statusMsgId = if (cfg.replyStatus) statusMsgId else 0L)
                    } else {
                        setStatus("✅ Добавлено: ${item.artist} — ${item.title}")
                    }
                } catch (err: Throwable) {
                    BotState.recordError(ctx)
                    UserStore.recordError(ctx, userId)
                    val jobId = makeJobId()
                    val human = humanizeError(err)
                    BotState.log("[#$jobId] Ошибка сканирования: ${err.message}")
                    setStatus("😔 Не удалось прочитать ролик")
                    val norm = url.substringBefore('?').trimEnd('/').lowercase()
                    QueueStore.add(ctx, QueueItem(
                        id = java.util.UUID.randomUUID().toString(),
                        jobId = jobId,
                        chatId = chatId,
                        userId = userId,
                        messageId = msgId,
                        tiktokUrl = url,
                        normUrl = norm,
                        title = url,
                        artist = "TikTok",
                        status = QueueStatus.ERROR,
                        errorNote = human,
                    ))
                }
            }
            if (cfg.queueMode && QueueStore.pendingForChat(chatId).isNotEmpty()) {
                sendOrUpdateQueueSummary(cfg, chatId, msgId)
            }
        } finally {
            if (statusMsgId > 0L) tgDeleteMessage(cfg, chatId, statusMsgId)
            if (BotState.running.value) {
                BotState.setActivity("Онлайн • жду ссылки TikTok")
            }
        }
    }
}
