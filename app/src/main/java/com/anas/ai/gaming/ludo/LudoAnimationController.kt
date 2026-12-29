package com.anas.ai.gaming.ludo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.view.animation.AccelerateDecelerateInterpolator
import java.util.concurrent.atomic.AtomicLong

/**
 * লুডোর গুটি চাল, ধাপে ধাপে হপ সাউন্ড ও কাটা-ফেরা অ্যানিমেশনের একক কোঅর্ডিনেটর।
 *
 * সঠিক সিঙ্ক ক্রম (প্রতিটি হপের জন্য):
 * ১. গুটি তোলা → ২. পরের ঘরে আর্ক করে যাওয়া → ৩. ল্যান্ড করা → ৪. `TOKEN_HOP` বাজানো → ৫. ছোট বিরতি → ৬. পরের হপ।
 *
 * কাটা পড়লে:
 * - অ্যাটাকারের সব হপ শেষ → `TOKEN_CAPTURE` (কোনো হপ ওভারল্যাপ নয়!) → কাটা গুটি ইয়ার্ডে ফেরার অ্যানিমেশন → চূড়ান্ত স্টেট।
 */
class LudoAnimationController(
    private val boardView: LudoBoardView,
    private val soundManager: LudoSoundManager,
    private val rules: LudoRulesEngine
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val animSeq = AtomicLong(0L)
    private var currentAnimator: ValueAnimator? = null
    @Volatile private var animating = false

    fun isAnimating(): Boolean = animating

    fun cancelAll() {
        animSeq.incrementAndGet()
        mainHandler.removeCallbacksAndMessages(null)
        currentAnimator?.cancel()
        currentAnimator = null
        animating = false
        boardView.clearTransientAnimations()
    }

    fun playMove(
        moverSeatIdx: Int,
        moverColor: LudoColor,
        tokenId: Int,
        moveResult: LudoRulesEngine.MoveResult,
        previousSeatIdx: Int,
        onComplete: () -> Unit
    ) {
        cancelAll()
        val mySeq = animSeq.incrementAndGet()
        val steps = LudoTokenAnimator.buildRoute(moveResult.fromProgress, moveResult.toProgress)
        if (steps.isEmpty()) {
            onComplete()
            return
        }

        animating = true
        if (moveResult.capturedTargets.isNotEmpty()) {
            // অ্যাটাকার পৌঁছানো পর্যন্ত ভিকটিম গুটিগুলো পুরনো ঘরেই দেখাও
            boardView.setPendingHoldVictims(moveResult.capturedTargets)
        }

        fun runStep(idx: Int) {
            if (mySeq != animSeq.get()) return
            if (idx >= steps.size) {
                onAllHopsFinished(mySeq, moverColor, moveResult, previousSeatIdx, onComplete)
                return
            }
            val step = steps[idx]
            val durationMs = if (step.isReleaseFromYard) RELEASE_DURATION_MS else HOP_DURATION_MS
            val arc = if (step.isReleaseFromYard) 0.72f else 0.50f

            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { va ->
                    if (mySeq != animSeq.get()) return@addUpdateListener
                    boardView.setMovePose(
                        seatIdx = moverSeatIdx,
                        tokenId = tokenId,
                        fromProgress = step.fromProgress,
                        toProgress = step.toProgress,
                        frac = va.animatedValue as Float,
                        arcHeightRatio = arc
                    )
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (cancelled || mySeq != animSeq.get()) return
                        // ঠিক ল্যান্ডিং মুহূর্তে সাউন্ড প্লে!
                        if (step.isReleaseFromYard) {
                            soundManager.play(LudoSoundEffect.TOKEN_RELEASE)
                        } else {
                            soundManager.playHop(step.stepIndex, step.totalSteps)
                        }
                        val settleMs = if (idx < steps.lastIndex) HOP_SETTLE_MS else FINAL_SETTLE_MS
                        mainHandler.postDelayed({ runStep(idx + 1) }, settleMs)
                    }
                })
            }
            currentAnimator = anim
            anim.start()
        }

        runStep(0)
    }

    private fun onAllHopsFinished(
        mySeq: Long,
        moverColor: LudoColor,
        moveResult: LudoRulesEngine.MoveResult,
        previousSeatIdx: Int,
        onComplete: () -> Unit
    ) {
        if (mySeq != animSeq.get()) return

        if (moveResult.captured && moveResult.capturedTargets.isNotEmpty()) {
            // ক্যাপচার সাউন্ড + ছোট ঝাঁকুনি + পার্টিকল বার্স্ট + দ্রুত ইয়ার্ডে ফেরা
            soundManager.play(LudoSoundEffect.TOKEN_CAPTURE)
            val firstVictim = moveResult.capturedTargets.first()
            val victimColor = moveResult.state.seats.getOrNull(firstVictim.seatIndex)?.color ?: moverColor
            boardView.triggerCaptureEffect(victimColor, firstVictim.fromProgress)
            animateCapturedReturn(mySeq, moveResult, previousSeatIdx, onComplete)
            return
        }

        val wasRelease = moveResult.fromProgress == LudoToken.IN_YARD && moveResult.toProgress == 0
        when {
            moveResult.state.phase == TurnPhase.GAME_OVER -> {
                soundManager.play(LudoSoundEffect.VICTORY)
            }
            moveResult.reachedHome -> {
                soundManager.play(LudoSoundEffect.HOME_ENTRY)
            }
            !wasRelease && rules.isSafeProgress(moverColor, moveResult.toProgress) && moveResult.toProgress <= LudoToken.MAX_MAIN_PROGRESS -> {
                soundManager.play(LudoSoundEffect.SAFE_ZONE)
            }
        }
        if (moveResult.state.phase != TurnPhase.GAME_OVER && moveResult.state.currentSeatIndex != previousSeatIdx) {
            soundManager.play(LudoSoundEffect.TURN_CHANGE)
        }
        finishSequence(mySeq, onComplete)
    }

    private fun animateCapturedReturn(
        mySeq: Long,
        moveResult: LudoRulesEngine.MoveResult,
        previousSeatIdx: Int,
        onComplete: () -> Unit
    ) {
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CAPTURE_RETURN_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { va ->
                if (mySeq != animSeq.get()) return@addUpdateListener
                val f = va.animatedValue as Float
                boardView.setCaptureReturnPoses(
                    moveResult.capturedTargets.map { ref ->
                        LudoBoardView.ReturnPose(ref.seatIndex, ref.tokenId, ref.fromProgress, f)
                    }
                )
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || mySeq != animSeq.get()) return
                    if (moveResult.state.phase == TurnPhase.GAME_OVER) {
                        soundManager.play(LudoSoundEffect.VICTORY)
                    } else if (moveResult.state.currentSeatIndex != previousSeatIdx) {
                        soundManager.play(LudoSoundEffect.TURN_CHANGE)
                    }
                    finishSequence(mySeq, onComplete)
                }
            })
        }
        currentAnimator = anim
        anim.start()
    }

    private fun finishSequence(mySeq: Long, onComplete: () -> Unit) {
        if (mySeq != animSeq.get()) return
        currentAnimator = null
        animating = false
        boardView.clearTransientAnimations()
        onComplete()
    }

    companion object {
        private const val RELEASE_DURATION_MS = 230L
        private const val HOP_DURATION_MS = 145L
        private const val HOP_SETTLE_MS = 38L
        private const val FINAL_SETTLE_MS = 45L
        private const val CAPTURE_RETURN_MS = 220L
    }
}
