package com.anas.ai.calling.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

data class AudioRouteStatus(
    val speakerAvailable: Boolean,
    val speakerEnabled: Boolean,
    val headsetConnected: Boolean,
    val preferredSpeakerDevice: AudioDeviceInfo?,
    val audioFocusGranted: Boolean,
    val activeRouteDescription: String
)

/**
 * Manages speakerphone routing, headset detection, and Android AudioFocus using standard public APIs.
 * Never assumes speakerphone routing or exclusive call audio capture is guaranteed on every OEM.
 */
class CallAudioRouter(private val context: Context) {

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var focusRequest: AudioFocusRequest? = null
    private var speakerForced = false

    fun inspectRoute(): AudioRouteStatus {
        val am = audioManager ?: return AudioRouteStatus(
            speakerAvailable = false,
            speakerEnabled = false,
            headsetConnected = false,
            preferredSpeakerDevice = null,
            audioFocusGranted = false,
            activeRouteDescription = "AudioManager unavailable"
        )
        val outputs = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } catch (_: Throwable) {
            emptyArray()
        }
        val speaker = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val headset = outputs.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        @Suppress("DEPRECATION")
        val spkOn = try { am.isSpeakerphoneOn } catch (_: Throwable) { false }

        val desc = when {
            headset -> "Headset / Bluetooth"
            spkOn -> "Built-in Speakerphone"
            speaker != null -> "Speaker available (Earpiece/Default active)"
            else -> "Unknown Output Route"
        }

        return AudioRouteStatus(
            speakerAvailable = speaker != null,
            speakerEnabled = spkOn,
            headsetConnected = headset,
            preferredSpeakerDevice = speaker,
            audioFocusGranted = focusRequest != null,
            activeRouteDescription = desc
        )
    }

    @Suppress("DEPRECATION")
    fun prepareSpeakerRoute(onFocusLost: () -> Unit): AudioRouteStatus {
        val am = audioManager ?: return inspectRoute()
        val statusBefore = inspectRoute()
        val focusOk = requestAudioFocus(am, onFocusLost)

        if (!statusBefore.headsetConnected) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && statusBefore.preferredSpeakerDevice != null) {
                    am.setCommunicationDevice(statusBefore.preferredSpeakerDevice)
                    speakerForced = true
                } else {
                    am.isSpeakerphoneOn = true
                    speakerForced = true
                }
            } catch (_: Throwable) {
                // OEM or call policy may restrict changing speakerphone state from third-party app
            }
        }
        return inspectRoute().copy(audioFocusGranted = focusOk)
    }

    @Suppress("DEPRECATION")
    fun releaseRoute() {
        val am = audioManager ?: return
        if (speakerForced) {
            speakerForced = false
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    am.clearCommunicationDevice()
                } else {
                    am.isSpeakerphoneOn = false
                }
            } catch (_: Throwable) {}
        }
        focusRequest?.let { req ->
            try {
                am.abandonAudioFocusRequest(req)
            } catch (_: Throwable) {}
            focusRequest = null
        }
    }

    private fun requestAudioFocus(am: AudioManager, onFocusLost: () -> Unit): Boolean {
        return try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS) {
                        onFocusLost()
                    }
                }
                .build()
            val result = am.requestAudioFocus(req)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusRequest = req
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }
}
