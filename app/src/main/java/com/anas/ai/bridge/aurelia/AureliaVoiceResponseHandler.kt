package com.anas.ai.bridge.aurelia

import org.json.JSONObject

/**
 * Formats all AURELIA v1 bridge response states into accurate, user-friendly Bengali/English
 * voice and UI replies without ever misrepresenting pending approvals or offline syncs.
 */
object AureliaVoiceResponseHandler {

    fun formatResponse(action: String, response: AureliaResponse): String {
        val status = response.status.uppercase()
        val errorCode = response.errorCode?.uppercase()

        if (status == "APPROVAL_REQUIRED" || errorCode == "APPROVAL_REQUIRED") {
            return "অনুরোধটি AURELIA-তে অনুমোদনের জন্য পাঠানো হয়েছে (APPROVAL_REQUIRED)। এটি এখনও সম্পন্ন হয়নি—অনুগ্রহ করে AURELIA অ্যাপ খুলে নিশ্চিত করুন।"
        }

        if (status == "SYNC_PENDING" || errorCode == "SYNC_PENDING" || errorCode == "NETWORK_UNAVAILABLE") {
            return "তথ্যটি AURELIA-তে অফলাইন ক্যাশে সংরক্ষিত হয়েছে এবং নেটওয়ার্ক পেলে সিঙ্ক হবে (SYNC_PENDING)। ক্লাউড সিঙ্ক এখনও সম্পন্ন হয়নি।"
        }

        if (response.success && (status == "SUCCESS" || status == "OK")) {
            return formatSuccess(action, response.data, response.message)
        }

        return when (errorCode) {
            "APP_NOT_PAIRED" -> "ANAS AI এখনো AURELIA-এর সাথে পেয়ার করা নেই। সেটিংস → Connected Applications → Aurelia Finance থেকে পেয়ারিং কোড দিয়ে সংযুক্ত করুন।"
            "AUTH_REQUIRED" -> "AURELIA অ্যাপে সাইন-ইন প্রয়োজন। অনুগ্রহ করে AURELIA খুলে আপনার অ্যাকাউন্টে লগইন করুন।"
            "PERMISSION_DENIED" -> "AURELIA এই কাজের অনুমতি দেয়নি (PERMISSION_DENIED)। AURELIA → Settings → Connected Applications → ANAS AI থেকে পারমিশন চেক করুন।"
            "VERSION_MISMATCH" -> "ANAS AI এবং AURELIA-এর ব্রিজ প্রোটোকল ভার্সন মিলছে না (VERSION_MISMATCH)। অ্যাপ দুটি আপডেট করুন।"
            "RATE_LIMITED" -> "অনেকগুলো অনুরোধ একসাথে পাঠানো হয়েছে (RATE_LIMITED)। কিছুক্ষণ পর আবার চেষ্টা করুন।"
            "DUPLICATE_REQUEST" -> "এই অনুরোধটি ইতিমধ্যেই প্রক্রিয়াকরণ করা হয়েছে (DUPLICATE_REQUEST)।"
            "INVALID_AMOUNT" -> "টাকার পরিমাণ সঠিক নয় (INVALID_AMOUNT)। শূন্যের চেয়ে বড় একটি সঠিক সংখ্যা বলুন।"
            "INVALID_CATEGORY" -> "ক্যাটাগরি সঠিক নয় (INVALID_CATEGORY)। অনুগ্রহ করে অনুমোদিত ক্যাটাগরি ব্যবহার করুন।"
            "WALLET_NOT_FOUND" -> "উল্লেখিত ওয়ালেটটি AURELIA-তে পাওয়া যায়নি (WALLET_NOT_FOUND)।"
            "GOAL_NOT_FOUND" -> "উল্লেখিত সেভিংস গোলটি AURELIA-তে পাওয়া যায়নি (GOAL_NOT_FOUND)।"
            "BRIDGE_UNAVAILABLE" -> "AURELIA ব্রিজ সার্ভিসের সাথে সংযোগ করা যায়নি। AURELIA ইনস্টল আছে কি না দেখুন এবং পুনরায় চেষ্টা করুন।"
            "EMPTY_RESPONSE" -> "AURELIA থেকে নির্ধারিত সময়ে কোনো উত্তর পাওয়া যায়নি।"
            else -> {
                val msg = response.message.ifBlank { errorCode ?: "অজানা ত্রুটি" }
                "AURELIA অনুরোধটি সম্পন্ন করতে পারেনি: $msg"
            }
        }
    }

    private fun formatSuccess(action: String, data: JSONObject?, fallbackMsg: String): String {
        if (data == null) {
            return if (fallbackMsg.isNotBlank()) fallbackMsg else "AURELIA-তে কাজটি সফলভাবে সম্পন্ন হয়েছে।"
        }
        return when (action) {
            "add_expense" -> {
                val amount = data.optDouble("amount", 0.0)
                val currency = data.optString("currency", AureliaBridgeContract.DEFAULT_CURRENCY)
                val category = data.optString("category", "OTHER")
                val wallet = data.optString("wallet_name", "")
                val walletPart = if (wallet.isNotBlank()) " ($wallet ওয়ালেট থেকে)" else ""
                "AURELIA-তে $amount $currency খরচ ($category) সফলভাবে যোগ করা হয়েছে$walletPart।"
            }
            "add_income" -> {
                val amount = data.optDouble("amount", 0.0)
                val currency = data.optString("currency", AureliaBridgeContract.DEFAULT_CURRENCY)
                val category = data.optString("category", "OTHER")
                "AURELIA-তে $amount $currency আয় ($category) সফলভাবে যোগ করা হয়েছে।"
            }
            "get_total_balance" -> {
                val total = data.optDouble("total_balance", data.optDouble("balance", 0.0))
                val currency = data.optString("currency", AureliaBridgeContract.DEFAULT_CURRENCY)
                "AURELIA-তে আপনার মোট ব্যালেন্স $total $currency।"
            }
            "get_wallet_balance" -> {
                val bal = data.optDouble("balance", 0.0)
                val name = data.optString("wallet_name", "ওয়ালেট")
                val currency = data.optString("currency", AureliaBridgeContract.DEFAULT_CURRENCY)
                "$name-এর বর্তমান ব্যালেন্স $bal $currency।"
            }
            "add_savings_deposit" -> {
                val amount = data.optDouble("amount", 0.0)
                val goal = data.optString("goal_title", "সেভিংস গোল")
                val progress = if (data.has("progress_percent")) " (অগ্রগতি: ${data.optDouble("progress_percent")}%)" else ""
                "$goal-এ $amount টাকা জমা করা হয়েছে$progress।"
            }
            "create_savings_goal" -> {
                val title = data.optString("title", "নতুন গোল")
                val target = data.optDouble("target_amount", 0.0)
                "'$title' নামে $target টাকার সেভিংস গোল তৈরি করা হয়েছে।"
            }
            else -> if (fallbackMsg.isNotBlank()) fallbackMsg else "AURELIA থেকে তথ্য পাওয়া গেছে: ${data.toString().take(180)}"
        }
    }
}
