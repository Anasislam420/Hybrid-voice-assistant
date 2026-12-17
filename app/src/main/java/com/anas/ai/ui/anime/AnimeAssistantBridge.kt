package com.anas.ai.ui.anime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Secure, High-Performance Android WebView Integration Bridge for ANAS AI 3.0 Anime Companion UI.
 */
class AnimeAssistantBridge(
    private val context: Context,
    private val webView: WebView,
    private val hostCallback: HostListener
) {

    interface HostListener {
        fun onUserTextMessage(text: String)
        fun onStartListeningRequested()
        fun onStopListeningRequested()
        fun onQuickActionTriggered(category: String)
        fun onCharacterInteraction(interactionType: String)
    }

    companion object {
        private val ALLOWED_ACTIONS = setOf(
            "USER_MESSAGE",
            "START_LISTENING_REQUEST",
            "STOP_LISTENING_REQUEST",
            "QUICK_ACTION_TRIGGER",
            "CHARACTER_INTERACTION",
            "UI_READY"
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun setupWebView() {
        try {
            webView.setBackgroundColor(Color.TRANSPARENT)
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = true // Necessary for file:///android_asset/
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_NO_CACHE
            }

            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    return true
                }
            }

            webView.addJavascriptInterface(JsBridgeReceiver(), "AnasAndroidBridge")
            webView.loadUrl("file:///android_asset/anas-ui/index.html")
        } catch (_: Throwable) {}
    }

    fun sendEventToUi(type: String, payload: JSONObject) {
        try {
            val envelope = JSONObject().apply {
                put("type", type)
                put("payload", payload)
            }
            val script = "window.ANAS_HOST_DISPATCH && window.ANAS_HOST_DISPATCH($envelope);"
            webView.post {
                try {
                    webView.evaluateJavascript(script, null)
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    fun setConnectionState(state: String) {
        sendEventToUi("CONNECTION_STATE_CHANGE", JSONObject().put("state", state))
    }

    fun setListeningState(isListening: Boolean) {
        sendEventToUi("LISTENING_STATE_CHANGE", JSONObject().put("isListening", isListening))
    }

    fun setEmotion(emotion: String) {
        sendEventToUi("EMOTION_CHANGE", JSONObject().put("emotion", emotion))
    }

    fun notifySpeechStart(mode: String = "AMPLITUDE_FALLBACK") {
        sendEventToUi("ASSISTANT_AUDIO_START", JSONObject().put("mode", mode))
    }

    fun notifySpeechEnd() {
        sendEventToUi("ASSISTANT_AUDIO_END", JSONObject())
    }

    fun pushAudioRms(normalizedRms: Float) {
        sendEventToUi("AUDIO_CHUNK", JSONObject().put("rms", normalizedRms.toDouble().coerceIn(0.0, 1.0)))
    }

    fun pushViseme(viseme: String, timestampMs: Long) {
        val payload = JSONObject()
            .put("viseme", viseme)
            .put("timestamp", timestampMs)
        sendEventToUi("VISEME_EVENT", payload)
    }

    fun sendAssistantMessage(text: String, emotion: String? = null) {
        val payload = JSONObject().put("text", text)
        if (!emotion.isNullOrBlank()) payload.put("emotion", emotion)
        sendEventToUi("ASSISTANT_MESSAGE", payload)
    }

    fun onActivityPause() {
        try {
            webView.post {
                try {
                    webView.evaluateJavascript("window.onAnasPause && window.onAnasPause();", null)
                    webView.onPause()
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    fun onActivityResume() {
        try {
            webView.post {
                try {
                    webView.onResume()
                    webView.evaluateJavascript("window.onAnasResume && window.onAnasResume();", null)
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    private inner class JsBridgeReceiver {
        @JavascriptInterface
        fun postMessage(rawJson: String?) {
            if (rawJson.isNullOrBlank() || rawJson.length > 8192) return
            try {
                val obj = JSONObject(rawJson)
                val action = obj.optString("action", "")
                if (action !in ALLOWED_ACTIONS) return

                val payload = obj.optJSONObject("payload") ?: JSONObject()
                when (action) {
                    "UI_READY" -> {
                        sendEventToUi(
                            "CONNECTION_STATE_CHANGE",
                            JSONObject().put("state", "CONNECTED")
                        )
                    }
                    "USER_MESSAGE" -> {
                        val text = payload.optString("text", "").trim()
                        if (text.isNotEmpty()) hostCallback.onUserTextMessage(text)
                    }
                    "START_LISTENING_REQUEST" -> hostCallback.onStartListeningRequested()
                    "STOP_LISTENING_REQUEST" -> hostCallback.onStopListeningRequested()
                    "QUICK_ACTION_TRIGGER" -> {
                        hostCallback.onQuickActionTriggered(payload.optString("category", "CHAT"))
                    }
                    "CHARACTER_INTERACTION" -> {
                        hostCallback.onCharacterInteraction(payload.optString("interaction", "TAP_FACE"))
                    }
                }
            } catch (_: Throwable) {}
        }
    }
}
