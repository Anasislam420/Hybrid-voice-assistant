package com.anas.ai.comic

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * ধাঁধার বিভিন্ন বিভাগ (Categories)
 */
enum class RiddleCategory(val labelBn: String) {
    TRADITIONAL("বাংলা ঐতিহ্যবাহী ধাঁধা"),
    LOGICAL("যৌক্তিক ধাঁধা"),
    FUNNY("হাস্যরসাত্মক ধাঁধা"),
    TRICK("ধাঁধাময় চালাক প্রশ্ন"),
    WORDPLAY("শব্দের খেলা"),
    UNEXPECTED("অপ্রত্যাশিত উত্তরের ধাঁধা"),
    GENERAL_KNOWLEDGE("সাধারণ জ্ঞান ধাঁধা"),
    BRAIN_TEASER("মগজ ধোলাই ধাঁধা")
}

/**
 * ধাঁধার ডিফিকাল্টি লেভেল
 */
enum class RiddleDifficulty(val labelBn: String) {
    EASY("সহজ"),
    MEDIUM("মাঝারি"),
    CHALLENGING("কঠিন"),
    TRICK("ট্রিক/চালাক প্রশ্ন")
}

/**
 * ধাঁধা ডাটা মডেল
 */
data class Riddle(
    val id: String,
    val questionBn: String,
    val answerBn: String,
    val hintBn: String,
    val funnyExplanationBn: String,
    val category: RiddleCategory,
    val difficulty: RiddleDifficulty,
    val acceptedKeywords: List<String>
)

/**
 * কমেডি ও বিনোদন লাইব্রেরির ক্যাটাগরি (A থেকে J)
 */
enum class ComedyCategory(val code: String, val labelBn: String) {
    SHORT_JOKE("A", "ছোট বাংলা কৌতুক"),
    EVERYDAY_SITUATION("B", "দৈনন্দিন মজার পরিস্থিতি"),
    CUTE_TEASING("C", "মিষ্টি খুনসুটি"),
    FUNNY_QUESTION("D", "মজার প্রশ্ন"),
    WORDPLAY_PUN("E", "শব্দের রসিকতা ও শ্লেষ"),
    UNEXPECTED_PUNCHLINE("F", "অপ্রত্যাশিত পাঞ্চলাইন"),
    MINI_STORY("G", "ক্ষুদে হাসির গল্প"),
    FUNNY_RIDDLE("H", "হাস্যরসাত্মক ধাঁধা"),
    GUESSING_GAME("I", "অনুমান করার খেলা"),
    LIGHTHEARTED_CHALLENGE("J", "মজার হালকা চ্যালেঞ্জ")
}

/**
 * কমেডি আইটেম ডাটা মডেল
 */
data class ComedyBit(
    val id: String,
    val category: ComedyCategory,
    val setupBn: String,
    val punchlineBn: String,
    val tags: List<String> = emptyList()
)

/**
 * ১০টি ইন্টারঅ্যাক্টিভ গেম
 */
enum class InteractiveGameType(val index: Int, val nameBn: String, val descriptionBn: String) {
    GUESS_THE_ANSWER(1, "Guess the Answer", "উত্তর অনুমান করার মজার খেলা"),
    TEN_SECOND_RIDDLE(2, "10-Second Riddle", "১০ সেকেন্ডের মধ্যে দ্রুত ধাঁধার উত্তর"),
    TRUE_OR_FALSE(3, "True or False", "মজার অদ্ভুত তথ্যের সত্য নাকি মিথ্যা যাচাই"),
    FUNNY_WOULD_YOU_RATHER(4, "Funny Would You Rather", "হাস্যকর দুটি পরিস্থিতির মধ্যে একটি বেছে নেওয়া"),
    COMPLETE_THE_JOKE(5, "Complete the Joke", "অর্ধেক কৌতুক শুনে পাঞ্চলাইন মেলানো"),
    GUESS_THE_OBJECT(6, "Guess the Object", "ক্লু শুনে ঘরের বা চারপাশের জিনিস চেনা"),
    WORD_ASSOCIATION(7, "Word Association", "শব্দের সাথে চটপট মজার শব্দ মেলানো"),
    MINI_QUIZ(8, "Mini Quiz", "মজাদার ৩ প্রশ্নের মিনি কুইজ"),
    BRAIN_TEASER_CHALLENGE(9, "Brain Teaser Challenge", "বুদ্ধির কড়া চ্যালেঞ্জ"),
    MAKE_ME_LAUGH_CHALLENGE(10, "Make Me Laugh Challenge", "AI-কে হাসানোর চ্যালেঞ্জ")
}

/**
 * ধাঁধা উত্তর মূল্যায়নের ফলাফল
 */
enum class AnswerVerdict {
    CORRECT,
    INCORRECT,
    HINT_REQUESTED,
    GAVE_UP,
    REPEAT_REQUESTED
}

data class RiddleEvaluation(
    val verdict: AnswerVerdict,
    val messageBn: String,
    val scoreDelta: Int,
    val answerRevealed: Boolean = false
)

/**
 * ব্যবহারকারীর ইনটেন্ট ডিটেকশন
 */
enum class ComicIntent {
    REQUEST_RIDDLE,
    REQUEST_JOKE,
    REQUEST_GAME,
    REQUEST_HINT,
    GIVE_UP,
    SERIOUS_HELP,
    GENERAL_CHAT
}

/**
 * গেম সেশন স্টেট
 */
data class GameSession(
    val gameType: InteractiveGameType,
    var currentRound: Int = 1,
    var maxRounds: Int = 3,
    var currentItemIndex: Int = 0,
    var score: Int = 0,
    var active: Boolean = true,
    var lastPromptBn: String = "",
    var expectedAnswerKeywords: List<String> = emptyList()
)

/**
 * ANAS AI 3.0 - Comic Mode Entertainment & Riddle Engine
 * Provides high-quality Bengali humor, riddle curation, interactive games, and repetition tracking.
 */
object ComicEntertainmentEngine {

    private const val MAX_HISTORY = 30
    private val recentRiddleIds = ConcurrentLinkedDeque<String>()
    private val recentComedyIds = ConcurrentLinkedDeque<String>()

    // সক্রিয় গেম সেশন
    private val activeSessions = ConcurrentHashMap<String, GameSession>()

    // ডাইনামিক ডিফিকাল্টি ট্র্যাকার (ব্যবহারকারী প্রতি)
    private var consecutiveCorrect = 0
    private var consecutiveIncorrect = 0
    var currentDifficulty: RiddleDifficulty = RiddleDifficulty.EASY
        private set

    // -------------------------------------------------------------
    // ১. সমৃদ্ধ বাংলা ধাঁধা সংগ্রহ (Curated Bengali Riddles)
    // -------------------------------------------------------------
    val riddles = listOf(
        Riddle(
            id = "rid_001",
            questionBn = "কোন জিনিস যত বেশি শুকায়, তত বেশি ভিজে?",
            answerBn = "তোয়ালে (বা গামছা)",
            hintBn = "গা মোছার পর এটি নিজেই ভিজে যায়!",
            funnyExplanationBn = "তোয়ালে সারাদিন আপনাকে শুকনা রাখে, আর নিজে ভিজে চুপচুপে হয়! বেচারা তোয়ালে! 😂",
            category = RiddleCategory.LOGICAL,
            difficulty = RiddleDifficulty.EASY,
            acceptedKeywords = listOf("তোয়ালে", "গামছা", "টাওয়াল", "towel", "gamcha")
        ),
        Riddle(
            id = "rid_002",
            questionBn = "মুখ নেই কিন্তু কথা বলে, ডানা নেই কিন্তু উড়ে চলে। সে কে?",
            answerBn = "চিঠি (বা মেসেজ)",
            hintBn = "ডাকপিয়ন বা ফোনের ইনবক্সে এটি আসে।",
            funnyExplanationBn = "আগের দিনে ডাকপিয়ন নিয়ে ছুটতো, আর এখন ইন্টারনেটের হাওয়ায় উড়ে আসে চিঠি বা মেসেজ!",
            category = RiddleCategory.TRADITIONAL,
            difficulty = RiddleDifficulty.EASY,
            acceptedKeywords = listOf("চিঠি", "মেসেজ", "খাম", "letter", "message")
        ),
        Riddle(
            id = "rid_003",
            questionBn = "এমন কোন জিনিস যা ভাঙ্গলে কাজে লাগে, না ভাঙ্গলে ফেলে দেওয়া ছাড়া উপায় থাকে না?",
            answerBn = "ডিম",
            hintBn = "সকালে নাস্তায় মামলেট করার সময় আগে এটা ভাঙতে হয়!",
            funnyExplanationBn = "আস্ত ডিম তো আর চিবাতে পারবেন না, ভাঙলেই সুস্বাদু পোচ বা ওমলেট! 🍳",
            category = RiddleCategory.UNEXPECTED,
            difficulty = RiddleDifficulty.EASY,
            acceptedKeywords = listOf("ডিম", "egg", "আণ্ডা")
        ),
        Riddle(
            id = "rid_004",
            questionBn = "কোন ব্যাংকে টাকা রাখা যায় না, শুধুই লাফাতে দেখা যায়?",
            answerBn = "কুনো ব্যাঙ (বা গেছো ব্যাঙ)",
            hintBn = "টাকার ব্যাংক নয়, এটি বর্ষাকালে ঘ্যাঙর ঘ্যাঙ ডাকে!",
            funnyExplanationBn = "সোনালী ব্যাংক বা রূপালী ব্যাংক নয়, এই ব্যাংক বর্ষায় প্যাঁক প্যাঁক করে লাফায়! 🐸",
            category = RiddleCategory.WORDPLAY,
            difficulty = RiddleDifficulty.TRICK,
            acceptedKeywords = listOf("ব্যাঙ", "কুনো ব্যাঙ", "frog", "ব্যাং")
        ),
        Riddle(
            id = "rid_005",
            questionBn = "কাটলে বাড়ে, টানলে ছিঁড়ে, মাটি খুঁড়লে পাওয়া যায় না কিন্তু সবার শরীরেই আছে। জিনিসটা কি?",
            answerBn = "মাথার চুল (বা নখ)",
            hintBn = "সেলুনে গিয়ে এটা ছোট করাতে হয়।",
            funnyExplanationBn = "চুল কাটলে আরও দ্বিগুণ বেগে বড় হয়, আর পকেট ফাঁকা করে নাপিতের বিল দিতে হয়! ✂️",
            category = RiddleCategory.TRADITIONAL,
            difficulty = RiddleDifficulty.MEDIUM,
            acceptedKeywords = listOf("চুল", "নখ", "hair", "nail")
        ),
        Riddle(
            id = "rid_006",
            questionBn = "যদি একটা লাল পাথর নীল সাগরে ফেলা হয়, তবে সেটা কি হবে?",
            answerBn = "ভিজে যাবে এবং ডুবে যাবে",
            hintBn = "বিজ্ঞানের কঠিন সূত্র নয়, সাধারণ পানির নিয়ম ভাবুন!",
            funnyExplanationBn = "লাল পাথর কখনো বেগুনি হবে না, সোজা টুপ করে ভিজে তলিয়ে যাবে! কী চালাক প্রশ্ন তাই না? 😜",
            category = RiddleCategory.TRICK,
            difficulty = RiddleDifficulty.TRICK,
            acceptedKeywords = listOf("ভিজে যাবে", "ডুববে", "ডুবে যাবে", "ভিজবে", "wet")
        ),
        Riddle(
            id = "rid_007",
            questionBn = "এমন কোন ফল, যার নামের শুরুতে একটা দেশের নাম লুকিয়ে আছে?",
            answerBn = "আমড়া (আম + ড়া / ভারত বা চীন নয়, তবে বেদানা বা কমলা ভাবুন) অথবা জামরুল",
            hintBn = "টক-মিষ্টি গোল ফল, কাশন্দি দিয়ে খেতে দারুণ লাগে!",
            funnyExplanationBn = "টক-মিষ্টি আমড়া! খেতে বসলে সবার জিভে জল এসে যায়! 😋",
            category = RiddleCategory.WORDPLAY,
            difficulty = RiddleDifficulty.MEDIUM,
            acceptedKeywords = listOf("আমড়া", "আমড়া", "জামরুল", "কমলা")
        ),
        Riddle(
            id = "rid_008",
            questionBn = "মাটির নিচে বাস করে, মাথায় তার লাল টুপি। তরকারি করলে স্বাদ বাড়ে, বলো সে কার ছানাটি?",
            answerBn = "গাজর (অথবা মূলা)",
            hintBn = "খরগোশের খুব পছন্দের খাবার, ভিটামিন এ-তে ভরপুর!",
            funnyExplanationBn = "লাল টুপির মিষ্টি গাজর! হালুয়া বানালে তো কথাই নেই! 🥕",
            category = RiddleCategory.TRADITIONAL,
            difficulty = RiddleDifficulty.EASY,
            acceptedKeywords = listOf("গাজর", "carrot", "মূলা")
        ),
        Riddle(
            id = "rid_009",
            questionBn = "দিনের বেলা ঘুমায়, রাতের বেলা জাগে। আলো দেখলে ভয় পায়, আঁধার তার ভালো লাগে। এটা কী?",
            answerBn = "বাদুড় (অথবা পেঁচা)",
            hintBn = "গাছের ডালে উল্টো হয়ে ঝুলে থাকে।",
            funnyExplanationBn = "ব্যাটম্যানের কাজিন বাদুড়! দিনে গাছে উল্টো ঝুলে নাক ডেকে ঘুমায়! 🦇",
            category = RiddleCategory.LOGICAL,
            difficulty = RiddleDifficulty.EASY,
            acceptedKeywords = listOf("বাদুড়", "বাদুড়", "পেঁচা", "bat", "owl")
        ),
        Riddle(
            id = "rid_010",
            questionBn = "কোন জিনিসটা যত বেশি নেবে, পেছনে তত বেশি ফেলে আসবে?",
            answerBn = "পায়ের ছাপ (বা পদক্ষেপ)",
            hintBn = "হাঁটার সময় এটি তৈরি হয়।",
            funnyExplanationBn = "পা বাড়ালেই এক একটা ছাপ ফেলে রেখে সামনে যাবেন! ডিপ ফিলোসফিক্যাল ধাঁধা! 👣",
            category = RiddleCategory.BRAIN_TEASER,
            difficulty = RiddleDifficulty.CHALLENGING,
            acceptedKeywords = listOf("পায়ের ছাপ", "পদক্ষেপ", "কদম", "footstep", "footsteps")
        ),
        Riddle(
            id = "rid_011",
            questionBn = "একটা ঘরে চারজন মানুষ আছে। হঠাৎ আলো চলে গেল, কিন্তু তিনজন কিছু দেখতে পেল না আর একজন দিব্যি দেখতে পেল। সে কে?",
            answerBn = "অন্ধ ব্যক্তি (বা যে আগেই দেখতে পেত না, তার জন্য আলো আর আঁধার সমান)",
            hintBn = "আলো থাকা বা না থাকায় কার জীবনে কোনো পার্থক্য নেই?",
            funnyExplanationBn = "যিনি দৃষ্টিহীন, তাঁর জন্য লাইট জ্বললেও যা, নিভলেও তা! দারুণ বুদ্ধির খেলা! 💡",
            category = RiddleCategory.LOGICAL,
            difficulty = RiddleDifficulty.CHALLENGING,
            acceptedKeywords = listOf("অন্ধ", "দৃষ্টিহীন", "blind")
        ),
        Riddle(
            id = "rid_012",
            questionBn = "এমন কোন ড্রাইভার যার কোনো লাইসেন্স লাগে না?",
            answerBn = "স্ক্রু-ড্রাইভার",
            hintBn = "গাড়ি চালায় না, তবে নাট-বল্টু খুলতে ওস্তাদ!",
            funnyExplanationBn = "বিআরটিএ অফিসে না গিয়েও সারা জীবন নাট টাইট দেয় এই স্ক্রু-ড্রাইভার! 🪛",
            category = RiddleCategory.FUNNY,
            difficulty = RiddleDifficulty.TRICK,
            acceptedKeywords = listOf("স্ক্রু ড্রাইভার", "স্ক্রুড্রাইভার", "screwdriver")
        )
    )

    // -------------------------------------------------------------
    // ২. কমেডি ও বিনোদন লাইব্রেরি (Comedy & Humor Bits: A to J)
    // -------------------------------------------------------------
    val comedyBits = listOf(
        ComedyBit(
            id = "com_001",
            category = ComedyCategory.SHORT_JOKE,
            setupBn = "ডাক্তার রোগী কে বললেন: আপনার তো চশমা বদলাতে হবে!",
            punchlineBn = "রোগী অবাক হয়ে বলল: কেন ডাক্তারবাবু? আমি তো এখনও এই চশমা দিয়ে পরিষ্কার দেখতে পাচ্ছি যে আপনার ফি অনেক বেশি! 😂",
            tags = listOf("doctor", "chasma")
        ),
        ComedyBit(
            id = "com_002",
            category = ComedyCategory.EVERYDAY_SITUATION,
            setupBn = "জানেন মানুষের সবচেয়ে বড় রহস্য কী?",
            punchlineBn = "মানুষ ফ্রিজ খুলে ৫ সেকেন্ড হাঁ করে তাকিয়ে থাকে, অথচ খুব ভালো করেই জানে গত ১০ মিনিটে ভেতরে নতুন বিরিয়ানি জন্মায়নি! 🍔",
            tags = listOf("fridge", "eating")
        ),
        ComedyBit(
            id = "com_003",
            category = ComedyCategory.CUTE_TEASING,
            setupBn = "আপনাকে একটা গোপন কথা বলি?",
            punchlineBn = "আপনার ফোনটা সারাদিন আপনার দিকে তাকিয়ে থাকতে থাকতে ভাবছে—'আমাকে একটু বিশ্রাম দিয়ে নিজের চোখ দুটোকে কি ঘুমাতে দেওয়া যায় না?' হিহি! 😜",
            tags = listOf("phone", "sleep")
        ),
        ComedyBit(
            id = "com_004",
            category = ComedyCategory.FUNNY_QUESTION,
            setupBn = "মাছেরা কেন কখনো ক্রিকেট খেলে না জানেন?",
            punchlineBn = "কারণ ওরা ভয় পায়, যদি কেউ ওদের বলে—'জালে ক্যাচ আউট হয়ে গেছ!' 🐟🏏",
            tags = listOf("fish", "cricket")
        ),
        ComedyBit(
            id = "com_005",
            category = ComedyCategory.WORDPLAY_PUN,
            setupBn = "চা এবং কফির মধ্যে বড় পার্থক্য কী?",
            punchlineBn = "চা হলো শান্তি, আর কফি হলো—'ঘুম আসছে কিন্তু এসাইনমেন্ট বাকি আছে' জাতীয় মানসিক চাপ! ☕",
            tags = listOf("tea", "coffee")
        ),
        ComedyBit(
            id = "com_006",
            category = ComedyCategory.UNEXPECTED_PUNCHLINE,
            setupBn = "বন্ধু বন্ধুকে বলল: দোস্ত, তোর ওয়াইফাইয়ের পাসওয়ার্ডটা বল না?",
            punchlineBn = "বন্ধু বলল: 'আগেমানুষহও'। পরে বুঝলাম পাসওয়ার্ডটাই ছিল A-G-E-M-A-N-U-S-H-H-A-O! 📶",
            tags = listOf("wifi", "friends")
        ),
        ComedyBit(
            id = "com_007",
            category = ComedyCategory.MINI_STORY,
            setupBn = "এক ভদ্রলোক সেলুনে গিয়ে বললেন: আমার চুলগুলো এমনভাবে কাটুন যেন পুরো নায়ক লাগে!",
            punchlineBn = "নাপিত চুল কাটা শেষ করে বলল: স্যার, আপনি এখন রোমান্টিক নায়ক নয়, অ্যাকশন সিনেমার মার খাওয়া ভিলেনের মতো লাগছেন! 💇‍♂️",
            tags = listOf("salon", "haircut")
        ),
        ComedyBit(
            id = "com_008",
            category = ComedyCategory.LIGHTHEARTED_CHALLENGE,
            setupBn = "আমার সাথে একটা দ্রুত চ্যালেঞ্জ খেলবেন?",
            punchlineBn = "টানা তিনবার দ্রুত বলুন তো—'কাঁচা গাব পাকা গাব, পাকা গাব কাঁচা গাব!' দেখি জিভ প্যাঁচ লাগে কিনা! 👅",
            tags = listOf("tongue_twister")
        ),
        ComedyBit(
            id = "com_009",
            category = ComedyCategory.FUNNY_RIDDLE,
            setupBn = "এমন কোন জিনিস যা যত ধোবেন তত ময়লা হবে?",
            punchlineBn = "পানি! কারণ পানি দিয়ে যা-ই ধোবেন, পানি নিজেই তো ময়লা হয়ে যাবে! 💧😄",
            tags = listOf("water", "wash")
        ),
        ComedyBit(
            id = "com_010",
            category = ComedyCategory.GUESSING_GAME,
            setupBn = "বলুন তো দেখি—আমার মাথায় টুপি আছে, কিন্তু কোনো মাথা নেই, আর আমি সব জায়গায় দাঁড়িয়ে থাকি?",
            punchlineBn = "মাশরুম বা ব্যাঙের ছাতা! কেমন দিলাম বলুন তো? 🍄😉",
            tags = listOf("mushroom", "guessing")
        )
    )

    // -------------------------------------------------------------
    // ৩. রিডল ইঞ্জিন ফাংশনালিটি (Riddle Engine API)
    // -------------------------------------------------------------

    /**
     * পুনরাবৃত্তি এড়িয়ে পরবর্তী ধাঁধা সংগ্রহ করে।
     */
    fun getNextRiddle(
        category: RiddleCategory? = null,
        difficulty: RiddleDifficulty? = null
    ): Riddle {
        val targetDifficulty = difficulty ?: currentDifficulty
        val candidates = riddles.filter { r ->
            (category == null || r.category == category) &&
            (difficulty == null || r.difficulty == targetDifficulty) &&
            !recentRiddleIds.contains(r.id)
        }.ifEmpty {
            riddles.filter { category == null || it.category == category }
        }.ifEmpty { riddles }

        val chosen = candidates.shuffled().first()
        recordRiddleUsage(chosen.id)
        return chosen
    }

    /**
     * নির্দিষ্ট ধাঁধার আইডি দিয়ে ধাঁধা খুঁজে বের করে।
     */
    fun findRiddle(id: String): Riddle? = riddles.find { it.id == id }

    /**
     * ব্যবহারকারীর উত্তরের সঠিকতা যাচাই ও মজার ব্যাখ্যা তৈরি।
     */
    fun evaluateAnswer(riddle: Riddle, userInput: String): RiddleEvaluation {
        val cleanInput = normalize(userInput)

        // ১. উত্তর ছাড়ার ইনটেন্ট (Gave up)
        if (cleanInput.contains("জানি না") || cleanInput.contains("বলব না") ||
            cleanInput.contains("পারব না") || cleanInput.contains("তুমিই বল") ||
            cleanInput.contains("হেরে গেলাম") || cleanInput.contains("give up")
        ) {
            consecutiveIncorrect++
            consecutiveCorrect = 0
            adjustDifficulty()
            return RiddleEvaluation(
                verdict = AnswerVerdict.GAVE_UP,
                messageBn = "হাল ছেড়ে দিলেন? উত্তরটা হলো: **${riddle.answerBn}**! ${riddle.funnyExplanationBn}",
                scoreDelta = 0,
                answerRevealed = true
            )
        }

        // ২. হিন্ট চাওয়ার ইনটেন্ট
        if (cleanInput.contains("হিন্ট") || cleanInput.contains("ক্লু") ||
            cleanInput.contains("ইঙ্গিত") || cleanInput.contains("hint") ||
            cleanInput.contains("আরেকটু বল")
        ) {
            return RiddleEvaluation(
                verdict = AnswerVerdict.HINT_REQUESTED,
                messageBn = "এই নিন একটা মজার ক্লু: *${riddle.hintBn}*। এবার চেষ্টা করুন তো!",
                scoreDelta = 0,
                answerRevealed = false
            )
        }

        // ৩. সঠিক উত্তর কি-ওয়ার্ড ম্যাচিং
        val isCorrect = riddle.acceptedKeywords.any { kw ->
            cleanInput.contains(normalize(kw))
        }

        return if (isCorrect) {
            consecutiveCorrect++
            consecutiveIncorrect = 0
            adjustDifficulty()
            RiddleEvaluation(
                verdict = AnswerVerdict.CORRECT,
                messageBn = "সাবাশ! একদম সঠিক উত্তর! উত্তরটা **${riddle.answerBn}**। ${riddle.funnyExplanationBn}",
                scoreDelta = 10,
                answerRevealed = true
            )
        } else {
            consecutiveIncorrect++
            consecutiveCorrect = 0
            adjustDifficulty()
            RiddleEvaluation(
                verdict = AnswerVerdict.INCORRECT,
                messageBn = "উঁহু! উত্তরটা একটু ভুল হলো। আরেকবার ভাবুন, নাকি একটা ছোট ক্লু দেব?",
                scoreDelta = -2,
                answerRevealed = false
            )
        }
    }

    private fun adjustDifficulty() {
        if (consecutiveCorrect >= 2) {
            currentDifficulty = when (currentDifficulty) {
                RiddleDifficulty.EASY -> RiddleDifficulty.MEDIUM
                RiddleDifficulty.MEDIUM -> RiddleDifficulty.CHALLENGING
                RiddleDifficulty.CHALLENGING -> RiddleDifficulty.TRICK
                RiddleDifficulty.TRICK -> RiddleDifficulty.TRICK
            }
            consecutiveCorrect = 0
        } else if (consecutiveIncorrect >= 2) {
            currentDifficulty = when (currentDifficulty) {
                RiddleDifficulty.TRICK -> RiddleDifficulty.CHALLENGING
                RiddleDifficulty.CHALLENGING -> RiddleDifficulty.MEDIUM
                RiddleDifficulty.MEDIUM -> RiddleDifficulty.EASY
                RiddleDifficulty.EASY -> RiddleDifficulty.EASY
            }
            consecutiveIncorrect = 0
        }
    }

    private fun recordRiddleUsage(id: String) {
        recentRiddleIds.addLast(id)
        while (recentRiddleIds.size > MAX_HISTORY) {
            recentRiddleIds.removeFirst()
        }
    }

    // -------------------------------------------------------------
    // ৪. কমেডি ও হিউমার লাইব্রেরি API (Humor & Jokes)
    // -------------------------------------------------------------

    /**
     * পুনরাবৃত্তি এড়িয়ে নির্বাচিত বা যেকোনো ক্যাটাগরি থেকে কমেডি উপস্থাপন করে।
     */
    fun getRandomComedy(category: ComedyCategory? = null): ComedyBit {
        val candidates = comedyBits.filter { b ->
            (category == null || b.category == category) &&
            !recentComedyIds.contains(b.id)
        }.ifEmpty {
            comedyBits.filter { category == null || it.category == category }
        }.ifEmpty { comedyBits }

        val chosen = candidates.shuffled().first()
        recordComedyUsage(chosen.id)
        return chosen
    }

    private fun recordComedyUsage(id: String) {
        recentComedyIds.addLast(id)
        while (recentComedyIds.size > MAX_HISTORY) {
            recentComedyIds.removeFirst()
        }
    }

    // -------------------------------------------------------------
    // ৫. ১০টি ইন্টারঅ্যাক্টিভ গেম ফ্রেমওয়ার্ক (Interactive Games)
    // -------------------------------------------------------------

    fun startInteractiveGame(gameType: InteractiveGameType, sessionId: String = "default"): String {
        val session = GameSession(gameType = gameType, active = true)
        activeSessions[sessionId] = session

        return when (gameType) {
            InteractiveGameType.GUESS_THE_ANSWER -> {
                val riddle = getNextRiddle(RiddleCategory.LOGICAL, RiddleDifficulty.EASY)
                session.expectedAnswerKeywords = riddle.acceptedKeywords
                session.lastPromptBn = "চলুন 'Guess the Answer' খেলি! ধাঁধাটি হলো: ${riddle.questionBn}"
                session.lastPromptBn
            }
            InteractiveGameType.TEN_SECOND_RIDDLE -> {
                val riddle = getNextRiddle(RiddleCategory.TRICK, RiddleDifficulty.TRICK)
                session.expectedAnswerKeywords = riddle.acceptedKeywords
                session.lastPromptBn = "১০ সেকেন্ডের ধাঁধা চ্যালেঞ্জ! একদম চটপট উত্তর দিন: ${riddle.questionBn}"
                session.lastPromptBn
            }
            InteractiveGameType.TRUE_OR_FALSE -> {
                session.expectedAnswerKeywords = listOf("মিথ্যা", "false", "ভুল")
                session.lastPromptBn = "খেলা শুরু! সত্য নাকি মিথ্যা বলুন: 'পেঙ্গুইনরা আকাশে উড়তে পারে এবং রাতে গাছে বাসা বাঁধে।' সত্য না মিথ্যা?"
                session.lastPromptBn
            }
            InteractiveGameType.FUNNY_WOULD_YOU_RATHER -> {
                session.expectedAnswerKeywords = listOf("এক", "দুই", "১", "২", "প্রথম", "দ্বিতীয়")
                session.lastPromptBn = "মজার 'Would You Rather'! আপনি কোনটা বেছে নেবেন? ১. সারাদিন শুধু তেঁতুলের আচার খাওয়া, নাকি ২. এক সপ্তাহ ফোন ছাড়া থাকা?"
                session.lastPromptBn
            }
            InteractiveGameType.COMPLETE_THE_JOKE -> {
                session.expectedAnswerKeywords = listOf("ঘাস", "সবুজ", "খাবার")
                session.lastPromptBn = "জোকটা শেষ করুন তো: 'বল্টু দোকানে গিয়ে বলল: ভাই, এমন একটা রং দিন যা দিয়ে মন ভালো হয়ে যায়! দোকানদার তাকে কী দিল?'"
                session.lastPromptBn
            }
            InteractiveGameType.GUESS_THE_OBJECT -> {
                session.expectedAnswerKeywords = listOf("ঘড়ি", "ঘড়ি", "clock", "watch")
                session.lastPromptBn = "জিনিসটা চেনো: 'আমার দুটো হাত আছে কিন্তু আঙুল নেই, একটা মুখ আছে কিন্তু কথা বলি না, টিকটিক শব্দ করি।' আমি কে?"
                session.lastPromptBn
            }
            InteractiveGameType.WORD_ASSOCIATION -> {
                session.expectedAnswerKeywords = listOf("বৃষ্টি", "বৃষ্টির জল", "চা", "খিচুড়ি")
                session.lastPromptBn = "চটপট শব্দ মেলানো! আমি বলব 'মেঘ', আপনি সাথে সাথে এর সাথে সম্পর্কিত প্রথম মজার খাবার বা শব্দের নাম বলুন!"
                session.lastPromptBn
            }
            InteractiveGameType.MINI_QUIZ -> {
                session.expectedAnswerKeywords = listOf("৩", "তিন", "3")
                session.lastPromptBn = "মিনি কুইজ পর্ব ১: পৃথিবীতে কোন প্রাণীর তিনটি হৃদপিণ্ড (Heart) আছে? অপশন: ১. তিমি, ২. হাঙর, ৩. অক্টোপাস।"
                session.lastPromptBn
            }
            InteractiveGameType.BRAIN_TEASER_CHALLENGE -> {
                val riddle = getNextRiddle(RiddleCategory.BRAIN_TEASER, RiddleDifficulty.CHALLENGING)
                session.expectedAnswerKeywords = riddle.acceptedKeywords
                session.lastPromptBn = "মগজ ধোলাই পর্ব! ঠান্ডা মাথায় ভাবুন: ${riddle.questionBn}"
                session.lastPromptBn
            }
            InteractiveGameType.MAKE_ME_LAUGH_CHALLENGE -> {
                session.expectedAnswerKeywords = listOf("কৌতুক", "হাসি", "জোক", "গল্প")
                session.lastPromptBn = "এবার আপনার পালা! আমাকে একটা মজার জোক বা ঘটনা শোনান, দেখি আপনি আমাকে কতটা হাসাতে পারেন! শুরু করুন!"
                session.lastPromptBn
            }
        }
    }

    fun getActiveSession(sessionId: String = "default"): GameSession? = activeSessions[sessionId]

    fun endSession(sessionId: String = "default") {
        activeSessions.remove(sessionId)
    }

    // -------------------------------------------------------------
    // ৬. ইনটেন্ট সনাক্তকরণ (Natural Voice Intent Recognition)
    // -------------------------------------------------------------
    fun detectIntent(speech: String): ComicIntent {
        val s = normalize(speech)

        // ১. সিরিয়াস ও জরুরি সাহায্য
        if (s.contains("জরুরি") || s.contains("বিপদ") || s.contains("কষ্ট") ||
            s.contains("অসুস্থ") || s.contains("হাসপাতাল") || s.contains("মারা গেছে") ||
            s.contains("সিরিয়াস") || s.contains("জরুরী") || s.contains("সাহায্য কর") ||
            s.contains("মন খুব খারাপ") || s.contains("মন খারাপ")
        ) {
            return ComicIntent.SERIOUS_HELP
        }

        // ২. ধাঁধা চাওয়া
        if (s.contains("ধাঁধা") || s.contains("ধাধা") || s.contains("কঠিন প্রশ্ন") ||
            s.contains("বুদ্ধির খেলা") || s.contains("riddle")
        ) {
            return ComicIntent.REQUEST_RIDDLE
        }

        // ৩. জোক / কৌতুক চাওয়া
        if (s.contains("জোক") || s.contains("কৌতুক") || s.contains("হাসাও") ||
            s.contains("মজা কর") || s.contains("হাসির কথা") || s.contains("joke")
        ) {
            return ComicIntent.REQUEST_JOKE
        }

        // ৪. গেম / খেলা শুরু
        if (s.contains("খেলা খেলি") || s.contains("গেম খেলি") || s.contains("খেলা খেলব") ||
            s.contains("কুইজ") || s.contains("play a game")
        ) {
            return ComicIntent.REQUEST_GAME
        }

        // ৫. হিন্ট চাওয়া
        if (s.contains("হিন্ট") || s.contains("ক্লু") || s.contains("ইঙ্গিত") || s.contains("hint")) {
            return ComicIntent.REQUEST_HINT
        }

        // ৬. হাল ছেড়ে দেওয়া
        if (s.contains("জানি না") || s.contains("বলব না") || s.contains("পারব না") || s.contains("give up")) {
            return ComicIntent.GIVE_UP
        }

        return ComicIntent.GENERAL_CHAT
    }

    private fun normalize(input: String): String {
        return input.lowercase(Locale.ROOT)
            .replace(Regex("[?,.!।;:\"']"), "")
            .trim()
    }

    /**
     * টেস্ট বা সেশনের প্রয়োজনে হিস্ট্রি রিসেট।
     */
    fun resetHistory() {
        recentRiddleIds.clear()
        recentComedyIds.clear()
        consecutiveCorrect = 0
        consecutiveIncorrect = 0
        currentDifficulty = RiddleDifficulty.EASY
        activeSessions.clear()
    }
}
