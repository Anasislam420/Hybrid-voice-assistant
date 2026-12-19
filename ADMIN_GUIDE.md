# 🛡️ ANAS AI — Firebase কনসোল ও অ্যাডমিন প্যানেল সেটআপ গাইড (`ADMIN_GUIDE.md`)

এই ডকুমেন্টে **ANAS AI (`com.anas.ai`)** অ্যাপের Firebase ইন্টিগ্রেশন, অ্যাডমিন ওয়েব প্যানেল (`/admin`), এবং `firestore.rules` চালু ও যাচাই করার প্রতিটি ধাপ দেওয়া হয়েছে।

---

## ১. Google Sign-In ও `google-services.json` আপডেট (অত্যন্ত জরুরি)

প্রাথমিক `google-services.json`-এ `oauth_client` তালিকা খালি (`[]`) থাকে যদি Google Sign-In ও SHA-1 আগে থেকে যুক্ত না থাকে। Credential Manager দিয়ে Google Sign-In কাজ করার জন্য:

1. **Firebase Console** (`anas-ai-7a9ae`) → **Authentication** → **Sign-in method** → **Add new provider** → **Google** চালু (**Enable**) করে Support email দিন এবং **Save** করুন।
2. **Project Settings (⚙️)** → **Your apps** → Android app (`com.anas.ai`) → **Add fingerprint**-এ গিয়ে আমাদের স্থায়ী সাইনিং কী-এর ফিঙ্গারপ্রিন্ট দুটি যোগ করুন:
   - **SHA-1:** `98:AD:67:ED:3D:92:46:0B:3C:4D:2D:16:84:3C:18:F0:4C:63:88:43`
   - **SHA-256:** `10:3F:6E:62:F0:B5:7A:B8:4D:26:A4:88:0B:DD:9E:D9:3A:9E:B1:52:A8:F6:A3:F2:EB:66:13:4A:6E:7A:C4:59`
3. এরপর নতুন **`google-services.json`** ডাউনলোড করুন (এবার ভেতরে `"oauth_client"` ও `"client_type": 3` ওয়েব ক্লায়েন্ট আইডি থাকবে) → Base64-এ রূপান্তর করে GitHub Repository Secret **`GOOGLE_SERVICES_JSON`**-এ আপডেট করুন।

---

## ২. Firestore ডাটাবেস তৈরি ও `firestore.rules` পাবলিশ

1. Firebase Console → **Build → Firestore Database** → **Create database** (Standard/Native mode, পছন্দমতো লোকেশন, যেমন `asia-south1` বা `us-central1`)।
2. প্রজেক্টের [firestore.rules](firestore.rules) ফাইলে `"ADMIN_EMAIL"` লেখা জায়গাটি আপনার আসল অ্যাডমিন Gmail দিয়ে বদলান:
   ```text
   && request.auth.token.email == "your-admin-email@gmail.com"
   ```
3. Firebase Console → **Firestore Database → Rules** ট্যাবে পুরো রুলসটি পেস্ট করে **Publish** করুন *(অথবা `firebase deploy --only firestore:rules` চালান)*।

### `firestore.rules` টেস্ট কেস তালিকা (Rules Playground / Emulator)

| # | পাথ / অপারেশন | পরিচয় / কন্ডিশন | প্রত্যাশিত ফল |
| :---: | :--- | :--- | :---: |
| ১ | `users/{uid}` (`get`, `create`, `update`, `delete`) | নিজ UID (`request.auth.uid == uid`), `blocked: false` on create, `createdAt` অপরিবর্তিত | ✅ **Allow** |
| ২ | `users/{uid}` (`create`) | নিজ UID, কিন্তু `blocked: true` বা `blockedReason` সেট করার চেষ্টা | ❌ **Deny** |
| ৩ | `users/{uid}` (`update`) | নিজ UID, কিন্তু `blocked`, `blockedReason`, `blockedAt`, বা `createdAt` পরিবর্তন | ❌ **Deny** |
| ৪ | `users/{uid}` (`create`/`update`) | অতিরিক্ত ফিল্ড (`isAdmin: true`) বা ভুল ডেটা টাইপ (`versionCode: "46"`) | ❌ **Deny** |
| ৫ | `users/{otherUid}` (`get`, `write`) বা `users` (`list`) | সাধারণ সাইন-ইন ইউজার অন্যের ডকুমেন্ট বা পুরো তালিকা পড়ার চেষ্টা | ❌ **Deny** |
| ৬ | `config/app` (`get`) | যেকোনো সাইন-ইন ইউজার | ✅ **Allow** |
| ৭ | `config/app` (`create`, `update`, `delete`) বা `config` (`list`) | সাধারণ ইউজার (অ্যাডমিন নয়) বা লগআউট অবস্থা | ❌ **Deny** |
| ৮ | `users` (`list`, `get`, `write`) এবং `config/app` (`read`, `write`) | ভেরিফায়েড অ্যাডমিন (`email == ADMIN_EMAIL && email_verified == true`) | ✅ **Allow** |
| ৯ | `users` / `config/app` অ্যাডমিন অ্যাক্সেস | ইমেইল মিললেও `email_verified == false` | ❌ **Deny** |
| ১০ | যেকোনো অজানা কালেকশন (`admin/logs`, `users/{uid}/private/x`) | ইউজার বা অ্যাডমিন যে কেউ | ❌ **Deny** |

---

## ৩. `config/app` প্রথম ডকুমেন্ট তৈরি (ফিল্ডের নাম ও ডেটা টাইপ)

Firebase Console → **Firestore Database → Data → Start collection**:
- **Collection ID:** `config`
- **Document ID:** `app`

নিচের ঠিক এই ৬টি ফিল্ড ও টাইপ দিয়ে ডকুমেন্টটি তৈরি করুন:

| Field Name | Type | প্রারম্ভিক মান (Initial Value) | কাজ |
| :--- | :--- | :--- | :--- |
| `appEnabled` | `boolean` | `true` | `false` করলে সব ইউজারের অ্যাপ বন্ধ হয়ে যাবে (গ্লোবাল কিল-সুইচ) |
| `minVersionCode` | `number` | `0` (বা বর্তমান `versionCode`) | এর চেয়ে কম `versionCode` হলে জোর আপডেট স্ক্রিন দেখাবে |
| `maintenanceMessage` | `string` | `""` | অ্যাপ বন্ধ বা আপডেট স্ক্রিনে দেখানো বার্তা |
| `updateUrl` | `string` | `https://github.com/rakibffgamer300-hub/ANAS-AI/releases/latest` | আপডেট বাটনে চাপলে যে লিংক খুলবে |
| `announcement` | `string` | `""` | চালু অ্যাপে দেখানোর ঐচ্ছিক ঘোষণা |
| `signInRequired` | `boolean` | `true` | `true` থাকলে Google সাইন-ইন বাধ্যতামূলক |

---

## ৪. অ্যাডমিন ওয়েব প্যানেল (`/admin`) কনফিগার ও ডিপ্লয়

1. Firebase Console → **Project Settings (⚙️)** → **Your apps** → **Add app** → **Web (`</>`)** নির্বাচন করে একটি Web App নিবন্ধন করুন (নিরাপদ নাম যেমন `ANAS Admin Web`)।
2. সেখান থেকে পাওয়া `apiKey` ও `appId` নিয়ে [admin/index.html](admin/index.html)-এর `<script type="module">` অংশে `firebaseConfig`-এ বসান এবং `const ADMIN_EMAIL = "ADMIN_EMAIL";`-এ আপনার আসল অ্যাডমিন Gmail বসান।

### ডিপ্লয়ের ২টি বিকল্প

#### বিকল্প ক: GitHub Pages (যদি রিপো পাবলিক হয় বা GitHub Pro/Pages চালু থাকে)
1. `.github/workflows/deploy-admin.yml` ওয়ার্কফ্লোটি `main` ব্রাঞ্চে গেলে `admin/` ফোল্ডার ডিপ্লয় করবে।
2. GitHub Repo → **Settings → Pages → Source** হিসেবে **GitHub Actions** নির্বাচন করুন।
3. ডিপ্লয়ের পর URL হবে: `https://<github-username>.github.io/<repo-name>/`

#### বিকল্প খ: Firebase Hosting (রিপো প্রাইভেট হলে ও GitHub Pages না থাকলে — সবচেয়ে নির্ভরযোগ্য!)
এই প্রজেক্টে ইতিমধ্যেই [firebase.json](firebase.json) প্রস্তুত আছে (`"public": "admin"`):
```bash
npm install -g firebase-tools
firebase login
firebase use anas-ai-7a9ae
firebase deploy --only hosting,firestore:rules
```
ডিপ্লয় শেষে আপনার ডোমেইন হবে: `https://anas-ai-7a9ae.web.app` এবং `https://anas-ai-7a9ae.firebaseapp.com`।

### Firebase Authorized Domains-এ কী কী বসাবেন?
Firebase Console → **Authentication → Settings → Authorized domains → Add domain**-এ আপনার ডিপ্লয় অনুযায়ী ডোমেইনগুলো যোগ করুন *(**গুরুত্বপূর্ণ:** কখনোই `https://` বা পোর্ট নাম্বার দেবেন না)*:
- GitHub Pages ব্যবহার করলে: `anasislam420.github.io` (অথবা আপনার GitHub ইউজারনেম `.github.io`)
- Firebase Hosting ব্যবহার করলে: `anas-ai-7a9ae.web.app` এবং `anas-ai-7a9ae.firebaseapp.com` (ডিফল্ট থাকে)
- লোকাল পরীক্ষার জন্য: `localhost`

---

## ৫. নিজের অ্যাকাউন্টে অ্যাডমিন লগইন যাচাই

1. ডিপ্লয় করা অ্যাডমিন প্যানেল URL মোবাইলে বা ব্রাউজারে খুলুন।
2. **"Google দিয়ে অ্যাডমিন লগইন"** চেপে আপনার `ADMIN_EMAIL` (ভেরিফায়েড Gmail) দিয়ে লগইন করুন।
3. নিশ্চিত করুন ড্যাশবোর্ডে মোট ইউজার, ২৪ ঘণ্টা/৭ দিন/৩০ দিন সক্রিয় সংখ্যা, ভার্সন তালিকা এবং `config/app` এডিটর ঠিকমতো লোড হচ্ছে।
4. অন্য কোনো সাধারণ Gmail দিয়ে লগইন করার চেষ্টা করলে `"অনুমোদিত অ্যাডমিন অ্যাকাউন্ট নয়"` দেখিয়ে অটো সাইন-আউট হচ্ছে কি না যাচাই করুন।

---

## ৬. App Check (Play Integrity) এনফোর্স করার নিয়ম

অ্যাপে ইতিমধ্যেই `PlayIntegrityAppCheckProviderFactory` (রিলিজ) এবং `DebugAppCheckProviderFactory` (ডিবাগ) যুক্ত করা আছে (শুরুতে মনিটর মোড):
1. Firebase Console → **Build → App Check** → **Apps** ট্যাবে `com.anas.ai` নির্বাচন করুন → **Play Integrity** রেজিস্টার করে উপরের **SHA-256** (`10:3F:6E:...`) দিন। *(ডিবাগে টেস্টের জন্য Logcat থেকে debug token নিয়ে Manage debug tokens-এ যোগ করতে পারেন।)*
2. কিছুদিন **Monitor** মোডে রেখে App Check Metrics-এ সব রিকোয়েস্ট **Verified** দেখাচ্ছে কি না দেখুন। *(মনে রাখবেন: সরাসরি সাইডলোড করা বা Play Store-এর বাইরের ডিবাগ APK-তে Play Integrity পাস নাও করতে পারে; তাই সরাসরি Play Store/Internal Testing ছাড়া **Enforce** চালু করলে সাইডলোডেড ইউজারদের Firestore রিকোয়েস্ট আটকে যেতে পারে।)*
3. সম্পূর্ণ নিশ্চিত হয়ে **Cloud Firestore** ও **Authentication**-এর পাশে **Enforce** চালু করুন।
