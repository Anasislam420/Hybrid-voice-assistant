package com.anas.ai.messaging

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.util.Log
import com.anas.ai.core.RootStatus
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.root.RootCapabilityChecker
import com.anas.ai.root.RootCommandExecutor
import com.anas.ai.root.RootOperation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.regex.Pattern

class RootWhatsAppSender(
    private val context: Context,
    private val rootChecker: RootCapabilityChecker = RootCapabilityChecker(),
    private val rootExecutor: RootCommandExecutor = RootCommandExecutor(),
    private val isRootEnabled: () -> Boolean = { true }
) {

    constructor(
        context: Context,
        rootChecker: RootCapabilityChecker = RootCapabilityChecker(),
        rootExecutor: RootCommandExecutor = RootCommandExecutor(),
        store: SecureKeyStore
    ) : this(context, rootChecker, rootExecutor, isRootEnabled = { store.rootEnabled })

    companion object {
        private const val TAG = "RootWhatsAppSender"
        private const val DUMP_PATH = "/data/local/tmp/anas_ui_dump.xml"
    }

    sealed interface RootSendResult {
        data class Success(val details: String) : RootSendResult
        data class Uncertain(val reason: String) : RootSendResult
        data class Failed(val reason: String) : RootSendResult
    }

    data class NodeBounds(val x1: Int, val y1: Int, val x2: Int, val y2: Int) {
        val centerX: Int get() = (x1 + x2) / 2
        val centerY: Int get() = (y1 + y2) / 2
    }

    data class ParsedNode(
        val className: String,
        val text: String,
        val contentDesc: String,
        val resourceId: String,
        val bounds: NodeBounds
    )

    suspend fun sendReplyViaRoot(
        targetPackage: String,
        replyText: String,
        contentIntent: android.app.PendingIntent? = null
    ): RootSendResult = withContext(Dispatchers.IO) {
        // 1. Root permission and settings check
        if (!isRootEnabled()) {
            return@withContext RootSendResult.Failed("সেটিংসে Root ব্যবহার সক্রিয় নেই")
        }

        val report = rootChecker.check()
        if (report.status != RootStatus.GRANTED) {
            val reason = when (report.status) {
                RootStatus.DENIED -> "Root পারমিশন প্রত্যাখ্যাত হয়েছে (${report.note})"
                RootStatus.NOT_AVAILABLE -> "ডিভাইসে Root (su) পাওয়া যায়নি (${report.note})"
                else -> "Root পারমিশন সক্রিয় নেই (${report.status})"
            }
            return@withContext RootSendResult.Failed(reason)
        }

        // 2. Open chat if needed
        try {
            if (contentIntent != null) {
                contentIntent.send()
            } else {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(targetPackage)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch intent before root send", e)
        }

        // Wait for UI to open/render
        delay(1200)

        // 3. UIAutomator dump to locate the input field
        val nodesBefore = dumpAndParseUi()
        if (nodesBefore.isEmpty()) {
            return@withContext RootSendResult.Failed("UI লেআউট ডাম্প করা সম্ভব হয়নি (uiautomator dump ব্যর্থ)")
        }

        // Find input field (EditText)
        val inputNode = nodesBefore.firstOrNull {
            it.className.contains("EditText", ignoreCase = true) ||
            it.resourceId.contains("entry", ignoreCase = true) ||
            it.resourceId.contains("input", ignoreCase = true)
        } ?: return@withContext RootSendResult.Failed("চ্যাট স্ক্রিনে ইনপুট ফিল্ড (EditText) খুঁজে পাওয়া যায়নি")

        // 4. Tap on input field
        val tapInputResult = rootExecutor.run(RootOperation.RootTap(inputNode.bounds.centerX, inputNode.bounds.centerY))
        if (!tapInputResult.ok) {
            return@withContext RootSendResult.Failed("ইনপুট ফিল্ডে রুট ট্যাপ ব্যর্থ: ${tapInputResult.error}")
        }
        delay(400)

        // 5. Inject text via clipboard paste or RootText fallback
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("anas_reply", replyText))
            rootExecutor.run(RootOperation.KeyEvent(279, "PASTE"))
        } catch (e: Exception) {
            Log.w(TAG, "Clipboard injection fallback to RootText: ${e.message}")
            rootExecutor.run(RootOperation.RootText(replyText))
        }

        delay(600)

        // 6. UIAutomator dump to locate the Send button (WhatsApp displays send button after typing)
        val nodesAfterTyping = dumpAndParseUi()
        val sendNode = findSendNode(nodesAfterTyping)

        if (sendNode == null) {
            // প্রথমে IME Enter চেষ্টা করো, তারপর আসলেই গেছে কি না যাচাই করো
            rootExecutor.run(RootOperation.KeyEvent(66, "ENTER"))
            delay(650)
            val afterEnterNodes = dumpAndParseUi()
            val afterEnterInput = afterEnterNodes.firstOrNull {
                it.className.contains("EditText", ignoreCase = true) ||
                it.resourceId.contains("entry", ignoreCase = true)
            }
            val clearedAfterEnter = afterEnterInput == null || afterEnterInput.text.isBlank() ||
                !afterEnterInput.text.contains(replyText.take(20))
            if (clearedAfterEnter && afterEnterNodes.isNotEmpty()) {
                cleanupDump()
                return@withContext RootSendResult.Success("Root IME Enter দিয়ে মেসেজ সেন্ড ও ইনপুট ফিল্ড ক্লিয়ার প্রমাণিত")
            }
            // যায়নি — এবার নতুন ডাম্প থেকে সেন্ড বাটন খুঁজে ম্যানুয়ালি ট্যাপ করো
            val retrySend = findSendNode(afterEnterNodes)
            if (retrySend != null) {
                val rt = rootExecutor.run(RootOperation.RootTap(retrySend.bounds.centerX, retrySend.bounds.centerY))
                if (rt.ok) {
                    delay(750)
                    val postRetryNodes = dumpAndParseUi()
                    val postRetryInput = postRetryNodes.firstOrNull {
                        it.className.contains("EditText", ignoreCase = true) ||
                        it.resourceId.contains("entry", ignoreCase = true)
                    }
                    val clearedAfterRetry = postRetryInput == null || postRetryInput.text.isBlank() ||
                        !postRetryInput.text.contains(replyText.take(20))
                    cleanupDump()
                    if (clearedAfterRetry && postRetryNodes.isNotEmpty()) {
                        return@withContext RootSendResult.Success("Root ম্যানুয়াল সেন্ড বাটন ট্যাপে মেসেজ পাঠানো নিশ্চিত")
                    }
                    return@withContext RootSendResult.Uncertain("ম্যানুয়াল সেন্ড বাটন ট্যাপ করা হয়েছে, কিন্তু পাঠানো নিশ্চিত হয়নি।")
                }
            }
            cleanupDump()
            return@withContext RootSendResult.Uncertain("টেক্সট লেখা হয়েছে, কিন্তু সেন্ড বাটন না পাওয়ায় ও যাচাইয়ে পাঠানো নিশ্চিত হয়নি")
        }

        // 7. Tap on send button
        val tapSendResult = rootExecutor.run(RootOperation.RootTap(sendNode.bounds.centerX, sendNode.bounds.centerY))
        if (!tapSendResult.ok) {
            return@withContext RootSendResult.Failed("সেন্ড বাটনে রুট ট্যাপ ব্যর্থ: ${tapSendResult.error}")
        }

        // 8. Verification (Requirement 5):
        // Wait and check if the input field is cleared
        delay(800)
        val nodesPostSend = dumpAndParseUi()
        val postInputNode = nodesPostSend.firstOrNull {
            it.className.contains("EditText", ignoreCase = true) ||
            it.resourceId.contains("entry", ignoreCase = true)
        }

        val isCleared = postInputNode == null || postInputNode.text.isBlank() || !postInputNode.text.contains(replyText.take(20))
        if (isCleared) {
            cleanupDump()
            return@withContext RootSendResult.Success("Root UI অটোমেশনের মাধ্যমে সেন্ড সফল এবং ইনপুট ফিল্ড ক্লিয়ার প্রমাণিত")
        }

        cleanupDump()
        return@withContext RootSendResult.Uncertain("সেন্ড বাটনে ট্যাপ করা হয়েছে, কিন্তু ইনপুট ফিল্ড ক্লিয়ার নিশ্চিত করা যায়নি। অন্ধের মতো পুনরায় চেষ্টা বন্ধ করা হয়েছে।")
    }

    private fun findSendNode(nodes: List<ParsedNode>): ParsedNode? {
        val sendKeywords = listOf("send", "পাঠান", "সেন্ড", "submit")
        val sendIdPatterns = listOf("send", "send_button", "button_send", "composer_send", "send_btn")

        return nodes.firstOrNull { node ->
            val desc = node.contentDesc.lowercase()
            val text = node.text.lowercase()
            val id = node.resourceId.lowercase()
            sendKeywords.any { kw -> desc.contains(kw) || text == kw } ||
            sendIdPatterns.any { pattern -> id.endsWith(pattern) || id.contains("/$pattern") }
        }
    }

    suspend fun dumpAndParseUi(): List<ParsedNode> {
        val dumpCmd = RootOperation.CustomShell("uiautomator dump $DUMP_PATH && cat $DUMP_PATH")
        val result = rootExecutor.run(dumpCmd)
        if (!result.ok || result.output.isBlank()) {
            return emptyList()
        }
        return parseXmlDump(result.output)
    }

    suspend fun cleanupDump() {
        try {
            rootExecutor.run(RootOperation.CustomShell("rm -f $DUMP_PATH"))
        } catch (_: Exception) {}
    }

    fun parseXmlDump(xml: String): List<ParsedNode> {
        val list = mutableListOf<ParsedNode>()
        val nodePattern = Pattern.compile("<node\\s+([^>]+)/>|<node\\s+([^>]+)>")
        val boundsPattern = Pattern.compile("bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"")
        val classPattern = Pattern.compile("class=\"([^\"]*)\"")
        val textPattern = Pattern.compile("text=\"([^\"]*)\"")
        val descPattern = Pattern.compile("content-desc=\"([^\"]*)\"")
        val resIdPattern = Pattern.compile("resource-id=\"([^\"]*)\"")

        val matcher = nodePattern.matcher(xml)
        while (matcher.find()) {
            val attrs = (matcher.group(1) ?: matcher.group(2)).orEmpty()
            val bMatch = boundsPattern.matcher(attrs)
            if (bMatch.find()) {
                val x1 = bMatch.group(1)?.toIntOrNull() ?: 0
                val y1 = bMatch.group(2)?.toIntOrNull() ?: 0
                val x2 = bMatch.group(3)?.toIntOrNull() ?: 0
                val y2 = bMatch.group(4)?.toIntOrNull() ?: 0

                val cMatch = classPattern.matcher(attrs)
                val className = if (cMatch.find()) cMatch.group(1).orEmpty() else ""

                val tMatch = textPattern.matcher(attrs)
                val text = if (tMatch.find()) tMatch.group(1).orEmpty() else ""

                val dMatch = descPattern.matcher(attrs)
                val desc = if (dMatch.find()) dMatch.group(1).orEmpty() else ""

                val rMatch = resIdPattern.matcher(attrs)
                val resId = if (rMatch.find()) rMatch.group(1).orEmpty() else ""

                list.add(
                    ParsedNode(
                        className = className,
                        text = text,
                        contentDesc = desc,
                        resourceId = resId,
                        bounds = NodeBounds(x1, y1, x2, y2)
                    )
                )
            }
        }
        return list
    }
}
