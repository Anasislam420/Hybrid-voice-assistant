package com.anas.ai.pet

import com.anas.ai.comic.AnswerVerdict
import com.anas.ai.comic.ComicEntertainmentEngine
import com.anas.ai.comic.Riddle
import java.util.concurrent.ThreadLocalRandom

enum class PetMiniGame(val titleBn: String, val subtitleBn: String, val emoji: String) {
    GUESS_NUMBER("সংখ্যা অনুমান", "১–২০ এর মধ্যে অনুমান করুন", "🔢"),
    RIDDLE("ধাঁধা চ্যালেঞ্জ", "মজার বাংলা ধাঁধা", "🧩"),
    ROCK_PAPER_SCISSORS("পাথর-কাগজ-কাঁচি", "পেটের সাথে চটপট খেলা", "✊"),
    MEMORY("মেমোরি চ্যালেঞ্জ", "রঙের ক্রম মনে রাখুন", "🎨"),
    QUICK_QUIZ("কুইক কুইজ", "ঝটপট সাধারণ জ্ঞান", "⚡")
}

data class PetQuizQuestion(
    val questionBn: String,
    val options: List<String>,
    val correctIndex: Int,
    val noteBn: String
)

enum class RpsChoice(val labelBn: String, val emoji: String) {
    ROCK("পাথর", "✊"),
    PAPER("কাগজ", "✋"),
    SCISSORS("কাঁচি", "✌️")
}

data class RpsResult(
    val userChoice: RpsChoice,
    val petChoice: RpsChoice,
    val outcomeTextBn: String,
    val petReaction: PetAnimState,
    val userWon: Boolean,
    val draw: Boolean
)

/**
 * হালকা ও মোবাইল-বান্ধব পেট মিনি গেম ইঞ্জিন।
 * ধাঁধার জন্য বিদ্যমান ComicEntertainmentEngine পুনর্ব্যবহার করে।
 */
class PetMiniGameEngine {

    // ১. সংখ্যা অনুমান (১..২০)
    var secretNumber: Int = 1
        private set
    var guessAttempts: Int = 0
        private set

    fun startGuessNumber() {
        secretNumber = ThreadLocalRandom.current().nextInt(1, 21)
        guessAttempts = 0
    }

    fun submitNumberGuess(guess: Int): Pair<String, Boolean> {
        guessAttempts++
        return when {
            guess < secretNumber -> "একটু বড় সংখ্যা বলো! (চেষ্টা #$guessAttempts)" to false
            guess > secretNumber -> "একটু ছোট সংখ্যা বলো! (চেষ্টা #$guessAttempts)" to false
            else -> "সাবাশ! সঠিক সংখ্যা ছিল $secretNumber! মাত্র $guessAttempts বারেই পেরে গেছো! 🎉" to true
        }
    }

    // ২. ধাঁধা চ্যালেঞ্জ (ComicEntertainmentEngine পুনর্ব্যবহার)
    var currentRiddle: Riddle? = null
        private set

    fun nextRiddle(): Riddle {
        val r = ComicEntertainmentEngine.getNextRiddle()
        currentRiddle = r
        return r
    }

    fun checkRiddleAnswer(answer: String): Pair<String, AnswerVerdict> {
        val r = currentRiddle ?: return "আগে নতুন ধাঁধা শুরু করো!" to AnswerVerdict.INCORRECT
        val res = ComicEntertainmentEngine.evaluateAnswer(r, answer)
        return res.messageBn.replace("**", "").replace("*", "") to res.verdict
    }

    // ৩. পাথর-কাগজ-কাঁচি
    var rpsUserScore = 0
        private set
    var rpsPetScore = 0
        private set

    fun playRps(user: RpsChoice): RpsResult {
        val all = RpsChoice.entries
        val pet = all[ThreadLocalRandom.current().nextInt(all.size)]
        return when {
            user == pet -> RpsResult(
                user, pet,
                "ড্র! দুজনেই ${pet.emoji} ${pet.labelBn} ধরেছি!",
                PetAnimState.FUNNY, userWon = false, draw = true
            )
            (user == RpsChoice.ROCK && pet == RpsChoice.SCISSORS) ||
                (user == RpsChoice.PAPER && pet == RpsChoice.ROCK) ||
                (user == RpsChoice.SCISSORS && pet == RpsChoice.PAPER) -> {
                rpsUserScore++
                RpsResult(
                    user, pet,
                    "তুমি জিতেছো! আমার ছিল ${pet.emoji} ${pet.labelBn}। স্কোর: তুমি $rpsUserScore - আমি $rpsPetScore",
                    PetAnimState.SAD, userWon = true, draw = false
                )
            }
            else -> {
                rpsPetScore++
                RpsResult(
                    user, pet,
                    "ইয়ে! আমি জিতেছি! ${pet.emoji} ${pet.labelBn} দিয়ে হারালাম! স্কোর: তুমি $rpsUserScore - আমি $rpsPetScore",
                    PetAnimState.HAPPY, userWon = false, draw = false
                )
            }
        }
    }

    // ৪. মেমোরি চ্যালেঞ্জ (০=নীল, ১=গোলাপি, ২=বেগুনি, ৩=সোনালি)
    val memorySequence = mutableListOf<Int>()
    var memoryInputIndex = 0
        private set
    var memoryLevel = 0
        private set

    fun startMemoryRound(reset: Boolean = false): List<Int> {
        if (reset || memorySequence.isEmpty()) {
            memorySequence.clear()
            memoryLevel = 1
            repeat(3) { memorySequence.add(ThreadLocalRandom.current().nextInt(4)) }
        } else {
            memoryLevel++
            memorySequence.add(ThreadLocalRandom.current().nextInt(4))
        }
        memoryInputIndex = 0
        return memorySequence.toList()
    }

    /** -1 = ভুল, 0 = ঠিক (চালিয়ে যাও), 1 = লেভেল সম্পন্ন! */
    fun inputMemoryColor(colorIdx: Int): Int {
        if (memorySequence.isEmpty()) return -1
        return if (memorySequence[memoryInputIndex] == colorIdx) {
            memoryInputIndex++
            if (memoryInputIndex >= memorySequence.size) 1 else 0
        } else {
            -1
        }
    }

    // ৫. কুইক কুইজ
    private val quizBank = listOf(
        PetQuizQuestion(
            "বাংলাদেশের জাতীয় ফুলের নাম কী?",
            listOf("গোলাপ", "শাপলা", "জবা", "বেলি"),
            1, "শাপলা আমাদের জাতীয় ফুল!"
        ),
        PetQuizQuestion(
            "সৌরজগতের সবচেয়ে বড় গ্রহ কোনটি?",
            listOf("মঙ্গল", "পৃথিবী", "বৃহস্পতি", "শনি"),
            2, "বৃহস্পতি (Jupiter) সবচেয়ে বড় গ্রহ!"
        ),
        PetQuizQuestion(
            "মানবদেহে মোট কয়টি হাড় থাকে (প্রাপ্তবয়স্ক)?",
            listOf("১৯৬", "২০৬", "২১৬", "২২০"),
            1, "প্রাপ্তবয়স্ক মানুষের শরীরে ২০৬টি হাড় থাকে।"
        ),
        PetQuizQuestion(
            "পৃথিবীর সবচেয়ে উঁচু পর্বতশৃঙ্গ কোনটি?",
            listOf("কে-টু", "মাউন্ট এভারেস্ট", "কাঞ্চনজঙ্ঘা", "ফুজি"),
            1, "মাউন্ট এভারেস্ট বিশ্বের সর্বোচ্চ শৃঙ্গ!"
        ),
        PetQuizQuestion(
            "কোন গ্যাস আমরা শ্বাস-প্রশ্বাসে গ্রহণ করি?",
            listOf("নাইট্রোজেন", "হাইড্রোজেন", "অক্সিজেন", "হিলিয়াম"),
            2, "অক্সিজেন ছাড়া আমরা বাঁচতে পারি না!"
        ),
        PetQuizQuestion(
            "এক মিনিটে কত সেকেন্ড থাকে?",
            listOf("৩০", "৪৫", "৬০", "১০০"),
            2, "সহজ হলেও মজার প্রশ্ন—৬০ সেকেন্ড!"
        )
    )

    private var lastQuizIndex = -1

    fun nextQuiz(): PetQuizQuestion {
        var idx = ThreadLocalRandom.current().nextInt(quizBank.size)
        if (quizBank.size > 1 && idx == lastQuizIndex) {
            idx = (idx + 1) % quizBank.size
        }
        lastQuizIndex = idx
        return quizBank[idx]
    }
}
