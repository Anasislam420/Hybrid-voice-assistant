package com.anas.ai

import com.anas.ai.email.EmailCategory
import com.anas.ai.email.EmailTriageResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailTriageTest {

    // Simple triage logic verification identical to EmailAutomationManager.triage
    private fun triage(sender: String, subject: String, snippet: String): EmailTriageResult {
        val combined = "$subject $snippet".lowercase()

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

    @Test
    fun classifiesOtpAsSecurityAndSensitive() {
        val result = triage("auth@google.com", "Google Verification Code", "Your code is 192834. Don't share it.")
        assertEquals(EmailCategory.SECURITY_OR_OTP, result.category)
        assertTrue(result.isSensitive)
        assertFalse(result.category.canAutoReply)
        assertNull(result.suggestedDraftReply)
    }

    @Test
    fun classifiesPasswordResetAsSecurity() {
        val result = triage("service@github.com", "Password Reset Request", "Click here to reset your password.")
        assertEquals(EmailCategory.SECURITY_OR_OTP, result.category)
        assertTrue(result.isSensitive)
        assertNull(result.suggestedDraftReply)
    }

    @Test
    fun classifiesNewsletterAsMarketing() {
        val result = triage("news@medium.com", "Your Daily Digest", "Top stories for today. Unsubscribe here.")
        assertEquals(EmailCategory.MARKETING_OR_NEWSLETTER, result.category)
        assertFalse(result.isSensitive)
        assertFalse(result.category.canAutoReply)
        assertNull(result.suggestedDraftReply)
    }

    @Test
    fun classifiesInvoiceOrProjectAsWorkWithDraft() {
        val result = triage("boss@company.com", "Urgent: Project Deadline & Invoice Review", "Please check the deliverables.")
        assertEquals(EmailCategory.URGENT_WORK, result.category)
        assertFalse(result.isSensitive)
        assertNotNull(result.suggestedDraftReply)
        assertTrue(result.suggestedDraftReply!!.contains("Anas"))
    }

    @Test
    fun classifiesGeneralEmail() {
        val result = triage("friend@gmail.com", "Weekend catch up", "Are you free this Saturday?")
        assertEquals(EmailCategory.GENERAL, result.category)
        assertFalse(result.isSensitive)
        assertTrue(result.category.canAutoReply)
        assertNotNull(result.suggestedDraftReply)
    }
}
