package com.personal.tiktokmp3bot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
    private val onRemove: (QueueItem) -> Unit,
) : ListAdapter<QueueItem, QueueAdapter.VH>(DIFF) {

    private val coverCache = object : LruCache<String, Bitmap>(48) {}

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_queue_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        val ctx = holder.itemView.context

        holder.title.text = item.title.ifBlank { "TikTok Audio" }
        holder.artist.text = item.artist.ifBlank { "TikTok" }
        if (item.durationSec > 0) {
            val m = item.durationSec / 60
            val s = item.durationSec % 60
            holder.duration.text = "%d:%02d".format(m, s)
            holder.duration.visibility = View.VISIBLE
        } else {
            holder.duration.visibility = View.GONE
        }

        holder.status.text = if (item.status == QueueStatus.ERROR && item.errorNote.isNotBlank()) {
            "Ошибка: ${item.errorNote}"
        } else {
            item.status.label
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

        val hasRemoteHash = item.sha256.length == 64 && item.localPath.isNotBlank()
        val peerOnline = LanSyncClient.peerOnline.value
        if (hasRemoteHash) {
            holder.locationBadge.text = if (peerOnline) "• На ПК" else "• MP3 готов"
            holder.locationBadge.visibility = View.VISIBLE
        } else {
            holder.locationBadge.visibility = View.GONE
        }
        holder.pullPcBtn.visibility = if (peerOnline && item.sha256.length == 64) View.VISIBLE else View.GONE
        holder.pullPcBtn.setOnClickListener { onPullFromPc(item) }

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
        val pullPcBtn: AppCompatButton = v.findViewById(R.id.qPullPcBtn)
        val previewBtn: AppCompatButton = v.findViewById(R.id.qPreviewBtn)
        val downloadBtn: AppCompatButton = v.findViewById(R.id.qDownloadBtn)
        val removeBtn: AppCompatButton = v.findViewById(R.id.qRemoveBtn)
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
