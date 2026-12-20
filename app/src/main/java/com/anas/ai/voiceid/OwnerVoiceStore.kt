package com.anas.ai.voiceid

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * মালিকের এনরোল করা Voiceprint (`192-D` L2-normalized vector), লক সুইচ এবং সেন্সিটিভিটি
 * শুধুমাত্র ডিভাইসের `EncryptedSharedPreferences`-এ লোকালি সংরক্ষণ করে।
 */
class OwnerVoiceStore(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    var ownerVoiceLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOCK_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCK_ENABLED, value).apply()

    var sensitivity: OwnerVoiceSensitivity
        get() = OwnerVoiceSensitivity.fromKey(prefs.getString(KEY_SENSITIVITY, OwnerVoiceSensitivity.BALANCED.key))
        set(value) = prefs.edit().putString(KEY_SENSITIVITY, value.key).apply()

    var enrolledSampleCount: Int
        get() = prefs.getInt(KEY_SAMPLE_COUNT, 0)
        private set(value) = prefs.edit().putInt(KEY_SAMPLE_COUNT, value).apply()

    var enrolledAtMs: Long
        get() = prefs.getLong(KEY_ENROLLED_AT, 0L)
        private set(value) = prefs.edit().putLong(KEY_ENROLLED_AT, value).apply()

    fun hasEnrolledVoiceprint(): Boolean = loadOwnerEmbedding() != null

    fun saveOwnerEmbedding(embedding: FloatArray, sampleCount: Int) {
        val normalized = CohortScorer.l2Normalize(embedding)
        val encoded = encodeFloatArray(normalized)
        prefs.edit()
            .putString(KEY_VOICEPRINT_B64, encoded)
            .putInt(KEY_SAMPLE_COUNT, sampleCount)
            .putLong(KEY_ENROLLED_AT, System.currentTimeMillis())
            .apply()
    }

    fun loadOwnerEmbedding(): FloatArray? {
        val b64 = prefs.getString(KEY_VOICEPRINT_B64, null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { decodeFloatArray(b64) }.getOrNull()
    }

    fun clearOwnerVoiceprint() {
        prefs.edit()
            .remove(KEY_VOICEPRINT_B64)
            .remove(KEY_SAMPLE_COUNT)
            .remove(KEY_ENROLLED_AT)
            .putBoolean(KEY_LOCK_ENABLED, false)
            .apply()
    }

    companion object {
        private const val PREF_FILE = "anas_owner_voice_enc"
        private const val KEY_LOCK_ENABLED = "owner_voice_lock_enabled"
        private const val KEY_SENSITIVITY = "owner_voice_sensitivity"
        private const val KEY_VOICEPRINT_B64 = "owner_voiceprint_b64"
        private const val KEY_SAMPLE_COUNT = "owner_voice_sample_count"
        private const val KEY_ENROLLED_AT = "owner_voice_enrolled_at_ms"

        fun encodeFloatArray(arr: FloatArray): String {
            val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in arr) bb.putFloat(v)
            return Base64.getEncoder().encodeToString(bb.array())
        }

        fun decodeFloatArray(b64: String): FloatArray? {
            val raw = Base64.getDecoder().decode(b64.trim())
            if (raw.isEmpty() || raw.size % 4 != 0) return null
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val out = FloatArray(raw.size / 4)
            for (i in out.indices) out[i] = bb.float
            CohortScorer.l2NormalizeInPlace(out)
            return out
        }

        private fun createEncryptedPrefs(context: Context): SharedPreferences = try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREF_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            context.getSharedPreferences(PREF_FILE + "_fb", Context.MODE_PRIVATE)
        }
    }
}
