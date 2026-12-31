package com.anas.ai.voice.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * JARVIS-Part-7 (`HeadsetAudioRouter.kt`) থেকে মাইগ্রেট করা অডিও রাউটার।
 * - হেডসেট (Bluetooth SCO/BLE / Wired / USB) যুক্ত থাকলে হেডসেটে রাউট করে।
 * - হেডসেট না থাকলে স্পিকারফোন/লাউডস্পিকারে রাউট করে (ইয়ারপিসে নয়)।
 * - ফিক্স করা বাগ #6: Android 12+ (`Build.VERSION_CODES.S`)-এ `BLUETOOTH_CONNECT` রানটাইম পারমিশন চেক ও `SecurityException` গার্ড।
 */
class HeadsetAudioRouter(private val context: Context) {

    companion object {
        private const val TAG = "HeadsetAudioRouter"
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var isRegistered = false
    private var isScoStarted = false

    @Volatile
    private var cachedIsHeadsetConnected = false

    private val headsetReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            Log.d(TAG, "Audio broadcast received: $action")
            when (action) {
                AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                    val state = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_ERROR)
                    if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                        Log.i(TAG, "Bluetooth SCO connected: microphone active on Bluetooth headset.")
                    } else if (state == AudioManager.SCO_AUDIO_STATE_DISCONNECTED) {
                        Log.i(TAG, "Bluetooth SCO disconnected.")
                        routeToOptimalAudio()
                    }
                }
                Intent.ACTION_HEADSET_PLUG -> {
                    val state = intent.getIntExtra("state", -1)
                    Log.i(TAG, "Wired headset plug state changed: state=$state")
                    routeToOptimalAudio()
                }
                else -> routeToOptimalAudio()
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            routeToOptimalAudio()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            routeToOptimalAudio()
        }
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun start() {
        try {
            if (!isRegistered) {
                val filter = IntentFilter().apply {
                    addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                    addAction(Intent.ACTION_HEADSET_PLUG)
                    if (hasBluetoothConnectPermission()) {
                        addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
                        addAction("android.bluetooth.adapter.action.STATE_CHANGED")
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(headsetReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(headsetReceiver, filter)
                }
                audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)
                isRegistered = true
            }
            routeToOptimalAudio()
        } catch (e: Exception) {
            Log.e(TAG, "Error starting HeadsetAudioRouter: ${e.message}", e)
        }
    }

    fun isHeadsetConnected(): Boolean = cachedIsHeadsetConnected

    @SuppressLint("MissingPermission")
    fun findPreferredSpeakerDevice(): AudioDeviceInfo? {
        return try {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        } catch (_: Throwable) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun findConnectedHeadset(): AudioDeviceInfo? {
        val btAllowed = hasBluetoothConnectPermission()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val available = audioManager.availableCommunicationDevices
                available.firstOrNull { device ->
                    when (device.type) {
                        AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        AudioDeviceInfo.TYPE_USB_HEADSET -> true
                        AudioDeviceInfo.TYPE_BLE_HEADSET,
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> btAllowed
                        else -> false
                    }
                }
            } else {
                val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                inputs.firstOrNull { device ->
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        device.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException reading communication devices: ${se.message}")
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun routeToOptimalAudio() {
        try {
            val targetHeadset = findConnectedHeadset()
            cachedIsHeadsetConnected = (targetHeadset != null)

            if (targetHeadset != null) {
                val isBtDevice = targetHeadset.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    targetHeadset.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                if (isBtDevice && !hasBluetoothConnectPermission()) {
                    Log.w(TAG, "BLUETOOTH_CONNECT permission missing; falling back to loudspeaker.")
                    routeToSpeakerphone()
                    return
                }

                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val success = audioManager.setCommunicationDevice(targetHeadset)
                    Log.i(TAG, "setCommunicationDevice: ${targetHeadset.productName} -> success=$success")
                } else if (isBtDevice && audioManager.isBluetoothScoAvailableOffCall && !audioManager.isBluetoothScoOn) {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                    isScoStarted = true
                }
                audioManager.isSpeakerphoneOn = false
            } else {
                routeToSpeakerphone()
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "Bluetooth permission denied while routing audio: ${se.message}")
            routeToSpeakerphone()
        } catch (e: Exception) {
            Log.w(TAG, "Failed in routeToOptimalAudio: ${e.message}")
        }
    }

    private fun routeToSpeakerphone() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                audioManager.clearCommunicationDevice()
            } catch (_: Throwable) {}
        }
        if (isScoStarted) {
            try {
                audioManager.stopBluetoothSco()
                audioManager.isBluetoothScoOn = false
            } catch (_: Exception) {}
            isScoStarted = false
        }
        audioManager.mode = AudioManager.MODE_NORMAL
        audioManager.isSpeakerphoneOn = true
    }

    fun stop() {
        try {
            if (isRegistered) {
                try {
                    context.unregisterReceiver(headsetReceiver)
                } catch (_: Exception) {}
                try {
                    audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
                } catch (_: Exception) {}
                isRegistered = false
            }
            routeToSpeakerphone()
            cachedIsHeadsetConnected = false
            Log.i(TAG, "HeadsetAudioRouter stopped, speakerphone active.")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping HeadsetAudioRouter: ${e.message}", e)
        }
    }
}
