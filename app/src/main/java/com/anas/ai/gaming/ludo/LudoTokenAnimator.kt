package com.anas.ai.gaming.ludo

/**
 * লুডোর গুটির এক-ঘর করে ধাপে ধাপে (cell-by-cell) রুট তৈরি করে।
 * - ইয়ার্ড (-1) থেকে বোর্ডে (0) বের হওয়া = ১টি রিলিজ ধাপ (hop নয়, TOKEN_RELEASE)।
 * - ট্র্যাকে ৪ চললে = ঠিক ৪টি আলাদা হপ ধাপ।
 * - ট্র্যাকে ৬ চললে = ঠিক ৬টি আলাদা হপ ধাপ।
 */
object LudoTokenAnimator {

    data class HopStep(
        val fromProgress: Int,
        val toProgress: Int,
        val isReleaseFromYard: Boolean,
        val stepIndex: Int,
        val totalSteps: Int
    )

    fun buildRoute(fromProgress: Int, toProgress: Int): List<HopStep> {
        if (fromProgress == toProgress) return emptyList()
        if (fromProgress == LudoToken.IN_YARD && toProgress == 0) {
            return listOf(
                HopStep(
                    fromProgress = LudoToken.IN_YARD,
                    toProgress = 0,
                    isReleaseFromYard = true,
                    stepIndex = 0,
                    totalSteps = 1
                )
            )
        }
        if (toProgress < fromProgress) return emptyList()
        val count = toProgress - fromProgress
        return (0 until count).map { idx ->
            val cur = fromProgress + idx
            HopStep(
                fromProgress = cur,
                toProgress = cur + 1,
                isReleaseFromYard = false,
                stepIndex = idx,
                totalSteps = count
            )
        }
    }

    /** বোর্ড ও প্লেয়ার-সাইড প্যানেলের জন্য একই অথরিটেটিভ ডিসপ্লে স্টেট বের করে। */
    fun displayStateOf(
        token: LudoToken,
        color: LudoColor,
        rules: LudoRulesEngine,
        isCurrentTurn: Boolean,
        isWaitingMove: Boolean,
        isHumanTurn: Boolean,
        isValidToken: Boolean
    ): LudoTokenDisplayState {
        if (token.isHome) return LudoTokenDisplayState.FINISHED
        if (isCurrentTurn && isWaitingMove && isHumanTurn && !isValidToken) {
            return LudoTokenDisplayState.DISABLED
        }
        if (token.isInYard) return LudoTokenDisplayState.HOME
        if (rules.isSafeProgress(color, token.progress)) return LudoTokenDisplayState.SAFE
        return LudoTokenDisplayState.ACTIVE
    }
}
