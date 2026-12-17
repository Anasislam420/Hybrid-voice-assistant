package com.anas.ai.messaging.agent

import java.util.concurrent.ConcurrentHashMap

/**
 * চ্যাট স্ক্রিনের ক্রমাগত স্ন্যাপশট ডিফারেনশিয়াল ইঞ্জিন।
 * পূর্ববর্তী স্ন্যাপশটের সাথে বর্তমান স্ন্যাপশটের তুলনা করে শুধুমাত্র নতুন যুক্ত হওয়া ইনকামিং মেসেজ শনাক্ত করে।
 */
class SnapshotDiffEngine(
    private val outgoingRegistry: OutgoingMessageRegistry
) {

    // chatId -> Set of baseline message signatures
    private val baselineAnchors = ConcurrentHashMap<String, MutableSet<String>>()

    // chatId -> Last processed anchor
    private val lastProcessedAnchors = ConcurrentHashMap<String, String>()

    // chatId -> Previous snapshot
    private val previousSnapshots = ConcurrentHashMap<String, VisibleMessageSnapshot>()

    // chatId -> Previous refined items
    private val previousRefinedItems = ConcurrentHashMap<String, List<RawMessageItem>>()

    // ডায়াগনস্টিক লিসেনার
    var onDiagnostic: ((ReconciliationDiagnostic) -> Unit)? = null

    companion object {
        private val SYSTEM_OR_DATE_PATTERNS = listOf(
            Regex("""(?i)^(today|yesterday|আজ|গতকাল|sunday|monday|tuesday|wednesday|thursday|friday|saturday)$"""),
            Regex("""(?i).*(end-to-end encrypted|এন্ড-টু-এন্ড এনক্রিপ্ট|securely encrypted).*"""),
            Regex("""(?i).*(this message was deleted|বার্তাটি মুছে ফেলা হয়েছে|you deleted this message).*"""),
            Regex("""(?i).*(typing\.\.\.|টাইপ করছেন\.\.\.|recording audio\.\.\.|অনলাইনে আছেন).*"""),
            Regex("""(?i).*(missed call|মিসড কল|voice call|video call).*""")
        )

        fun isSystemOrNoiseText(text: String): Boolean {
            val clean = text.trim()
            if (clean.isBlank()) return true
            return SYSTEM_OR_DATE_PATTERNS.any { it.containsMatchIn(clean) }
        }
    }

    /**
     * টাস্ক শুরু হওয়ার মুহূর্তে বর্তমান দৃশ্যমান সব মেসেজকে বেসলাইন হিসেবে সংরক্ষণ করে।
     * টাস্ক শুরুর আগের কোনো মেসেজে AI কখনো কোনো উত্তর দেবে না।
     */
    fun captureBaseline(chatId: String, snapshot: VisibleMessageSnapshot) {
        val normChat = normalizeKey(chatId)
        val validItems = filterMeaningfulItems(snapshot.items)
        val anchors = mutableSetOf<String>()
        val refined = validItems.mapIndexed { idx, item ->
            val refinedDirection = resolveDirection(normChat, item)
            val anchor = computeItemAnchor(normChat, item, idx)
            anchors.add(anchor)
            item.copy(direction = refinedDirection, anchor = anchor)
        }

        baselineAnchors[normChat] = anchors
        if (refined.isNotEmpty()) {
            lastProcessedAnchors[normChat] = refined.last().anchor
        }
        previousRefinedItems[normChat] = refined
        previousSnapshots[normChat] = snapshot

        onDiagnostic?.invoke(
            ReconciliationDiagnostic(
                code = "BASELINE_CAPTURED",
                message = "Baseline captured with ${validItems.size} items for chat '$normChat'",
                chatId = normChat
            )
        )
    }

    /**
     * নতুন স্ন্যাপশট বিশ্লেষণ করে সত্যিকার নতুন ইনকামিং মেসেজ চিহ্নিত করে।
     */
    fun processSnapshot(
        snapshot: VisibleMessageSnapshot,
        senderOverride: String? = null
    ): List<NormalizedMessageEvent> {
        val normChat = normalizeKey(snapshot.chatId)
        val currentItems = filterMeaningfulItems(snapshot.items)

        // যদি বেসলাইন না থাকে, তবে বর্তমান স্ন্যাপশটকেই বেসলাইন ধরে নেওয়া
        if (!baselineAnchors.containsKey(normChat)) {
            captureBaseline(normChat, snapshot)
            return emptyList()
        }

        val baseAnchors = baselineAnchors[normChat] ?: mutableSetOf()
        val lastAnchor = lastProcessedAnchors[normChat]

        // ১. প্রতিটি আইটেমের ডিরেকশন যাচাই (Outgoing Registry ও স্ট্যাটাস মার্কার দিয়ে রিফাইন করা)
        val refinedItems = currentItems.mapIndexed { idx, item ->
            val refinedDirection = resolveDirection(normChat, item)
            val anchor = computeItemAnchor(normChat, item, idx)
            item.copy(direction = refinedDirection, anchor = anchor)
        }

        // ২. ট্রানজিশন ও ওভারল্যাপ নির্ণয়: সাফিক্স সাব-সিকোয়েন্স ম্যাচিং
        val prevItems = previousRefinedItems[normChat] ?: emptyList()
        val newCandidates: List<RawMessageItem> = run {
            if (prevItems.isEmpty()) {
                return@run refinedItems
            }
            // prevItems-এর সাফিক্স refinedItems-এর কোনো সাবলিস্টের সাথে মেলে কি না তা খোঁজা
            val maxK = minOf(prevItems.size, refinedItems.size)
            for (k in maxK downTo 1) {
                val prevSuffix = prevItems.takeLast(k)
                val maxStart = refinedItems.size - k
                for (start in maxStart downTo 0) {
                    val candidateSub = refinedItems.subList(start, start + k)
                    val isMatch = prevSuffix.indices.all { i ->
                        val p = prevSuffix[i]
                        val c = candidateSub[i]
                        p.text.trim().equals(c.text.trim(), ignoreCase = true) &&
                            (p.direction == c.direction || p.direction == MessageDirection.UNCERTAIN || c.direction == MessageDirection.UNCERTAIN)
                    }
                    if (isMatch) {
                        val matchEnd = start + k
                        return@run if (matchEnd < refinedItems.size) {
                            refinedItems.subList(matchEnd, refinedItems.size)
                        } else {
                            emptyList()
                        }
                    }
                }
            }

            // যদি কোনো ওভারল্যাপ না পাওয়া যায়:
            val lastAnchor = lastProcessedAnchors[normChat]
            val lastIndex = if (lastAnchor != null) refinedItems.indexOfLast { it.anchor == lastAnchor } else -1
            if (lastIndex >= 0 && lastIndex + 1 < refinedItems.size) {
                refinedItems.subList(lastIndex + 1, refinedItems.size)
            } else {
                refinedItems.filter { !baseAnchors.contains(it.anchor) }
            }
        }

        previousRefinedItems[normChat] = refinedItems
        previousSnapshots[normChat] = snapshot

        if (newCandidates.isEmpty()) {
            return emptyList()
        }

        val confirmedIncoming = mutableListOf<NormalizedMessageEvent>()

        for (candidate in newCandidates) {
            val anchor = candidate.anchor

            // বেসলাইন ফিল্টার: টাস্ক শুরুর পূর্বে ছিল এমন মেসেজ বাতিল
            if (baseAnchors.contains(anchor)) {
                continue
            }

            // আউটগোয়িং ফিল্টার: সহকারীর নিজের পাঠানো বা ব্যবহারকারীর নিজের পাঠানো মেসেজ
            if (candidate.direction == MessageDirection.OUTGOING) {
                outgoingRegistry.registerSent(normChat, candidate.text, candidate.timestamp)
                lastProcessedAnchors[normChat] = anchor
                continue
            }

            // অনিশ্চিত দিক: দিক সুনির্দিষ্ট না হলে নিরাপত্তা স্বার্থে কোনো উত্তর দেওয়া হবে না
            if (candidate.direction == MessageDirection.UNCERTAIN) {
                onDiagnostic?.invoke(
                    ReconciliationDiagnostic(
                        code = "UNCERTAIN_DIRECTION",
                        message = "Message direction uncertain for text: '${candidate.text.take(30)}'",
                        chatId = normChat
                    )
                )
                lastProcessedAnchors[normChat] = anchor
                continue
            }

            // ইনকামিং মেসেজ নিশ্চিত
            lastProcessedAnchors[normChat] = anchor
            val sender = senderOverride ?: snapshot.observedTitle.ifBlank { "WhatsApp Contact" }

            confirmedIncoming.add(
                NormalizedMessageEvent(
                    source = DetectionSource.ACCESSIBILITY_EVENT,
                    timestamp = candidate.timestamp,
                    chatId = normChat,
                    sender = sender,
                    text = candidate.text,
                    direction = MessageDirection.INCOMING,
                    confidence = 1.0f,
                    anchor = anchor,
                    rawRef = "Snapshot_${snapshot.capturedAt}"
                )
            )
        }

        return confirmedIncoming
    }

    /**
     * আইটেমের দিক নির্ধারণ (Screen position + Outgoing Registry + Content Description)।
     */
    private fun resolveDirection(chatId: String, item: RawMessageItem): MessageDirection {
        val text = item.text

        // ১. Outgoing Registry চেক: সম্প্রতি আমাদের সিস্টেমে পাঠানো হয়েছে কি না
        if (outgoingRegistry.isRecentlySent(chatId, text)) {
            return MessageDirection.OUTGOING
        }

        // ২. কনটেন্ট ডেসক্রিপশন এবং স্ট্যাটাস টেক্সট পরীক্ষা (যেমন "Read", "Delivered", "Sent", ইত্যাদি আউটগোয়িং মেসেজে থাকে)
        val desc = item.contentDesc?.lowercase().orEmpty()
        val isDescOutgoing = desc.contains("sent") || desc.contains("delivered") ||
            desc.contains("read") || desc.contains("পাঠানো") || desc.contains("পড়া")
        if (isDescOutgoing) {
            return MessageDirection.OUTGOING
        }

        // ৩. পূর্বে নির্ধারিত ডিরেকশন বজায় রাখা (যদি স্পষ্টভাবে INCOMING থাকে)
        if (item.direction == MessageDirection.INCOMING) {
            return MessageDirection.INCOMING
        }

        if (item.direction == MessageDirection.OUTGOING) {
            return MessageDirection.OUTGOING
        }

        // ৪. স্ক্রিন কোঅর্ডিনেট হিউরিস্টিক (ডান অর্ধে থাকলে সাধারণত আউটগোয়িং, বাম অর্ধে থাকলে ইনকামিং)
        if (item.boundsLeft > 0 && item.boundsRight > 0) {
            // যদি বাবলটি স্ক্রিনের ডান অর্ধে ঝুঁকে থাকে
            val isRightAligned = item.boundsLeft > 300 // সাধারণ স্মার্টফোনে ডানের মার্জিন বেশি থাকে
            if (isRightAligned) {
                return MessageDirection.OUTGOING
            }
        }

        return item.direction
    }

    fun filterMeaningfulItems(items: List<RawMessageItem>): List<RawMessageItem> {
        return items.filter { item ->
            val t = item.text.trim()
            t.isNotEmpty() && !isSystemOrNoiseText(t)
        }
    }

    fun computeItemAnchor(chatId: String, item: RawMessageItem, ordinal: Int): String {
        val normText = item.text.trim().lowercase().replace(Regex("\\s+"), " ")
        val raw = "$chatId|$normText|${item.direction}|$ordinal"
        return AgentCryptoUtils.sha256(raw)
    }

    fun clear(chatId: String? = null) {
        if (chatId != null) {
            val norm = normalizeKey(chatId)
            baselineAnchors.remove(norm)
            lastProcessedAnchors.remove(norm)
            previousSnapshots.remove(norm)
            previousRefinedItems.remove(norm)
        } else {
            baselineAnchors.clear()
            lastProcessedAnchors.clear()
            previousSnapshots.clear()
            previousRefinedItems.clear()
        }
    }

    private fun normalizeKey(key: String): String = key.trim().lowercase()
}
