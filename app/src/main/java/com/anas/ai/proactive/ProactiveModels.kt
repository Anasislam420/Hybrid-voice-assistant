package com.anas.ai.proactive

enum class ProactiveDeliveryMode {
    NOTIFICATION_ONLY,
    VOICE_ANNOUNCEMENT,
    NOTIFICATION_WITH_VOICE
}

enum class ProactiveCategory {
    WELLBEING,
    APP_BREAK,
    TASK_FOLLOWUP,
    PROJECT_CHECKIN,
    COMIC_ENTERTAINMENT,
    GIRLFRIEND_CONVERSATION
}

data class ProactiveEvent(
    val id: String,
    val timestamp: Long,
    val category: ProactiveCategory,
    val messageBn: String,
    val triggerReason: String,
    val deliveredVia: ProactiveDeliveryMode,
    val dismissed: Boolean = false
)

data class TriggerEvaluation(
    val shouldTrigger: Boolean,
    val reason: String,
    val category: ProactiveCategory? = null,
    val suggestedMessageBn: String? = null
)
