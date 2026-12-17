package com.anas.ai.wakeword

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Environment
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.anas.ai.audio.AudioRecorder
import com.anas.ai.databinding.ActivityWakeWordDebugBinding
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * শুধুমাত্র Debug বিল্ডের জন্য Wake-Word টেস্ট স্ক্রিন:
 * - মডেল বাছাই (hey_jarvis / alexa)
 * - Gate Bypass, Peak RMS/Score, Reset Stats, 4s WAV Save ডায়াগনস্টিকস
 * - AudioSource (VOICE_COMMUNICATION / VOICE_RECOGNITION) ও থ্রেশহোল্ড টিউনিং
 */
class WakeWordDebugTestActivity : AppCompatActivity() {

    private lateinit var b: ActivityWakeWordDebugBinding
    private val recorder = AudioRecorder()
    private val gate = AdaptiveEnergyGate()
    private var engine: OpenWakeWordEngine? = null
    private var hub: WakeWordHubController? = null

    private var selectedAudioSource = MediaRecorder.AudioSource.VOICE_COMMUNICATION
    private var selectedModelName = "hey_jarvis"
    private var selectedModelAsset = "wakeword/hey_jarvis_v0.1.tflite"
    private var gateBypass = false

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startHub() else {
            b.swWakeWord.isChecked = false
            Toast.makeText(this, "RECORD_AUDIO অনুমতি প্রয়োজন", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityWakeWordDebugBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.sbThreshold.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val thresh = (progress + 1) / 1000f // 0.001f .. 0.050f
                gate.baseThresholdRms = thresh
                b.tvThresholdLabel.text = String.format(Locale.US, "Gate Base Threshold: %.3f", thresh)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        b.swAdaptive.setOnCheckedChangeListener { _, isChecked ->
            gate.adaptiveEnabled = isChecked
        }

        b.swGateBypass.setOnCheckedChangeListener { _, isChecked ->
            gateBypass = isChecked
            hub?.bypassGate = isChecked
        }

        b.rgModel.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == b.rbModelAlexa.id) {
                selectedModelName = "alexa"
                selectedModelAsset = "wakeword/alexa_v0.1.tflite"
            } else {
                selectedModelName = "hey_jarvis"
                selectedModelAsset = "wakeword/hey_jarvis_v0.1.tflite"
            }
            val wasRunning = hub?.isRunning == true
            stopHub()
            engine?.close()
            engine = null
            if (wasRunning) startHub()
        }

        b.rgAudioSource.setOnCheckedChangeListener { _, checkedId ->
            selectedAudioSource = if (checkedId == b.rbVoiceRec.id) {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            } else {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            }
            if (hub?.isRunning == true) {
                stopHub()
                startHub()
            }
        }

        b.btnResetStats.setOnClickListener {
            hub?.resetStats()
            b.tvPeakStats.text = "Peak RMS: 0.0000 | Peak Score: 0.0000"
            b.tvDetectionCount.text = "Detection Count: 0"
        }

        b.btnSaveWav.setOnClickListener {
            saveRingBufferAsWav()
        }

        b.swWakeWord.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    startHub()
                } else {
                    permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            } else {
                stopHub()
            }
        }
    }

    private fun startHub() {
        if (hub?.isRunning == true) return
        val eng = engine ?: OpenWakeWordEngine.fromAssets(
            context = this,
            classifierAssetPath = selectedModelAsset,
            config = WakeWordConfig(modelName = selectedModelName, threshold = 0.5f, consecutiveFrames = 2)
        ).also { engine = it }

        if (!eng.isReady) {
            b.swWakeWord.isChecked = false
            Toast.makeText(this, "WakeWord model load failed: $selectedModelName", Toast.LENGTH_SHORT).show()
            return
        }

        val controller = WakeWordHubController(recorder, eng, gate, enableBeepOnDetect = true).apply {
            bypassGate = gateBypass
        }
        hub = controller
        val started = controller.start(
            scope = lifecycleScope,
            audioSource = selectedAudioSource,
            onTelemetry = { rms, open, score, detections ->
                runOnUiThread {
                    val stateStr = if (controller.bypassGate) "BYPASS" else if (open) "OPEN" else "CLOSED"
                    b.tvLiveRms.text = String.format(
                        Locale.US,
                        "Live RMS: %.4f  [GATE: %s | th=%.4f]",
                        rms, stateStr, gate.currentThreshold()
                    )
                    b.tvLiveScore.text = String.format(Locale.US, "Live Score (%s): %.4f", selectedModelName, score)
                    b.tvPeakStats.text = String.format(
                        Locale.US,
                        "Peak RMS: %.4f | Peak Score: %.4f",
                        controller.peakRms, controller.peakScore
                    )
                    b.tvDetectionCount.text = "Detection Count: $detections"
                }
            }
        )
        if (!started) {
            b.swWakeWord.isChecked = false
            Toast.makeText(this, "AudioRecord start failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveRingBufferAsWav() {
        val pcm = recorder.ringBuffer.readAll()
        if (pcm.isEmpty()) {
            Toast.makeText(this, "Ring buffer খালি — আগে ইঞ্জিন চালু করুন", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val dir = getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, "wakeword_diag_${selectedModelName}_${System.currentTimeMillis()}.wav")
            FileOutputStream(outFile).use { fos ->
                fos.write(buildWavHeader(pcm.size, AudioRecorder.RATE, 1, 16))
                fos.write(pcm)
            }
            b.tvWavPath.text = "WAV saved (${pcm.size / 32000f}s): ${outFile.absolutePath}"
            Toast.makeText(this, "Saved: ${outFile.name}", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "WAV save failed: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildWavHeader(pcmBytes: Int, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + pcmBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1.toShort()) // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign)
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(pcmBytes)
        return buf.array()
    }

    private fun stopHub() {
        hub?.stop()
        hub = null
    }

    override fun onDestroy() {
        stopHub()
        engine?.close()
        engine = null
        super.onDestroy()
    }
}
