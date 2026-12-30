package com.anas.ai.creative.voice

import com.anas.ai.core.AssistantEngine
import com.anas.ai.creative.models.GenerationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections

/**
 * ANAS AI-এর বিদ্যমান Gemini Live ভয়েস সেশন ও নির্বাচিত পারসোনা কণ্ঠ পুনঃব্যবহার করে
 * Creative Studio-এর রিয়েল-টাইম অগ্রগতি ঘোষণা করে।
 * কোনো আলাদা TTS সার্ভিস বা অতিরিক্ত API key ব্যবহার করে না।
 */
class CreativeVoiceAnnouncer(
    private val engineProvider: () -> AssistantEngine?
) {
    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _lastAnnouncement = MutableStateFlow<String?>(null)
    val lastAnnouncement: StateFlow<String?> = _lastAnnouncement.asStateFlow()

    private val _statusText = MutableStateFlow("ভয়েস ঘোষণা সক্রিয় (বর্তমান পারসোনা)")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val announcedStates = Collections.synchronizedSet(mutableSetOf<GenerationState>())
    @Volatile private var halfProgressAnnounced = false
    @Volatile private var browserOpenedAnnounced = false

    fun setEnabled(value: Boolean) {
        _enabled.value = value
        _statusText.value = if (value) {
            if (engineProvider()?.isLiveAnnouncementReady() == true) {
                "ভয়েস ঘোষণা চালু (লাইভ সেশন যুক্ত)"
            } else {
                "ভয়েস ঘোষণা চালু (লাইভ সেশন অফলাইন — স্ক্রিনে দেখানো হবে)"
            }
        } else {
            "ভয়েস ঘোষণা বন্ধ (নীরবে কাজ চলবে)"
        }
    }

    fun resetForNewRun() {
        announcedStates.clear()
        halfProgressAnnounced = false
        browserOpenedAnnounced = false
    }

    fun announceState(state: GenerationState, extraNote: String? = null) {
        if (!announcedStates.add(state)) return
        val text = when (state) {
            GenerationState.UNDERSTANDING_REQUEST ->
                "স্যার, আপনার নির্দেশনা বুঝেছি। আমি এখন আপনার প্রজেক্টটি তৈরি করা শুরু করছি।"
            GenerationState.PLANNING_PROJECT ->
                "স্যার, প্রথমে আমি আপনার ওয়েবসাইটের ডিজাইন এবং প্রয়োজনীয় ফাইলগুলোর কাঠামো তৈরি করছি।"
            GenerationState.GENERATING_HTML ->
                "স্যার, মূল HTML স্ট্রাকচার তৈরি হচ্ছে।"
            GenerationState.GENERATING_CSS ->
                "স্যার, এখন ওয়েবসাইটের ডিজাইন, কালার এবং অ্যানিমেশন নিয়ে কাজ করছি।"
            GenerationState.GENERATING_JAVASCRIPT ->
                "স্যার, এখন ওয়েবসাইটের ইন্টারঅ্যাকটিভ ফিচারগুলো তৈরি করছি।"
            GenerationState.GENERATING_ASSETS ->
                "স্যার, প্রজেক্টের ভেক্টর ও SVG অ্যাসেটগুলো তৈরি করছি।"
            GenerationState.VALIDATING_FILES ->
                "স্যার, মূল কোডিং শেষ হয়েছে। এখন ফাইলগুলো যাচাই করছি।"
            GenerationState.PROJECT_READY ->
                "স্যার, আপনার প্রজেক্টটি সফলভাবে তৈরি হয়েছে।"
            GenerationState.OPENING_BROWSER ->
                "স্যার, এখন আমি আপনার তৈরি করা ওয়েবসাইটটি ব্রাউজারে ওপেন করছি।"
            GenerationState.COMPLETED ->
                extraNote ?: "স্যার, প্রজেক্টটি প্রস্তুত এবং আপনার সামনে খোলা হয়েছে।"
            GenerationState.FAILED ->
                extraNote ?: "স্যার, প্রজেক্টটি তৈরিতে একটি সমস্যা হয়েছে। বিস্তারিত স্ক্রিনে দেখুন।"
            GenerationState.CANCELLED ->
                "স্যার, আপনার নির্দেশে প্রজেক্ট তৈরি বাতিল করা হয়েছে।"
            GenerationState.IDLE -> return
        }
        emitAnnouncement(text)
    }

    fun announceHalfwayIfNeeded(progressPercent: Int) {
        if (halfProgressAnnounced || progressPercent < 50 || progressPercent >= 85) return
        halfProgressAnnounced = true
        emitAnnouncement("স্যার, আপনার প্রজেক্টের অর্ধেক কাজ সম্পন্ন হয়েছে।")
    }

    /** Android ব্রাউজার লঞ্চ Intent সফলভাবে ডিসপ্যাচ করার পরই কেবল এটি কল করতে হবে। */
    fun announceBrowserIntentDispatched(externalBrowser: Boolean) {
        if (browserOpenedAnnounced) return
        browserOpenedAnnounced = true
        val line = if (externalBrowser) {
            "স্যার, ব্রাউজার ওপেন করার নির্দেশ সফলভাবে পাঠানো হয়েছে।"
        } else {
            "স্যার, প্রজেক্টটি অ্যাপের নিরাপদ প্রিভিউতে খোলা হয়েছে।"
        }
        emitAnnouncement(line)
    }

    private fun emitAnnouncement(bengaliLine: String) {
        _lastAnnouncement.value = bengaliLine
        if (!_enabled.value) {
            _statusText.value = "নীরব মোড: $bengaliLine"
            return
        }
        val engine = engineProvider()
        if (engine == null || !engine.isLiveAnnouncementReady()) {
            _statusText.value = "সাইলেন্ট (লাইভ ভয়েস সেশন চালু নেই)"
            return
        }
        val hiddenInstruction =
            "[SYSTEM_EVENT: CREATIVE_STUDIO_PROGRESS] ব্যবহারকারীকে তোমার স্বাভাবিক চরিত্র ও কণ্ঠে ঠিক এই সংক্ষিপ্ত বাক্যটি (অতিরিক্ত কিছু যোগ না করে, মাত্র ১ বাক্যে) বলে শোনাও: \"$bengaliLine\""
        val sent = engine.announceHiddenEvent(hiddenInstruction)
        _statusText.value = if (sent) {
            "ঘোষণা চলছে (${engine.store.personality.labelBn})"
        } else {
            "ভয়েস ব্যস্ত ছিল (ওভারল্যাপ এড়াতে স্কিপ)"
        }
    }
}
