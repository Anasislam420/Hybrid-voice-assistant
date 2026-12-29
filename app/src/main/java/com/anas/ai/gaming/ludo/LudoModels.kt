package com.anas.ai.gaming.ludo

import com.anas.ai.core.Personality
import org.json.JSONArray
import org.json.JSONObject

/**
 * লুডোর ৪টি রঙ/আসন (ঘড়ির কাঁটার ক্রমে: লাল -> সবুজ -> হলুদ -> নীল)।
 */
enum class LudoColor(
    val seatIndex: Int,
    val labelBn: String,
    val primaryHex: Int,
    val softHex: Int,
    val startCell: Int
) {
    RED(0, "লাল", 0xFFE11D48.toInt(), 0xFFFFE4E6.toInt(), 0),
    GREEN(1, "সবুজ", 0xFF16A34A.toInt(), 0xFFDCFCE7.toInt(), 13),
    YELLOW(2, "হলুদ", 0xFFD97706.toInt(), 0xFFFEF3C7.toInt(), 26),
    BLUE(3, "নীল", 0xFF2563EB.toInt(), 0xFFDBEAFE.toInt(), 39);

    companion object {
        fun fromSeat(index: Int): LudoColor = entries[index.coerceIn(0, entries.lastIndex)]
    }
}

enum class SeatType { CLOSED, HUMAN, AI }

enum class AiPlayStyle(val labelBn: String, val traitDesc: String) {
    AGGRESSIVE("আক্রমণাত্মক", "Aggressive, bold, loves chasing and cutting opponents."),
    CAUTIOUS("সাবধানী", "Strategic, careful, prefers safe squares and steady progress."),
    VENGEFUL("প্রতিশোধপরায়ণ", "Remembers who captured them and prioritizes revenge captures."),
    BALANCED("ব্যালেন্সড", "Balanced mix of safety, opening tokens, and opportunistic captures.");

    companion object {
        /** বিদ্যমান Personality key থেকে স্বয়ংক্রিয় স্বভাব নির্বাচন (নতুন এজেন্টের জন্য BALANCED ডিফল্ট)। */
        fun forPersonalityKey(key: String?): AiPlayStyle = when (key) {
            Personality.BERU.key -> AGGRESSIVE
            Personality.ROOT_PRO.key -> CAUTIOUS
            Personality.ASSISTANT.key -> CAUTIOUS
            Personality.GIRLFRIEND.key -> VENGEFUL
            Personality.COMIC.key -> BALANCED
            else -> BALANCED
        }
    }
}

enum class BanterLevel(val key: String, val labelBn: String) {
    OFF("off", "বন্ধ"),
    LIGHT("light", "হালকা"),
    SPICY("spicy", "ঝাল");

    companion object {
        fun fromKey(key: String?): BanterLevel =
            entries.firstOrNull { it.key == key } ?: LIGHT
    }
}

enum class TurnPhase {
    WAITING_ROLL,
    WAITING_MOVE,
    GAME_OVER
}

/**
 * প্রতিটি গুটির ভিজ্যুয়াল ও ইন্টার‍্যাকশন অবস্থা (বোর্ড ও প্লেয়ার-সাইড প্যানেল দুটোই একই স্টেট ব্যবহার করে)।
 */
enum class LudoTokenDisplayState {
    HOME,
    ACTIVE,
    SAFE,
    FINISHED,
    DISABLED
}

/**
 * কোনো চালে কাটা পড়া শত্রুর গুটির তথ্য (অ্যানিমেশন ও সাউন্ডের জন্য)।
 */
data class CapturedTokenRef(
    val seatIndex: Int,
    val tokenId: Int,
    val fromProgress: Int
)

/**
 * প্রতিটি গুটির অবস্থান:
 * - `-1` = ইয়ার্ডে (ঘরের বাইরে, বের হতে ৬ লাগবে)
 * - `0..50` = নিজের শুরুর ঘর থেকে মূল ৫২-ঘরের ট্র্যাকে অগ্রগতি (৫১টি ধাপ)
 * - `51..55` = নিজের রঙিন হোম-স্ট্রেচ (৫টি ঘর)
 * - `56` = চূড়ান্ত ঘর (ফিনিশ / হোম)
 */
data class LudoToken(
    val id: Int, // 0..3
    val progress: Int = IN_YARD
) {
    val isInYard: Boolean get() = progress == IN_YARD
    val isHome: Boolean get() = progress == HOME_PROGRESS
    val isOnMainTrack: Boolean get() = progress in 0..50
    val isInHomeStretch: Boolean get() = progress in 51..55

    companion object {
        const val IN_YARD = -1
        const val MAX_MAIN_PROGRESS = 50
        const val HOME_STRETCH_START = 51
        const val HOME_PROGRESS = 56
    }
}

data class LudoSeat(
    val color: LudoColor,
    val type: SeatType,
    val displayName: String,
    val personalityKey: String? = null, // AI আসনের জন্য Personality.key
    val voiceName: String? = null,      // AI আসনের জন্য Personality.voice
    val playStyle: AiPlayStyle = AiPlayStyle.BALANCED,
    val tokens: List<LudoToken> = List(4) { LudoToken(it) },
    val finishedRank: Int? = null,      // ১ = প্রথম (বিজয়ী), ২ = দ্বিতীয়...
    val capturesMade: Int = 0,
    val timesCaptured: Int = 0,
    val lastCapturedBySeat: Int? = null
) {
    val isActive: Boolean get() = type != SeatType.CLOSED
    val isFinished: Boolean get() = tokens.all { it.isHome }
    val finishedCount: Int get() = tokens.count { it.isHome }
    val yardCount: Int get() = tokens.count { it.isInYard }
}

sealed interface LudoEvent {
    val summaryBn: String
    val isMajor: Boolean

    data class GameStarted(val activeNames: List<String>) : LudoEvent {
        override val summaryBn: String = "নতুন লুডো ম্যাচ শুরু! খেলছেন: ${activeNames.joinToString(", ")}"
        override val isMajor: Boolean = true
    }

    data class TokenEntered(val seat: Int, val name: String, val tokenId: Int) : LudoEvent {
        override val summaryBn: String = "$name গুটি বের করেছে!"
        override val isMajor: Boolean = false
    }

    data class DiceRolled(val seat: Int, val name: String, val value: Int, val consecutiveSixes: Int) : LudoEvent {
        override val summaryBn: String = "$name ছক্কায় $value পেয়েছে"
        override val isMajor: Boolean = value == 6
    }

    data class TripleSixCancelled(val seat: Int, val name: String) : LudoEvent {
        override val summaryBn: String = "$name পরপর তিনটা ৬ পেয়েছে! তৃতীয় চাল বাতিল!"
        override val isMajor: Boolean = true
    }

    data class TokenCaptured(
        val attackerSeat: Int,
        val attackerName: String,
        val victimSeat: Int,
        val victimName: String
    ) : LudoEvent {
        override val summaryBn: String = "$attackerName, $victimName-এর গুটি কেটে দিয়েছে!"
        override val isMajor: Boolean = true
    }

    data class TokenReachedHome(val seat: Int, val name: String, val totalHome: Int) : LudoEvent {
        override val summaryBn: String = "$name-এর একটি গুটি ঘরে পৌঁছেছে! (মোট: $totalHome/4)"
        override val isMajor: Boolean = true
    }

    data class PlayerFinished(val seat: Int, val name: String, val rank: Int) : LudoEvent {
        override val summaryBn: String = "$name #$rank হয়ে খেলা শেষ করেছে! 🏆"
        override val isMajor: Boolean = true
    }

    data class NoValidMoves(val seat: Int, val name: String, val dice: Int) : LudoEvent {
        override val summaryBn: String = "$name ($dice) — কোনো বৈধ চাল নেই"
        override val isMajor: Boolean = false
    }

    data class CloseChaseAlert(val chaserName: String, val targetName: String, val distance: Int) : LudoEvent {
        override val summaryBn: String = "$chaserName এখন $targetName থেকে মাত্র $distance ঘর দূরে!"
        override val isMajor: Boolean = true
    }

    data class NarrowEscape(val seat: Int, val name: String, val threatenedByCount: Int) : LudoEvent {
        override val summaryBn: String = "$name অল্পের জন্য কাটা পড়া থেকে বেঁচে গেছে!"
        override val isMajor: Boolean = true
    }

    data class FarBehind(val seat: Int, val name: String, val leaderName: String, val gap: Int) : LudoEvent {
        override val summaryBn: String = "$name এখন $leaderName থেকে অনেক পিছিয়ে আছে ($gap ঘর ব্যবধান)!"
        override val isMajor: Boolean = true
    }

    data class UserSpoke(val speakerName: String, val text: String) : LudoEvent {
        override val summaryBn: String = "$speakerName বলল: $text"
        override val isMajor: Boolean = true
    }
}

/**
 * ঘন ঘন ঘটা ঘটনার (৬ পড়া, অল্পের জন্য বাঁচা, অনেক পিছিয়ে পড়া) জন্য বিরতি (cooldown) ও সম্ভাবনা গেট,
 * যাতে আড্ডা বিরক্তিকর না হয় এবং API কোটা বাঁচে।
 */
class LudoReactionThrottle(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val randomFloat: () -> Float = { kotlin.random.Random.nextFloat() }
) {
    private val lastByCategory = mutableMapOf<String, Long>()
    private var lastAnySoftMs: Long = 0L

    fun shouldReact(event: LudoEvent): Boolean {
        if (!event.isMajor) return false
        val rule = ruleFor(event) ?: return true // গুরুত্বপূর্ণ ঘটনা (কাটা, জয়, ট্রিপল-৬, ইউজার কথা) সবসময় যাবে
        val now = clockMs()
        if (lastAnySoftMs > 0L && now - lastAnySoftMs < GLOBAL_SOFT_COOLDOWN_MS) return false
        val prev = lastByCategory[rule.category] ?: 0L
        if (prev > 0L && now - prev < rule.cooldownMs) return false
        if (randomFloat() >= rule.probability) return false
        lastByCategory[rule.category] = now
        lastAnySoftMs = now
        return true
    }

    fun reset() {
        lastByCategory.clear()
        lastAnySoftMs = 0L
    }

    private data class ThrottleRule(val category: String, val cooldownMs: Long, val probability: Float)

    private fun ruleFor(event: LudoEvent): ThrottleRule? = when (event) {
        is LudoEvent.DiceRolled -> if (event.value == 6) ThrottleRule("six", 25_000L, 0.45f) else null
        is LudoEvent.NarrowEscape -> ThrottleRule("escape", 30_000L, 0.55f)
        is LudoEvent.FarBehind -> ThrottleRule("behind_${event.seat}", 60_000L, 0.40f)
        else -> null
    }

    companion object {
        const val GLOBAL_SOFT_COOLDOWN_MS = 12_000L
    }
}

data class LudoGameState(
    val seats: List<LudoSeat>,
    val currentSeatIndex: Int,
    val phase: TurnPhase = TurnPhase.WAITING_ROLL,
    val lastDice: Int? = null,
    val consecutiveSixes: Int = 0,
    val validTokenIds: List<Int> = emptyList(),
    val winnerOrder: List<Int> = emptyList(),
    val turnNumber: Int = 1,
    val lastEventSummary: String = "ছক্কা ঘুরিয়ে খেলা শুরু করুন!"
) {
    val currentSeat: LudoSeat get() = seats[currentSeatIndex]
    val activeSeats: List<LudoSeat> get() = seats.filter { it.isActive }

    fun toJson(): JSONObject {
        val seatsArr = JSONArray()
        seats.forEach { s ->
            val tArr = JSONArray()
            s.tokens.forEach { t -> tArr.put(JSONObject().put("id", t.id).put("p", t.progress)) }
            seatsArr.put(
                JSONObject()
                    .put("color", s.color.seatIndex)
                    .put("type", s.type.name)
                    .put("name", s.displayName)
                    .put("pKey", s.personalityKey ?: JSONObject.NULL)
                    .put("voice", s.voiceName ?: JSONObject.NULL)
                    .put("style", s.playStyle.name)
                    .put("tokens", tArr)
                    .put("rank", s.finishedRank ?: JSONObject.NULL)
                    .put("capMade", s.capturesMade)
                    .put("timesCap", s.timesCaptured)
                    .put("lastCapBy", s.lastCapturedBySeat ?: JSONObject.NULL)
            )
        }
        return JSONObject()
            .put("seats", seatsArr)
            .put("curSeat", currentSeatIndex)
            .put("phase", phase.name)
            .put("lastDice", lastDice ?: JSONObject.NULL)
            .put("sixes", consecutiveSixes)
            .put("validIds", JSONArray(validTokenIds))
            .put("winners", JSONArray(winnerOrder))
            .put("turn", turnNumber)
            .put("summary", lastEventSummary)
    }

    companion object {
        fun fromJson(obj: JSONObject): LudoGameState? = runCatching {
            val seatsArr = obj.getJSONArray("seats")
            val seats = (0 until seatsArr.length()).map { i ->
                val so = seatsArr.getJSONObject(i)
                val tArr = so.getJSONArray("tokens")
                val tokens = (0 until tArr.length()).map { j ->
                    val to = tArr.getJSONObject(j)
                    LudoToken(id = to.getInt("id"), progress = to.getInt("p"))
                }
                LudoSeat(
                    color = LudoColor.fromSeat(so.getInt("color")),
                    type = SeatType.valueOf(so.getString("type")),
                    displayName = so.getString("name"),
                    personalityKey = if (so.isNull("pKey")) null else so.optString("pKey"),
                    voiceName = if (so.isNull("voice")) null else so.optString("voice"),
                    playStyle = runCatching { AiPlayStyle.valueOf(so.optString("style")) }.getOrDefault(AiPlayStyle.BALANCED),
                    tokens = tokens,
                    finishedRank = if (so.isNull("rank")) null else so.optInt("rank"),
                    capturesMade = so.optInt("capMade", 0),
                    timesCaptured = so.optInt("timesCap", 0),
                    lastCapturedBySeat = if (so.isNull("lastCapBy")) null else so.optInt("lastCapBy")
                )
            }
            val validArr = obj.optJSONArray("validIds") ?: JSONArray()
            val validIds = (0 until validArr.length()).map { validArr.getInt(it) }
            val winArr = obj.optJSONArray("winners") ?: JSONArray()
            val winners = (0 until winArr.length()).map { winArr.getInt(it) }

            LudoGameState(
                seats = seats,
                currentSeatIndex = obj.getInt("curSeat").coerceIn(0, seats.lastIndex),
                phase = runCatching { TurnPhase.valueOf(obj.optString("phase")) }.getOrDefault(TurnPhase.WAITING_ROLL),
                lastDice = if (obj.isNull("lastDice")) null else obj.optInt("lastDice"),
                consecutiveSixes = obj.optInt("sixes", 0),
                validTokenIds = validIds,
                winnerOrder = winners,
                turnNumber = obj.optInt("turn", 1),
                lastEventSummary = obj.optString("summary", "")
            )
        }.getOrNull()
    }
}

data class LudoBanterLine(
    val speakerKey: String,
    val speakerName: String,
    val voiceName: String,
    val target: String,
    val text: String,
    val style: String
)

data class LudoChatBubble(
    val id: Long,
    val speakerName: String,
    val text: String,
    val accentColor: Int,
    val isUser: Boolean = false
)
