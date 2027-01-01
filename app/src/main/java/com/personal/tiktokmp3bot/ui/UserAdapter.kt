package com.personal.tiktokmp3bot.ui

import com.personal.tiktokmp3bot.*
import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class UserAdapter(
    private val accessModeProvider: () -> AccessMode,
    private val accessListProvider: () -> String,
    private val onTapUser: (BotUser) -> Unit,
    private val onAddWhitelist: (BotUser) -> Unit,
    private val onAddBlacklist: (BotUser) -> Unit,
    private val onRemoveFromList: (BotUser) -> Unit,
) : ListAdapter<BotUser, UserAdapter.VH>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_user_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val u = getItem(position)
        val ctx = holder.itemView.context
        val mode = accessModeProvider()
        val listRaw = accessListProvider()
        val inList = UserStore.isInList(u, listRaw)

        holder.avatar.text = u.label.removePrefix("@").firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        holder.name.text = u.label

        val handle = if (u.username.isNotBlank()) "@${u.username} • " else ""
        val whenStr = formatRelative(u.lastSeenMs)
        holder.meta.text = "${handle}ID ${u.userId} • $whenStr"
        holder.stats.text = "Ссылок: ${u.linksCount} • MP3: ${u.sentCount} • Ошибок: ${u.errorCount}"

        when {
            mode == AccessMode.WHITELIST && inList -> {
                holder.badge.text = "В БС"
                holder.badge.setTextColor(ContextCompat.getColor(ctx, R.color.status_online))
                holder.badge.setBackgroundResource(R.drawable.bg_status_online)
            }
            mode == AccessMode.BLACKLIST && inList -> {
                holder.badge.text = "В ЧС"
                holder.badge.setTextColor(ContextCompat.getColor(ctx, R.color.danger_text))
                holder.badge.setBackgroundResource(R.drawable.bg_status_offline)
            }
            else -> {
                holder.badge.text = if (inList) "В списке" else "Обычный"
                holder.badge.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                holder.badge.setBackgroundResource(R.drawable.bg_status_offline)
            }
        }

        holder.headerRow.setOnClickListener { onTapUser(u) }
        holder.wlBtn.setOnClickListener { onAddWhitelist(u) }
        holder.blBtn.setOnClickListener { onAddBlacklist(u) }
        holder.clearBtn.isEnabled = inList
        holder.clearBtn.alpha = if (inList) 1f else 0.45f
        holder.clearBtn.setOnClickListener { onRemoveFromList(u) }
    }

    private fun formatRelative(tsMs: Long): String {
        val diffSec = ((System.currentTimeMillis() - tsMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60 -> "только что"
            diffSec < 3600 -> "${diffSec / 60} мин назад"
            diffSec < 86400 -> "${diffSec / 3600} ч назад"
            else -> SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(tsMs))
        }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val headerRow: View = v.findViewById(R.id.uHeaderRow)
        val avatar: TextView = v.findViewById(R.id.uAvatar)
        val name: TextView = v.findViewById(R.id.uName)
        val badge: TextView = v.findViewById(R.id.uBadge)
        val meta: TextView = v.findViewById(R.id.uMeta)
        val stats: TextView = v.findViewById(R.id.uStats)
        val wlBtn: AppCompatButton = v.findViewById(R.id.uWhitelistBtn)
        val blBtn: AppCompatButton = v.findViewById(R.id.uBlacklistBtn)
        val clearBtn: AppCompatButton = v.findViewById(R.id.uClearBtn)

        init {
            UiFeedback.applyPressEffect(headerRow)
            UiFeedback.applyPressEffect(wlBtn)
            UiFeedback.applyPressEffect(blBtn)
            UiFeedback.applyPressEffect(clearBtn)
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<BotUser>() {
            override fun areItemsTheSame(oldItem: BotUser, newItem: BotUser): Boolean =
                oldItem.userId == newItem.userId

            override fun areContentsTheSame(oldItem: BotUser, newItem: BotUser): Boolean =
                oldItem == newItem
        }
    }
}
