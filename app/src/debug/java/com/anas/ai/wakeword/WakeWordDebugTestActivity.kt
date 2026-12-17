package com.anas.ai.wakeword

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.anas.ai.audio.AudioRecorder
import com.anas.ai.databinding.ActivityWakeWordDebugBinding
import java.util.Locale

/**
 * শুধুমাত্র Debug বিল্ডের জন্য Wake-Word টেস্ট স্ক্রিন (Step 2)।
 * এখানে লাইভ RMS, গেট স্ট্যাটাস, লাইভ স্কোর, ডিটেকশন কাউন্ট, থ্রেশহোল্ড ও AudioSource পরীক্ষা করা যায়।
 */
class WakeWordDebugTestActivity : AppCompatActivity() {

    private lateinit var b: ActivityWakeWordDebugBinding
    private val recorder = AudioRecorder()
    private val gate = AdaptiveEnergyGate()
    private var engine: OpenWakeWordEngine? = null
    private var hub: WakeWordHubController? = null

    private var selectedAudioSource = MediaRecorder.AudioSource.VOICE_COMMUNICATION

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
            classifierAssetPath = "wakeword/hey_jarvis_v0.1.tflite",
            config = WakeWordConfig(modelName = "hey_jarvis", threshold = 0.5f, consecutiveFrames = 2)
        ).also { engine = it }

        if (!eng.isReady) {
            b.swWakeWord.isChecked = false
            Toast.makeText(this, "WakeWord model load failed", Toast.LENGTH_SHORT).show()
            return
        }

        val controller = WakeWordHubController(recorder, eng, gate, enableBeepOnDetect = true)
        hub = controller
        val started = controller.start(
            scope = lifecycleScope,
            audioSource = selectedAudioSource,
            onTelemetry = { rms, open, score, detections ->
                runOnUiThread {
                    val stateStr = if (open) "OPEN" else "CLOSED"
                    b.tvLiveRms.text = String.format(
                        Locale.US,
                        "Live RMS: %.4f  [GATE: %s | th=%.4f]",
                        rms, stateStr, gate.currentThreshold()
                    )
                    b.tvLiveScore.text = String.format(Locale.US, "Live Score: %.4f", score)
                    b.tvDetectionCount.text = "Detection Count: $detections"
                }
            }
        )
        if (!started) {
            b.swWakeWord.isChecked = false
            Toast.makeText(this, "AudioRecord start failed", Toast.LENGTH_SHORT).show()
        }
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
