package com.anas.ai.automation

import org.json.JSONArray
import org.json.JSONObject

/** Gemini-কে জানানো ফাংশন ডিক্লারেশন (কল করা, গান বাজানো, ট্যাব কন্ট্রোল ও হাই-লেভেল রুট টুলসসহ)। */
object ToolDispatcher {

    private fun p(type: String, description: String) = JSONObject().put("type", type).put("description", description)

    private fun fn(name: String, description: String, props: Map<String, JSONObject> = emptyMap(), required: List<String> = emptyList()): JSONObject {
        val o = JSONObject().put("name", name).put("description", description)
        if (props.isNotEmpty()) {
            val pr = JSONObject()
            props.forEach { (k, v) -> pr.put(k, v) }
            val schema = JSONObject().put("type", "OBJECT").put("properties", pr)
            if (required.isNotEmpty()) schema.put("required", JSONArray(required))
            o.put("parameters", schema)
        }
        return o
    }

    val ROOT_TOOLS = setOf(
        "wifi_connect", "set_toggle", "set_brightness", "key_event", "force_stop_app",
        "root_info", "root_tap", "root_swipe", "root_type", "clear_app_cache",
        "take_screenshot", "power_control", "run_root_shell"
    )

    fun declarations(rootAvailable: Boolean): JSONArray {
        val arr = JSONArray()
            .put(fn("call_phone", "কাউকে সরাসরি ডিফল্ট ফোন কল করে। কন্টাক্টের নাম (name) বা মোবাইল নাম্বার (number) যেকোনো একটি দিলেই সরাসরি কল যাবে।",
                mapOf(
                    "name" to p("STRING", "কন্টাক্টের নাম (যেমন: আম্মু, বাবা, Rakib, Jahid)"),
                    "number" to p("STRING", "ফোন নাম্বার (যদি সরাসরি নাম্বার বলা হয়)")
                )))
            .put(fn("whatsapp_conversation", "WhatsApp-এ নির্দিষ্ট কন্টাক্টের সাথে ধারাবাহিক মাল্টি-টার্ন কথোপকথন শুরু, থামানো বা স্ট্যাটাস দেখা।",
                mapOf(
                    "action" to p("STRING", "start (কথোপকথন শুরু), stop (থামানো), অথবা status (বর্তমান অবস্থা)"),
                    "contact" to p("STRING", "কন্টাক্টের নাম বা ফোন নাম্বার (যেমন: আম্মু, রহিম, 017...)"),
                    "initial_message" to p("STRING", "প্রথম মেসেজ যা দিয়ে কথোপকথন শুরু করতে হবে (start এর ক্ষেত্রে)"),
                    "max_turns" to p("INTEGER", "সর্বোচ্চ কতটি AI রিপ্লাই দেবে (ডিফল্ট: 5)"),
                    "timeout_minutes" to p("INTEGER", "কত মিনিট নিষ্ক্রিয় থাকলে থামবে (ডিফল্ট: 10)")
                ), listOf("action")))
            .put(fn("run_phone_mission", "যেকোনো মাল্টি-স্টেপ ফোন/অ্যাপ কাজ (যেমন WhatsApp-এ গিয়ে মেসেজ পাঠানো, অ্যাপ খুলে সার্চ করে বাটন ট্যাপ করা) স্বয়ংক্রিয় Observe->Act->Verify লুপে সম্পন্ন করে সত্য ফলাফল দেয়।",
                mapOf(
                    "goal" to p("STRING", "কাজটির সম্পূর্ণ বিবরণ (যেমন: 'WhatsApp-এ রহিমকে লিখো আমি আসছি এবং Send করো')"),
                    "target_app" to p("STRING", "ঐচ্ছিক অ্যাপের নাম (যেমন: WhatsApp, YouTube, Settings)")
                ), listOf("goal")))
            .put(fn("look_at_screen", "বর্তমান স্ক্রিনের আসল স্ক্রিনশট/ছবি ভিশন দিয়ে দেখে বিশ্লেষণ করে (আইকন-ভিত্তিক বাটনের জন্য)।",
                mapOf("question" to p("STRING", "স্ক্রিনে কী দেখতে হবে")), listOf("question")))
            .put(fn("play_song", "যেকোনো গান ইউটিউব বা মিউজিক অ্যাপে সরাসরি সার্চ করে অটো-প্লে করে।",
                mapOf(
                    "query" to p("STRING", "গানের নাম বা শিল্পীর নাম"),
                    "platform" to p("STRING", "youtube অথবা ytmusic (ডিফল্ট youtube)")
                ), listOf("query")))
            .put(fn("control_tab", "ব্রাউজারের ট্যাব, রিসেন্ট অ্যাপ সুইচিং বা স্প্লিট-স্ক্রিন নিয়ন্ত্রণ করে।",
                mapOf(
                    "action" to p("STRING", "switch_last_app (আগের অ্যাপে যাওয়া), recents (ট্যাব/রিসেন্ট অ্যাপ তালিকা), next_tab, prev_tab, new_tab, close_tab, অথবা split_screen")
                ), listOf("action")))
            .put(fn("get_screen", "বর্তমান স্ক্রিনের দৃশ্যমান লেখা, বোতাম (#1, #2 ইনডেক্সসহ) ও তাদের center স্থানাঙ্ক পড়ে। প্রতিটি কাজের পর ফল যাচাইয়ে ব্যবহার করো।"))
            .put(fn("tap_index", "get_screen থেকে পাওয়া #N এলিমেন্ট ইনডেক্সে সরাসরি ট্যাপ করে (যেমন index=3)। লেখা অস্পষ্ট বা আইকন-ভিত্তিক বোতামে সবচেয়ে নির্ভরযোগ্য।",
                mapOf(
                    "index" to p("INTEGER", "এলিমেন্টের ১-ভিত্তিক ইনডেক্স নম্বর (যেমন 1, 2, 3)"),
                    "long_press" to p("BOOLEAN", "লং-প্রেস করতে চাইলে true (ডিফল্ট false)")
                ), listOf("index")))
            .put(fn("wait_for_screen_text", "কোনো অ্যাপ বা পেজ লোড হওয়া পর্যন্ত ডায়নামিকভাবে অপেক্ষা করে যতক্ষণ না নির্দিষ্ট লেখা স্ক্রিনে আসে।",
                mapOf(
                    "text" to p("STRING", "যে লেখাটি স্ক্রিনে আসার জন্য অপেক্ষা করতে হবে"),
                    "timeout_seconds" to p("NUMBER", "সর্বোচ্চ অপেক্ষার সময় সেকেন্ডে (১ থেকে ১৫, ডিফল্ট ৬)")
                ), listOf("text")))
            .put(fn("tap_text", "স্ক্রিনে দেখা লেখা/লেবেল বা '#N' ইনডেক্স অনুযায়ী ট্যাপ করে।", mapOf("text" to p("STRING", "বোতাম/লেখার লেবেল অথবা '#3'")), listOf("text")))
            .put(fn("long_press_text", "লেবেল অনুযায়ী লং-প্রেস করে।", mapOf("text" to p("STRING", "লেবেল")), listOf("text")))
            .put(fn("tap_xy", "স্ক্রিনের নির্দিষ্ট পিক্সেল স্থানাঙ্কে ট্যাপ করে (get_screen-এর center থেকে)। tap_text কাজ না করলে ব্যবহার করো।",
                mapOf("x" to p("INTEGER", "x"), "y" to p("INTEGER", "y")), listOf("x", "y")))
            .put(fn("scroll", "তালিকা/পেজ একবার স্ক্রল করে। টানা/বারবার স্ক্রল করতে চাইলে continuous_scroll ব্যবহার করো।", mapOf("direction" to p("STRING", "down (নিচে) অথবা up (উপরে)")), listOf("direction")))
            .put(fn("swipe", "একবার আঙুল টেনে সোয়াইপ করে। টানা/বারবার যেতে চাইলে continuous_scroll ব্যবহার করো।", mapOf("direction" to p("STRING", "আঙুল যেদিকে সরবে: up, down, left, right")), listOf("direction")))
            .put(fn("continuous_scroll", "ব্যবহারকারী থামতে না বলা পর্যন্ত (বা স্ক্রিনের শেষ পর্যন্ত না পৌঁছানো পর্যন্ত) টানা স্ক্রল বা সোয়াইপ চালায়। চলমান অবস্থায় গতি বা দিকও বদলানো যায়।",
                mapOf(
                    "action" to p("STRING", "start (টানা স্ক্রল শুরু বা দিক পরিবর্তন), stop (থামানো), set_speed (গতি বদলানো), faster (আরেকটু দ্রুত), slower (আরেকটু ধীরে), অথবা status (বর্তমান অবস্থা)"),
                    "direction" to p("STRING", "যেদিকে যেতে চাও: down (নিচের দিকে), up (উপরের দিকে), left (বাম দিকে), right (ডান দিকে)"),
                    "speed" to p("STRING", "গতি: slow (ধীরে), normal (স্বাভাবিক), fast (দ্রুত), অথবা faster/turbo (খুব দ্রুত)")
                ), listOf("action")))
            .put(fn("tap_send_button", "যেকোনো মেসেজিং অ্যাপে (WhatsApp, Messenger, Instagram, Telegram, IMO, SMS) মেসেজ লেখার পর সরাসরি Send/পাঠান বাটন খুঁজে ক্লিক করে (ACTION_CLICK → gesture ট্যাপ → প্রয়োজনে root_tap) এবং মেসেজটি আসলেই গিয়েছে কি না যাচাই করে।",
                mapOf(
                    "verify_text" to p("STRING", "ঐচ্ছিক: যে লেখাটি পাঠানো হচ্ছে (ইনপুট ঘর খালি হয়েছে বা চ্যাটে দেখা যাচ্ছে কি না যাচাই করার জন্য)")
                )))
            .put(fn("type_text", "বর্তমান ইনপুট ঘরে লেখে (ঘর না পেলে কয়েকবার অপেক্ষা করে)। submit=true হলে সেন্ড বাটন/Enter চেপে send_verified যাচাই করে ও না গেলে ম্যানুয়ালি gesture ট্যাপ করে পুনরায় চেষ্টা করে।",
                mapOf("text" to p("STRING", "যা লিখতে হবে"), "submit" to p("BOOLEAN", "লেখার পর Enter/Send চাপবে কি না")), listOf("text")))
            .put(fn("press_system", "সিস্টেম বোতাম।", mapOf("button" to p("STRING", "back, home, recents, notifications, অথবা quick_settings")), listOf("button")))
            .put(fn("open_app", "নাম দিয়ে অ্যাপ খোলে।", mapOf("name" to p("STRING", "অ্যাপের নাম")), listOf("name")))
            .put(fn("switch_persona", "অ্যাপের বর্তমান AI সঙ্গী/পারসোনা মোড পরিবর্তন করে অন্য চরিত্রকে ডাকে (যেমন আলিয়া, মারি, জার্ভিস, লিয়া বা বিরু)। ব্যবহারকারী অন্য কাউকে ডাকতে বা কথা বলতে বললে সাথে সাথেই এটি কল করবে।",
                mapOf(
                    "persona" to p("STRING", "টার্গেট মোড: assistant (আলিয়া), girlfriend (মারি), root_pro (জার্ভিস/JARVIS), comic (লিয়া), অথবা beru (বিরু)"),
                    "reason" to p("STRING", "পরিবর্তনের সংক্ষিপ্ত কারণ (ঐচ্ছিক)")
                ), listOf("persona")))
            .put(fn("open_url", "একটি http/https লিংক খোলে (যেমন ইউটিউব সার্চ: https://www.youtube.com/results?search_query=শব্দ)।",
                mapOf("url" to p("STRING", "সম্পূর্ণ লিংক")), listOf("url")))
            .put(fn("wait", "কিছুক্ষণ অপেক্ষা করে (পেজ লোডের জন্য)।", mapOf("seconds" to p("NUMBER", "০.৫ থেকে ৫ সেকেন্ড")), listOf("seconds")))
            .put(fn("set_volume", "মিডিয়া ভলিউম সেট করে।", mapOf("level" to p("INTEGER", "০ থেকে ১০০ শতাংশ")), listOf("level")))
            .put(fn("remember_note", "ব্যবহারকারীর গুরুত্বপূর্ণ তথ্য, পছন্দ, প্রজেক্ট বা ভবিষ্যতের কোনো পরিকল্পনা পরবর্তীতে স্মরণে রাখার জন্য সেভ করে রাখে।",
                mapOf(
                    "key" to p("STRING", "যে বিষয়ের ওপর তথ্য (যেমন: প্রিয় গান, পরীক্ষা, অফিসের প্রজেক্ট)"),
                    "value" to p("STRING", "সংরক্ষণযোগ্য বিস্তারিত তথ্য"),
                    "category" to p("STRING", "ক্যাটাগরি: INTEREST, PLAN, PREFERENCE, PROJECT, TOPIC, PERSONAL_INFO")
                ), listOf("key", "value")))
            .put(fn("recall_memory", "ব্যবহারকারীর কয়েক সপ্তাহ বা মাস আগের পুরনো স্মৃতি, পছন্দ, প্রজেক্ট বা কথোপকথনের তথ্য সিম্যান্টিক সার্চে খুঁজে বের করে।",
                mapOf(
                    "query" to p("STRING", "যে বিষয়ের স্মৃতি খুঁজতে হবে (যেমন: প্রিয় খাবার, অফিসের প্রজেক্ট, বন্ধুর নাম)"),
                    "limit" to p("INTEGER", "সর্বোচ্চ কয়টি স্মৃতি ফেরত দেবে (ডিফল্ট ৬)")
                ), listOf("query")))
            .put(fn("aurelia_finance", "AURELIA Finance অ্যাপের সাথে সংযুক্ত হয়ে খরচ/আয় যোগ, ওয়ালেট ব্যালেন্স দেখা, সেভিংস গোল/ডিপোজিট, বাজেট ও মাসিক হিসাব পরিচালনা করে।",
                mapOf(
                    "action" to p("STRING", "অ্যাকশন: add_expense, add_income, get_transactions, get_transaction_details, update_transaction, delete_transaction, get_wallets, get_wallet_balance, get_total_balance, get_wallet_details, get_savings_goals, create_savings_goal, add_savings_deposit, get_savings_progress, get_deposit_history, get_budgets, create_budget, update_budget, get_budget_status, get_budget_warnings, get_monthly_summary, get_yearly_summary, get_monthly_income, get_monthly_expense, get_financial_summary, get_connection_status, get_app_status, get_user_profile, get_sync_status, get_supported_actions, get_api_version"),
                    "amount" to p("NUMBER", "টাকার পরিমাণ (> 0)"),
                    "currency" to p("STRING", "মুদ্রা: BDT (ডিফল্ট), USD, INR, EUR, GBP"),
                    "category" to p("STRING", "Expense: FOOD, TRANSPORT, SHOPPING, BILLS, HEALTH, ENTERTAINMENT, EDUCATION, FAMILY, OTHER | Income: SALARY, BUSINESS, FREELANCE, INVESTMENT, GIFT, OTHER"),
                    "wallet_id" to p("STRING", "ঐচ্ছিক ওয়ালেট আইডি"),
                    "wallet_name" to p("STRING", "ঐচ্ছিক ওয়ালেটের নাম"),
                    "goal_id" to p("STRING", "সেভিংস গোল আইডি"),
                    "goal_title" to p("STRING", "সেভিংস গোলের নাম"),
                    "title" to p("STRING", "নতুন সেভিংস গোলের নাম (১-৬০ অক্ষর)"),
                    "target_amount" to p("NUMBER", "সেভিংস গোলের টার্গেট পরিমাণ (> 0)"),
                    "monthly_limit" to p("NUMBER", "মাসিক বাজেট সীমা (> 0)"),
                    "transaction_id" to p("STRING", "লেনদেনের আইডি"),
                    "note" to p("STRING", "ঐচ্ছিক নোট")
                ), listOf("action")))
            .put(fn("aurelia_voice_command", "স্বাভাবিক বাংলা বা ইংরেজি আর্থিক নির্দেশনা AURELIA Command Router-এর মাধ্যমে প্রক্রিয়া করে।",
                mapOf("command" to p("STRING", "ব্যবহারকারীর আর্থিক নির্দেশনা")), listOf("command")))

        if (rootAvailable) {
            arr.put(fn("wifi_connect", "Root দিয়ে সরাসরি Wi-Fi নেটওয়ার্কে সংযোগ করে।",
                mapOf("ssid" to p("STRING", "নেটওয়ার্কের নাম"), "security" to p("STRING", "open, wpa2 অথবা wpa3"), "password" to p("STRING", "পাসওয়ার্ড")), listOf("ssid")))
            arr.put(fn("set_toggle", "Wi-Fi, ব্লুটুথ, মোবাইল ডেটা, বিমান মোড, লোকেশন (GPS), বা হটস্পট চালু/বন্ধ করে।",
                mapOf("name" to p("STRING", "wifi, bluetooth, mobile_data, airplane, location, অথবা hotspot"), "enabled" to p("BOOLEAN", "চালু = true")), listOf("name", "enabled")))
            arr.put(fn("set_brightness", "স্ক্রিনের উজ্জ্বলতা (০–২৫৫) সেট করে।", mapOf("level" to p("INTEGER", "০–২৫৫")), listOf("level")))
            arr.put(fn("key_event", "ফোনের হার্ডওয়্যার/মিডিয়া কী চাপে।",
                mapOf("key" to p("STRING", "HOME, BACK, CALL, ENDCALL, ENTER, VOLUME_UP, VOLUME_DOWN, MEDIA_PLAY_PAUSE, MEDIA_NEXT, MEDIA_PREVIOUS, WAKEUP, SLEEP, APP_SWITCH, TAB, SPACE, DEL, MUTE, SCREENSHOT")), listOf("key")))
            arr.put(fn("force_stop_app", "একটি অ্যাপ জোর করে বন্ধ করে।", mapOf("package" to p("STRING", "প্যাকেজ নাম, যেমন com.google.android.youtube")), listOf("package")))
            arr.put(fn("clear_app_cache", "র‍্যাম ফ্রি করতে ও ক্যাশ পরিষ্কার করতে ব্যবহার করো। package='all' দিলে সব অ্যাপের ক্যাশ পরিষ্কার হয়।",
                mapOf("package" to p("STRING", "প্যাকেজ নাম অথবা all")), listOf("package")))
            arr.put(fn("root_tap", "Root দিয়ে সরাসরি (x, y) স্থানাঙ্কে ট্যাপ করে (গেম বা সুরক্ষিত অ্যাপে যেখানে সাধারণ ট্যাপ কাজ করে না)।",
                mapOf("x" to p("INTEGER", "x"), "y" to p("INTEGER", "y")), listOf("x", "y")))
            arr.put(fn("root_swipe", "Root দিয়ে সরাসরি সোয়াইপ করে।",
                mapOf("x1" to p("INTEGER", "x1"), "y1" to p("INTEGER", "y1"), "x2" to p("INTEGER", "x2"), "y2" to p("INTEGER", "y2"), "duration" to p("INTEGER", "সময় (মি.সে.)")), listOf("x1", "y1", "x2", "y2")))
            arr.put(fn("root_type", "Root দিয়ে সরাসরি কীবোর্ড ইনপুট দেয়।", mapOf("text" to p("STRING", "ইংরেজি/সংখ্যা টেক্সট")), listOf("text")))
            arr.put(fn("take_screenshot", "Root দিয়ে তাৎক্ষণিক স্ক্রিনশট নিয়ে গ্যালারিতে সেভ করে।"))
            arr.put(fn("power_control", "ফোন লক, রিবুট, রিকভারি মোড বা শাটডাউন করে।",
                mapOf("mode" to p("STRING", "lock, reboot, recovery, bootloader, অথবা shutdown")), listOf("mode")))
            arr.put(fn("run_root_shell", "হাই-লেভেল সিস্টেম কন্ট্রোলের জন্য সরাসরি অ্যান্ড্রয়েড রুট শেল কমান্ড (settings, cmd, svc, am, pm, wm, dumpsys, getprop, setprop, free, df) চালায়।",
                mapOf("command" to p("STRING", "রুট শেল কমান্ড")), listOf("command")))
            arr.put(fn("root_info", "ডিভাইসের বিস্তারিত তথ্য পড়ে।", mapOf("kind" to p("STRING", "battery, apps, অথবা perf (RAM/Storage)")), listOf("kind")))
        }
        return arr
    }
}
