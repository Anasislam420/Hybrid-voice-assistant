package com.anas.ai.ui.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.anas.ai.core.ChatMessage
import com.anas.ai.core.Role
import com.anas.ai.databinding.ItemChatAiBinding
import com.anas.ai.databinding.ItemChatDateHeaderBinding
import com.anas.ai.databinding.ItemChatSystemBinding
import com.anas.ai.databinding.ItemChatUserBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

sealed interface ChatListItem {
    val stableId: String

    data class DateHeader(val dayKey: String, val label: String) : ChatListItem {
        override val stableId: String = "date_$dayKey"
    }

    data class MessageRow(val message: ChatMessage) : ChatListItem {
        override val stableId: String = "msg_${message.id}"
    }
}

/**
 * রিডিজাইন করা চ্যাট ও হিস্ট্রি RecyclerView অ্যাডাপ্টার।
 * - তারিখের গ্রুপ হেডার ("আজ", "গতকাল" বা তারিখ)
 * - ANAS বাবল (বামে, ২৮dp অ্যাভাটার, সাদা ৭৫%, নিচের বাম কোণ 6dp, লেবেলহীন)
 * - ইউজার বাবল (ডানে, নীল→বেগুনি গ্রেডিয়েন্ট, সাদা লেখা, নিচের ডান কোণ 6dp, লেবেলহীন)
 * - সিস্টেম/টুল পিল (সফল = সবুজ #E3F6EA + ✓, ব্যর্থ = হালকা লাল + ✕)
 * - যেকোনো মেসেজ ট্যাপ বা লং-প্রেসে কপি করার সুবিধা
 */
class ChatMessageAdapter : ListAdapter<ChatListItem, RecyclerView.ViewHolder>(Diff) {

    private val timeFmt = SimpleDateFormat("hh:mm a", Locale("bn", "BD"))

    fun submitMessages(messages: List<ChatMessage>, onCommitted: (() -> Unit)? = null) {
        val grouped = buildGroupedList(messages)
        submitList(grouped, onCommitted)
    }

    override fun getItemViewType(position: Int): Int = when (val item = getItem(position)) {
        is ChatListItem.DateHeader -> TYPE_DATE
        is ChatListItem.MessageRow -> when (item.message.role) {
            Role.AI -> TYPE_AI
            Role.USER -> TYPE_USER
            Role.SYSTEM -> TYPE_SYSTEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_DATE -> DateVH(ItemChatDateHeaderBinding.inflate(inflater, parent, false))
            TYPE_AI -> AiVH(ItemChatAiBinding.inflate(inflater, parent, false))
            TYPE_USER -> UserVH(ItemChatUserBinding.inflate(inflater, parent, false))
            else -> SystemVH(ItemChatSystemBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ChatListItem.DateHeader -> (holder as DateVH).bind(item)
            is ChatListItem.MessageRow -> when (holder) {
                is AiVH -> holder.bind(item.message)
                is UserVH -> holder.bind(item.message)
                is SystemVH -> holder.bind(item.message)
            }
        }
    }

    private inner class DateVH(val b: ItemChatDateHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: ChatListItem.DateHeader) {
            b.tvDateHeader.text = item.label
            AnasTheme.applyBengaliSafeTypography(b.tvDateHeader, 1.12f)
        }
    }

    private inner class AiVH(val b: ItemChatAiBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(m: ChatMessage) {
            val dm = b.root.resources.displayMetrics
            val maxBubbleW = (dm.widthPixels * 0.84f).toInt() - (48 * dm.density).toInt()
            b.tvAiText.maxWidth = maxBubbleW.coerceAtLeast((160 * dm.density).toInt())
            b.tvAiText.text = m.text
            b.tvAiTime.text = timeFmt.format(Date(m.timestamp))
            AnasTheme.applyBengaliSafeTypography(b.tvAiText, 1.22f)
            attachCopyActions(b.bubbleAi, m.text)
        }
    }

    private inner class UserVH(val b: ItemChatUserBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(m: ChatMessage) {
            val dm = b.root.resources.displayMetrics
            val maxBubbleW = (dm.widthPixels * 0.84f).toInt()
            b.tvUserText.maxWidth = maxBubbleW.coerceAtLeast((160 * dm.density).toInt())
            b.tvUserText.text = m.text
            b.tvUserTime.text = timeFmt.format(Date(m.timestamp))
            AnasTheme.applyBengaliSafeTypography(b.tvUserText, 1.22f)
            attachCopyActions(b.bubbleUser, m.text)
        }
    }

    private inner class SystemVH(val b: ItemChatSystemBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(m: ChatMessage) {
            val ctx = b.root.context
            val d = ctx.resources.displayMetrics.density
            val raw = m.text.trim()
            val lower = raw.lowercase(Locale.ROOT)
            val isFailure = lower.contains("ব্যর্থ") || lower.contains("fail") ||
                lower.contains("error") || lower.contains("✕") || lower.contains("বাতিল")
            val isSuccess = !isFailure && (
                lower.contains("সফল") || lower.contains("✓") || lower.contains("সম্পন্ন") ||
                    lower.contains("পরিবর্তন") || lower.contains("চালু")
                )

            val (bgColor, textColor, prefix) = when {
                isSuccess -> Triple(0xFFE3F6EA.toInt(), 0xFF14613A.toInt(), if (raw.startsWith("✓")) "" else "✓ ")
                isFailure -> Triple(0xFFFDE8EE.toInt(), 0xFFA01C4B.toInt(), if (raw.startsWith("✕")) "" else "✕ ")
                else -> Triple(0xCCFFFFFF.toInt(), 0xFF565C7A.toInt(), "")
            }

            b.tvSystemPill.text = "$prefix$raw"
            b.tvSystemPill.setTextColor(textColor)
            b.tvSystemPill.background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 999f * d
                setStroke((0.8f * d).toInt().coerceAtLeast(1), if (isSuccess) 0x5514613A else if (isFailure) 0x44A01C4B else 0x80FFFFFF.toInt())
            }
            AnasTheme.applyBengaliSafeTypography(b.tvSystemPill, 1.15f)
            attachCopyActions(b.systemPillTouch, m.text)
        }
    }

    private fun attachCopyActions(anchor: View, text: String) {
        anchor.setOnLongClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            copyToClipboard(v.context, text)
            true
        }
        anchor.setOnClickListener { v ->
            val popup = PopupMenu(v.context, v)
            popup.menu.add(0, 1, 0, "কপি করুন")
            popup.setOnMenuItemClickListener {
                copyToClipboard(v.context, text)
                true
            }
            popup.show()
        }
    }

    private fun copyToClipboard(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("ANAS AI Chat", text))
        Toast.makeText(ctx, "মেসেজ কপি করা হয়েছে", Toast.LENGTH_SHORT).show()
    }

    private fun buildGroupedList(messages: List<ChatMessage>): List<ChatListItem> {
        if (messages.isEmpty()) return emptyList()
        val out = ArrayList<ChatListItem>(messages.size + 4)
        val dayKeyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dateLabelFmt = SimpleDateFormat("d MMMM yyyy", Locale("bn", "BD"))

        val calNow = Calendar.getInstance()
        val todayKey = dayKeyFmt.format(calNow.time)
        calNow.add(Calendar.DAY_OF_YEAR, -1)
        val yesterdayKey = dayKeyFmt.format(calNow.time)

        var lastKey: String? = null
        for (m in messages) {
            val d = Date(m.timestamp)
            val key = dayKeyFmt.format(d)
            if (key != lastKey) {
                val label = when (key) {
                    todayKey -> "আজ"
                    yesterdayKey -> "গতকাল"
                    else -> dateLabelFmt.format(d)
                }
                out.add(ChatListItem.DateHeader(key, label))
                lastKey = key
            }
            out.add(ChatListItem.MessageRow(m))
        }
        return out
    }

    private object Diff : DiffUtil.ItemCallback<ChatListItem>() {
        override fun areItemsTheSame(a: ChatListItem, b: ChatListItem): Boolean =
            a.stableId == b.stableId

        override fun areContentsTheSame(a: ChatListItem, b: ChatListItem): Boolean =
            a == b
    }

    companion object {
        private const val TYPE_DATE = 0
        private const val TYPE_AI = 1
        private const val TYPE_USER = 2
        private const val TYPE_SYSTEM = 3
    }
}
