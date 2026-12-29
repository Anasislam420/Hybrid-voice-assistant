package com.anas.ai.gaming.ludo

import java.security.SecureRandom

/**
 * লুডোর নিরপেক্ষ ও নির্ভুল রুলস ইঞ্জিন (UI, AI ডিরেক্টর ও ভয়েস থেকে সম্পূর্ণ আলাদা)।
 *
 * নিয়ম:
 * - ৬-এ গুটি বের হয়।
 * - ৬, কাটা বা ঘরে পৌঁছালে বাড়তি চাল।
 * - পরপর তিনটা ৬ হলে তৃতীয়টি বাতিল ও চাল শেষ।
 * - শুরুর ঘর (0, 13, 26, 39) এবং তারকা ঘর (8, 21, 34, 47) নিরাপদ।
 * - ঘরে ঢুকতে ঠিক সংখ্যা লাগে, কোনো ব্লকেড নেই।
 * - ছক্কা নিরপেক্ষ SecureRandom (কোনো AI বা মডেল ছক্কা নিয়ন্ত্রণ বা আগে জানতে পারে না)।
 */
class LudoRulesEngine(
    private val diceProvider: () -> Int = { defaultSecureDice() }
) {
    data class RollResult(
        val state: LudoGameState,
        val dice: Int,
        val events: List<LudoEvent>
    )

    data class MoveResult(
        val state: LudoGameState,
        val events: List<LudoEvent>,
        val captured: Boolean,
        val reachedHome: Boolean,
        val extraTurn: Boolean,
        val fromProgress: Int,
        val toProgress: Int,
        val capturedTargets: List<CapturedTokenRef> = emptyList()
    )

    fun createNewGame(configuredSeats: List<LudoSeat>): LudoGameState {
        require(configuredSeats.size == 4) { "Ludo requires exactly 4 seat slots (some may be CLOSED)." }
        val active = configuredSeats.filter { it.isActive }
        require(active.size in 2..4) { "Ludo requires 2 to 4 active players." }
        require(active.any { it.type == SeatType.HUMAN }) { "At least one HUMAN player is required." }

        val firstActive = configuredSeats.indexOfFirst { it.isActive }
        return LudoGameState(
            seats = configuredSeats.map { it.copy(tokens = List(4) { id -> LudoToken(id) }, finishedRank = null, capturesMade = 0, timesCaptured = 0, lastCapturedBySeat = null) },
            currentSeatIndex = firstActive,
            phase = TurnPhase.WAITING_ROLL,
            lastDice = null,
            consecutiveSixes = 0,
            validTokenIds = emptyList(),
            winnerOrder = emptyList(),
            turnNumber = 1,
            lastEventSummary = "নতুন খেলা শুরু! ${configuredSeats[firstActive].displayName}-এর চাল।"
        )
    }

    /** কোনো আসনের গুটি মূল ৫২-ঘরের ট্র্যাকে থাকলে তার গ্লোবাল সেল ইনডেক্স (0..51) দেয়। */
    fun toGlobalCell(color: LudoColor, progress: Int): Int? {
        if (progress !in 0..LudoToken.MAX_MAIN_PROGRESS) return null
        return (color.startCell + progress) % MAIN_TRACK_LENGTH
    }

    fun isSafeGlobalCell(globalCell: Int): Boolean =
        globalCell in SAFE_GLOBAL_CELLS

    fun isSafeProgress(color: LudoColor, progress: Int): Boolean {
        if (progress == LudoToken.IN_YARD || progress >= LudoToken.HOME_STRETCH_START) return true
        val global = toGlobalCell(color, progress) ?: return true
        return isSafeGlobalCell(global)
    }

    fun validMoves(seat: LudoSeat, dice: Int): List<Int> {
        if (dice !in 1..6 || seat.isFinished) return emptyList()
        return seat.tokens.filter { token ->
            when {
                token.isHome -> false
                token.isInYard -> dice == 6
                else -> token.progress + dice <= LudoToken.HOME_PROGRESS
            }
        }.map { it.id }
    }

    fun rollDice(state: LudoGameState): RollResult {
        if (state.phase != TurnPhase.WAITING_ROLL) {
            return RollResult(state, state.lastDice ?: 1, emptyList())
        }
        val dice = diceProvider().coerceIn(1, 6)
        val cur = state.currentSeat
        val events = mutableListOf<LudoEvent>()
        val nextSixes = if (dice == 6) state.consecutiveSixes + 1 else 0

        events.add(LudoEvent.DiceRolled(state.currentSeatIndex, cur.displayName, dice, nextSixes))

        // পরপর তিনটা ৬ হলে তৃতীয়টি বাতিল ও পরের খেলোয়াড়ের চাল
        if (nextSixes >= 3) {
            val cancelEvt = LudoEvent.TripleSixCancelled(state.currentSeatIndex, cur.displayName)
            events.add(cancelEvt)
            val nextIdx = findNextPlayableSeat(state.seats, state.currentSeatIndex)
            val nextState = state.copy(
                currentSeatIndex = nextIdx,
                phase = if (nextIdx == -1) TurnPhase.GAME_OVER else TurnPhase.WAITING_ROLL,
                lastDice = dice,
                consecutiveSixes = 0,
                validTokenIds = emptyList(),
                turnNumber = state.turnNumber + 1,
                lastEventSummary = cancelEvt.summaryBn
            )
            return RollResult(nextState, dice, events)
        }

        val valid = validMoves(cur, dice)
        if (valid.isEmpty()) {
            val noMoveEvt = LudoEvent.NoValidMoves(state.currentSeatIndex, cur.displayName, dice)
            events.add(noMoveEvt)
            val nextIdx = findNextPlayableSeat(state.seats, state.currentSeatIndex)
            val nextState = state.copy(
                currentSeatIndex = nextIdx,
                phase = if (nextIdx == -1) TurnPhase.GAME_OVER else TurnPhase.WAITING_ROLL,
                lastDice = dice,
                consecutiveSixes = 0,
                validTokenIds = emptyList(),
                turnNumber = state.turnNumber + 1,
                lastEventSummary = noMoveEvt.summaryBn
            )
            return RollResult(nextState, dice, events)
        }

        val nextState = state.copy(
            phase = TurnPhase.WAITING_MOVE,
            lastDice = dice,
            consecutiveSixes = nextSixes,
            validTokenIds = valid,
            lastEventSummary = "${cur.displayName} ছক্কায় $dice পেয়েছে — গুটি বাছুন।"
        )
        return RollResult(nextState, dice, events)
    }

    fun applyMove(state: LudoGameState, tokenId: Int): MoveResult {
        val dice = state.lastDice ?: throw IllegalStateException("No dice rolled.")
        require(state.phase == TurnPhase.WAITING_MOVE) { "Not waiting for a move." }
        require(tokenId in state.validTokenIds) { "Token $tokenId is not a valid move for dice $dice." }

        val seats = state.seats.toMutableList()
        val moverIdx = state.currentSeatIndex
        val mover = seats[moverIdx]
        val token = mover.tokens[tokenId]
        val fromProgress = token.progress
        val toProgress = if (token.isInYard) 0 else fromProgress + dice

        val events = mutableListOf<LudoEvent>()
        if (token.isInYard) {
            events.add(LudoEvent.TokenEntered(moverIdx, mover.displayName, tokenId))
        }

        val updatedMoverTokens = mover.tokens.toMutableList()
        updatedMoverTokens[tokenId] = token.copy(progress = toProgress)

        var captured = false
        var moverCaptures = mover.capturesMade
        val capturedTargets = mutableListOf<CapturedTokenRef>()

        // কাটা চেক (শুধু মূল ট্র্যাকে ও নিরাপদ নয় এমন ঘরে; কোনো ব্লকেড নেই)
        val landedGlobal = toGlobalCell(mover.color, toProgress)
        if (landedGlobal != null && !isSafeGlobalCell(landedGlobal)) {
            for (otherIdx in seats.indices) {
                if (otherIdx == moverIdx) continue
                val other = seats[otherIdx]
                if (!other.isActive || other.isFinished) continue

                val hitTokens = other.tokens.filter { ot ->
                    toGlobalCell(other.color, ot.progress) == landedGlobal
                }
                if (hitTokens.isNotEmpty()) {
                    captured = true
                    moverCaptures += hitTokens.size
                    hitTokens.forEach { ht ->
                        capturedTargets.add(CapturedTokenRef(otherIdx, ht.id, ht.progress))
                    }
                    val resetOtherTokens = other.tokens.map { ot ->
                        if (toGlobalCell(other.color, ot.progress) == landedGlobal) {
                            ot.copy(progress = LudoToken.IN_YARD)
                        } else {
                            ot
                        }
                    }
                    seats[otherIdx] = other.copy(
                        tokens = resetOtherTokens,
                        timesCaptured = other.timesCaptured + hitTokens.size,
                        lastCapturedBySeat = moverIdx
                    )
                    events.add(LudoEvent.TokenCaptured(moverIdx, mover.displayName, otherIdx, other.displayName))
                }
            }
        }

        val reachedHome = toProgress == LudoToken.HOME_PROGRESS
        val updatedMoverBase = mover.copy(tokens = updatedMoverTokens, capturesMade = moverCaptures)
        val winners = state.winnerOrder.toMutableList()
        var moverRank = updatedMoverBase.finishedRank

        if (reachedHome) {
            events.add(LudoEvent.TokenReachedHome(moverIdx, mover.displayName, updatedMoverBase.finishedCount))
            if (updatedMoverBase.isFinished && moverRank == null) {
                moverRank = winners.size + 1
                winners.add(moverIdx)
                events.add(LudoEvent.PlayerFinished(moverIdx, mover.displayName, moverRank))
            }
        }
        seats[moverIdx] = updatedMoverBase.copy(finishedRank = moverRank)

        // অল্পের জন্য বাঁচা (আগে ১–৬ ঘর পেছনে শত্রু ছিল, এখন নিরাপদ ঘরে বা ৬ ঘরের বাইরে)
        if (!captured && !reachedHome && !token.isInYard) {
            val fromGlobal = toGlobalCell(mover.color, fromProgress)
            if (fromGlobal != null && !isSafeGlobalCell(fromGlobal)) {
                val beforeThreats = countOpponentsBehind(seats, moverIdx, fromGlobal)
                if (beforeThreats > 0) {
                    val afterThreats = if (landedGlobal != null && !isSafeGlobalCell(landedGlobal)) {
                        countOpponentsBehind(seats, moverIdx, landedGlobal)
                    } else 0
                    if (afterThreats == 0) {
                        events.add(LudoEvent.NarrowEscape(moverIdx, mover.displayName, beforeThreats))
                    }
                }
            }
        }

        // কাছাকাছি তাড়া করার নাটকীয় ইভেন্ট (১–২ ঘর সামনে কোনো শত্রু থাকলে)
        if (!captured && landedGlobal != null && !isSafeGlobalCell(landedGlobal)) {
            detectCloseChase(seats, moverIdx, landedGlobal)?.let { events.add(it) }
        }

        // অনেক পিছিয়ে পড়া শনাক্তকরণ (লিডারের সাথে মোট অগ্রগতিতে বড় ব্যবধান)
        if (!captured && !reachedHome) {
            detectFarBehind(seats, moverIdx)?.let { events.add(it) }
        }

        val activeUnfinished = seats.indices.filter { seats[it].isActive && !seats[it].isFinished }
        if (activeUnfinished.size <= 1) {
            // খেলা শেষ — বাকি একজনকে শেষ র‍্যাংক দাও
            activeUnfinished.firstOrNull()?.let { lastIdx ->
                val lastRank = winners.size + 1
                winners.add(lastIdx)
                seats[lastIdx] = seats[lastIdx].copy(finishedRank = lastRank)
            }
            val endSummary = "${seats[winners.first()].displayName} জিতেছে! 🏆"
            return MoveResult(
                state = state.copy(
                    seats = seats,
                    phase = TurnPhase.GAME_OVER,
                    validTokenIds = emptyList(),
                    winnerOrder = winners,
                    lastEventSummary = endSummary
                ),
                events = events,
                captured = captured,
                reachedHome = reachedHome,
                extraTurn = false,
                fromProgress = fromProgress,
                toProgress = toProgress,
                capturedTargets = capturedTargets
            )
        }

        val extraTurn = !seats[moverIdx].isFinished && (dice == 6 || captured || reachedHome)
        val nextSeatIdx = if (extraTurn) moverIdx else findNextPlayableSeat(seats, moverIdx)
        val nextSixes = if (extraTurn && dice == 6) state.consecutiveSixes else 0
        val summary = events.lastOrNull()?.summaryBn ?: "${mover.displayName} গুটি চালিয়েছে"

        return MoveResult(
            state = state.copy(
                seats = seats,
                currentSeatIndex = nextSeatIdx,
                phase = TurnPhase.WAITING_ROLL,
                lastDice = dice,
                consecutiveSixes = nextSixes,
                validTokenIds = emptyList(),
                winnerOrder = winners,
                turnNumber = if (extraTurn) state.turnNumber else state.turnNumber + 1,
                lastEventSummary = if (extraTurn) "$summary • বাড়তি চাল!" else summary
            ),
            events = events,
            captured = captured,
            reachedHome = reachedHome,
            extraTurn = extraTurn,
            fromProgress = fromProgress,
            toProgress = toProgress,
            capturedTargets = capturedTargets
        )
    }

    private fun detectCloseChase(seats: List<LudoSeat>, moverIdx: Int, moverGlobal: Int): LudoEvent.CloseChaseAlert? {
        val mover = seats[moverIdx]
        for (i in seats.indices) {
            if (i == moverIdx || !seats[i].isActive || seats[i].isFinished) continue
            val other = seats[i]
            for (t in other.tokens) {
                val og = toGlobalCell(other.color, t.progress) ?: continue
                val distForward = forwardDistance(moverGlobal, og)
                if (distForward in 1..2) {
                    return LudoEvent.CloseChaseAlert(mover.displayName, other.displayName, distForward)
                }
            }
        }
        return null
    }

    private fun countOpponentsBehind(seats: List<LudoSeat>, moverIdx: Int, targetGlobal: Int): Int {
        var count = 0
        for (i in seats.indices) {
            if (i == moverIdx || !seats[i].isActive || seats[i].isFinished) continue
            for (t in seats[i].tokens) {
                val og = toGlobalCell(seats[i].color, t.progress) ?: continue
                if (forwardDistance(og, targetGlobal) in 1..6) count++
            }
        }
        return count
    }

    private fun detectFarBehind(seats: List<LudoSeat>, moverIdx: Int): LudoEvent.FarBehind? {
        val active = seats.indices.filter { seats[it].isActive && !seats[it].isFinished }
        if (active.size < 2) return null
        fun totalProgress(seat: LudoSeat): Int = seat.tokens.sumOf { if (it.isInYard) 0 else it.progress }
        val leaderIdx = active.maxByOrNull { totalProgress(seats[it]) } ?: return null
        if (leaderIdx == moverIdx) return null
        val leaderTotal = totalProgress(seats[leaderIdx])
        val myTotal = totalProgress(seats[moverIdx])
        val gap = leaderTotal - myTotal
        return if (leaderTotal >= 45 && gap >= 45) {
            LudoEvent.FarBehind(moverIdx, seats[moverIdx].displayName, seats[leaderIdx].displayName, gap)
        } else {
            null
        }
    }

    /** `fromGlobal` থেকে ঘড়ির কাঁটার দিকে `toGlobal` পর্যন্ত দূরত্ব (0..51)। */
    fun forwardDistance(fromGlobal: Int, toGlobal: Int): Int =
        (toGlobal - fromGlobal + MAIN_TRACK_LENGTH) % MAIN_TRACK_LENGTH

    private fun findNextPlayableSeat(seats: List<LudoSeat>, fromIndex: Int): Int {
        for (step in 1..seats.size) {
            val idx = (fromIndex + step) % seats.size
            if (seats[idx].isActive && !seats[idx].isFinished) return idx
        }
        return -1
    }

    companion object {
        const val MAIN_TRACK_LENGTH = 52
        val START_CELLS = setOf(0, 13, 26, 39)
        val STAR_SAFE_CELLS = setOf(8, 21, 34, 47)
        val SAFE_GLOBAL_CELLS = START_CELLS + STAR_SAFE_CELLS

        private val secureRandom = SecureRandom()
        fun defaultSecureDice(): Int = secureRandom.nextInt(6) + 1
    }
}
