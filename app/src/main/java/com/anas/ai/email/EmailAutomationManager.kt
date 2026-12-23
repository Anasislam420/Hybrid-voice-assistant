package com.anas.ai.email

import android.content.Context
import android.util.Log
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.messaging.AIReplyGenerator
import com.anas.ai.messaging.AutomationEventLogger
import com.anas.ai.messaging.EventStatus
import okhttp3.OkHttpClient

class EmailAutomationManager(
    private val context: Context,
    private val http: OkHttpClient,
    private val keyStore: SecureKeyStore,
    private val logger: AutomationEventLogger
) {

    companion object {
        private const val TAG = "EmailAutomationManager"

        // Provider connection state
        const val PROVIDER_STATUS_NOT_CONFIGURED = "সংযুক্ত নয় (OAuth2 ক্লায়েন্ট আইডি প্রয়োজন)"
    }

    private val aiGenerator = AIReplyGenerator(http, keyStore) {
        com.anas.ai.core.GlobalUserMemory.readUserNameSafely(context)
    }

    val providerStatus: String get() = PROVIDER_STATUS_NOT_CONFIGURED

    /**
     * Triages an incoming email given its sender, subject, and snippet/body.
     */
    fun triage(sender: String, subject: String, snippet: String): EmailTriageResult {
        val combined = "$subject $snippet".lowercase()

        // 1. Security / OTP Detection
        val isOtpOrSecurity = combined.contains("otp") ||
            combined.contains("verification code") ||
            combined.contains("security alert") ||
            combined.contains("password reset") ||
            combined.contains("login attempt") ||
            combined.contains("two-factor") ||
            combined.contains("2fa") ||
            combined.contains("pin code") ||
            combined.contains("security code")

        if (isOtpOrSecurity) {
            return EmailTriageResult(
                category = EmailCategory.SECURITY_OR_OTP,
                sender = sender,
                subject = subject,
                snippet = snippet,
                isSensitive = true,
                recommendedAction = "Do NOT reply. Security notification only.",
                suggestedDraftReply = null
            )
        }

        // 2. Marketing / Newsletters
        val isMarketing = combined.contains("unsubscribe") ||
            combined.contains("newsletter") ||
            combined.contains("promotional") ||
            combined.contains("discount") ||
            combined.contains("offer ends") ||
            combined.contains("deal of the day") ||
            sender.lowercase().contains("no-reply") ||
            sender.lowercase().contains("noreply")

        if (isMarketing) {
            return EmailTriageResult(
                category = EmailCategory.MARKETING_OR_NEWSLETTER,
                sender = sender,
                subject = subject,
                snippet = snippet,
                isSensitive = false,
                recommendedAction = "Archive or ignore marketing newsletter.",
                suggestedDraftReply = null
            )
        }

        // 3. Urgent / Work
        val isUrgentWork = combined.contains("urgent") ||
            combined.contains("asap") ||
            combined.contains("invoice") ||
            combined.contains("project") ||
            combined.contains("meeting") ||
            combined.contains("contract") ||
            combined.contains("deadline") ||
            combined.contains("client")

        if (isUrgentWork) {
            val draft = "Dear Sender,\n\nThank you for reaching out regarding \"$subject\". " +
                "I have received your message and will review it promptly.\n\nBest regards,\nAnas"
            return EmailTriageResult(
                category = EmailCategory.URGENT_WORK,
                sender = sender,
                subject = subject,
                snippet = snippet,
                isSensitive = false,
                recommendedAction = "Flag for priority owner review. Suggested acknowledgement draft available.",
                suggestedDraftReply = draft
            )
        }

        // 4. Personal / General
        val draft = "Hello,\n\nThanks for your email regarding \"$subject\". " +
            "I will get back to you as soon as possible.\n\nBest regards,\nAnas"
        return EmailTriageResult(
            category = EmailCategory.GENERAL,
            sender = sender,
            subject = subject,
            snippet = snippet,
            isSensitive = false,
            recommendedAction = "Review and optionally reply using suggested draft.",
            suggestedDraftReply = draft
        )
    }

    /**
     * Process an email notification from Gmail app (com.google.android.gm).
     */
    fun triageFromNotification(sender: String, subject: String, snippet: String) {
        val result = triage(sender, subject, snippet)
        Log.i(TAG, "Triaged email from $sender: category=${result.category}, sensitive=${result.isSensitive}")

        logger.log(
            packageName = "com.google.android.gm",
            sender = sender,
            summary = "Email Triaged: [${result.category.name}] $subject",
            status = if (result.isSensitive) EventStatus.SKIPPED_SENSITIVE else EventStatus.SUGGESTION_GENERATED,
            details = "Action: ${result.recommendedAction}. Draft: ${result.suggestedDraftReply ?: "None"}"
        )
    }
}
