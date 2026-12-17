<div align="center">

# 🌌 ANAS AI — বাংলা-প্রথম রিয়েল-টাইম ভয়েস সহকারী ও স্মার্ট অটোমেশন এজেন্ট

[![Build APK](https://github.com/Anasislam420/Hybrid-voice-assistant/actions/workflows/build.yml/badge.svg)](https://github.com/Anasislam420/Hybrid-voice-assistant/actions/workflows/build.yml)
![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--34)-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Coroutines%20%2B%20Flow-7F52FF?logo=kotlin&logoColor=white)
![Gemini Live](https://img.shields.io/badge/Gemini%20Live-Real--Time%20Audio-4285F4?logo=google&logoColor=white)

**কথা বলুন স্বাভাবিক বাংলায় — ফোন নিয়ন্ত্রণ, WhatsApp চ্যাট, কলিং এজেন্ট, ফিন্যান্স ম্যানেজমেন্ট ও পার্সোনালাইজড AI সঙ্গী এখন এক অ্যাপেই!**

[📥 সর্বশেষ APK ডাউনলোড করুন (Actions)](https://github.com/Anasislam420/Hybrid-voice-assistant/actions/workflows/build.yml) • [✨ মূল ফিচারসমূহ](#-মূল-ফিচারসমূহ) • [⚙️ সেটআপ গাইড](#️-দ্রুত-সেটআপ-গাইড) • [🏗️ আর্কিটেকচার](#️-আর্কিটেকচার)

</div>

---

## 🚀 কেন ব্যবহার করবেন ANAS AI?

সাধারণ চ্যাটবটের মতো শুধু প্রশ্নের উত্তর দেওয়ার জন্য নয় — **ANAS AI** তৈরি করা হয়েছে আপনার অ্যান্ড্রয়েড ফোনের **রিয়েল-টাইম বাংলা ভয়েস কমান্ডার এবং ব্যক্তিগত সঙ্গী** হিসেবে। Google-এর **Gemini Live (`BidiGenerateContent`)** WebSocket প্রযুক্তিতে ১৬ kHz ইনপুট ও ২৪ kHz আউটপুট অডিও স্ট্রিমিংয়ের মাধ্যমে এটি মানুষের মতো দ্রুত ও স্বাভাবিক সাড়া দেয়, মাঝপথে কথা থামানো (**Barge-in**) সমর্থন করে এবং ফোনের প্রায় সব কাজ নিজেই করতে পারে।

---

## ✨ মূল ফিচারসমূহ

### 🎙️ ১. রিয়েল-টাইম বাংলা ভয়েস ও ৭টি স্বতন্ত্র পার্সোনালিটি মোড
প্রতিটি মোডের রয়েছে আলাদা কণ্ঠ (`Kore`, `Aoede`, `Puck`, `Charon`), আলাদা আচরণ এবং **সম্পূর্ণ আলাদা (Mode-Scoped) SQLite চ্যাট হিস্ট্রি**:

| মোড | বিবরণ |
| :--- | :--- |
| 🤖 **সহকারী (Smart Assistant)** | দৈনন্দিন কাজ, তথ্য, ফোন কল ও অটোমেশনের জন্য স্পষ্টভাষী সহকারী। |
| ❤️ **রোমান্টিক (Girlfriend Mode)** | চলতি বাংলায় আবেগপূর্ণ, যত্নশীল ও প্রোঅ্যাক্টিভ সঙ্গী — সময় (`HH:mm`), অনুপস্থিতির সময়কাল ও আপনার পছন্দ-অপছন্দ মনে রেখে নিজেই কথা শুরু করে। |
| 🎵 **গান ও মিউজিক মোড** | সুর করে গান গেয়ে শোনায় অথবা `play_song` টুল দিয়ে YouTube / YT Music-এ সরাসরি গান চালু ও নিয়ন্ত্রণ করে। |
| ⚡ **JARVIS মোড (Root Pro)** | দ্রুত ও নির্ভুল সিস্টেম কমান্ডার — Accessibility ও Root টুল ব্যবহার করে ফোনের গভীর নিয়ন্ত্রণ। |
| 😄 **কমিক ও ধাঁধা মোড** | বাংলা ঐতিহ্যবাহী ও যৌক্তিক ধাঁধা, ১০টি ইন্টারঅ্যাক্টিভ গেম, কৌতুক এবং মন খারাপ থাকলে সংবেদনশীল সহানুভূতি। |
| 😊 **বন্ধুসুলভ ও 💼 পেশাদার মোড** | প্রয়োজন অনুযায়ী হালকা আড্ডা অথবা সংক্ষিপ্ত পেশাদার সহায়তা। |

> 🔒 **Strict Context Isolation & Global Memory:** এক মোডের চ্যাট ইতিহাস অন্য মোডে কখনোই মেশে না; তবে আপনার নাম, পছন্দ-অপছন্দ ও রুটিন **Global User Memory**-তে নিরাপদে সংরক্ষিত থাকে।

---

### 📱 ২. হ্যান্ডস-ফ্রি ডিভাইস অটোমেশন ও ঐচ্ছিক Root কন্ট্রোল
* **Accessibility অটোমেশন:** স্ক্রিন পড়া (`get_screen`), লেখা বা স্থানাঙ্ক দেখে ট্যাপ (`tap_text`, `tap_xy`), স্ক্রল, সোয়াইপ, টাইপিং, অ্যাপ ও লিংক খোলা, ব্রাউজার ট্যাব ও স্প্লিট-স্ক্রিন নিয়ন্ত্রণ (`control_tab`)।
* **সরাসরি কল ও মিডিয়া:** কন্টাক্টের নাম বা নাম্বার বললেই সরাসরি ফোন কল (`call_phone`) এবং ভলিউম/মিডিয়া নিয়ন্ত্রণ।
* **ঐচ্ছিক Root ইঞ্জিন (`su`):** রুটেড ফোনে Wi-Fi সংযোগ (`wifi_connect`), Wi-Fi/Bluetooth/Mobile Data/Airplane/GPS/Hotspot টগল (`set_toggle`), ব্রাইটনেস, হার্ডওয়্যার কী ইভেন্ট, অ্যাপ ফোর্স-স্টপ, ক্যাশ ক্লিন ও স্ক্রিনশট। *(ঝুঁকিপূর্ণ কাজের আগে ব্যবহারকারীর নিশ্চিতকরণ নেওয়া হয়।)*

---

### 💬 ৩. WhatsApp মাল্টি-টার্ন এজেন্ট ও ইমেইল ট্রায়াজ
* **৩-স্তরের WhatsApp অটোমেশন:** Notification Listener, Accessibility UI Observer এবং Root Fallback-এর সমন্বয়ে নির্দিষ্ট কন্টাক্টের সাথে ধারাবাহিক AI কথোপকথন পরিচালনা।
* **স্মার্ট ইমেইল ট্রায়াজ:** Gmail নোটিফিকেশন বিশ্লেষণ করে OTP/Security, মার্কেটিং ও গুরুত্বপূর্ণ কাজের ইমেইল আলাদা করা এবং ড্রাফট রিপ্লাই সাজানো।

---

### 📞 ৪. স্মার্ট কলিং এজেন্ট ও 💰 AURELIA Finance ব্রিজ
* **কলিং এজেন্ট:** WhatsApp, Messenger ও IMO কলের জন্য অডিও রাউটিং, ভয়েস অ্যাক্টিভিটি ডিটেকশন, কন্টাক্ট পারমিশন এবং সেফটি গার্ড।
* **AURELIA Finance (AIDL IPC):** AURELIA অ্যাপের সাথে সংযুক্ত হয়ে ভয়েস কমান্ডেই আয়-ব্যয় হিসাব, ওয়ালেট ব্যালেন্স, বাজেট ও সেভিংস গোল পরিচালনা।

---

### 🎨 ৫. ফিউচারিস্টিক ককপিট ও লাইভ অবতার UI
* **Holographic Earth**, **Quantum Orb**, **Voice Waveform**, **Video Avatar** এবং WebView-ভিত্তিক **Interactive Anime Companion**।
* অ্যাপ ব্যাকগ্রাউন্ডে থাকলে স্ক্রিনের ওপর **ভাসমান ম্যাস্কট** বর্তমান কাজ প্রদর্শন করে।

---

## 📥 ডাউনলোড ও ইনস্টলেশন (কোনো পিসি ছাড়াই!)

১. এই পেজের উপরে [**Actions**](https://github.com/Anasislam420/Hybrid-voice-assistant/actions/workflows/build.yml) ট্যাবে যান।  
২. সর্বশেষ সবুজ টিকচিহ্ন (✅) যুক্ত **"Build APK"** রানে ক্লিক করুন।  
৩. পেজের একদম নিচে **Artifacts** সেকশন থেকে **`ANAS-AI-debug-apk`** ডাউনলোড করে ZIP আনজিপ করুন।  
৪. প্রাপ্ত `.apk` ফাইলটি ফোনে ইনস্টল করুন।

---

## ⚙️ দ্রুত সেটআপ গাইড

1. **Gemini API Key যোগ করুন:**
   * [Google AI Studio](https://aistudio.google.com/) থেকে আপনার API Key সংগ্রহ করুন।
   * অ্যাপ → **সেটিংস** → Key ও মডেল আইডি (ডিফল্ট `gemini-2.5-flash-native-audio-preview-12-2025`) দিয়ে **"যাচাই ও সংরক্ষণ করুন"** চাপুন।
   * কী Android Keystore-সমর্থিত `EncryptedSharedPreferences`-এ সম্পূর্ণ এনক্রিপ্টেড অবস্থায় থাকে।
2. **অটোমেশন চালু করুন (ঐচ্ছিক):**
   * সেটিংস → **Accessibility সার্ভিস** থেকে **ANAS AI** চালু করুন। *(Android 13+ এ সাইডলোডেড অ্যাপে "Restricted setting" দেখালে App Info → ⋮ → Allow restricted settings দিন।)*
   * WhatsApp/ইমেইল অটোমেশনের জন্য **Notification Access** অনুমতি দিন।
3. **Root অনুমতি (শুধুমাত্র রুটেড ফোনের জন্য, ঐচ্ছিক):**
   * সেটিংস → **"Root পরীক্ষা করুন"** চেপে Superuser (Magisk/KernelSU) অনুমতি দিন।

---

## 🏗️ আর্কিটেকচার

```text
com.anas.ai
├── core/            AssistantEngine, ConversationRepository (Mode-Scoped SQLite),
│                    GlobalUserMemory, SystemPromptBuilder, SecureKeyStore, VoiceService
├── gemini/          GeminiLiveClient (WebSocket BidiGenerateContent), GeminiKeyValidator
├── audio/           AudioRecorder (16 kHz PCM), AudioPlayer (24 kHz PCM)
├── automation/      JarvisAccessibilityService, AutomationCoordinator, ToolDispatcher
├── root/            RootOperation (Type-safe su commands), RootCommandExecutor
├── messaging/       AnasNotificationListenerService, MessagingAutomationManager,
│   └── agent/       WhatsAppAutomationController (3-layer UI/Notification/Root sync)
├── calling/         CallingAgentManager, GeminiLiveCallEngine, CallAudioRouter
├── bridge/aurelia/  AIDL IPC Bridge (IAureliaBridge) & AureliaCommandRouter
├── proactive/       ProactiveAssistantManager & GirlfriendConversationEngine
├── comic/ & email/  ComicEntertainmentEngine, EmailAutomationManager
└── ui/              MainActivity, SettingsActivity, Orb/HolographicEarth/AnimeBridge
```

---

## 🛠️ লোকাল বিল্ড ও টেস্ট

```bash
# ইউনিট টেস্ট চালান (১৮৫টি টেস্ট)
./gradlew :app:testDebugUnitTest

# Debug APK তৈরি করুন
./gradlew :app:assembleDebug
```

---

<div align="center">
  <sub>তৈরি করেছেন <b>মোঃ গাজী আনাস (Md. Gazi Anas)</b> • Kotlin • Android • Gemini Live API</sub>
</div>
