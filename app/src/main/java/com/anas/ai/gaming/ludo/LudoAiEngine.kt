package com.anas.ai.gaming.ludo

import kotlin.random.Random

/**
 * মানুষের মতো বুদ্ধিমান লুডো AI চাল বাছাই ইঞ্জিন।
 *
 * ৪টি গুটিই একসাথে বিবেচনা করে:
 * - নতুন গুটি বের করা (শুধু ১টি গুটি দৌড়ানো নয়)
 * - শত্রু গুটি কাটা ও প্রতিশোধ নেওয়া (VENGEFUL স্বভাব)
 * - পেছনের গুটি থেকে পালানো (পরের চালে ১–৬ ঘরের কাটার ঝুঁকি হিসাব)
 * - সামনের শত্রুকে তাড়া করা
 * - নিরাপদ (তারকা/শুরু) ঘরে অপেক্ষা ও হোম-স্ট্রেচে/ঘরে তোলা
 * - চরিত্রভেদে আক্রমণাত্মক/সাবধানী/প্রতিশোধপরায়ণ স্বভাব
 * - মাঝেমধ্যে কাছাকাছি ভালো বিকল্পগুলোর মধ্যে হালকা বৈচিত্র্য (বোকা চাল কখনো নয়)
 */
class LudoAiEngine(
    private val rules: LudoRulesEngine = LudoRulesEngine(),
    private val rng: Random = Random.Default
) {
    data class MoveScore(val tokenId: Int, val score: Double, val reason: String)

    fun chooseMove(state: LudoGameState): Int? {
        val dice = state.lastDice ?: return null
        val seat = state.currentSeat
        val valid = state.validTokenIds.ifEmpty { rules.validMoves(seat, dice) }
        if (valid.isEmpty()) return null
        if (valid.size == 1) return valid.first()

        val scored = scoreMoves(state, dice, valid)
        val best = scored.first()

        // মাঝেমধ্যে খুব কাছাকাছি মানের ভালো দ্বিতীয় চাল বেছে নেয় (যাতে রোবোটিক একঘেয়েমি না লাগে)
        if (scored.size >= 2) {
            val second = scored[1]
            if (best.score - second.score <= 6.0 && rng.nextFloat() < 0.25f) {
                return second.tokenId
            }
        }
        return best.tokenId
    }

    fun scoreMoves(state: LudoGameState, dice: Int, validIds: List<Int> = state.validTokenIds): List<MoveScore> {
        val seatIdx = state.currentSeatIndex
        val seat = state.currentSeat
        val style = seat.playStyle

        val wCapture = when (style) {
            AiPlayStyle.AGGRESSIVE -> 1.45
            AiPlayStyle.VENGEFUL -> 1.35
            AiPlayStyle.CAUTIOUS -> 0.90
            AiPlayStyle.BALANCED -> 1.15
        }
        val wSafety = when (style) {
            AiPlayStyle.CAUTIOUS -> 1.50
            AiPlayStyle.AGGRESSIVE -> 0.72
            AiPlayStyle.VENGEFUL -> 0.95
            AiPlayStyle.BALANCED -> 1.10
        }
        val wChase = when (style) {
            AiPlayStyle.AGGRESSIVE -> 1.35
            AiPlayStyle.VENGEFUL -> 1.25
            AiPlayStyle.CAUTIOUS -> 0.75
            AiPlayStyle.BALANCED -> 1.0
        }

        val tokensOut = seat.tokens.count { !it.isInYard && !it.isHome }
        val maxOtherProgress = seat.tokens.filter { !it.isHome }.maxOfOrNull { it.progress } ?: 0

        return validIds.map { id ->
            val token = seat.tokens[id]
            val from = token.progress
            val to = if (token.isInYard) 0 else from + dice
            var score = 0.0
            val reasons = mutableListOf<String>()

            // ১. ঘরে পৌঁছানো — সর্বোচ্চ অগ্রাধিকার
            if (to == LudoToken.HOME_PROGRESS) {
                score += 120.0
                reasons.add("home")
            }

            // ২. হোম-স্ট্রেচে প্রবেশ (সম্পূর্ণ নিরাপদ পথ)
            if (from <= LudoToken.MAX_MAIN_PROGRESS && to >= LudoToken.HOME_STRETCH_START && to < LudoToken.HOME_PROGRESS) {
                score += 55.0 * wSafety
                reasons.add("enter_stretch")
            } else if (from >= LudoToken.HOME_STRETCH_START && to < LudoToken.HOME_PROGRESS) {
                score += 18.0 + (to - LudoToken.HOME_STRETCH_START) * 3.0
                reasons.add("advance_stretch")
            }

            // ৩. ইয়ার্ড থেকে নতুন গুটি বের করা (বিশেষ করে ৬ পেলে ও কম গুটি বাইরে থাকলে)
            if (token.isInYard) {
                score += when {
                    tokensOut == 0 -> 95.0
                    tokensOut == 1 -> 58.0
                    tokensOut == 2 -> 34.0
                    else -> 20.0
                }
                reasons.add("release")
            }

            // ৪. কাটা (capture) ও প্রতিশোধ বোনাস
            val landedGlobal = rules.toGlobalCell(seat.color, to)
            val currentGlobal = rules.toGlobalCell(seat.color, from)
            if (landedGlobal != null && !rules.isSafeGlobalCell(landedGlobal)) {
                val victims = findOpponentsAt(state, seatIdx, landedGlobal)
                if (victims.isNotEmpty()) {
                    var capBonus = 75.0 * victims.size
                    victims.forEach { (oppIdx, oppToken) ->
                        // প্রতিপক্ষের যত এগিয়ে থাকা গুটি কাটা যায়, তত মূল্যবান
                        capBonus += oppToken.progress * 0.7
                        // প্রতিশোধপরায়ণ স্বভাবে যে আগে কেটেছে তাকে কাটলে বাড়তি বোনাস
                        if (seat.lastCapturedBySeat == oppIdx) {
                            capBonus += if (style == AiPlayStyle.VENGEFUL) 48.0 else 16.0
                        }
                    }
                    score += capBonus * wCapture
                    reasons.add("capture")
                }
            }

            // ৫. বর্তমান অবস্থানের বিপদ বনাম নতুন অবস্থানের বিপদ (পরের চালে কাটার ঝুঁকি ১–৬)
            val dangerBefore = if (currentGlobal != null && !rules.isSafeGlobalCell(currentGlobal)) {
                threatCount(state, seatIdx, currentGlobal)
            } else 0
            val dangerAfter = if (landedGlobal != null && !rules.isSafeGlobalCell(landedGlobal)) {
                threatCount(state, seatIdx, landedGlobal)
            } else 0

            if (dangerBefore > 0 && dangerAfter == 0) {
                // এগিয়ে থাকা গুটি বাঁচানোর গুরুত্ব বেশি
                score += (26.0 + from * 0.65) * wSafety
                reasons.add("escape")
            }
            if (dangerAfter > 0) {
                score -= (dangerAfter * (18.0 + to * 0.55)) * wSafety
                reasons.add("risk_$dangerAfter")
            }

            // ৬. নিরাপদ তারকা বা শুরুর ঘরে থামা
            if (!token.isInYard && landedGlobal != null && rules.isSafeGlobalCell(landedGlobal)) {
                score += 22.0 * wSafety
                reasons.add("safe_land")
            }

            // ৭. শত্রু নিরাপদ ঘরে না থাকলে পেছন থেকে তাড়া করার সুবিধা
            if (landedGlobal != null && !rules.isSafeGlobalCell(landedGlobal)) {
                val chaseTargets = chaseScore(state, seatIdx, landedGlobal)
                score += chaseTargets * wChase
                if (chaseTargets > 0) reasons.add("chase")
            }

            // ৮. শুধু একটি গুটিকে বারবার না দৌড়িয়ে বাকি গুটিগুলোকে ভারসাম্যপূর্ণভাবে এগিয়ে নেওয়া
            if (!token.isInYard && to < LudoToken.HOME_PROGRESS) {
                val progressGain = dice * 0.85
                score += progressGain
                if (tokensOut >= 2 && from == maxOtherProgress && dangerBefore == 0 && to < LudoToken.HOME_STRETCH_START) {
                    // সবচেয়ে এগিয়ে থাকা গুটি নিরাপদে না থেকে একা ছুটে গেলে সামান্য পেনাল্টি (অন্য গুটিকেও সুযোগ দেয়)
                    score -= 6.5
                    reasons.add("balance")
                }
            }

            MoveScore(id, score, reasons.joinToString(","))
        }.sortedByDescending { it.score }
    }

    /** নির্দিষ্ট গ্লোবাল ঘরের ১–৬ ঘর পেছনে কয়জন শত্রুর গুটি আছে (পরের চালে কাটার ঝুঁকি)। */
    fun threatCount(state: LudoGameState, mySeatIdx: Int, targetGlobal: Int): Int {
        var count = 0
        for (i in state.seats.indices) {
            if (i == mySeatIdx) continue
            val other = state.seats[i]
            if (!other.isActive || other.isFinished) continue
            for (ot in other.tokens) {
                val og = rules.toGlobalCell(other.color, ot.progress) ?: continue
                val dist = rules.forwardDistance(og, targetGlobal)
                if (dist in 1..6) count++
            }
        }
        return count
    }

    /** নির্দিষ্ট গ্লোবাল ঘরের ১–৬ ঘর সামনে অনিরাপদ শত্রু গুটি থাকলে তাড়া করার পয়েন্ট। */
    private fun chaseScore(state: LudoGameState, mySeatIdx: Int, myGlobal: Int): Double {
        var bonus = 0.0
        for (i in state.seats.indices) {
            if (i == mySeatIdx) continue
            val other = state.seats[i]
            if (!other.isActive || other.isFinished) continue
            for (ot in other.tokens) {
                val og = rules.toGlobalCell(other.color, ot.progress) ?: continue
                if (rules.isSafeGlobalCell(og)) continue
                val dist = rules.forwardDistance(myGlobal, og)
                if (dist in 1..6) {
                    bonus += 10.0 + (7 - dist) * 1.5
                }
            }
        }
        return bonus
    }

    private fun findOpponentsAt(
        state: LudoGameState,
        mySeatIdx: Int,
        globalCell: Int
    ): List<Pair<Int, LudoToken>> {
        val out = mutableListOf<Pair<Int, LudoToken>>()
        for (i in state.seats.indices) {
            if (i == mySeatIdx) continue
            val other = state.seats[i]
            if (!other.isActive || other.isFinished) continue
            other.tokens.forEach { t ->
                if (rules.toGlobalCell(other.color, t.progress) == globalCell) {
                    out.add(i to t)
                }
            }
        }
        return out
    }

    /** মানুষের মতো চালের আগে ০.৬–১.৫ সেকেন্ডের স্বাভাবিক বিরতি। */
    fun nextThinkDelayMs(): Long = rng.nextLong(600L, 1_501L)
}
