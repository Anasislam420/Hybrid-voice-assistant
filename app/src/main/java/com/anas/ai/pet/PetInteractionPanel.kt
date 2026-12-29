package com.anas.ai.pet

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.anas.ai.comic.AnswerVerdict
import com.anas.ai.comic.ComicEntertainmentEngine
import com.anas.ai.ui.design.AnasTheme

/**
 * পেটে ট্যাপ করলে খোলা গ্লাসমরফিজম + সফট নিউমরফিক ৩ডি ইন্টারঅ্যাকশন প্যানেল।
 *
 * ৭টি মেনু আইটেম:
 * ১. মুড পরিবর্তন  ২. ড্যান্স করাও  ৩. কথা বলুন  ৪. পেটকে আদর করুন
 * ৫. মজার রিঅ্যাকশন  ৬. মিনি গেমস (৫টি)  ৭. পেট সেটিংস
 */
class PetInteractionPanel(
    private val context: Context,
    private val prefs: PetPreferences,
    private val games: PetMiniGameEngine,
    private val onTriggerReaction: (PetAnimState, Long, String?) -> Unit,
    private val onTalkWithPet: (openChat: Boolean) -> Unit,
    private val onMinimize: () -> Unit,
    private val onHidePet: () -> Unit,
    private val onResetPosition: () -> Unit,
    private val onFocusNeeded: (Boolean) -> Unit,
    private val onClose: () -> Unit
) {

    private enum class Page { MAIN, MOODS, GAMES, GAME_PLAY, SETTINGS }

    private val dm = context.resources.displayMetrics
    private fun dp(v: Int): Int = (v * dm.density).toInt()
    private fun dpf(v: Float): Float = v * dm.density

    private val handler = Handler(Looper.getMainLooper())
    private var currentPage: Page = Page.MAIN
    private var activeGame: PetMiniGame? = null

    val root: FrameLayout = FrameLayout(context)
    private val card: LinearLayout = LinearLayout(context)
    private val tvTitle: TextView = TextView(context)
    private val tvSpeech: TextView = TextView(context)
    private val tvAffection: TextView = TextView(context)
    private val heroPet: HolographicPetView = HolographicPetView(context)
    private val contentHost: LinearLayout = LinearLayout(context)
    private val scrollView: ScrollView = ScrollView(context)
    private val previewPets = mutableListOf<HolographicPetView>()

    private var memorySequenceRunnable: Runnable? = null

    init {
        buildShell()
        renderPage(Page.MAIN)
    }

    fun syncState(animState: PetAnimState, audioLevel: Float, speechText: String? = null) {
        val s = prefs.current
        heroPet.animState = animState
        heroPet.audioLevel = audioLevel
        heroPet.showParticles = s.showParticles
        heroPet.reducedMotion = s.reducedMotion
        tvAffection.text = "💖 ${s.affectionScore}"
        if (!speechText.isNullOrBlank()) {
            tvSpeech.text = speechText
        }
    }

    fun showAnimated() {
        root.alpha = 0f
        card.scaleX = 0.88f
        card.scaleY = 0.88f
        card.translationY = dpf(18f)
        root.animate().alpha(1f).setDuration(180L).start()
        card.animate()
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()
        heroPet.resumeAnimation()
    }

    fun hideAnimated(after: () -> Unit) {
        clearPendingRunnables()
        onFocusNeeded(false)
        root.animate().alpha(0f).setDuration(140L).start()
        card.animate()
            .scaleX(0.90f)
            .scaleY(0.90f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                releasePreviews()
                heroPet.pauseAnimation()
                after()
            }
            .start()
    }

    fun release() {
        clearPendingRunnables()
        onFocusNeeded(false)
        releasePreviews()
        heroPet.pauseAnimation()
    }

    private fun clearPendingRunnables() {
        memorySequenceRunnable?.let { handler.removeCallbacks(it) }
        memorySequenceRunnable = null
    }

    private fun releasePreviews() {
        previewPets.forEach { it.pauseAnimation() }
        previewPets.clear()
    }

    private fun buildShell() {
        val outerBg = LayerDrawable(
            arrayOf(
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xF01C3268.toInt(), 0xEE182854.toInt(), 0xEE2B1D5C.toInt())
                ).apply {
                    cornerRadius = dpf(26f)
                    setStroke(dp(1) + 1, 0x997DD3FC.toInt())
                },
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x28FFFFFF, 0x06FFFFFF, 0x00000000)
                ).apply {
                    cornerRadius = dpf(26f)
                }
            )
        )

        card.orientation = LinearLayout.VERTICAL
        card.background = outerBg
        card.elevation = dpf(14f)
        card.setPadding(dp(14), dp(12), dp(14), dp(12))

        // ১. হেডার বার (পেট আইকন + শিরোনাম + সেটিংস + মিনিমাইজ + ক্লোজ)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnBackOrPaw = makeCircleIconButton("🐾", 0x3338BDF8) {
            if (currentPage == Page.GAME_PLAY) renderPage(Page.GAMES)
            else if (currentPage != Page.MAIN) renderPage(Page.MAIN)
        }
        header.addView(btnBackOrPaw, LinearLayout.LayoutParams(dp(34), dp(34)))

        tvTitle.text = "পেট অপশনস"
        tvTitle.setTextColor(Color.WHITE)
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
        tvTitle.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        AnasTheme.applyBengaliSafeTypography(tvTitle, 1.15f)
        tvTitle.setPadding(dp(8), 0, dp(4), 0)
        header.addView(tvTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        tvAffection.text = "💖 ${prefs.current.affectionScore}"
        tvAffection.setTextColor(0xFFFDE2F3.toInt())
        tvAffection.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        tvAffection.setPadding(dp(8), dp(4), dp(8), dp(4))
        tvAffection.background = GradientDrawable().apply {
            setColor(0x33F472B6)
            cornerRadius = dpf(12f)
            setStroke(dp(1), 0x66F9A8D4)
        }
        header.addView(tvAffection, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        header.addView(
            makeCircleIconButton("⚙", 0x33FFFFFF) {
                if (currentPage == Page.SETTINGS) renderPage(Page.MAIN) else renderPage(Page.SETTINGS)
            },
            LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(5) }
        )
        header.addView(
            makeCircleIconButton("–", 0x33FFFFFF) { onMinimize() },
            LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(5) }
        )
        header.addView(
            makeCircleIconButton("✕", 0x55F43F5E) { onClose() },
            LinearLayout.LayoutParams(dp(32), dp(32))
        )
        card.addView(header, LinearLayout.LayoutParams(-1, -2))

        // ২. হিরো প্রিভিউ ও স্পিচ বাবল
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0x3322D3EE, 0x337C3AED)
            ).apply {
                cornerRadius = dpf(20f)
                setStroke(dp(1), 0x5593C5FD)
            }
        }
        heroPet.showHologramBase = true
        heroPet.showParticles = prefs.current.showParticles
        heroPet.reducedMotion = prefs.current.reducedMotion
        hero.addView(heroPet, LinearLayout.LayoutParams(dp(74), dp(74)))

        val speechBubble = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(0xEEFFFFFF.toInt())
                cornerRadius = dpf(16f)
                setStroke(dp(1), 0x667DD3FC)
            }
        }
        tvSpeech.text = PetMoodEngine.pickGreeting(prefs.current.personalityStyle)
        tvSpeech.setTextColor(0xFF0F172A.toInt())
        tvSpeech.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        tvSpeech.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        AnasTheme.applyBengaliSafeTypography(tvSpeech, 1.2f)
        speechBubble.addView(tvSpeech)
        hero.addView(speechBubble, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        card.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // ৩. স্ক্রলেবল কন্টেন্ট এরিয়া
        contentHost.orientation = LinearLayout.VERTICAL
        contentHost.setPadding(0, dp(10), 0, dp(4))
        scrollView.isVerticalScrollBarEnabled = false
        scrollView.addView(contentHost)

        val maxScrollHeight = (dm.heightPixels * 0.46f).toInt().coerceIn(dp(230), dp(420))
        card.addView(
            scrollView,
            LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        )
        scrollView.post {
            if (scrollView.height > maxScrollHeight) {
                scrollView.layoutParams = (scrollView.layoutParams as LinearLayout.LayoutParams).apply {
                    height = maxScrollHeight
                }
            }
        }

        // ৪. নিচের টিপস ব্যানার
        val tip = TextView(context).apply {
            text = "💡 টিপস: পেটকে আদর করুন, সে আরও বেশি খুশি হবে! 💖"
            setTextColor(0xFFE0F2FE.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(0x24FFFFFF)
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0x33FFFFFF)
            }
        }
        AnasTheme.applyBengaliSafeTypography(tip, 1.15f)
        card.addView(tip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        root.addView(card, FrameLayout.LayoutParams(-1, -2))
    }

    private fun renderPage(page: Page) {
        clearPendingRunnables()
        releasePreviews()
        currentPage = page
        contentHost.removeAllViews()
        onFocusNeeded(page == Page.GAME_PLAY && (activeGame == PetMiniGame.GUESS_NUMBER || activeGame == PetMiniGame.RIDDLE))

        tvTitle.text = when (page) {
            Page.MAIN -> "পেট অপশনস"
            Page.MOODS -> "মুড পরিবর্তন"
            Page.GAMES -> "মিনি গেমস"
            Page.GAME_PLAY -> activeGame?.titleBn ?: "মিনি গেম"
            Page.SETTINGS -> "পেট সেটিংস"
        }

        when (page) {
            Page.MAIN -> buildMainMenu()
            Page.MOODS -> buildMoodsPage()
            Page.GAMES -> buildGamesHub()
            Page.GAME_PLAY -> buildActiveGame()
            Page.SETTINGS -> buildSettingsPage()
        }
        scrollView.post { scrollView.scrollTo(0, 0) }
    }

    private fun buildMainMenu() {
        contentHost.addView(
            makeMenuCard(
                emoji = "😊",
                badgeTop = 0xFFFFD54F.toInt(),
                badgeBottom = 0xFFF59E0B.toInt(),
                title = "মুড পরিবর্তন",
                subtitle = "খুশি, দুষ্টু, ভাবুক বা ঘুম মোড"
            ) { renderPage(Page.MOODS) }
        )
        contentHost.addView(
            makeMenuCard(
                emoji = "🕺",
                badgeTop = 0xFFE879F9.toInt(),
                badgeBottom = 0xFF9333EA.toInt(),
                title = "ড্যান্স করাও",
                subtitle = "আমার সাথে নাচুন"
            ) {
                val msg = PetMoodEngine.pickDanceReaction()
                tvSpeech.text = msg
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onTriggerReaction(PetAnimState.DANCING, 6_000L, msg)
            }
        )
        contentHost.addView(
            makeMenuCard(
                emoji = "💬",
                badgeTop = 0xFF38BDF8.toInt(),
                badgeBottom = 0xFF2563EB.toInt(),
                title = "কথা বলুন",
                subtitle = "ANAS AI ভয়েস ও চ্যাট শুরু করুন"
            ) {
                val greet = PetMoodEngine.pickGreeting(prefs.current.personalityStyle)
                tvSpeech.text = greet
                onTalkWithPet(false)
            }
        )
        contentHost.addView(
            makeMenuCard(
                emoji = "💖",
                badgeTop = 0xFFFB7185.toInt(),
                badgeBottom = 0xFFEC4899.toInt(),
                title = "পেটকে আদর করুন",
                subtitle = "ভালোবাসা দিন ❤"
            ) {
                val score = prefs.addAffection(1)
                val msg = PetMoodEngine.pickAffectionReaction(score)
                tvAffection.text = "💖 $score"
                tvSpeech.text = msg
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onTriggerReaction(PetAnimState.HAPPY, 4_000L, msg)
            }
        )
        contentHost.addView(
            makeMenuCard(
                emoji = "😎",
                badgeTop = 0xFFFCD34D.toInt(),
                badgeBottom = 0xFF0EA5E9.toInt(),
                title = "মজার রিঅ্যাকশন",
                subtitle = "দুষ্টু মোড ও বাংলা কৌতুক"
            ) {
                val joke = ComicEntertainmentEngine.getRandomComedy()
                val text = "${joke.setupBn}\n— ${joke.punchlineBn}"
                tvSpeech.text = text
                onTriggerReaction(PetAnimState.FUNNY, 5_500L, text)
            }
        )
        contentHost.addView(
            makeMenuCard(
                emoji = "🎮",
                badgeTop = 0xFF22D3EE.toInt(),
                badgeBottom = 0xFF6366F1.toInt(),
                title = "মিনি গেমস",
                subtitle = "৫টি হালকা ও মজার খেলা",
                pillTag = "NEW",
                highlight = true
            ) { renderPage(Page.GAMES) }
        )
        contentHost.addView(
            makeMenuCard(
                emoji = "⚙",
                badgeTop = 0xFF94A3B8.toInt(),
                badgeBottom = 0xFF475569.toInt(),
                title = "পেট সেটিংস",
                subtitle = "আকার, মুড, অ্যানিমেশন ও অবস্থান"
            ) { renderPage(Page.SETTINGS) }
        )
    }

    private fun buildMoodsPage() {
        contentHost.addView(makeBackRow("← মেনুতে ফিরে যান") { renderPage(Page.MAIN) })
        val selected = prefs.current.moodMode
        val row1 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val row2 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val modes = listOf(PetMoodMode.HAPPY, PetMoodMode.FUNNY, PetMoodMode.THINKING, PetMoodMode.SLEEPY)

        modes.forEachIndexed { idx, mode ->
            val cardMood = makeMoodPreviewCard(mode, mode == selected)
            val targetRow = if (idx < 2) row1 else row2
            targetRow.addView(
                cardMood,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (idx % 2 == 0) dp(6) else 0
                }
            )
        }
        contentHost.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        contentHost.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        contentHost.addView(
            makeActionButton(
                label = if (selected == PetMoodMode.AUTO) "✓ অটো মুড চালু আছে (কথা অনুযায়ী)" else "অটো মুড চালু করুন",
                gradientStart = 0xFF22D3EE.toInt(),
                gradientEnd = 0xFF6366F1.toInt()
            ) {
                prefs.update { it.copy(moodMode = PetMoodMode.AUTO) }
                tvSpeech.text = "অটো মুড চালু! এখন আমি তোমার কথার প্রসঙ্গ বুঝে মুড বদলাবো।"
                onTriggerReaction(PetAnimState.IDLE, 1_500L, tvSpeech.text.toString())
                renderPage(Page.MOODS)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        )
    }

    private fun makeMoodPreviewCard(mode: PetMoodMode, isSelected: Boolean): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isSelected) intArrayOf(0x6638BDF8, 0x66A855F7) else intArrayOf(0x28FFFFFF, 0x16FFFFFF)
            ).apply {
                cornerRadius = dpf(18f)
                setStroke(dp(if (isSelected) 2 else 1), if (isSelected) 0xFF38F2FF.toInt() else 0x44FFFFFF)
            }
        }
        val preview = HolographicPetView(context).apply {
            animState = mode.animState
            showHologramBase = false
            showParticles = prefs.current.showParticles
            reducedMotion = prefs.current.reducedMotion
        }
        previewPets.add(preview)
        box.addView(preview, LinearLayout.LayoutParams(dp(64), dp(64)))

        val lbl = TextView(context).apply {
            text = if (isSelected) "✓ ${mode.labelBn}" else mode.labelBn
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        AnasTheme.applyBengaliSafeTypography(lbl, 1.15f)
        box.addView(lbl, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })

        val sub = TextView(context).apply {
            text = mode.subtitleBn
            setTextColor(0xFFCBE4FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            gravity = Gravity.CENTER
        }
        box.addView(sub)

        attachPressFeedback(box) {
            prefs.update { it.copy(moodMode = mode) }
            val msg = "${mode.labelBn} চালু হয়েছে!"
            tvSpeech.text = msg
            onTriggerReaction(mode.animState, 4_000L, msg)
            renderPage(Page.MOODS)
        }
        return box
    }

    private fun buildGamesHub() {
        contentHost.addView(makeBackRow("← মেনুতে ফিরে যান") { renderPage(Page.MAIN) })
        PetMiniGame.entries.forEach { game ->
            contentHost.addView(
                makeMenuCard(
                    emoji = game.emoji,
                    badgeTop = 0xFF38BDF8.toInt(),
                    badgeBottom = 0xFF8B5CF6.toInt(),
                    title = game.titleBn,
                    subtitle = game.subtitleBn
                ) {
                    activeGame = game
                    renderPage(Page.GAME_PLAY)
                }
            )
        }
    }

    private fun buildActiveGame() {
        contentHost.addView(makeBackRow("← সব মিনি গেম") { renderPage(Page.GAMES) })
        when (activeGame) {
            PetMiniGame.GUESS_NUMBER -> buildGuessNumberGame()
            PetMiniGame.RIDDLE -> buildRiddleGame()
            PetMiniGame.ROCK_PAPER_SCISSORS -> buildRpsGame()
            PetMiniGame.MEMORY -> buildMemoryGame()
            PetMiniGame.QUICK_QUIZ -> buildQuickQuizGame()
            null -> renderPage(Page.GAMES)
        }
    }

    private fun buildGuessNumberGame() {
        games.startGuessNumber()
        val info = makeGameInfoText("আমি ১ থেকে ২০ এর মধ্যে একটা সংখ্যা ভেবেছি! অনুমান করো তো:")
        contentHost.addView(info)

        val input = makeGameInput("১–২০ এর মধ্যে সংখ্যা লিখো", InputType.TYPE_CLASS_NUMBER)
        contentHost.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            makeActionButton("যাচাই করো", 0xFF22D3EE.toInt(), 0xFF2563EB.toInt()) {
                val g = input.text?.toString()?.trim()?.toIntOrNull()
                if (g == null || g !in 1..20) {
                    info.text = "দয়া করে ১ থেকে ২০ এর মধ্যে একটি সংখ্যা লিখো।"
                    return@makeActionButton
                }
                input.setText("")
                val (msg, won) = games.submitNumberGuess(g)
                info.text = msg
                tvSpeech.text = msg
                if (won) {
                    onTriggerReaction(PetAnimState.HAPPY, 4_000L, msg)
                } else {
                    onTriggerReaction(PetAnimState.THINKING, 2_000L, msg)
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
        )
        row.addView(
            makeActionButton("নতুন সংখ্যা", 0xFF6366F1.toInt(), 0xFF9333EA.toInt()) {
                games.startGuessNumber()
                info.text = "নতুন সংখ্যা ভাবা হয়ে গেছে! ১–২০ এর মধ্যে আবার চেষ্টা করো।"
                input.setText("")
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        contentHost.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun buildRiddleGame() {
        var current = games.nextRiddle()
        val info = makeGameInfoText("🧩 ধাঁধা: ${current.questionBn}")
        contentHost.addView(info)
        tvSpeech.text = "একটা মজার ধাঁধা দিলাম! ভেবে বলো তো?"

        val input = makeGameInput("উত্তর লিখো...", InputType.TYPE_CLASS_TEXT)
        contentHost.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val row1 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(
            makeActionButton("উত্তর পাঠাও", 0xFF22D3EE.toInt(), 0xFF2563EB.toInt()) {
                val ans = input.text?.toString()?.trim().orEmpty()
                if (ans.isEmpty()) return@makeActionButton
                val (msg, verdict) = games.checkRiddleAnswer(ans)
                info.text = msg
                tvSpeech.text = msg
                input.setText("")
                val react = if (verdict == AnswerVerdict.CORRECT) PetAnimState.HAPPY else PetAnimState.THINKING
                onTriggerReaction(react, 3_500L, msg)
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
        )
        row1.addView(
            makeActionButton("হিন্ট দাও", 0xFFF59E0B.toInt(), 0xFFD97706.toInt()) {
                val (msg, _) = games.checkRiddleAnswer("হিন্ট")
                info.text = msg
                tvSpeech.text = "এই নাও একটা ছোট্ট ক্লু!"
                onTriggerReaction(PetAnimState.FUNNY, 2_500L, null)
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        contentHost.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val row2 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(
            makeActionButton("উত্তর দেখাও", 0xFFEC4899.toInt(), 0xFFDB2777.toInt()) {
                val (msg, _) = games.checkRiddleAnswer("জানি না")
                info.text = msg
                onTriggerReaction(PetAnimState.FUNNY, 3_000L, "এবার পরের ধাঁধা খেলো!")
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
        )
        row2.addView(
            makeActionButton("পরের ধাঁধা", 0xFF6366F1.toInt(), 0xFF9333EA.toInt()) {
                current = games.nextRiddle()
                info.text = "🧩 ধাঁধা: ${current.questionBn}"
                input.setText("")
                onTriggerReaction(PetAnimState.THINKING, 2_000L, null)
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        contentHost.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun buildRpsGame() {
        val info = makeGameInfoText("পাথর, কাগজ নাকি কাঁচি—একটি বেছে নাও!")
        contentHost.addView(info)

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        RpsChoice.entries.forEachIndexed { idx, choice ->
            row.addView(
                makeActionButton("${choice.emoji}\n${choice.labelBn}", 0xFF38BDF8.toInt(), 0xFF6366F1.toInt()) {
                    val res = games.playRps(choice)
                    info.text = res.outcomeTextBn
                    tvSpeech.text = res.outcomeTextBn
                    onTriggerReaction(res.petReaction, 3_200L, res.outcomeTextBn)
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginEnd = if (idx < 2) dp(6) else 0
                }
            )
        }
        contentHost.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun buildMemoryGame() {
        val info = makeGameInfoText("রঙের ক্রমটি মনে রাখো, তারপর ঠিক সেই ক্রমে ট্যাপ করো!")
        contentHost.addView(info)

        val padColors = intArrayOf(0xFF0EA5E9.toInt(), 0xFFEC4899.toInt(), 0xFF8B5CF6.toInt(), 0xFFF59E0B.toInt())
        val padLabels = arrayOf("নীল", "গোলাপি", "বেগুনি", "সোনালি")
        val pads = ArrayList<TextView>(4)
        var acceptingInput = false

        val grid1 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val grid2 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        fun flashSequence(seq: List<Int>) {
            acceptingInput = false
            clearPendingRunnables()
            info.text = "লেভেল ${games.memoryLevel}: রঙগুলো দেখো..."
            var step = 0
            val runner = object : Runnable {
                override fun run() {
                    if (step < seq.size) {
                        val idx = seq[step]
                        val v = pads[idx]
                        v.animate().scaleX(1.09f).scaleY(1.09f).alpha(1f).setDuration(140L).withEndAction {
                            v.animate().scaleX(1f).scaleY(1f).alpha(0.62f).setDuration(220L).start()
                        }.start()
                        step++
                        handler.postDelayed(this, 560L)
                    } else {
                        acceptingInput = true
                        info.text = "এবার ক্রম অনুযায়ী ট্যাপ করো! (${seq.size}টি)"
                    }
                }
            }
            memorySequenceRunnable = runner
            handler.postDelayed(runner, 380L)
        }

        for (i in 0 until 4) {
            val pad = TextView(context).apply {
                text = padLabels[i]
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                alpha = 0.62f
                setPadding(dp(8), dp(16), dp(8), dp(16))
                background = GradientDrawable().apply {
                    setColor(padColors[i])
                    cornerRadius = dpf(16f)
                    setStroke(dp(1), 0x88FFFFFF.toInt())
                }
            }
            pads.add(pad)
            pad.setOnClickListener {
                if (!acceptingInput) return@setOnClickListener
                it.animate().scaleX(0.92f).scaleY(0.92f).alpha(1f).setDuration(90L).withEndAction {
                    it.animate().scaleX(1f).scaleY(1f).alpha(0.62f).setDuration(140L).start()
                }.start()
                when (games.inputMemoryColor(i)) {
                    -1 -> {
                        acceptingInput = false
                        val msg = "উফ! ক্রমটা ভুল হলো। লেভেল ${games.memoryLevel} পর্যন্ত গিয়েছিলে! আবার খেলো?"
                        info.text = msg
                        tvSpeech.text = msg
                        onTriggerReaction(PetAnimState.SAD, 2_500L, null)
                    }
                    1 -> {
                        acceptingInput = false
                        val msg = "দারুণ! লেভেল ${games.memoryLevel} জিতেছো! পরের রাউন্ড আসছে..."
                        info.text = msg
                        tvSpeech.text = msg
                        onTriggerReaction(PetAnimState.HAPPY, 2_500L, null)
                        val nextSeq = games.startMemoryRound(reset = false)
                        memorySequenceRunnable = Runnable { flashSequence(nextSeq) }.also { r ->
                            handler.postDelayed(r, 900L)
                        }
                    }
                }
            }
            val row = if (i < 2) grid1 else grid2
            row.addView(
                pad,
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = if (i % 2 == 0) dp(6) else 0 }
            )
        }
        contentHost.addView(grid1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        contentHost.addView(grid2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        contentHost.addView(
            makeActionButton("শুরু করো", 0xFF22D3EE.toInt(), 0xFF6366F1.toInt()) {
                flashSequence(games.startMemoryRound(reset = true))
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        )
    }

    private fun buildQuickQuizGame() {
        val q = games.nextQuiz()
        val info = makeGameInfoText("⚡ ${q.questionBn}")
        contentHost.addView(info)

        val optionsHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var answered = false
        q.options.forEachIndexed { idx, opt ->
            optionsHost.addView(
                makeActionButton(opt, 0xFF334155.toInt(), 0xFF1E3A8A.toInt()) {
                    if (answered) return@makeActionButton
                    answered = true
                    if (idx == q.correctIndex) {
                        val msg = "✅ একদম সঠিক! ${q.noteBn}"
                        info.text = msg
                        tvSpeech.text = msg
                        onTriggerReaction(PetAnimState.HAPPY, 3_000L, msg)
                    } else {
                        val msg = "❌ সঠিক উত্তর: ${q.options[q.correctIndex]}। ${q.noteBn}"
                        info.text = msg
                        tvSpeech.text = msg
                        onTriggerReaction(PetAnimState.THINKING, 2_500L, null)
                    }
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
            )
        }
        contentHost.addView(optionsHost)

        contentHost.addView(
            makeActionButton("পরের প্রশ্ন", 0xFF22D3EE.toInt(), 0xFF8B5CF6.toInt()) {
                renderPage(Page.GAME_PLAY)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        )
    }

    private fun buildSettingsPage() {
        contentHost.addView(makeBackRow("← মেনুতে ফিরে যান") { renderPage(Page.MAIN) })
        val s = prefs.current

        contentHost.addView(makeToggleRow("অফলাইনে থাকলেও পেট দেখান", s.showWhenOffline) { checked ->
            prefs.update { it.copy(showWhenOffline = checked) }
        })
        contentHost.addView(makeToggleRow("ভয়েস স্টেটের সাথে অটো সিঙ্ক", s.voiceSyncEnabled) { checked ->
            prefs.update { it.copy(voiceSyncEnabled = checked) }
        })
        contentHost.addView(makeToggleRow("কথার প্রসঙ্গে স্মার্ট মুড", s.contextMoodEnabled) { checked ->
            prefs.update { it.copy(contextMoodEnabled = checked) }
        })
        contentHost.addView(makeToggleRow("কিনারায় অটো স্ন্যাপ", s.autoEdgeSnap) { checked ->
            prefs.update { it.copy(autoEdgeSnap = checked) }
        })
        contentHost.addView(makeToggleRow("হোলোগ্রাফিক পার্টিকেল", s.showParticles) { checked ->
            prefs.update { it.copy(showParticles = checked) }
            heroPet.showParticles = checked
        })
        contentHost.addView(makeToggleRow("ব্যাটারি সাশ্রয় (Reduced Motion)", s.reducedMotion) { checked ->
            prefs.update { it.copy(reducedMotion = checked) }
            heroPet.reducedMotion = checked
        })

        // আকার নির্বাচন
        val sizeLbl = TextView(context).apply {
            text = "পেটের আকার"
            setTextColor(0xFFCBE4FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2), dp(8), dp(2), dp(4))
        }
        contentHost.addView(sizeLbl)
        val sizeRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        PetSize.entries.forEachIndexed { idx, sz ->
            val selected = s.petSize == sz
            sizeRow.addView(
                makeActionButton(
                    if (selected) "✓ ${sz.labelBn}" else sz.labelBn,
                    if (selected) 0xFF22D3EE.toInt() else 0x44FFFFFF,
                    if (selected) 0xFF6366F1.toInt() else 0x33FFFFFF
                ) {
                    prefs.update { it.copy(petSize = sz) }
                    renderPage(Page.SETTINGS)
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = if (idx < 2) dp(6) else 0 }
            )
        }
        contentHost.addView(sizeRow)

        // ব্যক্তিত্ব স্টাইল
        val styleLbl = TextView(context).apply {
            text = "ব্যক্তিত্ব ও কথার ভঙ্গি"
            setTextColor(0xFFCBE4FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2), dp(8), dp(2), dp(4))
        }
        contentHost.addView(styleLbl)
        val styleRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        PetPersonalityStyle.entries.forEachIndexed { idx, st ->
            val selected = s.personalityStyle == st
            styleRow.addView(
                makeActionButton(
                    if (selected) "✓ ${st.labelBn.substringBefore(" ")}" else st.labelBn.substringBefore(" "),
                    if (selected) 0xFFF472B6.toInt() else 0x44FFFFFF,
                    if (selected) 0xFF8B5CF6.toInt() else 0x33FFFFFF
                ) {
                    prefs.update { it.copy(personalityStyle = st) }
                    tvSpeech.text = PetMoodEngine.pickGreeting(st)
                    renderPage(Page.SETTINGS)
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = if (idx < 2) dp(6) else 0 }
            )
        }
        contentHost.addView(styleRow)

        // অ্যাকশন বাটন
        val actionRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(
            makeActionButton("অবস্থান রিসেট", 0xFF475569.toInt(), 0xFF334155.toInt()) {
                onResetPosition()
                tvSpeech.text = "আমি আবার আমার আগের জায়গায় ফিরে এসেছি!"
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
        )
        actionRow.addView(
            makeActionButton("পেট লুকান", 0xFFF43F5E.toInt(), 0xFFBE123C.toInt()) {
                onHidePet()
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        contentHost.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun makeMenuCard(
        emoji: String,
        badgeTop: Int,
        badgeBottom: Int,
        title: String,
        subtitle: String,
        pillTag: String? = null,
        highlight: Boolean = false,
        onClick: (View) -> Unit
    ): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(12), dp(9))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (highlight) intArrayOf(0xE838BDF8.toInt(), 0xE86366F1.toInt())
                else intArrayOf(0xF5FFFFFF.toInt(), 0xEBE8F2FF.toInt())
            ).apply {
                cornerRadius = dpf(18f)
                setStroke(dp(1), if (highlight) 0xBBBAE6FD.toInt() else 0xAAFFFFFF.toInt())
            }
            elevation = dpf(4f)
        }

        val badge = TextView(context).apply {
            text = emoji
            textSize = 18f
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(badgeTop, badgeBottom)
            ).apply { cornerRadius = dpf(13f) }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(40), dp(40)))

        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tvT = TextView(context).apply {
            text = title
            setTextColor(if (highlight) Color.WHITE else 0xFF0F172A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        AnasTheme.applyBengaliSafeTypography(tvT, 1.15f)
        val tvS = TextView(context).apply {
            text = subtitle
            setTextColor(if (highlight) 0xFFE0F2FE.toInt() else 0xFF475569.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        AnasTheme.applyBengaliSafeTypography(tvS, 1.15f)
        textCol.addView(tvT)
        textCol.addView(tvS)
        row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })

        if (pillTag != null) {
            val tag = TextView(context).apply {
                text = pillTag
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    setColor(0xFF9333EA.toInt())
                    cornerRadius = dpf(10f)
                }
            }
            row.addView(tag, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }

        val arrow = TextView(context).apply {
            text = "›"
            setTextColor(if (highlight) Color.WHITE else 0xFF334155.toInt())
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        row.addView(arrow)

        attachPressFeedback(row) { onClick(row) }
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
        return row
    }

    private fun makeToggleRow(label: String, initial: Boolean, onChanged: (Boolean) -> Unit): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(0x22FFFFFF)
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0x33FFFFFF)
            }
        }
        val tv = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        AnasTheme.applyBengaliSafeTypography(tv, 1.15f)
        val sw = Switch(context).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }
        row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(sw)
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
        return row
    }

    private fun makeActionButton(label: String, gradientStart: Int, gradientEnd: Int, onClick: () -> Unit): TextView {
        val btn = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(gradientStart, gradientEnd)
            ).apply {
                cornerRadius = dpf(14f)
                setStroke(dp(1), 0x55FFFFFF)
            }
        }
        AnasTheme.applyBengaliSafeTypography(btn, 1.15f)
        attachPressFeedback(btn) { onClick() }
        return btn
    }

    private fun makeBackRow(label: String, onClick: () -> Unit): View {
        val tv = TextView(context).apply {
            text = label
            setTextColor(0xFFBAE6FD.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(4), dp(2), dp(8), dp(8))
        }
        attachPressFeedback(tv) { onClick() }
        return tv
    }

    private fun makeCircleIconButton(symbol: String, bgColor: Int, onClick: () -> Unit): TextView {
        val tv = TextView(context).apply {
            text = symbol
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bgColor)
                setStroke(dp(1), ColorUtils.setAlphaComponent(Color.WHITE, 90))
            }
        }
        attachPressFeedback(tv) { onClick() }
        return tv
    }

    private fun makeGameInfoText(initial: String): TextView = TextView(context).apply {
        text = initial
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply {
            setColor(0x330F172A)
            cornerRadius = dpf(16f)
            setStroke(dp(1), 0x557DD3FC)
        }
        AnasTheme.applyBengaliSafeTypography(this, 1.2f)
    }

    private fun makeGameInput(hintText: String, type: Int): EditText = EditText(context).apply {
        hint = hintText
        inputType = type
        setTextColor(Color.WHITE)
        setHintTextColor(0x99CBD5E1.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        background = GradientDrawable().apply {
            setColor(0x550F172A)
            cornerRadius = dpf(14f)
            setStroke(dp(1), 0x7738BDF8)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPressFeedback(view: View, onClick: () -> Unit) {
        view.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80L).start()
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                }
                MotionEvent.ACTION_UP -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    v.performClick()
                    onClick()
                }
            }
            true
        }
    }
}
