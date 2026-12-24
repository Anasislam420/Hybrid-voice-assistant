package com.anas.ai.core

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.anas.ai.AnasApp
import java.util.ArrayList

/**
 * Android সিস্টেম-সম্মত `RecognitionService`।
 * Android `VoiceInteractionServiceInfo` ও `RoleManager` (`ROLE_ASSISTANT`) সফলভাবে
 * ANAS AI-কে ডিফল্ট ডিজিটাল অ্যাসিস্ট্যান্ট হিসেবে সেভ ও বাইন্ড করার জন্য এটি অপরিহার্য।
 */
class AnasRecognitionService : RecognitionService() {

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        if (listener == null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            runCatching { listener.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }
            return
        }
        Log.i(TAG, "onStartListening: action=${recognizerIntent?.action}")
        runCatching { listener.readyForSpeech(Bundle.EMPTY) }

        val action = recognizerIntent?.action
        if (action == RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE ||
            action == RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        ) {
            val engine = (application as? AnasApp)?.engine
            if (engine != null && engine.state.value == AssistantState.OFFLINE) {
                engine.startSession()
            }
        }
        runCatching {
            listener.beginningOfSpeech()
            listener.endOfSpeech()
            val emptyResults = Bundle().apply {
                putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, ArrayList())
            }
            listener.results(emptyResults)
        }
    }

    override fun onCancel(listener: Callback?) {
        Log.d(TAG, "onCancel")
    }

    override fun onStopListening(listener: Callback?) {
        Log.d(TAG, "onStopListening")
        runCatching { listener?.endOfSpeech() }
    }

    companion object {
        private const val TAG = "AnasRecognitionSvc"
    }
}
