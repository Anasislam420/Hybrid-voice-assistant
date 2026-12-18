package com.anas.ai.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.anas.ai.R
import com.anas.ai.core.ChatMessage
import com.anas.ai.core.Role
import com.anas.ai.databinding.ItemMessageBinding
import com.anas.ai.ui.design.AnasTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MessageAdapter : ListAdapter<ChatMessage, MessageAdapter.VH>(Diff) {

    private val fmt = SimpleDateFormat("hh:mm a", Locale("bn", "BD"))

    class VH(val b: ItemMessageBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val m = getItem(position)
        val ctx = holder.b.root.context
        val t = AnasTheme.tokens

        holder.b.tvRole.text = ctx.getString(
            when (m.role) {
                Role.USER -> R.string.role_user
                Role.AI -> R.string.role_ai
                Role.SYSTEM -> R.string.role_system
            },
        )
        holder.b.tvText.text = m.text
        holder.b.tvTime.text = fmt.format(Date(m.timestamp))
        holder.b.tvTime.setTextColor(t.textMuted)
        holder.b.tvText.setTextColor(t.textPrimary)
        AnasTheme.applyBengaliSafeTypography(holder.b.tvText, 1.22f)
        AnasTheme.applyBengaliSafeTypography(holder.b.tvRole, 1.15f)

        val d = ctx.resources.displayMetrics.density
        val lp = holder.b.root.layoutParams as ViewGroup.MarginLayoutParams
        when (m.role) {
            Role.USER -> {
                holder.b.root.background = AnasTheme.buildGlassDrawable(
                    ctx, cornerRadiusDp = 22f, tintedBlue = true, t = t
                )
                holder.b.tvRole.setTextColor(t.accentBlueDeep)
                holder.b.tvText.textSize = 15f
                lp.marginStart = (44 * d).toInt(); lp.marginEnd = 0
            }
            Role.AI -> {
                holder.b.root.background = AnasTheme.buildGlassDrawable(
                    ctx, cornerRadiusDp = 22f, tintedPink = false, t = t
                )
                holder.b.tvRole.setTextColor(t.accentPink)
                holder.b.tvText.textSize = 15f
                lp.marginStart = 0; lp.marginEnd = (44 * d).toInt()
            }
            Role.SYSTEM -> {
                holder.b.root.background = AnasTheme.buildGlassDrawable(
                    ctx, cornerRadiusDp = 16f, tintedPink = true, t = t
                )
                holder.b.tvRole.setTextColor(t.textSecondary)
                holder.b.tvText.textSize = 12.5f
                lp.marginStart = 0; lp.marginEnd = 0
            }
        }
        lp.topMargin = (5 * d).toInt(); lp.bottomMargin = (5 * d).toInt()
        holder.b.root.layoutParams = lp
    }

    private object Diff : DiffUtil.ItemCallback<ChatMessage>() {
        override fun areItemsTheSame(a: ChatMessage, b: ChatMessage) = a.id == b.id
        override fun areContentsTheSame(a: ChatMessage, b: ChatMessage) = a == b
    }
}
