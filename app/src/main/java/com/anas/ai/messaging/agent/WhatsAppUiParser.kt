package com.anas.ai.messaging.agent

import java.security.MessageDigest

/**
 * WhatsApp স্ক্রিনের গাঠনিক হিউরিস্টিক (Structural Heuristics) পার্সার।
 * কোনো ওবফুসকেটেড বা পরিবর্তনশীল হার্ডকোডেড রিসোর্স আইডির ওপর নির্ভর করে না।
 * UiNodeHierarchy ইন্টারফেসের ওপর কাজ করে যাতে সম্পূর্ণ খাঁটি ইউনিট টেস্ট চালানো যায়।
 */
class WhatsAppUiParser {

    data class ParseMetrics(
        var totalParses: Long = 0L,
        var lastParseDurationMs: Long = 0L,
        var successfulSnapshots: Long = 0L,
        var failedParses: Long = 0L,
        var lastDiagnostic: String? = null
    )

    sealed interface ParseOutcome {
        data class Success(val snapshot: VisibleMessageSnapshot) : ParseOutcome
        data class Failure(val diagnosticCode: String, val reason: String) : ParseOutcome
    }

    val metrics = ParseMetrics()

    // ডায়াগনস্টিক কলব্যাক
    var onDiagnostic: ((ReconciliationDiagnostic) -> Unit)? = null

    companion object {
        private val EXCLUDED_HEADER_TEXTS = setOf(
            "typing...", "online", "last seen", "recording audio...",
            "অনলাইনে আছেন", "টাইপ করছেন...", "আজ", "গতকাল",
            "voice call", "video call", "more options", "search", "back", "navigate up"
        )

        private val SYSTEM_OR_DATE_PATTERNS = listOf(
            Regex("""(?i)^(today|yesterday|আজ|গতকাল|sunday|monday|tuesday|wednesday|thursday|friday|saturday)$"""),
            Regex("""(?i).*(end-to-end encrypted|এন্ড-টু-এন্ড এনক্রিপ্ট|securely encrypted).*"""),
            Regex("""(?i).*(this message was deleted|বার্তাটি মুছে ফেলা হয়েছে|you deleted this message).*"""),
            Regex("""(?i).*(typing\.\.\.|টাইপ করছেন\.\.\.|recording audio\.\.\.|অনলাইনে আছেন).*"""),
            Regex("""(?i).*(missed call|মিসড কল|voice call|video call).*""")
        )

        private val OUTGOING_STATUS_KEYWORDS = listOf(
            "sent", "delivered", "read", "pending", "পাঠানো হয়েছে", "পৌঁছেছে", "পড়া হয়েছে", "দেখা হয়েছে"
        )
    }

    /**
     * রুট নোড থেকে দৃশ্যমান চ্যাট স্ক্রিন পার্স করে VisibleMessageSnapshot তৈরি করে।
     */
    fun parseChatScreen(root: UiNodeHierarchy?): ParseOutcome {
        val start = System.currentTimeMillis()
        metrics.totalParses++

        if (root == null) {
            val fail = ParseOutcome.Failure("ROOT_NULL", "Active window root node is null")
            recordFailure(fail.diagnosticCode, fail.reason)
            return fail
        }

        // ১. হেডার (চ্যাট টাইটেল) খুঁজে বের করা
        val rootBounds = RectData()
        root.getBoundsInScreen(rootBounds)

        val headerTitle = findChatHeaderTitle(root, rootBounds)
        if (headerTitle.isNullOrBlank()) {
            val fail = ParseOutcome.Failure("HEADER_NOT_FOUND", "Chat header contact/group title could not be identified")
            recordFailure(fail.diagnosticCode, fail.reason)
            return fail
        }

        // ২. মেসেজ লিস্ট কনটেইনার খুঁজে বের করা
        val listContainer = findMessageListContainer(root, rootBounds)
        if (listContainer == null) {
            val fail = ParseOutcome.Failure("MESSAGE_LIST_NOT_FOUND", "Message list scrollable container could not be found")
            recordFailure(fail.diagnosticCode, fail.reason)
            return fail
        }

        // ৩. মেসেজ বাবল ও আইটেমসমূহ এক্সট্রাক্ট করা
        val containerBounds = RectData()
        listContainer.getBoundsInScreen(containerBounds)

        val extractedItems = mutableListOf<RawMessageItem>()
        extractBubbles(listContainer, containerBounds, extractedItems)

        val duration = System.currentTimeMillis() - start
        metrics.lastParseDurationMs = duration
        metrics.successfulSnapshots++

        val snapshot = VisibleMessageSnapshot(
            chatId = headerTitle,
            observedTitle = headerTitle,
            items = extractedItems,
            capturedAt = System.currentTimeMillis()
        )
        return ParseOutcome.Success(snapshot)
    }

    /**
     * স্ক্রিনের শীর্ষভাগে টুলবার অঞ্চলের ভেতর চ্যাট টাইটেল খুঁজে বের করে।
     */
    fun findChatHeaderTitle(root: UiNodeHierarchy, rootBounds: RectData): String? {
        val maxHeaderBottom = if (rootBounds.height > 0) rootBounds.top + (rootBounds.height * 0.22f).toInt() else 450
        val candidates = mutableListOf<Pair<String, Int>>() // Text to Y-position

        fun searchHeader(node: UiNodeHierarchy) {
            if (!node.isVisibleToUser) return
            val b = RectData()
            node.getBoundsInScreen(b)

            // যদি নোডটি সম্পূর্ণরূপে হেডারের সীমার নিচে থাকে, তবে এর চিলড্রেনও নিচে থাকবে
            if (b.top > maxHeaderBottom) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val candidateText = if (text.isNotBlank()) text else desc

            // শুধুমাত্র সেই নোডের টেক্সট বিবেচনা করা হবে যার অবস্থান হেডারের সীমার মধ্যে
            if (candidateText.isNotBlank() && b.bottom <= maxHeaderBottom) {
                val lower = candidateText.lowercase()
                val isExcluded = EXCLUDED_HEADER_TEXTS.any { lower == it || lower.startsWith("$it ") } ||
                    lower.contains("status") || lower.contains("call") || lower.contains("option")

                // এডিটেবল ইনপুট ফিল্ড হেডার নয়
                if (!node.isEditable && !isExcluded && candidateText.length in 2..60) {
                    // বাটনের ভেতরের আইকন লেবেল বাদ দেওয়া
                    val cls = node.className?.toString().orEmpty()
                    if (!cls.contains("Button", ignoreCase = true) && !cls.contains("Image", ignoreCase = true)) {
                        candidates.add(candidateText to b.top)
                    }
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { searchHeader(it) }
            }
        }

        searchHeader(root)
        // সবচেয়ে উপরে থাকা যুক্তিসঙ্গত নন-এম্পটি টেক্সটটিই চ্যাট টাইটেল
        return candidates.minByOrNull { it.second }?.first
    }

    /**
     * মেসেজ লিস্ট কনটেইনার সনাক্তকরণ (RecyclerView, ListView বা কেন্দ্রীয় স্ক্রোলেবল কন্টেইনার)।
     */
    fun findMessageListContainer(root: UiNodeHierarchy, rootBounds: RectData): UiNodeHierarchy? {
        var bestContainer: UiNodeHierarchy? = null
        var maxArea = 0

        fun searchList(node: UiNodeHierarchy) {
            if (!node.isVisibleToUser) return
            val b = RectData()
            node.getBoundsInScreen(b)

            val cls = node.className?.toString().orEmpty()
            val isListClass = cls.contains("RecyclerView", ignoreCase = true) ||
                cls.contains("ListView", ignoreCase = true) ||
                cls.contains("AbsListView", ignoreCase = true) ||
                cls.contains("ScrollView", ignoreCase = true)

            val area = b.width * b.height
            // কনটেইনার স্ক্রিনের মাঝখানের পর্যাপ্ত এলাকা দখল করতে হবে (কমপক্ষে স্ক্রিনের ১২% যাতে কীবোর্ড খোলা অবস্থায়ও সনাক্ত হয়)
            val minScreenArea = (rootBounds.width * rootBounds.height) * 0.12f

            if ((node.isScrollable || isListClass) && area >= minScreenArea) {
                if (area > maxArea) {
                    maxArea = area
                    bestContainer = node
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { searchList(it) }
            }
        }

        searchList(root)
        return bestContainer
    }

    /**
     * মেসেজ লিস্ট কনটেইনারের ভেতরের প্রতিটি রো/বাবল এক্সট্রাক্ট করে।
     */
    fun extractBubbles(
        container: UiNodeHierarchy,
        containerBounds: RectData,
        outList: MutableList<RawMessageItem>
    ) {
        val centerX = containerBounds.centerX

        for (i in 0 until container.childCount) {
            val child = container.getChild(i) ?: continue
            if (!child.isVisibleToUser) continue

            val bubbleBounds = RectData()
            child.getBoundsInScreen(bubbleBounds)

            // সম্পূর্ণ স্ক্রিনের বাইরে থাকা নোড বাদ
            if (bubbleBounds.bottom < containerBounds.top || bubbleBounds.top > containerBounds.bottom) continue

            val textFragments = mutableListOf<String>()
            val descFragments = mutableListOf<String>()
            collectNodeTexts(child, textFragments, descFragments)

            val meaningfulText = textFragments.filter { !isSystemOrNoise(it) }.joinToString("\n").trim()
            if (meaningfulText.isBlank()) continue

            val fullDesc = descFragments.joinToString(" ").lowercase()

            // ডিরেকশন নিরূপণ
            val direction = resolveBubbleDirection(bubbleBounds, centerX, fullDesc)
            val anchor = computeNodeAnchor(meaningfulText, direction, i, bubbleBounds)

            outList.add(
                RawMessageItem(
                    text = meaningfulText,
                    direction = direction,
                    anchor = anchor,
                    timestamp = System.currentTimeMillis(),
                    contentDesc = fullDesc,
                    boundsLeft = bubbleBounds.left,
                    boundsRight = bubbleBounds.right,
                    boundsTop = bubbleBounds.top,
                    boundsBottom = bubbleBounds.bottom
                )
            )
        }
    }

    private fun collectNodeTexts(
        node: UiNodeHierarchy,
        textOut: MutableList<String>,
        descOut: MutableList<String>
    ) {
        if (!node.isVisibleToUser) return
        val t = node.text?.toString()?.trim().orEmpty()
        val d = node.contentDescription?.toString()?.trim().orEmpty()

        if (t.isNotBlank()) textOut.add(t)
        if (d.isNotBlank()) descOut.add(d)

        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectNodeTexts(it, textOut, descOut) }
        }
    }

    /**
     * বাবলের দিক (Incoming, Outgoing বা Uncertain) নিরূপণ।
     */
    fun resolveBubbleDirection(
        bounds: RectData,
        containerCenterX: Int,
        contentDesc: String
    ): MessageDirection {
        // ১. স্ট্যাটাস মার্কার ও কন্টেন্ট ডেসক্রিপশন অগ্রাধিকার
        val isDescOutgoing = OUTGOING_STATUS_KEYWORDS.any { contentDesc.contains(it) }
        if (isDescOutgoing) {
            return MessageDirection.OUTGOING
        }

        // ২. বাউন্ডিং বক্স পজিশন (ডান বনাম বাম)
        // সাধারণ স্মার্টফোনে আউটগোয়িং বাবল ডান প্রান্তের দিকে এবং ইনকামিং বাবল বাম প্রান্তের দিকে থাকে
        val isRightAligned = bounds.left > (containerCenterX - 50)
        val isLeftAligned = bounds.right < (containerCenterX + 80)

        return when {
            isRightAligned && !isLeftAligned -> MessageDirection.OUTGOING
            isLeftAligned && !isRightAligned -> MessageDirection.INCOMING
            else -> MessageDirection.UNCERTAIN // দিক নিশ্চিত না হলে UNCERTAIN (নিরাপদ নীতি)
        }
    }

    fun isSystemOrNoise(text: String): Boolean {
        val clean = text.trim()
        if (clean.isBlank()) return true
        return SYSTEM_OR_DATE_PATTERNS.any { it.containsMatchIn(clean) }
    }

    private fun computeNodeAnchor(text: String, direction: MessageDirection, index: Int, bounds: RectData): String {
        val norm = text.lowercase().replace(Regex("\\s+"), " ")
        val raw = "$norm|$direction|$index|${bounds.top}|${bounds.bottom}"
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun recordFailure(code: String, reason: String) {
        metrics.failedParses++
        metrics.lastDiagnostic = "[$code] $reason"
        onDiagnostic?.invoke(ReconciliationDiagnostic(code = code, message = reason))
    }
}
