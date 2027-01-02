package com.personal.tiktokmp3bot.ui.preview

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import com.personal.tiktokmp3bot.BotEngine
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.core.QueueItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Диалог предпросмотра видео/звука трека из очереди.
 * v1.4.2: видео → (при отказе) обновление ссылок → ещё раз видео → звук → поток.
 * v1.9.8 (F1): вынесено из `MainActivity`.
 */
fun showPreviewDialog(
    activity: AppCompatActivity,
    scope: CoroutineScope,
    item: QueueItem,
    refreshStreamUrls: suspend (QueueItem) -> QueueItem,
) {
    val dialog = Dialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val pad = (16 * activity.resources.displayMetrics.density).toInt()
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_hero_card)
        setPadding(pad, pad, pad, pad)
    }

    val titleView = TextView(activity).apply {
        text = "${item.artist} — ${item.title}"
        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        maxLines = 2
    }
    val statusView = TextView(activity).apply {
        text = "Загружаю поток для предпросмотра..."
        setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        textSize = 12f
        setPadding(0, pad / 3, 0, pad / 2)
    }
    val videoContainer = FrameLayout(activity).apply {
        setBackgroundColor(Color.BLACK)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (380 * activity.resources.displayMetrics.density).toInt()
        )
    }
    val videoView = VideoView(activity).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
        val mc = MediaController(activity)
        mc.setAnchorView(videoContainer)
        setMediaController(mc)
    }
    videoContainer.addView(videoView)

    var externalUrl = item.videoUrl.ifBlank { item.audioUrl }.ifBlank { item.tiktokUrl }
    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = pad / 2 }
    }
    val browserBtn = AppCompatButton(activity).apply {
        text = "В браузере"
        isAllCaps = false
        setBackgroundResource(R.drawable.bg_btn_secondary)
        setTextColor(ContextCompat.getColor(context, R.color.accent_solid))
        layoutParams = LinearLayout.LayoutParams(
            0,
            (44 * activity.resources.displayMetrics.density).toInt(),
            1f
        ).apply { marginEnd = pad / 2 }
        stateListAnimator = null
        setOnClickListener {
            val target = if (externalUrl.startsWith("http")) externalUrl else item.tiktokUrl
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                .onFailure { Toast.makeText(activity, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show() }
        }
    }
    val closeBtn = AppCompatButton(activity).apply {
        text = "Закрыть"
        isAllCaps = false
        setBackgroundResource(R.drawable.bg_btn_secondary)
        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        layoutParams = LinearLayout.LayoutParams(
            0,
            (44 * activity.resources.displayMetrics.density).toInt(),
            1f
        )
        stateListAnimator = null
        setOnClickListener {
            videoView.stopPlayback()
            dialog.dismiss()
        }
    }
    btnRow.addView(browserBtn)
    btnRow.addView(closeBtn)

    root.addView(titleView)
    root.addView(statusView)
    root.addView(videoContainer)
    root.addView(btnRow)

    dialog.setContentView(root)
    dialog.window?.setLayout(
        (activity.resources.displayMetrics.widthPixels * 0.92).toInt(),
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
    dialog.window?.setGravity(Gravity.CENTER)
    dialog.setOnDismissListener { videoView.stopPlayback() }
    dialog.show()

    scope.launch {
        val previewClient = OkHttpClient.Builder()
            .cookieJar(BotEngine.sharedCookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        val local: Pair<File, Boolean>? = withContext(Dispatchers.IO) {
            runCatching {
                val now = System.currentTimeMillis()
                var refreshed = false
                var fresh = item
                if (item.videoUrl.isBlank() || item.audioUrl.isBlank() || now - maxOf(item.updatedAtMs, item.addedAtMs) > 15 * 60_000L) {
                    // ошибка обновления не должна ломать превью — играем тем, что уже есть
                    fresh = runCatching { refreshStreamUrls(item) }.getOrDefault(item)
                    refreshed = true
                }
                val firstVideo = fresh.videoUrl.takeIf { it.isNotBlank() }
                    ?.let { PreviewCache.download(previewClient, activity.cacheDir, it, item.jobId, true) }
                if (firstVideo != null) return@runCatching (firstVideo to true)
                // v1.4.3: одно обновление ссылок (если ещё не делали) + один повтор видео без запрета
                // «та же ссылка» — повторный запрос может вернуть рабочий URL после кулдауна tikwm
                if (!refreshed) {
                    fresh = runCatching { refreshStreamUrls(fresh) }.getOrDefault(fresh)
                }
                val retryVideo = fresh.videoUrl.takeIf { it.isNotBlank() }
                    ?.let { PreviewCache.download(previewClient, activity.cacheDir, it, item.jobId, true) }
                if (retryVideo != null) return@runCatching (retryVideo to true)
                val audio = fresh.audioUrl.takeIf { it.isNotBlank() }
                    ?.let { PreviewCache.download(previewClient, activity.cacheDir, it, item.jobId, false) }
                if (audio != null) return@runCatching (audio to false)
                null
            }.getOrNull()
        }
        if (local != null) {
            videoView.setVideoURI(Uri.fromFile(local.first))
            videoView.setOnPreparedListener {
                statusView.text = if (local.second) "Видео из кеша на устройстве"
                else "Видео недоступно — играет только звук"
                videoView.start()
            }
        } else {
            // запасной путь: прямой поток без скачивания
            val streamUrl = withContext(Dispatchers.IO) {
                runCatching {
                    val fresh = runCatching { refreshStreamUrls(item) }.getOrDefault(item)
                    fresh.videoUrl.ifBlank { fresh.audioUrl }
                }.getOrDefault("")
            }
            if (streamUrl.isBlank()) {
                statusView.text = "Не удалось получить ссылку на видео"
                return@launch
            }
            externalUrl = streamUrl
            val streamHeaders = mutableMapOf(
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                "Accept" to "*/*",
            )
            val shost = runCatching { Uri.parse(streamUrl).host?.lowercase() ?: "" }.getOrDefault("")
            if (shost.contains("tiktok") || shost.contains("byteoversea") || shost.contains("ibyteimg")) {
                streamHeaders["Referer"] = "https://www.tiktok.com/"
            }
            val ck = BotEngine.cookieHeaderFor(streamUrl)
            if (ck.isNotBlank()) streamHeaders["Cookie"] = ck
            videoView.setVideoURI(Uri.parse(streamUrl), streamHeaders)
            videoView.setOnPreparedListener {
                statusView.text = "Потоковый предпросмотр"
                videoView.start()
            }
        }
        videoView.setOnErrorListener { _, _, _ ->
            statusView.text = "Не удалось воспроизвести — попробуй нажать ↓ MP3"
            true
        }
    }
}
