package com.personal.tiktokmp3bot.ui

import com.personal.tiktokmp3bot.core.QueueItem
import com.personal.tiktokmp3bot.core.QueueStatus
import com.personal.tiktokmp3bot.core.UiFeedback
import com.personal.tiktokmp3bot.queue.ItemState
import com.personal.tiktokmp3bot.sync.LanSyncClient

import com.personal.tiktokmp3bot.R

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

class QueueAdapter(
    private val scope: CoroutineScope,
    private val onPreview: (QueueItem) -> Unit,
    private val onDownload: (QueueItem) -> Unit,
    private val onPullFromPc: (QueueItem) -> Unit,
    private val onOpenFile: (QueueItem) -> Unit,
    private val onOpenTelegram: (QueueItem) -> Unit,
    private val onRemove: (QueueItem) -> Unit,
    private val onFullRetry: (QueueItem) -> Unit,
) : ListAdapter<QueueItem, QueueAdapter.VH>(DIFF) {

    private val coverCache = object : LruCache<String, Bitmap>(48) {}
    private val fileExistsCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun invalidateFileCache(uriStr: String) {
        if (uriStr.isNotBlank()) fileExistsCache.remove(uriStr)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_queue_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        val ctx = holder.itemView.context

        holder.title.text = item.title.ifBlank { "TikTok Audio" }
        holder.artist.text = item.artist.ifBlank { "TikTok" }
        holder.date.text = formatDate(if (item.downloadedAtMs > 0L) item.downloadedAtMs else item.addedAtMs)
        if (item.durationSec > 0) {
            val m = item.durationSec / 60
            val s = item.durationSec % 60
            val base = "%d:%02d".format(m, s)
            holder.duration.text = if (item.officialDurationSec > item.durationSec + 18) {
                "$base / %d:%02d".format(item.officialDurationSec / 60, item.officialDurationSec % 60)
            } else base
            holder.duration.visibility = View.VISIBLE
        } else {
            holder.duration.visibility = View.GONE
        }

        // v1.9.7: стадия пункта из богатого состояния (§19.3)
        val itemState = ItemState.of(item.itemState, item.status)
        holder.status.text = if (item.status == QueueStatus.ERROR && item.errorNote.isNotBlank()) {
            "${itemState.emoji} ${itemState.label}: ${item.errorNote}"
        } else {
            "${itemState.emoji} ${itemState.label}"
        }
        val statusColor = when (item.status) {
            QueueStatus.QUEUED -> R.color.accent_solid
            QueueStatus.WORKING -> R.color.text_primary
            QueueStatus.DONE -> R.color.status_online
            QueueStatus.ERROR -> R.color.danger_text
        }
        holder.status.setTextColor(ContextCompat.getColor(ctx, statusColor))

        holder.downloadBtn.isEnabled = item.status != QueueStatus.WORKING
        holder.downloadBtn.text = when (item.status) {
            QueueStatus.WORKING -> "..."
            QueueStatus.DONE -> "✓ Ещё раз"
            else -> "↓ MP3"
        }

        val hasLocalUri = item.fileUri.isNotBlank()
        val cachedExists = if (hasLocalUri) fileExistsCache[item.fileUri] else null
        if (hasLocalUri && cachedExists == null) {
            val targetUri = item.fileUri
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val u = Uri.parse(targetUri)
                        if (u.scheme == "content") {
                            DocumentFile.fromSingleUri(ctx.applicationContext, u)?.exists() == true
                        } else {
                            File(u.path ?: "").exists()
                        }
                    }.getOrDefault(false)
                }
                fileExistsCache[targetUri] = ok
                val idx = currentList.indexOfFirst { it.id == item.id }
                if (idx >= 0) notifyItemChanged(idx)
            }
        }
        val localExists = cachedExists == true
        val hasRemoteHash = item.sha256.length == 64 && item.localPath.isNotBlank()
        val peerOnline = LanSyncClient.peerOnline.value
        when {
            hasLocalUri && cachedExists == false -> {
                holder.locationBadge.text = "• Файл удалён"
                holder.locationBadge.setTextColor(ContextCompat.getColor(ctx, R.color.danger_text))
                holder.locationBadge.visibility = View.VISIBLE
            }
            localExists && hasRemoteHash -> {
                holder.locationBadge.text = "• На обоих"
                holder.locationBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_online))
                holder.locationBadge.visibility = View.VISIBLE
            }
            localExists -> {
                holder.locationBadge.text = "• На телефоне"
                holder.locationBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_online))
                holder.locationBadge.visibility = View.VISIBLE
            }
            hasRemoteHash -> {
                holder.locationBadge.text = if (peerOnline) "• На ПК" else "• MP3 готов"
                holder.locationBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_online))
                holder.locationBadge.visibility = View.VISIBLE
            }
            else -> {
                holder.locationBadge.text = ""
                holder.locationBadge.visibility = View.GONE
            }
        }
        val fullSuffix = when (item.fullTrackStatus) {
            "done" -> " • Full✓"
            "pending", "searching" -> " • Full…"
            "not_found", "failed" -> " • Full✗"
            else -> ""
        }
        if (fullSuffix.isNotEmpty()) {
            holder.locationBadge.text = (holder.locationBadge.text.toString() + fullSuffix).trim()
            holder.locationBadge.visibility = View.VISIBLE
            holder.locationBadge.setTextColor(
                ContextCompat.getColor(ctx, if (item.fullTrackStatus == "done") R.color.status_online else R.color.text_secondary)
            )
        }
        holder.openFileBtn.visibility = if (localExists) View.VISIBLE else View.GONE
        holder.openFileBtn.setOnClickListener { onOpenFile(item) }
        holder.pullPcBtn.visibility = if (peerOnline && item.sha256.length == 64 && !localExists) View.VISIBLE else View.GONE
        holder.pullPcBtn.setOnClickListener { onPullFromPc(item) }
        holder.fullRetryBtn.visibility = if (item.recognized && (item.fullTrackStatus == "not_found" || item.fullTrackStatus == "failed")) View.VISIBLE else View.GONE
        holder.fullRetryBtn.setOnClickListener { onFullRetry(item) }
        holder.tgLinkBtn.visibility = if (item.sentMessageId > 0L) View.VISIBLE else View.GONE
        holder.tgLinkBtn.setOnClickListener { onOpenTelegram(item) }

        holder.previewBtn.setOnClickListener { onPreview(item) }
        holder.downloadBtn.setOnClickListener { onDownload(item) }
        holder.removeBtn.setOnClickListener { onRemove(item) }

        val url = item.coverUrl
        holder.cover.tag = url
        if (url.isBlank()) {
            holder.cover.setImageResource(R.drawable.ic_notification)
        } else {
            val cached = coverCache.get(url)
            if (cached != null) {
                holder.cover.setImageBitmap(cached)
            } else {
                holder.cover.setImageDrawable(null)
                scope.launch {
                    val bmp = withContext(Dispatchers.IO) { decodeSampledFromUrl(url, 192, 192) }
                    if (bmp != null) {
                        coverCache.put(url, bmp)
                        if (holder.cover.tag == url) {
                            holder.cover.setImageBitmap(bmp)
                        }
                    }
                }
            }
        }
    }

    private fun decodeSampledFromUrl(url: String, reqW: Int, reqH: Int): Bitmap? = runCatching {
        val conn = URL(url).openConnection().apply {
            connectTimeout = 6000
            readTimeout = 6000
        }
        val bytes = conn.getInputStream().use { it.readBytes() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outHeight / sample > reqH * 2 || bounds.outWidth / sample > reqW * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val cover: ImageView = v.findViewById(R.id.qCover)
        val duration: TextView = v.findViewById(R.id.qDuration)
        val title: TextView = v.findViewById(R.id.qTitle)
        val artist: TextView = v.findViewById(R.id.qArtist)
        val status: TextView = v.findViewById(R.id.qStatus)
        val locationBadge: TextView = v.findViewById(R.id.qLocationBadge)
        val date: TextView = v.findViewById(R.id.qDate)
        val openFileBtn: AppCompatButton = v.findViewById(R.id.qOpenFileBtn)
        val pullPcBtn: AppCompatButton = v.findViewById(R.id.qPullPcBtn)
        val tgLinkBtn: AppCompatButton = v.findViewById(R.id.qTgLinkBtn)
        val previewBtn: AppCompatButton = v.findViewById(R.id.qPreviewBtn)
        val downloadBtn: AppCompatButton = v.findViewById(R.id.qDownloadBtn)
        val removeBtn: AppCompatButton = v.findViewById(R.id.qRemoveBtn)
        val fullRetryBtn: AppCompatButton = v.findViewById(R.id.qFullRetryBtn)

        init {
            UiFeedback.applyPressEffect(previewBtn)
            UiFeedback.applyPressEffect(downloadBtn)
            UiFeedback.applyPressEffect(openFileBtn)
            UiFeedback.applyPressEffect(pullPcBtn)
            UiFeedback.applyPressEffect(tgLinkBtn)
            UiFeedback.applyPressEffect(removeBtn)
        UiFeedback.applyPressEffect(fullRetryBtn)
        }
    }

    private fun formatDate(tsMs: Long): String {
        val cal = Calendar.getInstance()
        val today = cal.get(Calendar.DAY_OF_YEAR)
        val year = cal.get(Calendar.YEAR)
        val tCal = Calendar.getInstance().apply { timeInMillis = tsMs }
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(tsMs))
        return when {
            tCal.get(Calendar.YEAR) == year && tCal.get(Calendar.DAY_OF_YEAR) == today -> "Сегодня, $timeStr"
            tCal.get(Calendar.YEAR) == year && tCal.get(Calendar.DAY_OF_YEAR) == today - 1 -> "Вчера, $timeStr"
            else -> SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(tsMs))
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<QueueItem>() {
            override fun areItemsTheSame(oldItem: QueueItem, newItem: QueueItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: QueueItem, newItem: QueueItem): Boolean =
                oldItem == newItem
        }
    }
}
