package com.anas.ai.audio

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.max

/**
 * অন-ডিভাইস Silero VAD TFLite রানার (`assets/vad/silero_vad.tflite`)।
 * - প্রতি 512 স্যাম্পলের (32ms @ 16 kHz) ফ্রেমে `h [2, 1, 64]` ও `c [2, 1, 64]` LSTM স্টেট ধরে রাখে।
 * - 40ms (640 samples) সহ যেকোনো 16 kHz PCM16 চাঙ্ককে অভ্যন্তরীণ বাফারে 512 স্যাম্পল করে ভাগ করে
 *   speech probability (`0.0f..1.0f`) বের করে।
 * - মডেল না থাকলে ক্র্যাশ না করে `isAvailable = false` অবস্থায় নিরাপদে থাকে।
 */
class SileroVadRunner(context: Context? = null) {

    private val lock = Any()
    private var interpreter: Interpreter? = null

    @Volatile
    var isAvailable: Boolean = false
        private set

    @Volatile
    var lastProbability: Float = 0f
        private set

    private var xInIdx = 0
    private var hInIdx = 1
    private var cInIdx = 2
    private var probOutIdx = 0
    private var hOutIdx = 1
    private var cOutIdx = 2

    private val hState = FloatArray(STATE_SIZE)
    private val cState = FloatArray(STATE_SIZE)
    private val accum512 = FloatArray(WINDOW_SAMPLES)
    private var accumCount = 0

    private val xBuf = ByteBuffer.allocateDirect(WINDOW_SAMPLES * 4).order(ByteOrder.nativeOrder())
    private val hBuf = ByteBuffer.allocateDirect(STATE_SIZE * 4).order(ByteOrder.nativeOrder())
    private val cBuf = ByteBuffer.allocateDirect(STATE_SIZE * 4).order(ByteOrder.nativeOrder())
    private val probOutBuf = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
    private val hOutBuf = ByteBuffer.allocateDirect(STATE_SIZE * 4).order(ByteOrder.nativeOrder())
    private val cOutBuf = ByteBuffer.allocateDirect(STATE_SIZE * 4).order(ByteOrder.nativeOrder())

    init {
        if (context != null) {
            tryLoadFromAssets(context.applicationContext.assets)
        }
    }

    private fun tryLoadFromAssets(am: AssetManager) {
        try {
            val vadFiles = am.list(ASSET_DIR)?.toSet().orEmpty()
            if (!vadFiles.contains(MODEL_NAME)) {
                isAvailable = false
                return
            }
            val opts = Interpreter.Options().apply { setNumThreads(1) }
            val tfl = Interpreter(mapAsset(am, "$ASSET_DIR/$MODEL_NAME"), opts)
            tfl.allocateTensors()
            resolveTensorIndices(tfl)
            interpreter = tfl
            isAvailable = true
            Log.i(TAG, "Silero VAD loaded ($ASSET_DIR/$MODEL_NAME) inputs=[x=$xInIdx,h=$hInIdx,c=$cInIdx]")
        } catch (t: Throwable) {
            Log.w(TAG, "Silero VAD disabled (fallback to RMS+ZCR): ${t.message}")
            close()
        }
    }

    private fun resolveTensorIndices(tfl: Interpreter) {
        val inCount = tfl.inputTensorCount
        for (i in 0 until inCount) {
            val t = tfl.getInputTensor(i)
            val name = t.name().lowercase()
            val elems = t.numElements()
            when {
                elems == WINDOW_SAMPLES -> xInIdx = i
                elems == STATE_SIZE && name.contains("h") -> hInIdx = i
                elems == STATE_SIZE && name.contains("c") -> cInIdx = i
            }
        }
        val outCount = tfl.outputTensorCount
        var stateAssigned = 0
        for (i in 0 until outCount) {
            val t = tfl.getOutputTensor(i)
            val elems = t.numElements()
            if (elems == 1) {
                probOutIdx = i
            } else if (elems == STATE_SIZE) {
                if (stateAssigned == 0) {
                    hOutIdx = i
                    stateAssigned++
                } else {
                    cOutIdx = i
                }
            }
        }
    }

    private fun mapAsset(am: AssetManager, path: String): ByteBuffer {
        am.openFd(path).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                return fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            }
        }
    }

    fun resetState() {
        synchronized(lock) {
            hState.fill(0f)
            cState.fill(0f)
            accum512.fill(0f)
            accumCount = 0
            lastProbability = 0f
        }
    }

    /**
     * ১৬ kHz PCM16 চাঙ্ক (যেমন 40ms = 640 স্যাম্পল বা 32ms = 512 স্যাম্পল) প্রসেস করে
     * সর্বশেষ সর্বোচ্চ speech probability (`0.0f..1.0f`) দেয়। মডেল না থাকলে `-1f` ফেরত দেয়।
     */
    fun processPcm16(pcm16k: ByteArray): Float {
        if (!isAvailable || pcm16k.size < 2) return -1f
        val totalSamples = pcm16k.size / 2
        synchronized(lock) {
            val tfl = interpreter ?: return -1f
            var maxProbInChunk = -1f
            var idx = 0
            while (idx < totalSamples) {
                val needed = WINDOW_SAMPLES - accumCount
                val toCopy = minOf(needed, totalSamples - idx)
                for (i in 0 until toCopy) {
                    val bPos = (idx + i) * 2
                    val lo = pcm16k[bPos].toInt() and 0xFF
                    val hi = pcm16k[bPos + 1].toInt()
                    val s = (hi shl 8) or lo
                    accum512[accumCount + i] = (s / 32768f).coerceIn(-1f, 1f)
                }
                accumCount += toCopy
                idx += toCopy

                if (accumCount >= WINDOW_SAMPLES) {
                    accumCount = 0
                    val prob = runWindowLocked(tfl, accum512)
                    maxProbInChunk = max(maxProbInChunk, prob)
                }
            }
            return if (maxProbInChunk >= 0f) {
                lastProbability = maxProbInChunk
                maxProbInChunk
            } else {
                lastProbability
            }
        }
    }

    fun processFloat512(frame512: FloatArray): Float {
        if (!isAvailable || frame512.size < WINDOW_SAMPLES) return -1f
        synchronized(lock) {
            val tfl = interpreter ?: return -1f
            val prob = runWindowLocked(tfl, frame512)
            lastProbability = prob
            return prob
        }
    }

    private fun runWindowLocked(tfl: Interpreter, frame512: FloatArray): Float {
        xBuf.clear()
        xBuf.asFloatBuffer().put(frame512, 0, WINDOW_SAMPLES)
        xBuf.rewind()

        hBuf.clear()
        hBuf.asFloatBuffer().put(hState)
        hBuf.rewind()

        cBuf.clear()
        cBuf.asFloatBuffer().put(cState)
        cBuf.rewind()

        probOutBuf.clear()
        hOutBuf.clear()
        cOutBuf.clear()

        val inputs = arrayOfNulls<Any>(3)
        inputs[xInIdx] = xBuf
        inputs[hInIdx] = hBuf
        inputs[cInIdx] = cBuf

        val outputs = HashMap<Int, Any>(3)
        outputs[probOutIdx] = probOutBuf
        outputs[hOutIdx] = hOutBuf
        outputs[cOutIdx] = cOutBuf

        tfl.runForMultipleInputsOutputs(inputs, outputs)

        probOutBuf.rewind()
        val prob = probOutBuf.asFloatBuffer().get(0).coerceIn(0f, 1f)

        hOutBuf.rewind()
        hOutBuf.asFloatBuffer().get(hState)

        cOutBuf.rewind()
        cOutBuf.asFloatBuffer().get(cState)

        return prob
    }

    fun close() {
        synchronized(lock) {
            isAvailable = false
            runCatching { interpreter?.close() }
            interpreter = null
            resetState()
        }
    }

    companion object {
        private const val TAG = "SileroVadRunner"
        const val ASSET_DIR = "vad"
        const val MODEL_NAME = "silero_vad.tflite"
        const val WINDOW_SAMPLES = 512
        const val STATE_SIZE = 128 // [2, 1, 64] / [1, 2, 64]
    }
}
