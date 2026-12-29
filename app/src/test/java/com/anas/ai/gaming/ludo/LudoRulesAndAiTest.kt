package com.anas.ai.gaming.ludo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LudoRulesAndAiTest {

    private fun twoPlayerSeats(
        p2Type: SeatType = SeatType.AI,
        p2Style: AiPlayStyle = AiPlayStyle.BALANCED
    ): List<LudoSeat> = listOf(
        LudoSeat(LudoColor.RED, SeatType.HUMAN, "মানুষ ১"),
        LudoSeat(LudoColor.GREEN, p2Type, "AI ১", personalityKey = "assistant", voiceName = "Kore", playStyle = p2Style),
        LudoSeat(LudoColor.YELLOW, SeatType.CLOSED, "বন্ধ"),
        LudoSeat(LudoColor.BLUE, SeatType.CLOSED, "বন্ধ")
    )

    @Test
    fun tokenEntersOnlyOnSixAndGivesExtraTurn() {
        var nextRoll = 3
        val rules = LudoRulesEngine { nextRoll }
        var state = rules.createNewGame(twoPlayerSeats())

        // ৩-এ ইয়ার্ড থেকে কোনো গুটি বের হবে না
        val miss = rules.rollDice(state)
        assertEquals(3, miss.dice)
        assertTrue(miss.events.any { it is LudoEvent.NoValidMoves })
        assertEquals(1, miss.state.currentSeatIndex) // পরের খেলোয়াড়ের চাল

        // আবার লাল-এ এসে ৬
        state = state.copy(currentSeatIndex = 0, phase = TurnPhase.WAITING_ROLL)
        nextRoll = 6
        val hitSix = rules.rollDice(state)
        assertEquals(TurnPhase.WAITING_MOVE, hitSix.state.phase)
        assertEquals(listOf(0, 1, 2, 3), hitSix.state.validTokenIds)

        val move = rules.applyMove(hitSix.state, 0)
        assertEquals(0, move.state.seats[0].tokens[0].progress)
        assertTrue(move.extraTurn)
        assertEquals(0, move.state.currentSeatIndex) // ৬-এর জন্য বাড়তি চাল
    }

    @Test
    fun tripleSixCancelsThirdRollAndEndsTurn() {
        val rules = LudoRulesEngine { 6 }
        var state = rules.createNewGame(twoPlayerSeats())

        val r1 = rules.rollDice(state)
        assertEquals(1, r1.state.consecutiveSixes)
        state = rules.applyMove(r1.state, 0).state

        val r2 = rules.rollDice(state)
        assertEquals(2, r2.state.consecutiveSixes)
        state = rules.applyMove(r2.state, 1).state

        val r3 = rules.rollDice(state)
        assertTrue(r3.events.any { it is LudoEvent.TripleSixCancelled })
        assertEquals(0, r3.state.consecutiveSixes)
        assertEquals(1, r3.state.currentSeatIndex) // তৃতীয় ৬ বাতিল ও টার্ন শেষ
    }

    @Test
    fun safeStartAndStarCellsCannotBeCaptured() {
        val rules = LudoRulesEngine { 1 }
        assertTrue(rules.isSafeGlobalCell(LudoColor.RED.startCell))
        assertTrue(rules.isSafeGlobalCell(LudoColor.GREEN.startCell))
        assertTrue(rules.isSafeGlobalCell(8))
        assertTrue(rules.isSafeGlobalCell(21))
        assertTrue(rules.isSafeGlobalCell(34))
        assertTrue(rules.isSafeGlobalCell(47))

        val seats = twoPlayerSeats().toMutableList()
        // সবুজ গুটি তারকা ঘর 8-এ বসে আছে (GREEN start=13 -> progress 47 => (13+47)%52 = 8)
        seats[1] = seats[1].copy(tokens = listOf(LudoToken(0, 47), LudoToken(1), LudoToken(2), LudoToken(3)))
        // লাল গুটি progress=7 থেকে 1 পেলে গ্লোবাল ঘর 8-এ যাবে
        seats[0] = seats[0].copy(tokens = listOf(LudoToken(0, 7), LudoToken(1), LudoToken(2), LudoToken(3)))
        val state = LudoGameState(seats, currentSeatIndex = 0, phase = TurnPhase.WAITING_ROLL)

        val rolled = rules.rollDice(state)
        val moved = rules.applyMove(rolled.state, 0)
        assertFalse(moved.captured)
        assertEquals(47, moved.state.seats[1].tokens[0].progress) // নিরাপদ তারকা ঘরে কাটা যায়নি
    }

    @Test
    fun captureGrantsExtraTurnAndResetsVictimToYard() {
        val rules = LudoRulesEngine { 2 }
        val seats = twoPlayerSeats().toMutableList()
        // লাল progress=3 (global 3), 2 পেলে global 5-এ যাবে; সবুজ progress=44 => (13+44)%52 = 5 (অনিরাপদ)
        seats[0] = seats[0].copy(tokens = listOf(LudoToken(0, 3), LudoToken(1), LudoToken(2), LudoToken(3)))
        seats[1] = seats[1].copy(tokens = listOf(LudoToken(0, 44), LudoToken(1), LudoToken(2), LudoToken(3)))
        val state = LudoGameState(seats, currentSeatIndex = 0, phase = TurnPhase.WAITING_ROLL)

        val rolled = rules.rollDice(state)
        val moved = rules.applyMove(rolled.state, 0)
        assertTrue(moved.captured)
        assertTrue(moved.extraTurn)
        assertEquals(LudoToken.IN_YARD, moved.state.seats[1].tokens[0].progress)
        assertEquals(0, moved.state.seats[1].lastCapturedBySeat)
        assertEquals(1, moved.state.seats[0].capturesMade)
    }

    @Test
    fun exactHomeEntryRequiredAndNoBlockades() {
        val rules = LudoRulesEngine { 3 }
        val seats = twoPlayerSeats().toMutableList()
        // progress 54 -> ঘর 56-এ ঢুকতে ঠিক 2 দরকার, 3 বৈধ নয়
        seats[0] = seats[0].copy(tokens = listOf(LudoToken(0, 54), LudoToken(1, 53), LudoToken(2), LudoToken(3)))
        val state = LudoGameState(seats, currentSeatIndex = 0, phase = TurnPhase.WAITING_ROLL)

        val rolled = rules.rollDice(state)
        assertEquals(listOf(1), rolled.state.validTokenIds) // শুধু token 1 (53+3=56) বৈধ
        val moved = rules.applyMove(rolled.state, 1)
        assertTrue(moved.reachedHome)
        assertTrue(moved.extraTurn)
        assertEquals(LudoToken.HOME_PROGRESS, moved.state.seats[0].tokens[1].progress)
    }

    @Test
    fun aiPrefersCapturingOpponentAndNeverReturnsIllegalMove() {
        val rules = LudoRulesEngine { 2 }
        val ai = LudoAiEngine(rules, Random(42))
        val seats = twoPlayerSeats(p2Style = AiPlayStyle.AGGRESSIVE).toMutableList()
        // AI (GREEN, index 1): token 0 at progress 4 (global 17) -> +2 = 19 (cuts RED at progress 19!)
        // token 1 at progress 10 (global 23) -> safe/normal advance
        seats[1] = seats[1].copy(tokens = listOf(LudoToken(0, 4), LudoToken(1, 10), LudoToken(2), LudoToken(3)))
        seats[0] = seats[0].copy(tokens = listOf(LudoToken(0, 19), LudoToken(1), LudoToken(2), LudoToken(3)))
        val state = LudoGameState(seats, currentSeatIndex = 1, phase = TurnPhase.WAITING_MOVE, lastDice = 2, validTokenIds = listOf(0, 1))

        val scores = ai.scoreMoves(state, 2)
        assertEquals(0, scores.first().tokenId)
        assertTrue(scores.first().reason.contains("capture"))
        val pick = ai.chooseMove(state)
        assertNotNull(pick)
        assertTrue(pick in state.validTokenIds)
    }

    @Test
    fun aiEvaluatesThreatAndPrefersEscaping() {
        val rules = LudoRulesEngine { 3 }
        val ai = LudoAiEngine(rules, Random(7))
        val seats = twoPlayerSeats(p2Style = AiPlayStyle.CAUTIOUS).toMutableList()
        // AI (GREEN): token 0 at global 17 (progress 4) is threatened by RED at global 12 (progress 12, dist=5!)
        // After rolling 3, token 0 moves to global 20 (dist=8 from RED -> safe!)
        // token 1 at global 30 (progress 17) is completely safe
        seats[1] = seats[1].copy(tokens = listOf(LudoToken(0, 4), LudoToken(1, 17), LudoToken(2), LudoToken(3)))
        seats[0] = seats[0].copy(tokens = listOf(LudoToken(0, 12), LudoToken(1), LudoToken(2), LudoToken(3)))
        val state = LudoGameState(seats, currentSeatIndex = 1, phase = TurnPhase.WAITING_MOVE, lastDice = 3, validTokenIds = listOf(0, 1))

        val danger = ai.threatCount(state, 1, 17)
        assertEquals(1, danger)
        val scores = ai.scoreMoves(state, 3)
        // token 0 পালালে (17 -> 20) threatCount = 0 হয়; তাই সাবধানী AI এটিকেই বেশি স্কোর দেবে
        assertEquals(0, scores.first().tokenId)
        assertTrue(scores.first().reason.contains("escape"))
    }

    @Test
    fun savedGameJsonRoundTripsCleanly() {
        val rules = LudoRulesEngine { 6 }
        val initial = rules.createNewGame(twoPlayerSeats())
        val rolled = rules.rollDice(initial)
        val moved = rules.applyMove(rolled.state, 0).state

        val restored = LudoGameState.fromJson(moved.toJson())
        assertNotNull(restored)
        assertEquals(moved.currentSeatIndex, restored!!.currentSeatIndex)
        assertEquals(moved.seats[0].tokens[0].progress, restored.seats[0].tokens[0].progress)
        assertEquals(moved.turnNumber, restored.turnNumber)
    }

    @Test
    fun requireAtLeastOneHumanPlayer() {
        val rules = LudoRulesEngine()
        val allAi = listOf(
            LudoSeat(LudoColor.RED, SeatType.AI, "A1"),
            LudoSeat(LudoColor.GREEN, SeatType.AI, "A2"),
            LudoSeat(LudoColor.YELLOW, SeatType.CLOSED, "বন্ধ"),
            LudoSeat(LudoColor.BLUE, SeatType.CLOSED, "বন্ধ")
        )
        val threw = runCatching { rules.createNewGame(allAi) }.isFailure
        assertTrue(threw)
        assertNull(LudoGameState.fromJson(org.json.JSONObject("{}")))
    }

    @Test
    fun narrowEscapeAndFarBehindEventsTriggerAndRespectThrottle() {
        val rules = LudoRulesEngine { 3 }
        val seats = twoPlayerSeats().toMutableList()
        // GREEN token 0 at global 17 (progress 4) threatened by RED at global 12 (dist=5); moving +3 -> global 20 (dist=8 -> safe!)
        seats[1] = seats[1].copy(tokens = listOf(LudoToken(0, 4), LudoToken(1), LudoToken(2), LudoToken(3)))
        // RED has large progress lead so GREEN is also far behind
        seats[0] = seats[0].copy(tokens = listOf(LudoToken(0, 12), LudoToken(1, 40), LudoToken(2), LudoToken(3)))
        val state = LudoGameState(seats, currentSeatIndex = 1, phase = TurnPhase.WAITING_ROLL)

        val rolled = rules.rollDice(state)
        val moved = rules.applyMove(rolled.state, 0)
        assertTrue(moved.events.any { it is LudoEvent.NarrowEscape })
        assertTrue(moved.events.any { it is LudoEvent.FarBehind })

        // Cooldown ও সম্ভাবনা গেট যাচাই
        var now = 10_000L
        var rollProb = 0.1f // সবসময় pass
        val throttle = LudoReactionThrottle(clockMs = { now }, randomFloat = { rollProb })
        val sixEvt = LudoEvent.DiceRolled(0, "মানুষ ১", 6, 1)

        assertTrue(throttle.shouldReact(sixEvt))
        // গ্লোবাল ও পার-ইভেন্ট কুলডাউনের ভেতরে ব্লক হবে
        now += 5_000L
        assertFalse(throttle.shouldReact(sixEvt))
        assertFalse(throttle.shouldReact(LudoEvent.NarrowEscape(1, "AI ১", 1)))

        // ২৫ সেকেন্ড পর আবার চালু কিন্তু সম্ভাবনা ব্যর্থ হলে ব্লক
        now += 26_000L
        rollProb = 0.9f
        assertFalse(throttle.shouldReact(sixEvt))

        // সম্ভাবনা ঠিক হলে চালু
        rollProb = 0.1f
        assertTrue(throttle.shouldReact(sixEvt))

        // গুরুত্বপূর্ণ ঘটনা (যেমন কাটা) কখনো থ্রটল হয় না
        assertTrue(throttle.shouldReact(LudoEvent.TokenCaptured(0, "মানুষ ১", 1, "AI ১")))
    }

    @Test
    fun tokenAnimatorRouteMatchesExactHopCountsAndCaptureRefs() {
        // রোল ৪ → ঠিক ৪টি আলাদা হপ
        val hops4 = LudoTokenAnimator.buildRoute(3, 7)
        assertEquals(4, hops4.size)
        assertTrue(hops4.none { it.isReleaseFromYard })
        assertEquals(3, hops4.first().fromProgress)
        assertEquals(7, hops4.last().toProgress)

        // রোল ৬ → ঠিক ৬টি আলাদা হপ
        val hops6 = LudoTokenAnimator.buildRoute(2, 8)
        assertEquals(6, hops6.size)
        assertEquals(listOf(3, 4, 5, 6, 7, 8), hops6.map { it.toProgress })

        // ইয়ার্ড থেকে বের হওয়া → ১টি রিলিজ ধাপ
        val release = LudoTokenAnimator.buildRoute(LudoToken.IN_YARD, 0)
        assertEquals(1, release.size)
        assertTrue(release.first().isReleaseFromYard)

        // কাটা পড়লে capturedTargets সঠিকভাবে ভিকটিমের অবস্থান রাখে
        val rules = LudoRulesEngine { 2 }
        val seats = twoPlayerSeats().toMutableList()
        seats[0] = seats[0].copy(tokens = listOf(LudoToken(0, 15), LudoToken(1), LudoToken(2), LudoToken(3))) // RED global 15
        seats[1] = seats[1].copy(tokens = listOf(LudoToken(0, 4), LudoToken(1), LudoToken(2), LudoToken(3)))  // GREEN global 17
        val state = LudoGameState(seats, currentSeatIndex = 0, phase = TurnPhase.WAITING_ROLL)
        val rolled = rules.rollDice(state)
        val moved = rules.applyMove(rolled.state, 0)
        assertTrue(moved.captured)
        assertEquals(1, moved.capturedTargets.size)
        assertEquals(1, moved.capturedTargets.first().seatIndex)
        assertEquals(0, moved.capturedTargets.first().tokenId)
        assertEquals(4, moved.capturedTargets.first().fromProgress)

        // অথরিটেটিভ ডিসপ্লে স্টেট যাচাই
        assertEquals(
            LudoTokenDisplayState.HOME,
            LudoTokenAnimator.displayStateOf(LudoToken(0), LudoColor.RED, rules, false, false, false, false)
        )
        assertEquals(
            LudoTokenDisplayState.SAFE,
            LudoTokenAnimator.displayStateOf(LudoToken(0, 8), LudoColor.RED, rules, false, false, false, false)
        )
        assertEquals(
            LudoTokenDisplayState.FINISHED,
            LudoTokenAnimator.displayStateOf(LudoToken(0, LudoToken.HOME_PROGRESS), LudoColor.RED, rules, false, false, false, false)
        )
        assertEquals(
            LudoTokenDisplayState.DISABLED,
            LudoTokenAnimator.displayStateOf(LudoToken(0, 4), LudoColor.RED, rules, true, true, true, false)
        )
    }

    @Test
    fun threeAndFourPlayerMatchesWithMultipleAiPersonalitiesWork() {
        val rules = LudoRulesEngine { 2 }
        // ৩-প্লেয়ার ম্যাচ: YELLOW বন্ধ, তাই টার্ন RED -> GREEN -> BLUE -> RED হবে
        val threeSeats = listOf(
            LudoSeat(LudoColor.RED, SeatType.HUMAN, "মানুষ"),
            LudoSeat(LudoColor.GREEN, SeatType.AI, "বিরু", personalityKey = "beru", voiceName = "Fenrir", playStyle = AiPlayStyle.forPersonalityKey("beru")),
            LudoSeat(LudoColor.YELLOW, SeatType.CLOSED, "বন্ধ"),
            LudoSeat(LudoColor.BLUE, SeatType.AI, "জার্ভিস", personalityKey = "root_pro", voiceName = "Charon", playStyle = AiPlayStyle.forPersonalityKey("root_pro"))
        )
        var s3 = rules.createNewGame(threeSeats)
        assertEquals(3, s3.activeSeats.size)
        assertEquals(0, s3.currentSeatIndex)
        s3 = rules.rollDice(s3).state // no valid moves (yard) -> GREEN (1)
        assertEquals(1, s3.currentSeatIndex)
        s3 = rules.rollDice(s3).state // skips CLOSED YELLOW (2) -> BLUE (3)
        assertEquals(3, s3.currentSeatIndex)
        s3 = rules.rollDice(s3).state // wraps -> RED (0)
        assertEquals(0, s3.currentSeatIndex)

        // ৪-প্লেয়ার ম্যাচ + ভিন্ন AI পারসোনালিটি স্টাইল যাচাই
        val fourSeats = listOf(
            LudoSeat(LudoColor.RED, SeatType.HUMAN, "মানুষ"),
            LudoSeat(LudoColor.GREEN, SeatType.AI, "বিরু", personalityKey = "beru", voiceName = "Fenrir", playStyle = AiPlayStyle.forPersonalityKey("beru")),
            LudoSeat(LudoColor.YELLOW, SeatType.AI, "মারি", personalityKey = "girlfriend", voiceName = "Aoede", playStyle = AiPlayStyle.forPersonalityKey("girlfriend")),
            LudoSeat(LudoColor.BLUE, SeatType.AI, "লিয়া", personalityKey = "comic", voiceName = "Aoede", playStyle = AiPlayStyle.forPersonalityKey("comic"))
        )
        val s4 = rules.createNewGame(fourSeats)
        assertEquals(4, s4.activeSeats.size)
        assertEquals(AiPlayStyle.AGGRESSIVE, AiPlayStyle.forPersonalityKey("beru"))
        assertEquals(AiPlayStyle.CAUTIOUS, AiPlayStyle.forPersonalityKey("root_pro"))
        assertEquals(AiPlayStyle.VENGEFUL, AiPlayStyle.forPersonalityKey("girlfriend"))
        assertEquals(AiPlayStyle.BALANCED, AiPlayStyle.forPersonalityKey("comic"))

        // অবৈধ গুটি চাল প্রত্যাখ্যান (waiting move-এ নয়)
        assertTrue(runCatching { rules.applyMove(s4, 0) }.isFailure)
    }

    @Test
    fun timingConfigMatchesRealisticPacingRequirements() {
        assertEquals(500L, LudoTimingConfig.AI_BEFORE_DICE_MIN_MS)
        assertEquals(1_000L, LudoTimingConfig.AI_BEFORE_DICE_MAX_MS)
        assertEquals(1_000L, LudoTimingConfig.AI_AFTER_DICE_BEFORE_MOVE_MIN_MS)
        assertEquals(1_800L, LudoTimingConfig.AI_AFTER_DICE_BEFORE_MOVE_MAX_MS)
        assertEquals(800L, LudoTimingConfig.AFTER_TOKEN_LAND_MS)
        assertEquals(1_500L, LudoTimingConfig.AFTER_CAPTURE_BEFORE_REACT_MS)
        assertEquals(300L, LudoTimingConfig.BETWEEN_SPEAKERS_MIN_MS)
        assertEquals(600L, LudoTimingConfig.BETWEEN_SPEAKERS_MAX_MS)
        assertEquals(5_000L, LudoTimingConfig.FIRST_AUDIO_TIMEOUT_MS)
        assertEquals(15_000L, LudoTimingConfig.MAX_SPEECH_DURATION_MS)
        assertEquals(3, LudoTimingConfig.MAX_LINES_PER_EVENT)

        assertTrue(LudoTimingConfig.randomAiBeforeDiceMs() in 500L..1_000L)
        assertTrue(LudoTimingConfig.randomAiBeforeMoveMs() in 1_000L..1_800L)
        assertTrue(LudoTimingConfig.randomBetweenSpeakersMs() in 300L..600L)
    }
}
