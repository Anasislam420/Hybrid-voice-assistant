package com.anas.ai.calling.core

enum class SupportedCallingApp(
    val id: String,
    val displayName: String,
    val packages: Set<String>
) {
    WHATSAPP("whatsapp", "WhatsApp", setOf("com.whatsapp", "com.whatsapp.w4b")),
    MESSENGER("messenger", "Facebook Messenger", setOf("com.facebook.orca", "com.facebook.mlite")),
    IMO("imo", "IMO", setOf("com.imo.android.imoim", "com.imo.android.imoimbeta", "com.imo.android.imoimhd"));

    companion object {
        fun fromPackage(packageName: String?): SupportedCallingApp? {
            if (packageName.isNullOrBlank()) return null
            return entries.firstOrNull { packageName in it.packages }
        }
    }
}

enum class ContactPermissionState {
    UNKNOWN,
    APPROVED,
    BLOCKED,
    TEMPORARY_APPROVED
}

enum class CallingStatusLabel(val labelEn: String, val labelBn: String) {
    READY("Ready", "প্রস্তুত"),
    PERMISSION_REQUIRED("Permission Required", "অনুমতি প্রয়োজন"),
    DETECTION_AVAILABLE("Detection Available", "কল শনাক্তকরণ সক্রিয়"),
    AUDIO_TEST_REQUIRED("Audio Test Required", "অডিও পরীক্ষা প্রয়োজন"),
    AUDIO_INPUT_WORKING("Audio Input Working", "মাইক্রোফোন ইনপুট সচল"),
    AUDIO_OUTPUT_WORKING("Audio Output Working", "স্পিকার আউটপুট সচল"),
    FULL_DUPLEX_TEST_PASSED("Full Duplex Test Passed", "ফুল-ডুপ্লেক্স টেস্ট সফল"),
    UNSUPPORTED("Unsupported", "সমর্থিত নয়"),
    FAILED("Failed", "ব্যর্থ")
}

data class CallTask(
    val sessionId: String,
    val app: SupportedCallingApp,
    val packageName: String,
    val contactKey: String,
    val contactDisplayName: String?,
    val isContactReliable: Boolean,
    val ownerPurposeInstruction: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)
