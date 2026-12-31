package com.anas.ai.voiceid

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.anas.ai.voice.audio.AudioRecorder
import com.anas.ai.ui.design.AnasTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * মালিকের কণ্ঠ এনরোল (৩ x ~৩ সেকেন্ড) এবং লাইভ ভয়েস টেস্ট ডায়ালগ।
 */
object OwnerVoiceEnrollDialog {

    private val PROMPTS_BN = listOf(
        "হ্যালো, আজকের আবহাওয়া কেমন আছে?",
        "আমার ফোনের সব কাজ এখন থেকে তুমি সামলাবে",
        "আমি তোমার মালিক বলছি, শুধু আমার কণ্ঠই চিনবে"
    )

    fun showEnroll(
        context: Context,
        scope: CoroutineScope,
        store: OwnerVoiceStore,
        runner: SpeakerModelRunner,
        onSaved: () -> Unit
    ) {
        if (!SpeakerModelRunner.OWNER_VOICE_MODEL_ENABLED) {
            Toast.makeText(
                context,
                "মালিকের কণ্ঠ যাচাইয়ের মডেলটি APK সাইজ কমানোর জন্য সাময়িকভাবে বন্ধ রাখা হয়েছে।",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val t = AnasTheme.tokens
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }

        val samples = mutableListOf<ByteArray>()
        var recordJob: Job? = null

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        val tvStep = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(t.textPrimary)
            AnasTheme.applyBengaliSafeTypography(this, 1.25f)
        }
        val tvPrompt = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(t.accentBlueDeep)
            setPadding(0, dp(8), 0, dp(10))
            AnasTheme.applyBengaliSafeTypography(this, 1.3f)
        }
        val levelBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        val tvHint = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(t.textSecondary)
            setPadding(0, dp(8), 0, 0)
            AnasTheme.applyBengaliSafeTypography(this, 1.25f)
        }
        root.addView(tvStep)
        root.addView(tvPrompt)
        root.addView(levelBar)
        root.addView(tvHint)

        val dialog = AlertDialog.Builder(context)
            .setTitle("মালিকের কণ্ঠ যোগ করুন (Voiceprint)")
            .setView(root)
            .setPositiveButton("রেকর্ড করুন (৩ সেকেন্ড)", null)
            .setNegativeButton("বাতিল", null)
            .create()

        fun refreshUi(statusNote: String? = null) {
            val idx = samples.size
            if (idx < PROMPTS_BN.size) {
                tvStep.text = "ধাপ ${idx + 1} / ${PROMPTS_BN.size}: নিচের বাক্যটি পরিষ্কারভাবে বলুন"
                tvPrompt.text = "“${PROMPTS_BN[idx]}”"
                tvHint.text = statusNote ?: "শান্ত পরিবেশে ফোনের স্বাভাবিক দূরত্বে কথা বলুন।"
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.text = "রেকর্ড করুন (৩ সেকেন্ড)"
            } else {
                tvStep.text = "৩টি নমুনা সংগ্রহ সম্পন্ন!"
                tvPrompt.text = "এখন আপনার ভয়েসপ্রিন্ট তৈরি ও সেভ হচ্ছে..."
                tvHint.text = statusNote ?: ""
            }
        }

        dialog.setOnShowListener {
            refreshUi()
            val posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            posBtn.setOnClickListener {
                if (recordJob?.isActive == true) return@setOnClickListener
                posBtn.isEnabled = false
                recordJob = scope.launch {
                    tvHint.text = "শুনছি… এখন কথা বলুন (৩.১ সেকেন্ড)..."
                    val pcm = captureFixedAudio(durationMs = 3_100L) { rms ->
                        launch(Dispatchers.Main) {
                            levelBar.progress = (rms * 420f).toInt().coerceIn(0, 100)
                        }
                    }
                    levelBar.progress = 0

                    if (pcm == null || pcm.size < SpeakerModelRunner.INPUT_BYTES) {
                        posBtn.isEnabled = true
                        refreshUi("⚠️ মাইক্রোফোন থেকে যথেষ্ট অডিও পাওয়া যায়নি। আবার চেষ্টা করুন।")
                        return@launch
                    }

                    // Check minimum loudness so blank silence isn't enrolled
                    val peakRms = AudioRecorder.rawRms(pcm)
                    if (peakRms < 0.008f) {
                        posBtn.isEnabled = true
                        refreshUi("⚠️ কণ্ঠ অনেক মৃদু ছিল (নীরব)। একটু জোরে স্পষ্ট করে বলুন।")
                        return@launch
                    }

                    samples += pcm
                    if (samples.size < PROMPTS_BN.size) {
                        posBtn.isEnabled = true
                        refreshUi("✅ নমুনা ${samples.size} সংগৃহীত হয়েছে। এবার পরের বাক্যটি বলুন।")
                    } else {
                        tvHint.text = "🔄 অন-ডিভাইস ভয়েসপ্রিন্ট তৈরি করা হচ্ছে…"
                        val master = withContext(Dispatchers.Default) {
                            runner.enrollFromSamples(samples)
                        }
                        if (master != null) {
                            store.saveOwnerEmbedding(master, samples.size)
                            store.ownerVoiceLockEnabled = true
                            Toast.makeText(
                                context,
                                "মালিকের কণ্ঠ সফলভাবে সেভ ও চালু হয়েছে!",
                                Toast.LENGTH_LONG
                            ).show()
                            dialog.dismiss()
                            onSaved()
                        } else {
                            samples.clear()
                            posBtn.isEnabled = true
                            refreshUi("⚠️ মডেল রান করতে সমস্যা হয়েছে। আবার চেষ্টা করুন।")
                        }
                    }
                }
            }
        }

        dialog.setOnDismissListener {
            recordJob?.cancel()
        }
        dialog.show()
    }

    fun showLiveTest(
        context: Context,
        scope: CoroutineScope,
        store: OwnerVoiceStore,
        runner: SpeakerModelRunner
    ) {
        if (!SpeakerModelRunner.OWNER_VOICE_MODEL_ENABLED) {
            Toast.makeText(
                context,
                "মালিকের কণ্ঠ যাচাইয়ের মডেলটি সাময়িকভাবে বন্ধ রাখা হয়েছে।",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val ownerEmb = store.loadOwnerEmbedding()
        if (ownerEmb == null) {
            Toast.makeText(context, "প্রথমে মালিকের কণ্ঠ যোগ করুন।", Toast.LENGTH_SHORT).show()
            return
        }

        val t = AnasTheme.tokens
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        var testJob: Job? = null

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        val tvInfo = TextView(context).apply {
            text = "নিজের কণ্ঠে বলুন অথবা পাশে কোনো ভিডিও/অন্য মানুষের কথা বাজিয়ে টেস্ট চাপুন (৩ সেকেন্ড)।"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(t.textSecondary)
            AnasTheme.applyBengaliSafeTypography(this, 1.3f)
        }
        val levelBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            setPadding(0, dp(10), 0, dp(10))
        }
        val tvResult = TextView(context).apply {
            text = "প্রস্তুত"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(t.textPrimary)
            AnasTheme.applyBengaliSafeTypography(this, 1.3f)
        }
        root.addView(tvInfo)
        root.addView(levelBar)
        root.addView(tvResult)

        val dialog = AlertDialog.Builder(context)
            .setTitle("মালিকের কণ্ঠ যাচাই (Live Test)")
            .setView(root)
            .setPositiveButton("৩ সেকেন্ড টেস্ট করুন", null)
            .setNegativeButton("বন্ধ করুন", null)
            .create()

        dialog.setOnShowListener {
            val btn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            btn.setOnClickListener {
                if (testJob?.isActive == true) return@setOnClickListener
                btn.isEnabled = false
                tvResult.text = "🎙 শুনছি (৩.১ সেকেন্ড)..."
                testJob = scope.launch {
                    val pcm = captureFixedAudio(durationMs = 3_100L) { rms ->
                        launch(Dispatchers.Main) {
                            levelBar.progress = (rms * 420f).toInt().coerceIn(0, 100)
                        }
                    }
                    levelBar.progress = 0
                    if (pcm == null) {
                        tvResult.text = "⚠️ মাইক্রোফোন খোলা যায়নি।"
                        btn.isEnabled = true
                        return@launch
                    }
                    tvResult.text = "🔄 যাচাই হচ্ছে..."
                    val res = withContext(Dispatchers.Default) {
                        runner.verify(pcm, ownerEmb, store.sensitivity)
                    }
                    btn.isEnabled = true
                    tvResult.text = if (res == null) {
                        "⚠️ অডিও যাচাই করা যায়নি।"
                    } else if (res.isOwner) {
                        String.format(
                            Locale.US,
                            "✅ মালিকের কণ্ঠ শনাক্ত হয়েছে!\nCosine: %.3f • AS-Norm: %.2f • %d ms",
                            res.rawCosine, res.asNormScore, res.inferenceMs
                        )
                    } else {
                        String.format(
                            Locale.US,
                            "🚫 অচেনা কণ্ঠ — লাইভ সেশনে ফিল্টার হবে।\nCosine: %.3f • AS-Norm: %.2f • %d ms",
                            res.rawCosine, res.asNormScore, res.inferenceMs
                        )
                    }
                }
            }
        }
        dialog.setOnDismissListener { testJob?.cancel() }
        dialog.show()
    }

    @SuppressLint("MissingPermission")
    private suspend fun captureFixedAudio(
        durationMs: Long,
        onRms: (Float) -> Unit
    ): ByteArray? = withContext(Dispatchers.IO) {
        val sampleRate = SpeakerModelRunner.SAMPLE_RATE_HZ
        val targetBytes = ((sampleRate * 2L * durationMs) / 1000L).toInt()
        if (!AudioRecorder.acquireEnrollmentLock()) return@withContext null
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            AudioRecorder.releaseEnrollmentLock()
            return@withContext null
        }

        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, 12_800)
            )
        } catch (_: Throwable) {
            AudioRecorder.releaseEnrollmentLock()
            return@withContext null
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            AudioRecorder.releaseEnrollmentLock()
            return@withContext null
        }

        val out = ByteArrayOutputStream(targetBytes)
        val chunk = ByteArray(AudioRecorder.CHUNK_SIZE_BYTES) // 20ms @ 16kHz
        try {
            rec.startRecording()
            while (isActive && out.size() < targetBytes) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n > 0) {
                    out.write(chunk, 0, n)
                    val slice = if (n == chunk.size) chunk else chunk.copyOf(n)
                    onRms(AudioRecorder.rawRms(slice))
                } else {
                    break
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { rec.stop() } catch (_: Throwable) {}
            try { rec.release() } catch (_: Throwable) {}
            AudioRecorder.releaseEnrollmentLock()
        }
        val bytes = out.toByteArray()
        if (bytes.size >= SpeakerModelRunner.MIN_PCM_BYTES) bytes else null
    }
}
