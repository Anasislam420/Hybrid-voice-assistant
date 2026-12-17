package com.anas.ai.bridge.aurelia

import org.json.JSONObject

sealed class RouteResult {
    data class Ready(val action: String, val payload: JSONObject) : RouteResult()
    data class NeedsClarification(val question: String) : RouteResult()
    data class Unsupported(val reason: String) : RouteResult()
}

/**
 * Routes both natural EN/BN voice commands (with Bengali numeral ০-৯ normalization)
 * and structured Gemini tool calls to AURELIA's v1 allowlisted actions.
 */
class AureliaCommandRouter(
    private val client: AureliaBridgeClient
) {

    suspend fun executeNaturalCommand(commandText: String): Pair<Boolean, String> {
        return when (val routed = parseNaturalCommand(commandText)) {
            is RouteResult.Ready -> {
                val resp = client.execute(routed.action, routed.payload)
                val reply = AureliaVoiceResponseHandler.formatResponse(routed.action, resp)
                Pair(resp.success, reply)
            }
            is RouteResult.NeedsClarification -> Pair(false, routed.question)
            is RouteResult.Unsupported -> Pair(false, routed.reason)
        }
    }

    suspend fun executeToolAction(action: String, args: JSONObject): JSONObject {
        val cleanAction = action.trim()
        if (cleanAction !in AureliaBridgeContract.ALLOWED_ACTIONS) {
            return JSONObject()
                .put("ok", false)
                .put("error", "অসমর্থিত AURELIA অ্যাকশন: $cleanAction")
        }

        // Validate clarification rules before calling bridge
        val clarification = validatePayloadForAction(cleanAction, args)
        if (clarification != null) {
            return JSONObject()
                .put("ok", false)
                .put("needs_clarification", true)
                .put("error", clarification)
        }

        val payload = buildNormalizedPayload(cleanAction, args)
        val resp = client.execute(cleanAction, payload)
        val formattedMsg = AureliaVoiceResponseHandler.formatResponse(cleanAction, resp)

        return JSONObject().apply {
            put("ok", resp.success)
            put("status", resp.status)
            if (resp.errorCode != null) put("error_code", resp.errorCode)
            put("message", formattedMsg)
            if (resp.data != null) put("data", resp.data)
            if (!resp.success) put("error", formattedMsg)
        }
    }

    fun parseNaturalCommand(rawText: String): RouteResult {
        val normalized = normalizeBengaliNumerals(rawText.trim())
        if (normalized.isBlank()) {
            return RouteResult.NeedsClarification("আপনি AURELIA-তে কী কাজ করতে চান? যেমন: '৫০০ টাকা খাবার খরচ যোগ করো' বা 'মোট ব্যালেন্স দেখাও'।")
        }
        val lower = normalized.lowercase()

        // 1. Connection / App status
        if (lower.contains("connection status") || lower.contains("কানেকশন স্ট্যাটাস") || lower.contains("সংযোগ অবস্থা")) {
            return RouteResult.Ready("get_connection_status", JSONObject())
        }

        // 2. Total / Wallet Balance
        if (lower.contains("total balance") || lower.contains("মোট ব্যালেন্স") || lower.contains("সব ব্যালেন্স") || lower.contains("কত টাকা আছে")) {
            return RouteResult.Ready("get_total_balance", JSONObject())
        }
        if (lower.contains("wallets") || lower.contains("ওয়ালেট তালিকা") || lower.contains("ওয়ালেট")) {
            if (lower.contains("balance") || lower.contains("ব্যালেন্স")) {
                return RouteResult.Ready("get_wallet_balance", JSONObject())
            }
            return RouteResult.Ready("get_wallets", JSONObject())
        }

        // 3. Savings Goal & Deposit
        if (lower.contains("savings") || lower.contains("সেভিংস") || lower.contains("জমা") || lower.contains("গোল")) {
            if (lower.contains("progress") || lower.contains("অগ্রগতি") || lower.contains("দেখাও") || lower.contains("list")) {
                return RouteResult.Ready("get_savings_goals", JSONObject())
            }
            val amount = extractAmount(normalized)
            val goalTitle = extractGoalTitle(normalized)
            if (lower.contains("create") || lower.contains("তৈরি") || lower.contains("নতুন")) {
                if (goalTitle.isNullOrBlank()) {
                    return RouteResult.NeedsClarification("নতুন সেভিংস গোলের নাম কী হবে?")
                }
                if (amount == null || amount <= 0.0) {
                    return RouteResult.NeedsClarification("'$goalTitle' গোলের টার্গেট পরিমাণ কত হবে?")
                }
                return RouteResult.Ready(
                    "create_savings_goal",
                    JSONObject().put("title", goalTitle.take(60)).put("target_amount", amount)
                )
            }
            if (lower.contains("deposit") || lower.contains("জমা") || lower.contains("রাখো")) {
                if (amount == null || amount <= 0.0) {
                    return RouteResult.NeedsClarification("সেভিংস গোলে কত টাকা জমা করতে চান?")
                }
                if (goalTitle.isNullOrBlank()) {
                    return RouteResult.NeedsClarification("কোন সেভিংস গোলে $amount টাকা জমা করতে চান? গোলের নাম বলুন।")
                }
                return RouteResult.Ready(
                    "add_savings_deposit",
                    JSONObject()
                        .put("amount", amount)
                        .put("goal_title", goalTitle)
                        .put("note", normalized.take(120))
                )
            }
            return RouteResult.Ready("get_savings_goals", JSONObject())
        }

        // 4. Budget queries / creation
        if (lower.contains("budget") || lower.contains("বাজেট")) {
            if (lower.contains("warning") || lower.contains("সতর্ক")) {
                return RouteResult.Ready("get_budget_warnings", JSONObject())
            }
            if (lower.contains("create") || lower.contains("set") || lower.contains("তৈরি") || lower.contains("সেট")) {
                val amount = extractAmount(normalized)
                val cat = mapExpenseCategory(lower)
                if (amount == null || amount <= 0.0) {
                    return RouteResult.NeedsClarification("$cat ক্যাটাগরির মাসিক বাজেট কত টাকা নির্ধারণ করতে চান?")
                }
                return RouteResult.Ready(
                    "create_budget",
                    JSONObject().put("category", cat).put("monthly_limit", amount)
                )
            }
            return RouteResult.Ready("get_budgets", JSONObject())
        }

        // 5. Analytics / Monthly Summary
        if (lower.contains("monthly summary") || lower.contains("মাসিক হিসাব") || lower.contains("মাসের হিসাব") || lower.contains("financial summary")) {
            return RouteResult.Ready("get_monthly_summary", JSONObject())
        }
        if (lower.contains("transactions") || lower.contains("লেনদেন")) {
            return RouteResult.Ready("get_transactions", JSONObject())
        }

        // 6. Income
        if (lower.contains("income") || lower.contains("আয়") || lower.contains("আয়") || lower.contains("বেতন") || lower.contains("পাইছি") || lower.contains("পেয়েছি")) {
            val amount = extractAmount(normalized)
            if (amount == null || amount <= 0.0) {
                return RouteResult.NeedsClarification("কত টাকা আয় হয়েছে? অনুগ্রহ করে পরিমাণটি বলুন।")
            }
            val payload = JSONObject()
                .put("amount", amount)
                .put("currency", detectCurrency(lower))
                .put("category", mapIncomeCategory(lower))
                .put("note", normalized.take(120))
                .put("occurred_at_millis", System.currentTimeMillis())
            return RouteResult.Ready("add_income", payload)
        }

        // 7. Expense
        if (lower.contains("expense") || lower.contains("spent") || lower.contains("খরচ") || lower.contains("দিয়েছি") || lower.contains("দিয়েছি") || lower.contains("কিনেছি")) {
            val amount = extractAmount(normalized)
            if (amount == null || amount <= 0.0) {
                return RouteResult.NeedsClarification("কত টাকা খরচ হয়েছে? অনুগ্রহ করে পরিমাণটি বলুন।")
            }
            val payload = JSONObject()
                .put("amount", amount)
                .put("currency", detectCurrency(lower))
                .put("category", mapExpenseCategory(lower))
                .put("note", normalized.take(120))
                .put("occurred_at_millis", System.currentTimeMillis())
            return RouteResult.Ready("add_expense", payload)
        }

        return RouteResult.NeedsClarification("আপনার আর্থিক অনুরোধটি স্পষ্ট নয়। যেমন: '৫০০ টাকা খাবার খরচ যোগ করো' বা 'মোট ব্যালেন্স কত' বলুন।")
    }

    private fun validatePayloadForAction(action: String, args: JSONObject): String? {
        return when (action) {
            "add_expense", "add_income" -> {
                val amt = args.optDouble("amount", -1.0)
                if (amt <= 0.0) "খরচ বা আয়ের সঠিক পরিমাণ (০-এর বেশি) উল্লেখ করুন।" else null
            }
            "add_savings_deposit" -> {
                val amt = args.optDouble("amount", -1.0)
                val goalId = args.optString("goal_id", "")
                val goalTitle = args.optString("goal_title", "")
                when {
                    amt <= 0.0 -> "জমার সঠিক পরিমাণ উল্লেখ করুন।"
                    goalId.isBlank() && goalTitle.isBlank() -> "কোন সেভিংস গোলে জমা করবেন তা উল্লেখ করুন।"
                    else -> null
                }
            }
            "create_savings_goal" -> {
                val title = args.optString("title", "").trim()
                val target = args.optDouble("target_amount", -1.0)
                when {
                    title.isBlank() -> "সেভিংস গোলের নাম উল্লেখ করুন।"
                    target <= 0.0 -> "সেভিংস গোলের টার্গেট পরিমাণ উল্লেখ করুন।"
                    else -> null
                }
            }
            "create_budget", "update_budget" -> {
                val limit = args.optDouble("monthly_limit", -1.0)
                if (limit <= 0.0) "মাসিক বাজেটের সঠিক পরিমাণ উল্লেখ করুন।" else null
            }
            "update_transaction", "delete_transaction", "get_transaction_details" -> {
                if (args.optString("transaction_id", "").isBlank()) "লেনদেনের ID (transaction_id) উল্লেখ করুন।" else null
            }
            else -> null
        }
    }

    private fun buildNormalizedPayload(action: String, args: JSONObject): JSONObject {
        val payload = JSONObject()
        val keys = args.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "action") continue
            payload.put(k, args.get(k))
        }
        when (action) {
            "add_expense" -> {
                if (!payload.has("currency")) payload.put("currency", AureliaBridgeContract.DEFAULT_CURRENCY)
                val cat = payload.optString("category", "OTHER").uppercase()
                payload.put("category", if (cat in AureliaBridgeContract.EXPENSE_CATEGORIES) cat else "OTHER")
                if (!payload.has("occurred_at_millis")) payload.put("occurred_at_millis", System.currentTimeMillis())
            }
            "add_income" -> {
                if (!payload.has("currency")) payload.put("currency", AureliaBridgeContract.DEFAULT_CURRENCY)
                val cat = payload.optString("category", "OTHER").uppercase()
                payload.put("category", if (cat in AureliaBridgeContract.INCOME_CATEGORIES) cat else "OTHER")
                if (!payload.has("occurred_at_millis")) payload.put("occurred_at_millis", System.currentTimeMillis())
            }
            "create_budget", "update_budget" -> {
                val cat = payload.optString("category", "OTHER").uppercase()
                payload.put("category", if (cat in AureliaBridgeContract.EXPENSE_CATEGORIES) cat else "OTHER")
            }
        }
        return payload
    }

    companion object {
        fun normalizeBengaliNumerals(input: String): String {
            val sb = StringBuilder(input.length)
            for (ch in input) {
                sb.append(
                    when (ch) {
                        '০' -> '0'
                        '১' -> '1'
                        '২' -> '2'
                        '৩' -> '3'
                        '৪' -> '4'
                        '৫' -> '5'
                        '৬' -> '6'
                        '৭' -> '7'
                        '৮' -> '8'
                        '৯' -> '9'
                        else -> ch
                    }
                )
            }
            return sb.toString()
        }

        fun extractAmount(normalizedText: String): Double? {
            val match = Regex("""(\d+(?:\.\d+)?)""").find(normalizedText) ?: return null
            return match.groupValues[1].toDoubleOrNull()
        }

        fun detectCurrency(lowerText: String): String = when {
            lowerText.contains("usd") || lowerText.contains("dollar") || lowerText.contains("ডলার") || lowerText.contains("$") -> "USD"
            lowerText.contains("inr") || lowerText.contains("rupee") || lowerText.contains("রুপি") -> "INR"
            lowerText.contains("eur") || lowerText.contains("euro") || lowerText.contains("ইউরো") -> "EUR"
            lowerText.contains("gbp") || lowerText.contains("pound") || lowerText.contains("পাউন্ড") -> "GBP"
            else -> "BDT"
        }

        fun mapExpenseCategory(lowerText: String): String = when {
            lowerText.contains("food") || lowerText.contains("lunch") || lowerText.contains("dinner") ||
                lowerText.contains("খাবার") || lowerText.contains("নাস্তা") || lowerText.contains("ভাত") || lowerText.contains("চা") || lowerText.contains("বিরিয়ানি") -> "FOOD"
            lowerText.contains("transport") || lowerText.contains("uber") || lowerText.contains("bus") ||
                lowerText.contains("রিকশা") || lowerText.contains("গাড়ি") || lowerText.contains("গাড়িভাড়া") || lowerText.contains("ভাড়া") || lowerText.contains("ভাড়া") -> "TRANSPORT"
            lowerText.contains("shopping") || lowerText.contains("clothes") || lowerText.contains("কেনাকাটা") || lowerText.contains("শপিং") || lowerText.contains("জামা") -> "SHOPPING"
            lowerText.contains("bill") || lowerText.contains("rent") || lowerText.contains("electricity") || lowerText.contains("wifi") ||
                lowerText.contains("বিল") || lowerText.contains("বিদ্যুৎ") || lowerText.contains("গ্যাস") || lowerText.contains("ভাড়া") -> "BILLS"
            lowerText.contains("health") || lowerText.contains("doctor") || lowerText.contains("medicine") ||
                lowerText.contains("ডাক্তার") || lowerText.contains("ওষুধ") || lowerText.contains("চিকিৎসা") -> "HEALTH"
            lowerText.contains("entertainment") || lowerText.contains("movie") || lowerText.contains("game") ||
                lowerText.contains("সিনেমা") || lowerText.contains("বিনোদন") -> "ENTERTAINMENT"
            lowerText.contains("education") || lowerText.contains("book") || lowerText.contains("tuition") ||
                lowerText.contains("বই") || lowerText.contains("পড়াশোনা") || lowerText.contains("কোর্স") -> "EDUCATION"
            lowerText.contains("family") || lowerText.contains("পরিবার") || lowerText.contains("বাসা") -> "FAMILY"
            else -> "OTHER"
        }

        fun mapIncomeCategory(lowerText: String): String = when {
            lowerText.contains("salary") || lowerText.contains("বেতন") -> "SALARY"
            lowerText.contains("business") || lowerText.contains("ব্যবসা") -> "BUSINESS"
            lowerText.contains("freelance") || lowerText.contains("ফ্রিল্যান্স") -> "FREELANCE"
            lowerText.contains("investment") || lowerText.contains("বিনিয়োগ") || lowerText.contains("লাভ") -> "INVESTMENT"
            lowerText.contains("gift") || lowerText.contains("উপহার") || lowerText.contains("বোনাস") -> "GIFT"
            else -> "OTHER"
        }

        fun extractGoalTitle(normalizedText: String): String? {
            val quoted = Regex("""['"]([^'"]+)['"]""").find(normalizedText)
            if (quoted != null) return quoted.groupValues[1].trim()

            val forMatch = Regex("""(?:for|goal|নামে|গোলে)\s+([a-zA-Z\u0980-\u09FF0-9\s]{2,40})""", RegexOption.IGNORE_CASE)
                .find(normalizedText)
            if (forMatch != null) {
                val candidate = forMatch.groupValues[1]
                    .replace(Regex("""\d+(?:\.\d+)?"""), "")
                    .replace(Regex("""(?:taka|টাকা|bdt|create|deposit|জমা|রাখো|তৈরি)""", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (candidate.isNotBlank()) return candidate
            }
            return null
        }
    }
}
