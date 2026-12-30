package com.anas.ai.creative.ui

import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.creative.browser.CreativePreviewManager
import com.anas.ai.creative.models.CreativeProject
import com.anas.ai.creative.models.GenerationState
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ANAS AI — CREATIVE STUDIO (ক্রিয়েটিভ স্টুডিও)
 * প্রিমিয়াম ফিউচারিস্টিক ডার্ক নেভি + ইলেকট্রিক সায়ান + পার্পল/পিংক ডেভেলপার স্টুডিও।
 * স্বাভাবিক বাংলা/ইংরেজি নির্দেশনা থেকে আসল HTML5/CSS3/JS ওয়েবসাইট, ল্যান্ডিং পেজ ও গেম তৈরি,
 * লাইভ সিনেমাটিক কোডিং রিভিল, বিদ্যমান পারসোনা ভয়েস ঘোষণা, ইন-অ্যাপ প্রিভিউ ও ব্রাউজার লঞ্চ।
 */
class CreativeStudioActivity : AppCompatActivity() {

    private val dm by lazy { resources.displayMetrics }
    private fun dp(v: Int) = (v * dm.density).toInt()
    private fun dpf(v: Float) = v * dm.density

    private val studioEngine by lazy {
        (application as AnasApp).getOrCreateCreativeStudioEngine()
    }
    private val previewManager by lazy { CreativePreviewManager(studioEngine.storage) }

    private enum class WorkspaceTab { CODE, PREVIEW, PROJECTS }
    private var activeTab = WorkspaceTab.CODE

    // UI refs
    private lateinit var tvStatusPill: TextView
    private lateinit var tvProjectName: TextView
    private lateinit var tvProjectType: TextView
    private lateinit var etPrompt: EditText
    private lateinit var btnGenerate: TextView
    private lateinit var progressView: ProjectProgressView
    private lateinit var tvVoiceStatus: TextView
    private lateinit var btnVoiceToggle: TextView
    private lateinit var filePanel: ProjectFilePanelView
    private lateinit var tabCode: TextView
    private lateinit var tabPreview: TextView
    private lateinit var tabProjects: TextView
    private lateinit var codeEditor: CinematicCodeEditorView
    private lateinit var previewContainer: FrameLayout
    private var previewWebView: WebView? = null
    private lateinit var projectsScroll: ScrollView
    private lateinit var projectsList: LinearLayout
    private lateinit var btnPause: TextView
    private lateinit var btnCancel: TextView
    private lateinit var btnOpenBrowser: TextView
    private lateinit var btnSaveExport: TextView
    private lateinit var tvAutoOpen: TextView

    private var loadedPreviewProjectKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@CreativeStudioActivity)
            }
        })

        val root = buildUi()
        setContentView(root)
        observeEngine()
        studioEngine.refreshHistory()

        intent?.getStringExtra(EXTRA_INITIAL_PROMPT)?.takeIf { it.isNotBlank() }?.let { prompt ->
            etPrompt.setText(prompt)
            studioEngine.startProjectGeneration(prompt)
        }
    }

    private fun buildUi(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF050814.toInt(), 0xFF091124.toInt(), 0xFF140D2A.toInt())
            )
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }

        // ১. হেডার
        root.addView(buildHeader(), LinearLayout.LayoutParams(-1, -2))

        // ২. প্রজেক্ট নেম ও টাইপ বার
        root.addView(buildProjectMetaBar(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // ৩. প্রম্পট / মডিফিকেশন ইনপুট বার
        root.addView(buildPromptBar(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // ৪. লাইভ প্রগ্রেস বার
        progressView = ProjectProgressView(this)
        root.addView(progressView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // ৫. ভয়েস অ্যানাউন্সমেন্ট স্ট্যাটাস বার
        root.addView(buildVoiceStatusBar(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // ৬. ফাইল জেনারেশন প্যানেল
        filePanel = ProjectFilePanelView(this).apply {
            onFileSelected = { file ->
                studioEngine.selectFile(file.relativePath)
                switchTab(WorkspaceTab.CODE)
            }
        }
        root.addView(filePanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // ৭. ওয়ার্কস্পেস ট্যাব (কোড / প্রিভিউ / প্রজেক্টস)
        root.addView(buildWorkspaceTabs(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // ৮. মূল ওয়ার্কস্পেস এরিয়া (সিনেমাটিক কোড এডিটর / WebView প্রিভিউ / প্রজেক্ট হিস্ট্রি)
        val workspaceFrame = FrameLayout(this)
        codeEditor = CinematicCodeEditorView(this)
        workspaceFrame.addView(codeEditor, FrameLayout.LayoutParams(-1, -1))

        previewContainer = FrameLayout(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dpf(16f)
                setColor(0xFF070B16.toInt())
                setStroke(dp(1), 0x5500E5FF)
            }
            clipToOutline = true
        }
        workspaceFrame.addView(previewContainer, FrameLayout.LayoutParams(-1, -1))

        projectsScroll = ScrollView(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dpf(16f)
                setColor(0xDD080F22.toInt())
                setStroke(dp(1), 0x448B5CF6)
            }
        }
        projectsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        projectsScroll.addView(projectsList, FrameLayout.LayoutParams(-1, -2))
        workspaceFrame.addView(projectsScroll, FrameLayout.LayoutParams(-1, -1))

        root.addView(workspaceFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })

        // ৯. কন্ট্রোল অ্যাকশন বার (Pause / Cancel / Open in Browser / Save ZIP)
        root.addView(buildBottomControls(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        return root
    }

    private fun buildHeader(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }

        val btnBack = ImageView(this).apply {
            setImageResource(R.drawable.ic_glass_back)
            setColorFilter(0xFF00E5FF.toInt())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC101A36.toInt())
                setStroke(dp(1), 0x5500E5FF)
            }
            setOnClickListener { GlassNavHelper.finishWithTransition(this@CreativeStudioActivity) }
        }
        bar.addView(btnBack, LinearLayout.LayoutParams(dp(40), dp(40)))

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
        }
        val tvTitle = TextView(this).apply {
            text = "ANAS AI CREATIVE STUDIO"
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.04f
        }
        val tvSub = TextView(this).apply {
            text = "ক্রিয়েটিভ স্টুডিও • ওয়েব, ল্যান্ডিং ও HTML5 গেম ইঞ্জিন"
            setTextColor(0xFF7CB8E8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        }
        AnasTheme.applyBengaliSafeTypography(tvSub, 1.1f)
        titleCol.addView(tvTitle)
        titleCol.addView(tvSub)
        bar.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

        tvStatusPill = TextView(this).apply {
            text = "● READY"
            setTextColor(0xFF00E676.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dpf(18f)
                setColor(0x2200E676)
                setStroke(dp(1), 0x6600E676)
            }
        }
        bar.addView(tvStatusPill)
        return bar
    }

    private fun buildProjectMetaBar(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xCC0D1833.toInt(), 0xCC1B1238.toInt())
            ).apply {
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0x443B82F6)
            }
        }

        tvProjectName = TextView(this).apply {
            text = "প্রজেক্ট: নতুন প্রজেক্ট"
            setTextColor(0xFFEAF4FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        AnasTheme.applyBengaliSafeTypography(tvProjectName, 1.1f)
        card.addView(tvProjectName, LinearLayout.LayoutParams(0, -2, 1f))

        tvProjectType = TextView(this).apply {
            text = "HTML5 • CSS3 • JS"
            setTextColor(0xFFC084FC.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dpf(10f)
                setColor(0x268B5CF6)
                setStroke(dp(1), 0x668B5CF6)
            }
        }
        card.addView(tvProjectType)
        return card
    }

    private fun buildPromptBar(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dpf(16f)
                setColor(0xE60B132B.toInt())
                setStroke(dp(1), 0x6600E5FF)
            }
        }

        etPrompt = EditText(this).apply {
            hint = "কী বানাবেন লিখুন… (যেমন: কফি শপ ওয়েবসাইট / রেসিং গেম)"
            setHintTextColor(0xFF6B85A8.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = null
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    onGenerateOrModifyClicked()
                    true
                } else false
            }
        }
        row.addView(etPrompt, LinearLayout.LayoutParams(0, -2, 1f))

        btnGenerate = make3DButton(
            text = "তৈরি করুন",
            colors = intArrayOf(0xFF00C6FF.toInt(), 0xFF3B82F6.toInt(), 0xFF8B5CF6.toInt()),
            stroke = 0xAA80F0FF.toInt()
        ).apply {
            setOnClickListener { onGenerateOrModifyClicked() }
        }
        row.addView(btnGenerate, LinearLayout.LayoutParams(-2, dp(38)).apply { leftMargin = dp(6) })
        return row
    }

    private fun buildVoiceStatusBar(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dpf(12f)
                setColor(0xAA0A1228.toInt())
                setStroke(dp(1), 0x33EC4899)
            }
        }

        tvVoiceStatus = TextView(this).apply {
            text = "🔊 ভয়েস ঘোষণা প্রস্তুত"
            setTextColor(0xFFF4A8D4.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        AnasTheme.applyBengaliSafeTypography(tvVoiceStatus, 1.1f)
        row.addView(tvVoiceStatus, LinearLayout.LayoutParams(0, -2, 1f))

        tvAutoOpen = TextView(this).apply {
            text = "অটো-ওপেন: অন"
            setTextColor(0xFF00E5FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dpf(10f)
                setColor(0x2200E5FF)
            }
            setOnClickListener {
                studioEngine.setAutoOpenBrowser(!studioEngine.autoOpenBrowser.value)
            }
        }
        row.addView(tvAutoOpen, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })

        btnVoiceToggle = TextView(this).apply {
            text = "ভয়েস: অন"
            setTextColor(0xFFF472B6.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dpf(10f)
                setColor(0x22EC4899)
            }
            setOnClickListener {
                studioEngine.voiceAnnouncer.setEnabled(!studioEngine.voiceAnnouncer.enabled.value)
            }
        }
        row.addView(btnVoiceToggle, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        return row
    }

    private fun buildWorkspaceTabs(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabCode = makeTabButton("⌨ লাইভ কোড") { switchTab(WorkspaceTab.CODE) }
        tabPreview = makeTabButton("🌐 প্রিভিউ") { switchTab(WorkspaceTab.PREVIEW) }
        tabProjects = makeTabButton("📁 প্রজেক্টস") {
            studioEngine.refreshHistory()
            switchTab(WorkspaceTab.PROJECTS)
        }
        row.addView(tabCode, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(6) })
        row.addView(tabPreview, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(6) })
        row.addView(tabProjects, LinearLayout.LayoutParams(0, dp(34), 1f))
        updateTabStyles()
        return row
    }

    private fun buildBottomControls(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnPause = make3DButton("বিরতি", intArrayOf(0xFF1F2B4D.toInt(), 0xFF18223E.toInt()), 0x55FFB74D).apply {
            setTextColor(0xFFFFCA6B.toInt())
            setOnClickListener { studioEngine.pauseOrResume() }
        }
        btnCancel = make3DButton("বাতিল", intArrayOf(0xFF3A1A28.toInt(), 0xFF28121E.toInt()), 0x66FF5252).apply {
            setTextColor(0xFFFF8A80.toInt())
            setOnClickListener {
                if (studioEngine.progress.value.state == GenerationState.FAILED) {
                    studioEngine.retryLastPrompt()
                } else {
                    studioEngine.cancelGeneration()
                }
            }
        }
        btnOpenBrowser = make3DButton("ব্রাউজারে ওপেন", intArrayOf(0xFF0099CC.toInt(), 0xFF2563EB.toInt()), 0xAA00E5FF.toInt()).apply {
            setOnClickListener {
                val p = studioEngine.currentProject.value
                if (p == null) {
                    Toast.makeText(this@CreativeStudioActivity, "আগে একটি প্রজেক্ট তৈরি বা নির্বাচন করুন।", Toast.LENGTH_SHORT).show()
                } else {
                    val res = studioEngine.browserLauncher.openInExternalBrowser(p)
                    Toast.makeText(this@CreativeStudioActivity, res.messageBn, Toast.LENGTH_LONG).show()
                    if (res.fallbackToInAppPreview) switchTab(WorkspaceTab.PREVIEW)
                }
            }
        }
        btnSaveExport = make3DButton("সেভ/ZIP", intArrayOf(0xFF6D28D9.toInt(), 0xFF9D174D.toInt()), 0x88EC4899.toInt()).apply {
            setOnClickListener {
                val p = studioEngine.currentProject.value
                if (p == null) {
                    Toast.makeText(this@CreativeStudioActivity, "শেয়ার করার মতো প্রজেক্ট নেই।", Toast.LENGTH_SHORT).show()
                } else {
                    val res = studioEngine.browserLauncher.shareProjectZip(p)
                    Toast.makeText(this@CreativeStudioActivity, res.messageBn, Toast.LENGTH_SHORT).show()
                }
            }
        }
        row.addView(btnPause, LinearLayout.LayoutParams(0, dp(38), 0.9f).apply { rightMargin = dp(5) })
        row.addView(btnCancel, LinearLayout.LayoutParams(0, dp(38), 0.9f).apply { rightMargin = dp(5) })
        row.addView(btnOpenBrowser, LinearLayout.LayoutParams(0, dp(38), 1.45f).apply { rightMargin = dp(5) })
        row.addView(btnSaveExport, LinearLayout.LayoutParams(0, dp(38), 0.95f))
        return row
    }

    private fun onGenerateOrModifyClicked() {
        val text = etPrompt.text.toString().trim()
        if (text.isEmpty()) {
            Toast.makeText(this, "প্রজেক্ট বা পরিবর্তনের বিবরণ লিখুন।", Toast.LENGTH_SHORT).show()
            return
        }
        val current = studioEngine.currentProject.value
        val state = studioEngine.progress.value.state
        if (current != null && !state.isActive && state != GenerationState.IDLE) {
            AlertDialog.Builder(this)
                .setTitle("কী করতে চান?")
                .setMessage("\"${current.name}\" প্রজেক্টে এই পরিবর্তনটি করবেন, নাকি সম্পূর্ণ নতুন প্রজেক্ট তৈরি করবেন?")
                .setPositiveButton("বিদ্যমান প্রজেক্ট আপডেট") { _, _ ->
                    loadedPreviewProjectKey = null
                    studioEngine.modifyCurrentProject(text)
                    etPrompt.text.clear()
                    switchTab(WorkspaceTab.CODE)
                }
                .setNegativeButton("নতুন প্রজেক্ট তৈরি") { _, _ ->
                    codeEditor.resetSession()
                    loadedPreviewProjectKey = null
                    studioEngine.startProjectGeneration(text)
                    etPrompt.text.clear()
                    switchTab(WorkspaceTab.CODE)
                }
                .setNeutralButton("বাতিল", null)
                .show()
        } else {
            codeEditor.resetSession()
            loadedPreviewProjectKey = null
            studioEngine.startProjectGeneration(text)
            etPrompt.text.clear()
            switchTab(WorkspaceTab.CODE)
        }
    }

    private fun observeEngine() {
        lifecycleScope.launch {
            studioEngine.progress.collectLatest { p ->
                progressView.render(p)
                tvStatusPill.text = when {
                    p.isPaused -> "❚❚ PAUSED"
                    p.state.isActive -> "◉ CODING"
                    p.state == GenerationState.FAILED -> "✕ ERROR"
                    p.state == GenerationState.COMPLETED || p.state == GenerationState.PROJECT_READY -> "● READY"
                    else -> "● IDLE"
                }
                btnPause.text = if (p.isPaused) "চালু" else "বিরতি"
                btnCancel.text = if (p.state == GenerationState.FAILED) "পুনঃচেষ্টা" else "বাতিল"
                btnPause.isEnabled = p.state.isActive
                btnPause.alpha = if (p.state.isActive) 1f else 0.45f
                btnCancel.isEnabled = p.state.isActive || p.state == GenerationState.FAILED
                btnCancel.alpha = if (btnCancel.isEnabled) 1f else 0.45f
            }
        }
        lifecycleScope.launch {
            studioEngine.currentProject.collectLatest { proj ->
                if (proj == null) {
                    tvProjectName.text = "প্রজেক্ট: নতুন প্রজেক্ট"
                    tvProjectType.text = "HTML5 • CSS3 • JS"
                } else {
                    tvProjectName.text = "প্রজেক্ট: ${proj.name}"
                    tvProjectType.text = proj.category.labelBn
                    if (activeTab == WorkspaceTab.PREVIEW) ensurePreviewLoaded(proj)
                }
            }
        }
        lifecycleScope.launch {
            studioEngine.activeFiles.collectLatest { files ->
                val sel = studioEngine.selectedFilePath.value
                filePanel.render(files, sel)
                codeEditor.showFile(files.firstOrNull { it.relativePath == sel } ?: files.firstOrNull())
            }
        }
        lifecycleScope.launch {
            studioEngine.selectedFilePath.collectLatest { sel ->
                val files = studioEngine.activeFiles.value
                filePanel.render(files, sel)
                codeEditor.showFile(files.firstOrNull { it.relativePath == sel } ?: files.firstOrNull())
            }
        }
        lifecycleScope.launch {
            studioEngine.voiceAnnouncer.lastAnnouncement.collectLatest { line ->
                val status = studioEngine.voiceAnnouncer.statusText.value
                tvVoiceStatus.text = if (line.isNullOrBlank()) "🔊 $status" else "🔊 $line"
            }
        }
        lifecycleScope.launch {
            studioEngine.voiceAnnouncer.enabled.collectLatest { on ->
                btnVoiceToggle.text = if (on) "ভয়েস: অন" else "ভয়েস: অফ"
            }
        }
        lifecycleScope.launch {
            studioEngine.autoOpenBrowser.collectLatest { on ->
                tvAutoOpen.text = if (on) "অটো-ওপেন: অন" else "অটো-ওপেন: অফ"
            }
        }
        lifecycleScope.launch {
            studioEngine.projectHistory.collectLatest { list ->
                renderProjectsList(list)
            }
        }
    }

    private fun switchTab(tab: WorkspaceTab) {
        activeTab = tab
        codeEditor.visibility = if (tab == WorkspaceTab.CODE) View.VISIBLE else View.GONE
        previewContainer.visibility = if (tab == WorkspaceTab.PREVIEW) View.VISIBLE else View.GONE
        projectsScroll.visibility = if (tab == WorkspaceTab.PROJECTS) View.VISIBLE else View.GONE
        updateTabStyles()
        if (tab == WorkspaceTab.PREVIEW) {
            studioEngine.currentProject.value?.let { ensurePreviewLoaded(it) }
        }
    }

    private fun updateTabStyles() {
        fun style(tv: TextView, active: Boolean) {
            tv.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFF8AA4C8.toInt())
            tv.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (active) intArrayOf(0xFF0E3460.toInt(), 0xFF331D66.toInt())
                else intArrayOf(0xAA0A1124.toInt(), 0xAA0A1124.toInt())
            ).apply {
                cornerRadius = dpf(11f)
                setStroke(dp(1), if (active) 0xFF00E5FF.toInt() else 0x336C89B2)
            }
        }
        style(tabCode, activeTab == WorkspaceTab.CODE)
        style(tabPreview, activeTab == WorkspaceTab.PREVIEW)
        style(tabProjects, activeTab == WorkspaceTab.PROJECTS)
    }

    private fun ensurePreviewLoaded(project: CreativeProject) {
        val key = "${project.id}@${project.updatedAtMs}"
        if (previewWebView == null) {
            val wv = WebView(this)
            previewWebView = wv
            previewContainer.removeAllViews()
            previewContainer.addView(wv, FrameLayout.LayoutParams(-1, -1))
        }
        if (loadedPreviewProjectKey != key) {
            loadedPreviewProjectKey = key
            previewWebView?.let { previewManager.loadProject(it, project) }
        }
    }

    private fun renderProjectsList(projects: List<CreativeProject>) {
        projectsList.removeAllViews()
        if (projects.isEmpty()) {
            val empty = TextView(this).apply {
                text = "এখনো কোনো প্রজেক্ট সংরক্ষিত নেই।\nউপরে লিখে একটি ওয়েবসাইট, ল্যান্ডিং পেজ বা গেম তৈরি করুন!"
                setTextColor(0xFF8BA3C4.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(36))
            }
            AnasTheme.applyBengaliSafeTypography(empty, 1.25f)
            projectsList.addView(empty)
            return
        }

        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.US)
        for (proj in projects) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xE60E1833.toInt(), 0xE6181336.toInt())
                ).apply {
                    cornerRadius = dpf(14f)
                    setStroke(dp(1), 0x4400E5FF)
                }
            }

            val title = TextView(this).apply {
                text = proj.name
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val meta = TextView(this).apply {
                text = "${proj.category.labelBn} • ${proj.files.size}টি ফাইল • ${fmt.format(Date(proj.updatedAtMs))}"
                setTextColor(0xFF8BB8E8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            }
            card.addView(title)
            card.addView(meta)

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            val btnOpen = make3DButton("খুলুন", intArrayOf(0xFF0099CC.toInt(), 0xFF2563EB.toInt()), 0x8800E5FF.toInt()).apply {
                setOnClickListener {
                    codeEditor.resetSession()
                    loadedPreviewProjectKey = null
                    studioEngine.loadProject(proj)
                    switchTab(WorkspaceTab.PREVIEW)
                }
            }
            val btnBrowser = make3DButton("ব্রাউজার", intArrayOf(0xFF1F3A68.toInt(), 0xFF2D1E63.toInt()), 0x668B5CF6).apply {
                setOnClickListener {
                    val res = studioEngine.browserLauncher.openInExternalBrowser(proj)
                    Toast.makeText(this@CreativeStudioActivity, res.messageBn, Toast.LENGTH_SHORT).show()
                }
            }
            val btnDelete = make3DButton("মুছুন", intArrayOf(0xFF421A26.toInt(), 0xFF2B111A.toInt()), 0x66FF5252).apply {
                setTextColor(0xFFFF8A80.toInt())
                setOnClickListener {
                    AlertDialog.Builder(this@CreativeStudioActivity)
                        .setTitle("প্রজেক্ট মুছে ফেলবেন?")
                        .setMessage("\"${proj.name}\" এবং এর সব ফাইল স্থায়ীভাবে মুছে যাবে।")
                        .setPositiveButton("হ্যাঁ, মুছুন") { _, _ ->
                            studioEngine.deleteProject(proj)
                        }
                        .setNegativeButton("বাতিল", null)
                        .show()
                }
            }
            btnRow.addView(btnOpen, LinearLayout.LayoutParams(0, dp(32), 1f).apply { rightMargin = dp(6) })
            btnRow.addView(btnBrowser, LinearLayout.LayoutParams(0, dp(32), 1f).apply { rightMargin = dp(6) })
            btnRow.addView(btnDelete, LinearLayout.LayoutParams(0, dp(32), 0.85f))
            card.addView(btnRow)

            projectsList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun makeTabButton(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setOnClickListener { onClick() }
        }

    private fun make3DButton(text: String, colors: IntArray, stroke: Int): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), 0, dp(10), 0)
            elevation = dpf(4f)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
                cornerRadius = dpf(12f)
                setStroke(dp(1), stroke)
            }
        }

    override fun onDestroy() {
        previewManager.destroyPreview(previewWebView)
        previewWebView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INITIAL_PROMPT = "extra_initial_prompt"
    }
}
