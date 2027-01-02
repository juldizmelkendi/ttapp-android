package com.personal.tiktokmp3bot.ui.preview

import com.personal.tiktokmp3bot.core.BotState
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * v1.4.2: кеш файлов предпросмотра (видео/звук) и проверка mp4-заголовка.
 * v1.9.8 (F1): вынесено из `MainActivity`, чтобы диалог и кеш жили отдельно.
 */
object PreviewCache {
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MAX_BYTES = 90L * 1024L * 1024L
    private const val MIN_BYTES = 10_000L

    /** Referer TikTok нужен только для CDN TikTok; рабочим ссылкам tikwm он мешает (403). */
    fun needsTikTokReferer(host: String): Boolean =
        host.contains("tiktok") || host.contains("tiktokcdn") ||
            host.contains("byteoversea") || host.contains("ibyteimg")

    /** Настоящий mp4 начинается с «ftyp» на смещении 4 (а не HTML-страница или звук). */
    fun hasMp4Header(file: File): Boolean = runCatching {
        if (file.length() < 12L) return false
        FileInputStream(file).use { input ->
            val head = ByteArray(12)
            if (input.read(head) < 8) return false
            String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
        }
    }.getOrDefault(false)

    /** Скачать файл предпросмотра в кеш с заголовками. Имя зависит от URL: видео и звук не смешиваются. */
    fun download(
        client: OkHttpClient,
        cacheDir: File,
        url: String,
        jobId: String,
        isVideo: Boolean,
    ): File? {
        val dir = File(cacheDir, "preview").apply { mkdirs() }
        val safeJob = jobId.ifBlank { "preview" }
        val kind = if (isVideo) "video" else "audio"
        val ext = if (isVideo) "mp4" else "mp3"
        val key = Integer.toHexString(url.hashCode())
        val out = File(dir, "preview_${safeJob}_${kind}_$key.$ext")
        if (out.exists() && out.length() > MIN_BYTES && (!isVideo || hasMp4Header(out))) return out
        // убрать старые файлы этого job (прошлый формат кеша и старые ссылки)
        runCatching {
            dir.listFiles()?.filter {
                it != out && (it.name.startsWith("preview_${safeJob}_") || it.name == "preview_${safeJob}.bin")
            }?.forEach { it.delete() }
        }
        val host = runCatching { android.net.Uri.parse(url).host?.lowercase() ?: "" }.getOrDefault("")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .apply { if (needsTikTokReferer(host)) header("Referer", "https://www.tiktok.com/") }
            .get()
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    BotState.log("[#$safeJob] Превью $kind HTTP ${resp.code} ($host)")
                    return null
                }
                val body = resp.body ?: return null
                if (body.contentLength() > MAX_BYTES) return null
                var total = 0L
                body.byteStream().use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_BYTES) {
                                out.delete()
                                return null
                            }
                            output.write(buf, 0, n)
                        }
                    }
                }
                if (total <= MIN_BYTES || (isVideo && !hasMp4Header(out))) {
                    out.delete()
                    return null
                }
                out
            }
        } catch (_: Throwable) {
            out.delete()
            null
        }
    }
}
