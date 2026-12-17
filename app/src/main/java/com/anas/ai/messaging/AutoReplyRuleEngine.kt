package com.anas.ai.messaging

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class AutoReplyRuleEngine(
    private val prefs: AutomationPreferencesProvider
) {

    // (packageName:conversationId) -> lastReplyTimestamp
    private val conversationLastReplyMap = ConcurrentHashMap<String, Long>()

    // (packageName:conversationId) -> lastIntroSentTimestamp
    private val conversationIntroSentMap = ConcurrentHashMap<String, Long>()

    // hash -> timestamp
    private val duplicateFingerprints = ConcurrentHashMap<String, Long>()

    // Sensitive keyword patterns
    private val sensitivePatterns = listOf(
        Regex("""(?i)\b(otp|one[-\s]?time[-\s]?password|verification\s*code|pin\s*code)\b"""),
        Regex("""(?i)\b(bank|account\s*number|credit\s*card|debit\s*card|cvv|expiry)\b"""),
        Regex("""(?i)\b(password|passcode|secret\s*key|auth\s*token|reset\s*password)\b"""),
        Regex("""(?i)\b(bKash|Nagad|Rocket|Upay)\s*(PIN|পাসওয়ার্ড|কোড|টাকা)\b"""),
        Regex("""(?i)\b(security\s*alert|suspicious\s*login|unrecognized\s*device)\b"""),
        Regex("""(?i)\b(payment\s*due|invoice|statement|transaction\s*id)\b"""),
        Regex("""(?i)\b(unsubscribe|bulk\s*mail|newsletter)\b""")
    )

    sealed interface EvaluationResult {
        data object Proceed : EvaluationResult
        data class Skipped(val status: EventStatus, val reason: String) : EvaluationResult
    }

    fun evaluate(message: DetectedMessage, isIntroductory: Boolean = false): EvaluationResult {
        // Master switch
        if (!prefs.isAutomationEnabled) {
            return EvaluationResult.Skipped(EventStatus.SKIPPED_DISABLED, "Messaging automation is disabled in settings")
        }

        // Per-app switch
        if (!prefs.isAppEnabled(message.packageName)) {
            return EvaluationResult.Skipped(EventStatus.SKIPPED_DISABLED, "App ${message.packageName} is disabled in settings")
        }

        // Self-sent messages
        if (message.isOutgoing) {
            return EvaluationResult.Skipped(EventStatus.SKIPPED_SELF, "Message is from device owner / outgoing")
        }

        // Sensitive content check
        if (isSensitive(message.messageText)) {
            return EvaluationResult.Skipped(EventStatus.SKIPPED_SENSITIVE, "Contains sensitive financial, OTP, or credential keywords")
        }

        val convKey = "${message.packageName}:${message.conversationId}"
        val now = System.currentTimeMillis()

        // Deduplication check (within 60 seconds)
        val fingerprint = computeFingerprint(message.packageName, message.conversationId, message.messageText)
        val lastSeen = duplicateFingerprints[fingerprint]
        if (lastSeen != null && (now - lastSeen) < 60_000L) {
            return EvaluationResult.Skipped(EventStatus.SKIPPED_DUPLICATE, "Duplicate message received within 60s")
        }
        duplicateFingerprints[fingerprint] = now
        cleanOldFingerprints(now)

        if (isIntroductory) {
            // Introductory message check: send only once per session
            val sessionMillis = prefs.sessionPeriodHours * 3600_000L
            val lastIntro = conversationIntroSentMap[convKey]
            if (lastIntro != null && (now - lastIntro) < sessionMillis) {
                return EvaluationResult.Skipped(
                    EventStatus.SKIPPED_COOLDOWN,
                    "Introductory message already sent to this conversation in current session period"
                )
            }
        } else {
            // General auto-reply cooldown
            val cooldownMillis = prefs.cooldownMinutes * 60_000L
            val lastReply = conversationLastReplyMap[convKey]
            if (lastReply != null && (now - lastReply) < cooldownMillis) {
                return EvaluationResult.Skipped(
                    EventStatus.SKIPPED_COOLDOWN,
                    "Conversation in cooldown period (${prefs.cooldownMinutes}m)"
                )
            }
        }

        return EvaluationResult.Proceed
    }

    fun recordReplySent(packageName: String, conversationId: String, isIntroductory: Boolean) {
        val convKey = "$packageName:$conversationId"
        val now = System.currentTimeMillis()
        conversationLastReplyMap[convKey] = now
        if (isIntroductory) {
            conversationIntroSentMap[convKey] = now
        }
    }

    fun isSensitive(text: String): Boolean {
        if (text.isBlank()) return false
        return sensitivePatterns.any { it.containsMatchIn(text) }
    }

    fun computeFingerprint(packageName: String, conversationId: String, text: String): String {
        val raw = "$packageName|$conversationId|${text.trim()}"
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun cleanOldFingerprints(now: Long) {
        if (duplicateFingerprints.size > 200) {
            val it = duplicateFingerprints.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (now - entry.value > 120_000L) {
                    it.remove()
                }
            }
        }
    }

    fun clearHistory() {
        conversationLastReplyMap.clear()
        conversationIntroSentMap.clear()
        duplicateFingerprints.clear()
    }
}
