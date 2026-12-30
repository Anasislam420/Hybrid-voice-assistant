package com.anas.ai.creative.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.anas.ai.creative.models.FileGenerationStatus
import com.anas.ai.creative.models.ProjectFile
import com.anas.ai.creative.models.ProjectFileLanguage

/**
 * সিনেমাটিক লাইভ কোড এডিটর ভিউ:
 * - কেবল আসল জেনারেটেড সোর্স কোড প্রগ্রেসিভ টাইপিং ইফেক্টে দেখায় (কোনো ভুয়া কোড নয়)।
 * - সিনট্যাক্স হাইলাইটিং (HTML/CSS/JS/SVG)।
 * - গ্লোয়িং সায়ান কার্সর ও লাইন নম্বর।
 * - ট্যাপ করলেই সম্পূর্ণ কোড তাৎক্ষণিকভাবে দেখা যাবে।
 */
class CinematicCodeEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val dm = resources.displayMetrics
    private fun dp(v: Int) = (v * dm.density).toInt()
    private fun dpf(v: Float) = v * dm.density

    private val headerTitle: TextView
    private val headerAction: TextView
    private val verticalScroll: ScrollView
    private val lineNumbersView: TextView
    private val codeView: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var fullSource: String = ""
    private var currentLanguage: ProjectFileLanguage = ProjectFileLanguage.HTML
    private var displayedPath: String? = null
    private var revealIndex = 0
    private var cursorOn = true
    private var animating = false
    private val revealedPaths = mutableSetOf<String>()

    init {
        orientation = VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xF5070B16.toInt(), 0xF50B1124.toInt())
        ).apply {
            cornerRadius = dpf(16f)
            setStroke(dp(1), 0x5500E5FF)
        }

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(dpf(16f), dpf(16f), dpf(16f), dpf(16f), 0f, 0f, 0f, 0f)
                setColor(0xFF0E1730.toInt())
            }
        }

        // ট্র্যাফিক-লাইট স্টুডিও ডট
        val dots = TextView(context).apply {
            text = "● ● ●  "
            setTextColor(0xFF00E5FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        }
        header.addView(dots)

        headerTitle = TextView(context).apply {
            text = "CREATIVE CODE WORKSPACE"
            setTextColor(0xFFD6EAFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        header.addView(headerTitle, LayoutParams(0, -2, 1f))

        headerAction = TextView(context).apply {
            text = "সব দেখুন"
            setTextColor(0xFF00E5FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { showAllImmediately() }
        }
        header.addView(headerAction)
        addView(header, LayoutParams(-1, -2))

        verticalScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            setPadding(dp(8), dp(8), dp(8), dp(10))
        }
        val innerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        lineNumbersView = TextView(context).apply {
            setTextColor(0xFF3F567A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END
            setPadding(dp(2), 0, dp(10), 0)
            setLineSpacing(dpf(3f), 1.0f)
        }
        innerRow.addView(lineNumbersView, LayoutParams(-2, -2))

        val hScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = true
        }
        codeView = TextView(context).apply {
            setTextColor(0xFFDAE8FC.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            setLineSpacing(dpf(3f), 1.0f)
            setTextIsSelectable(true)
            setPadding(0, 0, dp(16), 0)
        }
        hScroll.addView(codeView)
        innerRow.addView(hScroll, LayoutParams(0, -2, 1f))
        verticalScroll.addView(innerRow, LayoutParams(-1, -2))
        addView(verticalScroll, LayoutParams(-1, 0, 1f))

        showPlaceholder("// আপনার প্রজেক্টের নির্দেশনা লিখুন।\n// জেনারেট হওয়া আসল HTML, CSS ও JS কোড এখানে লাইভ দেখা যাবে।")
    }

    private val revealRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!animating || revealIndex >= fullSource.length) {
                animating = false
                renderHighlighted(fullSource, showCursor = false)
                headerAction.text = "${countLines(fullSource)} লাইন"
                return
            }
            // বাস্তব কোডের আকার অনুযায়ী দ্রুত ও মসৃণভাবে রিভিল করি (৩–৪ সেকেন্ডে সম্পূর্ণ ফাইল)
            val step = (fullSource.length / 55).coerceIn(28, 360)
            revealIndex = (revealIndex + step).coerceAtMost(fullSource.length)
            cursorOn = !cursorOn
            val slice = fullSource.substring(0, revealIndex)
            renderHighlighted(slice, showCursor = revealIndex < fullSource.length && cursorOn)
            verticalScroll.post { verticalScroll.fullScroll(FOCUS_DOWN) }
            handler.postDelayed(this, 32L)
        }
    }

    fun showFile(file: ProjectFile?) {
        if (file == null) {
            handler.removeCallbacks(revealRunnable)
            animating = false
            displayedPath = null
            headerTitle.text = "CREATIVE CODE WORKSPACE"
            headerAction.text = ""
            showPlaceholder("// এখনো কোনো ফাইল নির্বাচিত নেই।")
            return
        }

        headerTitle.text = "${file.relativePath}  [${file.language.label}]"
        currentLanguage = file.language

        if (file.content.isBlank()) {
            handler.removeCallbacks(revealRunnable)
            animating = false
            displayedPath = file.relativePath
            headerAction.text = file.status.badgeText
            val msg = when (file.status) {
                FileGenerationStatus.GENERATING -> "// ${file.relativePath} তৈরি করছে Gemini AI...\n// আসল কোড আসা মাত্রই এখানে লাইভ রেন্ডার হবে ▍"
                FileGenerationStatus.FAILED -> "// ত্রুটি: ${file.errorMessage ?: "ফাইল তৈরি ব্যর্থ হয়েছে"}"
                else -> "// অপেক্ষায় আছে (${file.relativePath})…"
            }
            showPlaceholder(msg)
            return
        }

        val isSameFileAndContent = displayedPath == file.relativePath && fullSource == file.content
        if (isSameFileAndContent) return

        handler.removeCallbacks(revealRunnable)
        displayedPath = file.relativePath
        fullSource = file.content

        val alreadyRevealed = revealedPaths.contains(file.relativePath) && file.content.length < 40_000
        if (alreadyRevealed) {
            animating = false
            revealIndex = fullSource.length
            renderHighlighted(fullSource, showCursor = false)
            headerAction.text = "${countLines(fullSource)} লাইন"
        } else {
            revealedPaths += file.relativePath
            revealIndex = 0
            animating = true
            headerAction.text = "সব দেখুন ▸"
            handler.post(revealRunnable)
        }
    }

    fun resetSession() {
        handler.removeCallbacks(revealRunnable)
        animating = false
        revealedPaths.clear()
        displayedPath = null
        fullSource = ""
    }

    fun showAllImmediately() {
        if (fullSource.isEmpty()) return
        handler.removeCallbacks(revealRunnable)
        animating = false
        revealIndex = fullSource.length
        renderHighlighted(fullSource, showCursor = false)
        headerAction.text = "${countLines(fullSource)} লাইন"
    }

    private fun showPlaceholder(text: String) {
        lineNumbersView.text = (1..countLines(text)).joinToString("\n")
        val sb = SpannableStringBuilder(text)
        sb.setSpan(ForegroundColorSpan(0xFF5F85A8.toInt()), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        codeView.text = sb
    }

    private fun renderHighlighted(code: String, showCursor: Boolean) {
        val display = if (showCursor) "$code▍" else code
        val lineCount = countLines(code).coerceAtLeast(1)
        val nums = StringBuilder(lineCount * 4)
        for (i in 1..lineCount) {
            nums.append(i)
            if (i < lineCount) nums.append('\n')
        }
        lineNumbersView.text = nums

        val sb = SpannableStringBuilder(display)
        applySyntaxColors(sb, code, currentLanguage)
        if (showCursor) {
            sb.setSpan(
                ForegroundColorSpan(0xFF00E5FF.toInt()),
                code.length,
                display.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        codeView.text = sb
    }

    private fun applySyntaxColors(sb: SpannableStringBuilder, code: String, lang: ProjectFileLanguage) {
        // পারফরম্যান্স গার্ড: অতিরিক্ত বড় ফাইলে (16KB+) প্রাথমিক অংশে হাইলাইট দিই
        val target = if (code.length > 16_000) code.substring(0, 16_000) else code
        fun paint(regex: Regex, color: Int) {
            for (mr in regex.findAll(target)) {
                sb.setSpan(
                    ForegroundColorSpan(color),
                    mr.range.first,
                    (mr.range.last + 1).coerceAtMost(sb.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        when (lang) {
            ProjectFileLanguage.HTML, ProjectFileLanguage.SVG -> {
                paint(HTML_TAG_REGEX, 0xFF38BDF8.toInt())
                paint(HTML_ATTR_REGEX, 0xFFC084FC.toInt())
                paint(DOUBLE_QUOTE_REGEX, 0xFF4ADE80.toInt())
                paint(HTML_COMMENT_REGEX, 0xFF64748B.toInt())
            }
            ProjectFileLanguage.CSS -> {
                paint(CSS_PROP_REGEX, 0xFF00E5FF.toInt())
                paint(CSS_COLOR_REGEX, 0xFFF472B6.toInt())
                paint(CSS_BLOCK_COMMENT_REGEX, 0xFF64748B.toInt())
                paint(DOUBLE_QUOTE_REGEX, 0xFF4ADE80.toInt())
            }
            ProjectFileLanguage.JAVASCRIPT -> {
                paint(JS_KEYWORD_REGEX, 0xFFC084FC.toInt())
                paint(JS_NUMBER_REGEX, 0xFFFBBF24.toInt())
                paint(STRING_ANY_REGEX, 0xFF4ADE80.toInt())
                paint(JS_COMMENT_REGEX, 0xFF64748B.toInt())
            }
            else -> {
                paint(STRING_ANY_REGEX, 0xFF4ADE80.toInt())
            }
        }
    }

    private fun countLines(text: String): Int =
        if (text.isEmpty()) 1 else text.count { it == '\n' } + 1

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(revealRunnable)
        animating = false
        super.onDetachedFromWindow()
    }

    companion object {
        private val HTML_TAG_REGEX = Regex("""</?[a-zA-Z0-9!-]+|/?>""")
        private val HTML_ATTR_REGEX = Regex("""\b[a-zA-Z-:]+(?==)""")
        private val HTML_COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
        private val CSS_PROP_REGEX = Regex("""[a-zA-Z-]+(?=\s*:)""")
        private val CSS_COLOR_REGEX = Regex("""#[0-9a-fA-F]{3,8}\b""")
        private val CSS_BLOCK_COMMENT_REGEX = Regex("""/\*[\s\S]*?\*/""")
        private val JS_KEYWORD_REGEX = Regex("""\b(const|let|var|function|return|if|else|for|while|class|new|async|await|try|catch|true|false|null|undefined|this|document|window|Math|console)\b""")
        private val JS_NUMBER_REGEX = Regex("""\b\d+(\.\d+)?\b""")
        private val JS_COMMENT_REGEX = Regex("""//.*|/\*[\s\S]*?\*/""")
        private val DOUBLE_QUOTE_REGEX = Regex(""""[^"\\]*(\\.[^"\\]*)*"""")
        private val STRING_ANY_REGEX = Regex(""""[^"\\]*(\\.[^"\\]*)*"|'[^'\\]*(\\.[^'\\]*)*'|`[^`]*`""")
    }
}
