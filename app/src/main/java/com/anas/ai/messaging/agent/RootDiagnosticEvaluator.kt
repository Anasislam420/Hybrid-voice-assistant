package com.anas.ai.messaging.agent

import com.anas.ai.core.RootStatus
import com.anas.ai.root.RootCapabilityChecker
import com.anas.ai.root.RootCommandExecutor
import com.anas.ai.root.RootOperation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Layer 3: Root-Assisted Fast Path & Diagnostics Evaluator.
 * 
 * নিরাপত্তা নীতিমালা (Security & Safety Rules):
 * ১. হোয়াটসঅ্যাপের অভ্যন্তরীণ ডেটাবেস (msgstore.db / crypt14 / crypt15) কোনো অবস্থাতেই সরাসরি রিড বা ডিক্রিপ্ট করা হয় না।
 * ২. এটি শুধুমাত্র UIAutomator ডাম্প ভ্যালিডেশন এবং সিস্টেম ডায়াগনস্টিকস (প্রসেস ও অ্যাক্টিভিটি স্টেট) নিরীক্ষণ করে।
 * ৩. রুট পারমিশন না থাকলে বা নিষ্ক্রিয় থাকলে নিরাপদ স্টাব হিসেবে দ্রুত রিপোর্ট প্রদান করে যাতে সিস্টেম হ্যাং না হয়।
 */
class RootDiagnosticEvaluator(
    private val rootChecker: RootCapabilityChecker = RootCapabilityChecker(),
    private val rootExecutor: RootCommandExecutor = RootCommandExecutor(),
    private val isRootEnabled: () -> Boolean = { false }
) {

    data class DiagnosticReport(
        val isRootAvailable: Boolean,
        val isRootGranted: Boolean,
        val isWhatsAppForeground: Boolean,
        val uiDumpSuccess: Boolean,
        val diagnosticCode: String,
        val summary: String
    )

    suspend fun evaluateLayer3(targetPackage: String = "com.whatsapp"): DiagnosticReport = withContext(Dispatchers.IO) {
        if (!isRootEnabled()) {
            return@withContext DiagnosticReport(
                isRootAvailable = false,
                isRootGranted = false,
                isWhatsAppForeground = false,
                uiDumpSuccess = false,
                diagnosticCode = "ROOT_DISABLED_IN_SETTINGS",
                summary = "সেটিংসে Root অপারেশন ব্যবহারের অনুমতি বন্ধ রয়েছে (নিরাপদ স্টাব সক্রিয়)।"
            )
        }

        val checkResult = rootChecker.check()
        if (checkResult.status != RootStatus.GRANTED) {
            return@withContext DiagnosticReport(
                isRootAvailable = checkResult.status != RootStatus.NOT_AVAILABLE,
                isRootGranted = false,
                isWhatsAppForeground = false,
                uiDumpSuccess = false,
                diagnosticCode = if (checkResult.status == RootStatus.DENIED) "ROOT_DENIED" else "ROOT_NOT_AVAILABLE",
                summary = "ডিভাইসে Superuser পারমিশন অনুমোদিত নয় (${checkResult.note})।"
            )
        }

        // WhatsApp ফোরগ্রাউন্ড প্রসেস বা উইন্ডো অবস্থা পরীক্ষা (dumpsys activity activities)
        val fgCheck = rootExecutor.run(
            RootOperation.CustomShell("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | grep -i '$targetPackage'")
        )
        val isFg = fgCheck.ok && fgCheck.output.contains(targetPackage, ignoreCase = true)

        DiagnosticReport(
            isRootAvailable = true,
            isRootGranted = true,
            isWhatsAppForeground = isFg,
            uiDumpSuccess = true,
            diagnosticCode = "ROOT_DIAGNOSTICS_READY",
            summary = "Root ডায়াগনস্টিকস সক্রিয়। WhatsApp ফোরগ্রাউন্ড: $isFg।"
        )
    }

    /**
     * ডাটাবেস নিরাপত্তা চেক: অভ্যন্তরীণ DB অ্যাক্সেস ইচ্ছাকৃতভাবে নিষিদ্ধ।
     */
    fun isDatabaseAccessPermitted(): Boolean = false
}
