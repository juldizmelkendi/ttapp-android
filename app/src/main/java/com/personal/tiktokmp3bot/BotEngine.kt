package com.personal.tiktokmp3bot

import com.personal.tiktokmp3bot.core.BotConfig
import com.personal.tiktokmp3bot.core.BotState
import com.personal.tiktokmp3bot.core.QueueItem
import com.personal.tiktokmp3bot.core.QueueStatus
import com.personal.tiktokmp3bot.core.QueueStore
import com.personal.tiktokmp3bot.core.UserStore
import com.personal.tiktokmp3bot.network.FullTrackFinder
import com.personal.tiktokmp3bot.network.VideoTextRecognizer
import com.personal.tiktokmp3bot.sync.LanSyncClient

import com.personal.tiktokmp3bot.recognize.RecognitionMatching
import com.personal.tiktokmp3bot.recognize.RecognitionSelector
import com.personal.tiktokmp3bot.recognize.AudioSampler
import com.personal.tiktokmp3bot.recognize.DurationLookup
import com.personal.tiktokmp3bot.recognize.RecognitionEngines
import com.personal.tiktokmp3bot.core.common.ErrorCatalog
import com.personal.tiktokmp3bot.core.common.Format
import com.personal.tiktokmp3bot.core.common.ScanException
import com.personal.tiktokmp3bot.telegram.api.TelegramApi
import com.personal.tiktokmp3bot.telegram.action.ItemStatusReporter
import com.personal.tiktokmp3bot.queue.ItemState
import com.personal.tiktokmp3bot.queue.StateMachine
import com.personal.tiktokmp3bot.telegram.action.TypingHeartbeat
import com.personal.tiktokmp3bot.telegram.incoming.MessageCleanup
import com.personal.tiktokmp3bot.telegram.render.ButtonsBuilder
import com.personal.tiktokmp3bot.telegram.render.MenuBuilder
import com.personal.tiktokmp3bot.telegram.render.StatusTextBuilder
import com.personal.tiktokmp3bot.media.Downloader
import com.personal.tiktokmp3bot.media.FileSaver
import com.personal.tiktokmp3bot.ingest.limiter.TikTokRateLimiter
import com.personal.tiktokmp3bot.ingest.resolver.ShortUrlResolver
import com.personal.tiktokmp3bot.ingest.resolver.TikTokCookieJar
import com.personal.tiktokmp3bot.ingest.probe.VideoUrlProbe
import com.personal.tiktokmp3bot.ingest.sources.CobaltSource
import com.personal.tiktokmp3bot.ingest.sources.TikwmSource
import com.personal.tiktokmp3bot.ingest.sources.TikTokWebSource

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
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

class BotEngine(private val ctx: Context) {
    companion object {
        val sharedCookieJar: okhttp3.CookieJar get() = TikTokCookieJar.shared
        fun cookieHeaderFor(url: String): String = TikTokCookieJar.cookieHeaderFor(url)
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(sharedCookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val recognitionEngines by lazy { RecognitionEngines(client) }
    private val tiktokRegex = Regex("https?://(?:[a-z0-9-]+\\.)*tiktok\\.com/[^\\s<>\\\"']+", RegexOption.IGNORE_CASE)

    // v1.9.2: темп и адаптивный backoff вынесены в ingest/limiter/TikTokRateLimiter
    private val rateLimiter = TikTokRateLimiter()

    private fun paceTikTok() = rateLimiter.paceTikTok()
    private fun paceTikwm() = rateLimiter.paceTikwm()
    private fun resetTikwmBackoff() = rateLimiter.resetTikwmBackoff()

    private fun noteTikwmBlocked(jobId: String, msg: String) {
        val (strikes, backoffMs) = rateLimiter.noteTikwmBlocked()
        BotState.log("[#$jobId] tikwm блокирует ($msg) — пауза ${backoffMs / 1000}с (попытка $strikes)")
    }

    private fun isTikTokBlockMsg(msg: String): Boolean = TikTokRateLimiter.isTikTokBlockMsg(msg)

    /** v1.4.1: сокращённые ссылки (vt./vm., /t/CODE/) -> канонический адрес www.tiktok.com/@user/video/ID. */
    private fun resolveTikTokUrl(url: String, jobId: String): String =
        ShortUrlResolver.resolve(
            client = client,
            url = url,
            pace = { paceTikTok() },
            onResolved = { resolved -> BotState.log("[#$jobId] Ссылка раскрыта: $resolved") },
        )

    // AudD circuit breaker перенесён в recognize/RecognitionEngines

    // One summary message ID per chat so queue updates edit in place (zero chat spam)
    private val summaryPrefs by lazy { ctx.getSharedPreferences("tiktok_mp3_summary_ids", Context.MODE_PRIVATE) }

    fun makeJobId(): String = UUID.randomUUID().toString().replace("-", "").take(4).uppercase(Locale.US)

    fun humanizeError(err: Throwable): String = ErrorCatalog.humanizeError(err)

    fun humanFromRaw(rawLower: String): String = ErrorCatalog.humanFromRaw(rawLower)

    fun tgPost(token: String, method: String, body: JSONObject): JSONObject =
        TelegramApi.tgPost(token, method, body)

    /** v1.5.0: «печатает…» в Telegram (делегат TelegramApi). */
    private fun tgTyping(cfg: BotConfig, chatId: String, action: String = "typing") =
        TelegramApi.tgTyping(cfg, chatId, action)

    /** v1.5.0: редактировать статус-сообщение (делегат TelegramApi). */
    private fun tgEditStatus(
        cfg: BotConfig,
        chatId: String,
        messageId: Long,
        text: String,
        removeKeyboard: Boolean = false,
    ): Boolean = TelegramApi.tgEditStatus(cfg, chatId, messageId, text, removeKeyboard)

    private fun tgDeleteMessage(cfg: BotConfig, chatId: String, messageId: Long) =
        TelegramApi.tgDeleteMessage(cfg, chatId, messageId)

    /** v1.9.6: per-item статус-сообщение у ссылки (§19.3, F5/F7). Возвращает message_id. */
    private fun sendItemStatusMessage(cfg: BotConfig, chatId: String, replyToMsgId: Long, text: String): Long {
        if (cfg.botToken.isBlank() || chatId.isBlank()) return 0L
        return runCatching {
            val body = JSONObject()
                .put("chat_id", chatId)
                .put("text", text)
            if (replyToMsgId > 0L) {
                body.put("reply_to_message_id", replyToMsgId)
                body.put("allow_sending_without_reply", true)
            }
            tgPost(cfg.botToken, "sendMessage", body)
                .optJSONObject("result")?.optLong("message_id") ?: 0L
        }.getOrDefault(0L)
    }

    /** v1.9.6: ошибка пункта остаётся в чате с кнопкой «Повторить» (§19.2). */
    private fun editStatusWithRetry(cfg: BotConfig, chatId: String, messageId: Long, text: String, itemId: String) {
        if (cfg.botToken.isBlank() || chatId.isBlank() || messageId <= 0L) return
        runCatching {
            val kb = JSONObject().put(
                "inline_keyboard",
                JSONArray().put(
                    JSONArray().put(
                        JSONObject().put("text", "🔁 Повторить").put("callback_data", "r:$itemId")
                    )
                )
            )
            tgPost(
                cfg.botToken,
                "editMessageText",
                JSONObject()
                    .put("chat_id", chatId)
                    .put("message_id", messageId)
                    .put("text", text)
                    .put("reply_markup", kb)
            )
        }
    }

    private fun fmtUptime(ms: Long): String = StatusTextBuilder.fmtUptime(ms)

    // v1.5.0: меню в Telegram вместо команд
    private fun buildMenuText(): String = MenuBuilder.buildMenuText()

    private fun buildMenuKeyboard(): JSONObject = MenuBuilder.buildMenuKeyboard()

    private fun buildBackMenuKeyboard(): JSONObject = MenuBuilder.buildBackMenuKeyboard()

    private fun buildStatusKeyboard(): JSONObject = MenuBuilder.buildStatusKeyboard()

    private fun buildStatusText(chatId: String): String {
        val pending = QueueStore.pendingForChat(chatId).size
        val globalPending = QueueStore.pendingAll().size
        val uptimeMs = BotState.startedAtMs.value.let { if (it > 0L) System.currentTimeMillis() - it else 0L }
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        return StatusTextBuilder.buildStatusText(
            running = BotState.running.value,
            pending = pending,
            globalPending = globalPending,
            sentCount = BotState.sentCount.value,
            recognizedCount = BotState.recognizedCount.value,
            lastActivity = BotState.lastActivity.value,
            uptimeMs = uptimeMs,
            updatedTime = time,
        )
    }

    private fun buildHelpText(): String = MenuBuilder.buildHelpText()

    private fun buildErrorsText(chatId: String): String =
        StatusTextBuilder.buildErrorsText(
            QueueStore.pendingForChat(chatId)
                .filter { it.status == QueueStatus.ERROR }
                .map { it.tiktokUrl to it.errorNote }
        )

    private fun buildErrorsKeyboard(): JSONObject = MenuBuilder.buildErrorsKeyboard()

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
            if (replyToMsgId > 0L) body.put("reply_to_message_id", replyToMsgId).put("allow_sending_without_reply", true)
            tgPost(cfg.botToken, "sendMessage", body)
        }
    }

    private fun readPrefixBytes(file: File, maxBytes: Int): ByteArray =
        AudioSampler.readPrefixBytes(file, maxBytes)

    /** Reads a slice starting around [offsetFraction] of the file, aligned to an MP3 frame sync header. */
    private fun readSampleWindow(file: File, maxBytes: Int, offsetFraction: Double): ByteArray =
        AudioSampler.readSampleWindow(file, maxBytes, offsetFraction)

    private fun isLikelyGenericMatch(artist: String, title: String): Boolean =
        RecognitionMatching.isLikelyGenericMatch(artist, title)

    private fun fetchOfficialDurationSec(artist: String, title: String): Int =
        DurationLookup.fetchOfficialDurationSec(client, artist, title)

    private fun fmtDur(sec: Int): String = Format.fmtDur(sec)

    private fun saveFileCopyToFolder(treeUriStr: String, fileName: String, audioFile: File, jobId: String): String =
        FileSaver.saveFileCopyToFolder(ctx, treeUriStr, fileName, audioFile, jobId)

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
    ): Long = TelegramApi.sendAudioFile(
        client = client,
        token = token,
        chatId = chatId,
        audioFile = audioFile,
        fileName = fileName,
        title = title,
        performer = performer,
        caption = caption,
        replyToMsgId = replyToMsgId,
        replyMarkup = replyMarkup,
        thumbBytes = thumbBytes,
    )

    private fun downloadToTempFile(url: String, jobId: String, maxBytes: Long = 49L * 1024L * 1024L): java.io.File =
        Downloader.downloadToTempFile(client, ctx.cacheDir, url, jobId, maxBytes)

    private fun downloadBytes(url: String, maxBytes: Long = 49L * 1024L * 1024L): ByteArray =
        Downloader.downloadBytes(client, url, maxBytes)

    private fun isRateLimitMsg(msg: String): Boolean = TikTokRateLimiter.isRateLimitMsg(msg)

    private fun parseTikwmData(rawBody: String, httpCode: Int): JSONObject =
        TikwmSource.parseTikwmData(rawBody, httpCode)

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
                    rateLimiter.backoff(backoffMs)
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
    private fun extractTikTokVideoPlayUrls(video: JSONObject?): List<String> =
        TikTokWebSource.extractTikTokVideoPlayUrls(video)

    /** v1.3 fallback: self-hosted cobalt (audio) + TikTok oEmbed for metadata. */
    private fun fetchViaCobalt(url: String, jobId: String, cfg: BotConfig): JSONObject {
        val apiUrl = cfg.cobaltApiUrl.trim()
        if (apiUrl.isBlank()) throw RuntimeException("не настроен (укажи Cobalt URL в настройках)")
        val base = apiUrl.trimEnd('/') + "/"
        val body = CobaltSource.buildRequestBody(url)
        val rb = Request.Builder()
            .url(base)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
        if (cfg.cobaltApiKey.isNotBlank()) rb.header("Authorization", "Api-Key ${cfg.cobaltApiKey.trim()}")
        val dlUrl = client.newCall(rb.post(body.toString().toRequestBody(jsonType)).build()).execute().use { resp ->
            CobaltSource.parseCobaltUrl(resp.body?.string() ?: "", resp.code)
        }
        val oembed = runCatching {
            val enc = URLEncoder.encode(url, "UTF-8")
            val req = Request.Builder()
                .url("https://www.tiktok.com/oembed?url=$enc")
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build()
            client.newCall(req).execute().use { it.body?.string() ?: "{}" }
        }.getOrNull()?.let { runCatching { JSONObject(it) }.getOrNull() }
        BotState.log("[#$jobId] Аудио получено через cobalt")
        return CobaltSource.buildAudioPayload(dlUrl, oembed)
    }

    /** v1.4.1: TikTok audio chain с троттлингом: tikwm (2 хоста, пауза после 403) -> прямое TikTok -> cobalt. */
    fun fetchTikTokAudio(url: String, jobId: String, cfgOverride: BotConfig? = null): JSONObject {
        val cfg = cfgOverride ?: BotConfig.load(ctx)
        val reasons = mutableListOf<String>()
        val resolved = resolveTikTokUrl(url, jobId)
        val cooldownLeftSec = rateLimiter.cooldownLeftSec()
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

    private fun recognizeWithShazamNative(audioBytes: ByteArray, jobId: String): TrackRecognition? =
        recognitionEngines.recognizeWithShazamNative(audioBytes, jobId)

    private fun recognizeWithAudd(
        audioBytes: ByteArray,
        fileName: String,
        apiToken: String,
        jobId: String,
    ): TrackRecognition? = recognitionEngines.recognizeWithAudd(audioBytes, fileName, apiToken, jobId)

    private fun buildButtons(info: TrackRecognition): JSONObject = ButtonsBuilder.buildButtons(info)

    private fun appendFeedbackRow(markup: JSONObject?, itemId: String): JSONObject? =
        ButtonsBuilder.appendFeedbackRow(markup, itemId)

    private fun buildQueueKeyboard(count: Int, errorCount: Int = 0): JSONObject =
        ButtonsBuilder.buildQueueKeyboard(count, errorCount)

    private fun buildQueueDetailsKeyboard(count: Int, errorCount: Int = 0): JSONObject =
        ButtonsBuilder.buildQueueDetailsKeyboard(count, errorCount)

    private fun sendOrUpdateQueueSummary(cfg: BotConfig, chatId: String, replyToMsgId: Long, editMessageId: Long = 0L, expanded: Boolean = false) {
        val pending = QueueStore.pendingForChat(chatId)
        if (pending.isEmpty()) {
            val emptyText = StatusTextBuilder.buildQueueSummaryText(emptyList(), 0, 0)
            val emptyKb = ButtonsBuilder.buildEmptyQueueKeyboard()
            val target = editMessageId.takeIf { it > 0L } ?: summaryPrefs.getLong(chatId, 0L)
            showMenuScreen(cfg, chatId, target, emptyText, emptyKb, replyToMsgId)
            summaryPrefs.edit().remove(chatId).apply()
            return
        }
        val errorCount = pending.count { it.status == QueueStatus.ERROR }
        // v1.9.7: сводка top-5 или раскрытый список с богатыми состояниями (§19.9)
        val previewRows = pending.take(if (expanded) 25 else 5).map {
            StatusTextBuilder.QueuePreviewRow(
                isError = it.status == QueueStatus.ERROR,
                tiktokUrl = it.tiktokUrl,
                artist = it.artist,
                title = it.title,
                durationSec = it.durationSec,
                state = ItemState.of(it.itemState, it.status),
            )
        }
        val text = if (expanded) {
            StatusTextBuilder.buildQueueDetailsText(previewRows, pending.size, errorCount)
        } else {
            StatusTextBuilder.buildQueueSummaryText(previewRows, pending.size, errorCount)
        }
        val kb = if (expanded) buildQueueDetailsKeyboard(pending.size, errorCount) else buildQueueKeyboard(pending.size, errorCount)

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
                    .put("allow_sending_without_reply", true)
                    .put("reply_markup", kb)
            )
            val newId = res.getJSONObject("result").optLong("message_id")
            if (newId > 0L) summaryPrefs.edit().putLong(chatId, newId).apply()
        }
    }

    private fun safeFileName(artist: String, title: String): String =
        FileSaver.safeFileName(artist, title)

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

    private fun normUrl(url: String): String = url.substringBefore('?').trimEnd('/').lowercase()

    private fun itemLabel(item: QueueItem): String =
        if (item.title.isBlank() && item.artist.isBlank()) {
            "ссылка " + item.tiktokUrl.take(40) + if (item.tiktokUrl.length > 40) "…" else ""
        } else {
            "${item.artist} — ${item.title}"
        }

    /** v1.9.5: мгновенный приём ссылки в очередь — без сети (альманах §19.1, F5). */
    fun enqueuePending(url: String, chatId: String, userId: String, msgId: Long): QueueItem {
        val norm = normUrl(url)
        val existing = QueueStore.snapshotAll(ctx).firstOrNull { it.deletedAtMs == 0L && it.normUrl == norm }
        if (existing != null) {
            BotState.log("[#${existing.jobId}] Уже в очереди: ${itemLabel(existing)}")
            return existing
        }
        val jobId = makeJobId()
        val item = QueueItem(
            id = UUID.randomUUID().toString(),
            jobId = jobId,
            chatId = chatId,
            userId = userId,
            messageId = msgId,
            tiktokUrl = url,
            normUrl = norm,
            title = "",
            artist = "",
            status = QueueStatus.QUEUED,
            needsScan = true,
        )
        QueueStore.add(ctx, item)
        BotState.log("[#$jobId] Принято в очередь: $url")
        return item
    }

    /** v1.9.5: сеть для пункта очереди — превью, проверка видео, распознавание, OCR. */
    private fun hydrateItem(item: QueueItem, onProgress: ((String) -> Unit)? = null): QueueItem {
        val jobId = item.jobId
        val url = item.tiktokUrl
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
            || RecognitionMatching.isOriginalSoundTitle(musicTitle)
        // Для оригинальных звуков используем описание ролика, а не «оригинальный звук»
        val title = if (musicTitle.isNotBlank() && !RecognitionMatching.isOriginalSoundTitle(musicTitle))
            musicTitle
        else
            data.optString("title", "TikTok Audio").ifBlank { "TikTok Audio" }
        val artist = if (musicAuthor.isNotBlank())
            musicAuthor
        else
            data.optJSONObject("author")?.optString("nickname")?.ifBlank { null }
                ?: "TikTok"
        val duration = data.optInt("duration", musicInfo?.optInt("duration", 0) ?: 0)

        var recTitle = title.trim()
        var recArtist = artist.trim()
        var recAlbum = ""
        var recCover = coverUrl
        var recognized = false
        var officialSec = 0
        if (cfg.recognizeTracks && audioUrl.isNotBlank()) {
            BotState.setActivity("Определяю трек (#$jobId)...")
            onProgress?.invoke("🎧 Определяю трек (#$jobId)…")
            val prefix = runCatching { downloadPrefixBytes(audioUrl, 1_800_000) }.getOrNull()
            if (prefix != null && prefix.isNotEmpty()) {
                val shazamRec = runCatching { recognizeWithShazamNative(prefix, jobId) }.getOrNull()
                // v1.9.0: двойная проверка — AudD должен подтвердить Shazam (если доступен)
                val auddRec = runCatching { recognizeWithAudd(prefix, "audio.mp3", cfg.auddToken, jobId) }.getOrNull()
                // v1.9.4: единая логика выбора результата (recognize/RecognitionSelector)
                val tiktokOriginal = musicOriginal || musicTitle.isBlank()
                val sel = RecognitionSelector.select(shazamRec, auddRec, musicTitle, tiktokOriginal)
                val rec = sel.chosen
                if (rec != null) {
                    recTitle = rec.title
                    recArtist = rec.artist.ifBlank { recArtist }
                    recAlbum = rec.album
                    if (rec.coverUrl.isNotBlank()) recCover = rec.coverUrl
                    recognized = true
                    officialSec = runCatching { fetchOfficialDurationSec(recArtist, recTitle) }.getOrDefault(0)
                    BotState.log("[#$jobId] Распознано при сканировании (${rec.source}): $recArtist — $recTitle" +
                        if (sel.confirmed) " (Shazam и AudD совпали)" else "")
                } else {
                    val failedRec = when (sel.reason) {
                        RecognitionSelector.REASON_DISAGREED ->
                            "Shazam и AudD не совпали (${shazamRec?.artist} — ${shazamRec?.title} vs ${auddRec?.artist} — ${auddRec?.title})"
                        RecognitionSelector.REASON_SHAZAM_MISMATCH ->
                            "Shazam (${shazamRec?.artist} — ${shazamRec?.title}) не совпал с TikTok ($musicTitle)"
                        RecognitionSelector.REASON_AUDD_MISMATCH ->
                            "AudD (${auddRec?.artist} — ${auddRec?.title}) не совпал с TikTok ($musicTitle)"
                        else -> "Shazam/AudD: совпадений нет"
                    }
                    BotState.log("[#$jobId] Распознавание не принято: $failedRec")
                }
            } else {
                BotState.log("[#$jobId] Распознавание: не удалось скачать аудио для пробы")
            }
        }

        if (musicOriginal && !recognized) {
            // Оригинальный звук TikTok без распознавания: полный оригинал уже в TikTok
            officialSec = duration
            BotState.log("[#$jobId] TikTok: оригинальный звук (длит. ${fmtDur(duration)}) — поиск полной версии не нужен")
        }

        val videoHint = runCatching { VideoTextRecognizer.extractText(ctx, videoUrl, jobId) }.getOrDefault("")
        var scanned = item
        QueueStore.update(ctx, item.id) { cur ->
            scanned = cur.copy(
                title = recTitle,
                artist = recArtist,
                album = recAlbum,
                durationSec = duration,
                coverUrl = recCover,
                audioUrl = audioUrl,
                videoUrl = videoUrl,
                recognized = recognized,
                officialDurationSec = officialSec,
                musicOriginal = musicOriginal,
                videoTextHint = videoHint,
                needsScan = false,
            )
            scanned
        }
        BotState.log("[#$jobId] Данные ролика получены: ${itemLabel(scanned)}")
        return scanned
    }

    /** Приём ссылки и сразу сканирование (для одиночных вызовов). */
    fun scanToQueue(
        url: String,
        chatId: String,
        userId: String,
        msgId: Long,
        onProgress: ((String) -> Unit)? = null,
    ): QueueItem {
        val item = enqueuePending(url, chatId, userId, msgId)
        if (!item.needsScan) return item
        return hydrateItem(item, onProgress)
    }

    private fun probeVideoDetail(url: String): Pair<Boolean, String> =
        VideoUrlProbe.probeVideoDetail(client, url)

    fun isVideoUrlPlayable(url: String): Boolean = VideoUrlProbe.isVideoUrlPlayable(client, url)

    private fun isTikTokCdnUrl(url: String): Boolean = VideoUrlProbe.isTikTokCdnUrl(url)

    private fun videoCandidatesFrom(data: JSONObject): List<String> = VideoUrlProbe.videoCandidatesFrom(data)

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
    private fun downloadPrefixBytes(url: String, maxBytes: Int): ByteArray? =
        Downloader.downloadPrefixBytes(client, url, maxBytes)

    fun processQueueItem(cfg: BotConfig, item: QueueItem, sendToTelegram: Boolean = true, statusMsgId: Long = 0L): Boolean {
        val jobId = item.jobId
        val canStatus = sendToTelegram && cfg.botToken.isNotBlank() && item.chatId.isNotBlank() && statusMsgId > 0L
        // v1.9.6: без общего статус-сообщения пункт получает своё (per-item, §19.3)
        val useOwnStatus = sendToTelegram && cfg.botToken.isNotBlank() && item.chatId.isNotBlank() &&
            statusMsgId <= 0L && cfg.replyStatus
        val reporter = if (useOwnStatus) {
            ItemStatusReporter(
                send = { text -> sendItemStatusMessage(cfg, item.chatId, item.messageId, text) },
                edit = { id, text -> tgEditStatus(cfg, item.chatId, id, text) },
                delete = { id -> tgDeleteMessage(cfg, item.chatId, id) },
                onError = { id, text -> editStatusWithRetry(cfg, item.chatId, id, text, item.id) },
            ).also { it.start() }
        } else null
        fun setStatus(text: String) {
            when {
                reporter != null -> reporter.setText(text)
                canStatus -> tgEditStatus(cfg, item.chatId, statusMsgId, text)
            }
        }
        val needsHydrate = item.needsScan || (item.audioUrl.isBlank() && item.title.isBlank())
        QueueStore.update(ctx, item.id) {
            it.copy(status = QueueStatus.WORKING, itemState = ItemState.QUEUED.name, errorNote = "")
        }
        var stage = ItemState.QUEUED
        // v1.9.7: стадия пункта в богатом состоянии (§19.3); переход проверяет StateMachine
        fun setStage(state: ItemState, text: String) {
            if (StateMachine.canTransition(stage, state)) {
                stage = state
                QueueStore.update(ctx, item.id) { it.copy(itemState = state.name) }
            }
            setStatus(text)
        }
        BotState.setActivity("Скачиваю звук (#$jobId)...")
        if (needsHydrate) {
            setStage(ItemState.RESOLVING, "🔗 Читаю данные ролика (#$jobId)…")
        } else {
            setStage(ItemState.FETCHING, "⬇️ Скачиваю звук (#$jobId)…")
        }
        if (sendToTelegram) tgTyping(cfg, item.chatId)
        var ok = false

        try {
            // v1.9.5: пункт принят без сети — получаем превью и распознавание здесь (F5)
            val scannedItem = if (needsHydrate) {
                setStage(ItemState.RESOLVING, "🔍 Читаю данные ролика (#$jobId)…")
                hydrateItem(item) { progress -> setStage(ItemState.RESOLVING, progress) }
            } else {
                item
            }
            // v1.5.0: обновляем ссылку по последнему обновлению, а не по времени добавления
            val lastRefresh = maxOf(scannedItem.updatedAtMs, scannedItem.addedAtMs)
            val fresh = if (scannedItem.audioUrl.isBlank() || System.currentTimeMillis() - lastRefresh > 15 * 60_000L) {
                setStage(ItemState.RESOLVING, "🔄 Обновляю ссылку (#$jobId)…")
                refreshStreamUrls(scannedItem)
            } else {
                scannedItem
            }
            if (fresh.audioUrl.isBlank()) throw RuntimeException("no audio url")

            // v1.9.4: старые пункты очереди с локализованной меткой оригинала не считаем треком
            val isOriginalSound = fresh.musicOriginal || RecognitionMatching.isOriginalSoundTitle(fresh.title)
            var title = if (RecognitionMatching.isOriginalSoundTitle(fresh.title)) "TikTok Audio" else fresh.title.ifBlank { "TikTok Audio" }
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
                    setStage(ItemState.RECOGNIZING, "🎧 Определяю трек (#$jobId)…")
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

                    // v1.9.4: единая логика выбора результата (recognize/RecognitionSelector)
                    val tikTokOriginal = isOriginalSound || fresh.title.isBlank()
                    val sel = RecognitionSelector.select(shazamRec, auddRec, fresh.title, tikTokOriginal)
                    val rec = sel.chosen

                    if (rec != null) {
                        val other = if (rec === shazamRec) auddRec else shazamRec
                        if (other != null && !other.title.equals(rec.title, ignoreCase = true) &&
                            !isLikelyGenericMatch(other.artist, other.title)) {
                            altMatchNote = "Также похоже на (${other.source}): ${other.artist} — ${other.title}"
                        }
                    }

                    val useRec = rec != null && rec.title.isNotBlank()
                    if (!useRec) {
                        when (sel.reason) {
                            RecognitionSelector.REASON_DISAGREED ->
                                BotState.log("[#$jobId] Распознавание не принято: Shazam и AudD не совпали (${shazamRec?.artist} — ${shazamRec?.title} vs ${auddRec?.artist} — ${auddRec?.title})")
                            RecognitionSelector.REASON_SHAZAM_MISMATCH ->
                                BotState.log("[#$jobId] Распознавание не принято: ${shazamRec?.source} (${shazamRec?.artist} — ${shazamRec?.title}) не совпал с TikTok (${fresh.artist} — ${fresh.title})")
                            RecognitionSelector.REASON_AUDD_MISMATCH ->
                                BotState.log("[#$jobId] Распознавание не принято: ${auddRec?.source} (${auddRec?.artist} — ${auddRec?.title}) не совпал с TikTok (${fresh.artist} — ${fresh.title})")
                            else ->
                                BotState.log("[#$jobId] Распознавание не принято: Shazam/AudD совпадений нет (${fresh.artist} — ${fresh.title})")
                        }
                    }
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
                            setStage(ItemState.FULLTRACK, "💿 Ищу полную версию (#$jobId)…")
                            val stage = fullTrackStage(cfg, item, artist, title, officialSec, jobId, fileName)
                            fullTrackNote = stage.note
                            fullTrackFile = stage.fullFile
                            fullTrackSource = stage.source
                            fullStageCalled = true
                        }
                    }
                }

                if (isOriginalSound && officialSec <= 0) {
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
                        setStage(ItemState.FULLTRACK, "💿 Ищу полную версию (#$jobId)…")
                        val stage = fullTrackStage(cfg, item, artist, title, officialSec, jobId, fileName)
                        fullTrackNote = stage.note
                        fullTrackFile = stage.fullFile
                        fullTrackSource = stage.source
                        fullStageCalled = true
                    }
                }

                // Fallback: если трек не распознан, но есть метаданные TikTok — пробуем найти полную версию по ним
                if (!fullStageCalled && !isOriginalSound && cfg.findFullTrack && !fresh.recognized &&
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
                        setStage(ItemState.FULLTRACK, "💿 Ищу полную версию (#$jobId)…")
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
                    setStage(ItemState.SENDING, "📤 Отправляю ${if (usingFull) "полную версию" else "MP3"} (#$jobId)…")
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
                    itemState = ItemState.DONE.name,
                    errorNote = "",
                )
            }
            ok = true
            reporter?.finishSuccess()
        } catch (err: Throwable) {
            BotState.recordError(ctx)
            val human = humanizeError(err)
            setStatus("😔 Не получилось (#$jobId)")
            BotState.log("[#$jobId] Тех. ошибка: ${err.message}")
            QueueStore.update(ctx, item.id) {
                it.copy(status = QueueStatus.ERROR, errorNote = human, itemState = ItemState.fromError(human).name)
            }
            reporter?.finishError(StatusTextBuilder.buildItemErrorText(jobId, human))
        } finally {
            reporter?.close()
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

        if (data.startsWith("r:")) {
            val itemId = data.removePrefix("r:")
            val item = QueueStore.snapshotAll(ctx).firstOrNull { it.id == itemId && it.deletedAtMs == 0L }
            if (item == null) {
                answer("Пункт не найден")
                return
            }
            val state = ItemState.of(item.itemState, item.status)
            if (state == ItemState.DONE) {
                answer("Уже готово")
                return
            }
            answer("Повторяю…")
            tgTyping(cfg, chatId)
            QueueStore.update(ctx, item.id) {
                it.copy(
                    status = QueueStatus.QUEUED,
                    itemState = (StateMachine.retry(state) ?: ItemState.QUEUED).name,
                    errorNote = "",
                )
            }
            val ok = processQueueItem(cfg, item, sendToTelegram = true, statusMsgId = if (cfg.replyStatus) 0L else msgId)
            if (ok) tgDeleteMessage(cfg, chatId, msgId)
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
            "q:more" -> {
                answer()
                // v1.9.7: раскрыть список с per-item статусами (§19.9)
                sendOrUpdateQueueSummary(cfg, chatId, msgId, msgId, expanded = true)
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
                        "⏳ Скачиваю ${index + 1} из ${pending.size}: ${itemLabel(item)}",
                        removeKeyboard = true
                    )
                    if (processQueueItem(cfg, item, sendToTelegram = true, statusMsgId = if (cfg.replyStatus) 0L else statusMsgId)) sent++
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
                tgEditStatus(cfg, chatId, statusMsgId, "⏳ Скачиваю: ${itemLabel(latest)}", removeKeyboard = true)
                val ok = processQueueItem(cfg, latest, sendToTelegram = true, statusMsgId = if (cfg.replyStatus) 0L else statusMsgId)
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
                        .put("allow_sending_without_reply", true)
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
                            .put("allow_sending_without_reply", true)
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

        // v1.9.6: если пункты получат per-item статус, общее ack-сообщение не нужно
        val perItemStatus = cfg.replyStatus && (!cfg.queueMode || cfg.autoProcess)
        var statusMsgId = 0L
        if (cfg.replyStatus && !perItemStatus) {
            val ack = if (urls.size > 1) "⏳ Принял ссылок: ${urls.size}. Разбираю…" else "⏳ Принял ссылку. Разбираю…"
            runCatching {
                val res = tgPost(
                    cfg.botToken,
                    "sendMessage",
                    JSONObject()
                        .put("chat_id", chatId)
                        .put("text", ack)
                        .put("reply_to_message_id", msgId)
                        .put("allow_sending_without_reply", true)
                )
                statusMsgId = res.optJSONObject("result")?.optLong("message_id") ?: 0L
            }
        }
        fun setStatus(text: String) {
            if (cfg.replyStatus && statusMsgId > 0L) tgEditStatus(cfg, chatId, statusMsgId, text)
        }

        // v1.9.2: UX-канон §19 — heartbeat «печатает…» на всю обработку (F7)
        TypingHeartbeat.start(cfg, chatId).use {
        var addedCount = 0
        try {
            // v1.9.5: мгновенный приём — все ссылки попадают в очередь без сети (§19.1, F5)
            val enqueued = mutableListOf<QueueItem>()
            for (url in urls) {
                try {
                    val item = enqueuePending(url, chatId, userId, msgId)
                    enqueued.add(item)
                    addedCount++
                } catch (err: Throwable) {
                    BotState.recordError(ctx)
                    UserStore.recordError(ctx, userId)
                    val jobId = makeJobId()
                    val human = humanizeError(err)
                    BotState.log("[#$jobId] Ошибка приёма ссылки: ${err.message}")
                    setStatus("😔 Не удалось принять ссылку")
                    QueueStore.add(ctx, QueueItem(
                        id = java.util.UUID.randomUUID().toString(),
                        jobId = jobId,
                        chatId = chatId,
                        userId = userId,
                        messageId = msgId,
                        tiktokUrl = url,
                        normUrl = normUrl(url),
                        title = url,
                        artist = "TikTok",
                        status = QueueStatus.ERROR,
                        errorNote = human,
                    ))
                }
            }
            if (enqueued.isNotEmpty()) {
                setStatus(if (enqueued.size > 1) "✅ Принял ссылок: ${enqueued.size}. Очередь обновлена" else "✅ Принял ссылку. Очередь обновлена")
            }
            if (cfg.queueMode && QueueStore.pendingForChat(chatId).isNotEmpty()) {
                sendOrUpdateQueueSummary(cfg, chatId, msgId)
            }
            // Обработка идёт после приёма: сеть и распознавание не задерживают очередь
            if (!cfg.queueMode || cfg.autoProcess) {
                enqueued.forEachIndexed { idx, item ->
                    try {
                        setStatus(if (enqueued.size > 1) "🎧 Обрабатываю ${idx + 1} из ${enqueued.size}…" else "🎧 Обрабатываю ссылку…")
                        processQueueItem(cfg, item, sendToTelegram = true, statusMsgId = 0L)
                    } catch (err: Throwable) {
                        BotState.log("[#${item.jobId}] Ошибка обработки: ${err.message}")
                    }
                }
            }
        } finally {
            if (statusMsgId > 0L) tgDeleteMessage(cfg, chatId, statusMsgId)
            // v1.9.2: UX-канон §19.4 — зачистка сообщения юзера, когда все ссылки приняты (F6)
            MessageCleanup.cleanupIfAllAccepted(cfg, chatId, msgId, addedCount, urls.size)
            if (BotState.running.value) {
                BotState.setActivity("Онлайн • жду ссылки TikTok")
            }
        }
        }
    }
}
