package com.anas.ai.creative.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.anas.ai.creative.models.FileGenerationStatus
import com.anas.ai.creative.models.ProjectFile

/**
 * মাল্টি-ফাইল ট্যাব ও স্ট্যাটাস প্যানেল:
 * [ index.html ] READY   [ style.css ] GENERATING   [ script.js ] WAITING
 */
class ProjectFilePanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : HorizontalScrollView(context, attrs) {

    private val dm = resources.displayMetrics
    private fun dp(v: Int) = (v * dm.density).toInt()
    private fun dpf(v: Float) = v * dm.density

    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(2), dp(2), dp(2))
    }

    var onFileSelected: ((ProjectFile) -> Unit)? = null

    init {
        isHorizontalScrollBarEnabled = false
        addView(container, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun render(files: List<ProjectFile>, selectedPath: String?) {
        container.removeAllViews()
        if (files.isEmpty()) {
            val emptyChip = TextView(context).apply {
                text = "কোনো ফাইল এখনো তৈরি হয়নি"
                setTextColor(0xFF7D93B4.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.MONOSPACE
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = GradientDrawable().apply {
                    cornerRadius = dpf(12f)
                    setColor(0xFF0D152B.toInt())
                    setStroke(dp(1), 0x336C8AB8)
                }
            }
            container.addView(emptyChip)
            return
        }

        for (file in files) {
            val isSelected = file.relativePath.equals(selectedPath, ignoreCase = true)
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (isSelected) {
                        intArrayOf(0xE613294B.toInt(), 0xE622194A.toInt())
                    } else {
                        intArrayOf(0xCC0A1124.toInt(), 0xCC0E152B.toInt())
                    }
                ).apply {
                    cornerRadius = dpf(12f)
                    setStroke(
                        dp(if (isSelected) 2 else 1),
                        if (isSelected) 0xFF00E5FF.toInt() else 0x336E8CB8
                    )
                }
                setOnClickListener { onFileSelected?.invoke(file) }
            }

            val nameView = TextView(context).apply {
                text = file.fileName
                setTextColor(if (isSelected) 0xFFFFFFFF.toInt() else 0xFFC8D9F0.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }

            val (statusColor, prefix) = when (file.status) {
                FileGenerationStatus.WAITING -> 0xFF7E92B0.toInt() to "○ "
                FileGenerationStatus.GENERATING -> 0xFF00E5FF.toInt() to "◉ "
                FileGenerationStatus.VALIDATING -> 0xFFFFB74D.toInt() to "◎ "
                FileGenerationStatus.READY -> 0xFF00E676.toInt() to "● "
                FileGenerationStatus.FAILED -> 0xFFFF5252.toInt() to "✕ "
            }
            val metaText = if (file.status == FileGenerationStatus.READY && file.lineCount > 0) {
                "${prefix}READY • ${file.lineCount}L"
            } else {
                "$prefix${file.status.badgeText}"
            }
            val statusView = TextView(context).apply {
                text = metaText
                setTextColor(statusColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.MONOSPACE
            }

            chip.addView(nameView)
            chip.addView(statusView)

            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = dp(8)
            }
            container.addView(chip, lp)
        }
    }
}
