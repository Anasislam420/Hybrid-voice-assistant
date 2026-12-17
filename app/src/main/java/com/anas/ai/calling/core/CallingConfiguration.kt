package com.anas.ai.calling.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistent configuration for ANAS AI 3.0 Automatic AI Calling Agent.
 * Context may be null in JVM unit tests (falls back to in-memory storage).
 */
class CallingConfiguration(context: Context? = null) {

    private val prefs: SharedPreferences? =
        context?.getSharedPreferences("anas_calling_agent_prefs", Context.MODE_PRIVATE)

    private var memMasterEnabled = false
    private var memAutoDetect = true
    private var memWhatsapp = true
    private var memMessenger = true
    private var memImo = true
    private var memAutoActivateApproved = true
    private var memRemoteIdentityDisclosure = true
    private var memRemoteConsentRequired = true
    private var memFloatingStopEnabled = true
    private var memRetainCallTranscripts = false
    private var memRetainCallAudio = false
    private var memOwnerPurposeInstruction = ""
    private var memAudioInputPassed = false
    private var memAudioOutputPassed = false
    private var memFullDuplexPassed = false
    private var memLastEchoStatus = "Unknown"

    var masterEnabled: Boolean
        get() = prefs?.getBoolean("key_calling_master", false) ?: memMasterEnabled
        set(v) {
            memMasterEnabled = v
            prefs?.edit()?.putBoolean("key_calling_master", v)?.apply()
        }

    var automaticCallDetection: Boolean
        get() = prefs?.getBoolean("key_calling_auto_detect", true) ?: memAutoDetect
        set(v) {
            memAutoDetect = v
            prefs?.edit()?.putBoolean("key_calling_auto_detect", v)?.apply()
        }

    var whatsappEnabled: Boolean
        get() = prefs?.getBoolean("key_calling_whatsapp", true) ?: memWhatsapp
        set(v) {
            memWhatsapp = v
            prefs?.edit()?.putBoolean("key_calling_whatsapp", v)?.apply()
        }

    var messengerEnabled: Boolean
        get() = prefs?.getBoolean("key_calling_messenger", true) ?: memMessenger
        set(v) {
            memMessenger = v
            prefs?.edit()?.putBoolean("key_calling_messenger", v)?.apply()
        }

    var imoEnabled: Boolean
        get() = prefs?.getBoolean("key_calling_imo", true) ?: memImo
        set(v) {
            memImo = v
            prefs?.edit()?.putBoolean("key_calling_imo", v)?.apply()
        }

    var autoActivateApprovedContacts: Boolean
        get() = prefs?.getBoolean("key_calling_auto_approved", true) ?: memAutoActivateApproved
        set(v) {
            memAutoActivateApproved = v
            prefs?.edit()?.putBoolean("key_calling_auto_approved", v)?.apply()
        }

    var remoteIdentityDisclosureEnabled: Boolean
        get() = prefs?.getBoolean("key_calling_remote_disclosure", true) ?: memRemoteIdentityDisclosure
        set(v) {
            memRemoteIdentityDisclosure = v
            prefs?.edit()?.putBoolean("key_calling_remote_disclosure", v)?.apply()
        }

    var remoteConsentRequired: Boolean
        get() = prefs?.getBoolean("key_calling_remote_consent", true) ?: memRemoteConsentRequired
        set(v) {
            memRemoteConsentRequired = v
            prefs?.edit()?.putBoolean("key_calling_remote_consent", v)?.apply()
        }

    var floatingStopEnabled: Boolean
        get() = prefs?.getBoolean("key_calling_floating_stop", true) ?: memFloatingStopEnabled
        set(v) {
            memFloatingStopEnabled = v
            prefs?.edit()?.putBoolean("key_calling_floating_stop", v)?.apply()
        }

    /** Privacy default: false — never store full transcripts by default. */
    var retainCallTranscripts: Boolean
        get() = prefs?.getBoolean("key_calling_retain_transcripts", false) ?: memRetainCallTranscripts
        set(v) {
            memRetainCallTranscripts = v
            prefs?.edit()?.putBoolean("key_calling_retain_transcripts", v)?.apply()
        }

    /** Privacy default: false — never record/retain call audio by default. */
    var retainCallAudio: Boolean
        get() = prefs?.getBoolean("key_calling_retain_audio", false) ?: memRetainCallAudio
        set(v) {
            memRetainCallAudio = v
            prefs?.edit()?.putBoolean("key_calling_retain_audio", v)?.apply()
        }

    var ownerPurposeInstruction: String
        get() = prefs?.getString("key_calling_purpose", "") ?: memOwnerPurposeInstruction
        set(v) {
            memOwnerPurposeInstruction = v
            prefs?.edit()?.putString("key_calling_purpose", v)?.apply()
        }

    var audioInputTestPassed: Boolean
        get() = prefs?.getBoolean("key_calling_audio_in_ok", false) ?: memAudioInputPassed
        set(v) {
            memAudioInputPassed = v
            prefs?.edit()?.putBoolean("key_calling_audio_in_ok", v)?.apply()
        }

    var audioOutputTestPassed: Boolean
        get() = prefs?.getBoolean("key_calling_audio_out_ok", false) ?: memAudioOutputPassed
        set(v) {
            memAudioOutputPassed = v
            prefs?.edit()?.putBoolean("key_calling_audio_out_ok", v)?.apply()
        }

    var fullDuplexTestPassed: Boolean
        get() = prefs?.getBoolean("key_calling_duplex_ok", false) ?: memFullDuplexPassed
        set(v) {
            memFullDuplexPassed = v
            prefs?.edit()?.putBoolean("key_calling_duplex_ok", v)?.apply()
        }

    var lastEchoCancellationStatus: String
        get() = prefs?.getString("key_calling_aec_status", "Unknown") ?: memLastEchoStatus
        set(v) {
            memLastEchoStatus = v
            prefs?.edit()?.putString("key_calling_aec_status", v)?.apply()
        }

    fun isAppEnabled(app: SupportedCallingApp): Boolean = when (app) {
        SupportedCallingApp.WHATSAPP -> whatsappEnabled
        SupportedCallingApp.MESSENGER -> messengerEnabled
        SupportedCallingApp.IMO -> imoEnabled
    }
}
