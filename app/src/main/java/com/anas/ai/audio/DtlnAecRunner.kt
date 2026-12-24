package com.anas.ai.audio

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * ওপেন-সোর্স DTLN-AEC 128 (`assets/aec/dtln_aec_128_1.tflite` ও `dtln_aec_128_2.tflite`) রানার।
 * - ৫১২-পয়েন্ট রিয়েল FFT (১২৮-স্যাম্পল হপ, ৫০% ওভারল্যাপ / ৩৮৪ কন্টেক্সট)।
 * - Stage 1 (`dtln_aec_128_1.tflite`): near-end & far-end magnitude [1,1,257] + LSTM state [1,2,128,2] -> freq mask [1,1,257]।
 * - Stage 2 (`dtln_aec_128_2.tflite`): IFFT masked mic [1,1,512] + far-end [1,1,512] + LSTM state [1,2,128,2] -> cleaned time frame [1,1,512]।
 * - টেন্সর ইনডেক্স রানটাইমে শেপ ও নাম অনুযায়ী ডাইনামিকভাবে ম্যাপ করে।
 */
class DtlnAecRunner(context: Context? = null) {

    private val lock = Any()
    private var model1: Interpreter? = null
    private var model2: Interpreter? = null

    @Volatile
    var isAvailable: Boolean = false
        private set

    // রানটাইম ডাইনামিক টেন্সর ইনডেক্স
    private var m1MicInIdx = 0
    private var m1StateInIdx = 1
    private var m1LpbInIdx = 2
    private var m1MaskOutIdx = 0
    private var m1StateOutIdx = 1

    private var m2MicInIdx = 0
    private var m2StateInIdx = 1
    private var m2LpbInIdx = 2
    private var m2WaveOutIdx = 0
    private var m2StateOutIdx = 1

    // LSTM স্টেট ও ৫১২/১২৮ স্ট্রিমিং বাফার
    private val m1State = FloatArray(LSTM_STATE_SIZE)
    private val m2State = FloatArray(LSTM_STATE_SIZE)
    private val micBuffer512 = FloatArray(BLOCK_LEN)
    private val lpbBuffer512 = FloatArray(BLOCK_LEN)
    private val outBuffer512 = FloatArray(BLOCK_LEN)

    // ১২৮-স্যাম্পল হপে না মিললে অবশিষ্ট স্যাম্পল জমা রাখার স্ক্র্যাচ
    private val pendingMic = FloatArray(BLOCK_HOP * 2)
    private val pendingLpb = FloatArray(BLOCK_HOP * 2)
    private var pendingCount = 0

    // FFT ও মডেল ডাইরেক্ট বাফার
    private val fftRe = FloatArray(BLOCK_LEN)
    private val fftIm = FloatArray(BLOCK_LEN)
    private val lpbRe = FloatArray(BLOCK_LEN)
    private val lpbIm = FloatArray(BLOCK_LEN)
    private val micMag = FloatArray(FFT_BINS)
    private val lpbMag = FloatArray(FFT_BINS)
    private val maskOut = FloatArray(FFT_BINS)
    private val estTime512 = FloatArray(BLOCK_LEN)
    private val cleanBlock512 = FloatArray(BLOCK_LEN)

    private val m1MicBuf = ByteBuffer.allocateDirect(FFT_BINS * 4).order(ByteOrder.nativeOrder())
    private val m1LpbBuf = ByteBuffer.allocateDirect(FFT_BINS * 4).order(ByteOrder.nativeOrder())
    private val m1StateInBuf = ByteBuffer.allocateDirect(LSTM_STATE_SIZE * 4).order(ByteOrder.nativeOrder())
    private val m1MaskOutBuf = ByteBuffer.allocateDirect(FFT_BINS * 4).order(ByteOrder.nativeOrder())
    private val m1StateOutBuf = ByteBuffer.allocateDirect(LSTM_STATE_SIZE * 4).order(ByteOrder.nativeOrder())

    private val m2MicBuf = ByteBuffer.allocateDirect(BLOCK_LEN * 4).order(ByteOrder.nativeOrder())
    private val m2LpbBuf = ByteBuffer.allocateDirect(BLOCK_LEN * 4).order(ByteOrder.nativeOrder())
    private val m2StateInBuf = ByteBuffer.allocateDirect(LSTM_STATE_SIZE * 4).order(ByteOrder.nativeOrder())
    private val m2WaveOutBuf = ByteBuffer.allocateDirect(BLOCK_LEN * 4).order(ByteOrder.nativeOrder())
    private val m2StateOutBuf = ByteBuffer.allocateDirect(LSTM_STATE_SIZE * 4).order(ByteOrder.nativeOrder())

    init {
        if (context != null) {
            tryLoadFromAssets(context.applicationContext.assets)
        }
    }

    private fun tryLoadFromAssets(am: AssetManager) {
        try {
            val list = am.list(ASSET_DIR)?.toSet().orEmpty()
            if (!list.contains(MODEL1_NAME) || !list.contains(MODEL2_NAME)) {
                isAvailable = false
                return
            }
            val opts = Interpreter.Options().apply { setNumThreads(1) }
            val tfl1 = Interpreter(mapAsset(am, "$ASSET_DIR/$MODEL1_NAME"), opts).apply { allocateTensors() }
            val tfl2 = Interpreter(mapAsset(am, "$ASSET_DIR/$MODEL2_NAME"), opts).apply { allocateTensors() }

            resolveModel1Indices(tfl1)
            resolveModel2Indices(tfl2)

            model1 = tfl1
            model2 = tfl2
            isAvailable = true
            Log.i(
                TAG,
                "Neural DTLN-AEC loaded | m1=[mic:$m1MicInIdx,lpb:$m1LpbInIdx,st:$m1StateInIdx] m2=[mic:$m2MicInIdx,lpb:$m2LpbInIdx,st:$m2StateInIdx]"
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Neural DTLN-AEC disabled (using pure DSP NLMS): ${t.message}")
            close()
        }
    }

    private fun resolveModel1Indices(tfl: Interpreter) {
        val inputs = (0 until tfl.inputTensorCount).map { i ->
            val t = tfl.getInputTensor(i)
            TensorSpec(i, t.name(), t.shape(), t.numElements())
        }
        val outputs = (0 until tfl.outputTensorCount).map { i ->
            val t = tfl.getOutputTensor(i)
            TensorSpec(i, t.name(), t.shape(), t.numElements())
        }
        val mapped = resolveModelMapping(
            inputs = inputs,
            outputs = outputs,
            signalWidth = FFT_BINS,
            micNameHint = "input_3",
            lpbNameHint = "input_4"
        )
        m1MicInIdx = mapped.micInIdx
        m1LpbInIdx = mapped.lpbInIdx
        m1StateInIdx = mapped.stateInIdx
        m1MaskOutIdx = mapped.signalOutIdx
        m1StateOutIdx = mapped.stateOutIdx
    }

    private fun resolveModel2Indices(tfl: Interpreter) {
        val inputs = (0 until tfl.inputTensorCount).map { i ->
            val t = tfl.getInputTensor(i)
            TensorSpec(i, t.name(), t.shape(), t.numElements())
        }
        val outputs = (0 until tfl.outputTensorCount).map { i ->
            val t = tfl.getOutputTensor(i)
            TensorSpec(i, t.name(), t.shape(), t.numElements())
        }
        val mapped = resolveModelMapping(
            inputs = inputs,
            outputs = outputs,
            signalWidth = BLOCK_LEN,
            micNameHint = "input_6",
            lpbNameHint = "input_7"
        )
        m2MicInIdx = mapped.micInIdx
        m2LpbInIdx = mapped.lpbInIdx
        m2StateInIdx = mapped.stateInIdx
        m2WaveOutIdx = mapped.signalOutIdx
        m2StateOutIdx = mapped.stateOutIdx
    }

    private fun mapAsset(am: AssetManager, path: String): ByteBuffer {
        am.openFd(path).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                return fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            m1State.fill(0f)
            m2State.fill(0f)
            micBuffer512.fill(0f)
            lpbBuffer512.fill(0f)
            outBuffer512.fill(0f)
            pendingMic.fill(0f)
            pendingLpb.fill(0f)
            pendingCount = 0
        }
    }

    /**
     * ১৬ kHz normalized float অডিও (`micPcm16k` ও সমদৈর্ঘ্যের `farEndRef16k`) প্রসেস করে
     * DTLN-AEC দিয়ে ইকো-মুক্ত `FloatArray` রিটার্ন করে।
     */
    fun process(micPcm16k: FloatArray, farEndRef16k: FloatArray): FloatArray {
        val len = min(micPcm16k.size, farEndRef16k.size)
        if (!isAvailable || len <= 0) return micPcm16k
        val out = FloatArray(len)

        synchronized(lock) {
            val tfl1 = model1 ?: return micPcm16k
            val tfl2 = model2 ?: return micPcm16k

            try {
                var inOffset = 0
                var outOffset = 0

                // আগের অবশিষ্ট স্যাম্পল থাকলে প্রথমে পূর্ণ ১২৮-স্যাম্পল হপ বানানো
                if (pendingCount > 0) {
                    val fill = min(BLOCK_HOP - pendingCount, len)
                    System.arraycopy(micPcm16k, 0, pendingMic, pendingCount, fill)
                    System.arraycopy(farEndRef16k, 0, pendingLpb, pendingCount, fill)
                    pendingCount += fill
                    inOffset += fill
                    if (pendingCount == BLOCK_HOP) {
                        val hopOut = runHopLocked(tfl1, tfl2, pendingMic, 0, pendingLpb, 0)
                        val writeCount = min(BLOCK_HOP, len - outOffset)
                        System.arraycopy(hopOut, 0, out, outOffset, writeCount)
                        outOffset += writeCount
                        pendingCount = 0
                    }
                }

                while (inOffset + BLOCK_HOP <= len) {
                    val hopOut = runHopLocked(tfl1, tfl2, micPcm16k, inOffset, farEndRef16k, inOffset)
                    System.arraycopy(hopOut, 0, out, outOffset, BLOCK_HOP)
                    inOffset += BLOCK_HOP
                    outOffset += BLOCK_HOP
                }

                val rem = len - inOffset
                if (rem > 0) {
                    System.arraycopy(micPcm16k, inOffset, pendingMic, pendingCount, rem)
                    System.arraycopy(farEndRef16k, inOffset, pendingLpb, pendingCount, rem)
                    pendingCount += rem
                    while (outOffset < len) {
                        out[outOffset] = micPcm16k[outOffset] * 0.25f
                        outOffset++
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "DTLN-AEC inference failed; falling back to DSP NLMS: ${t.message}", t)
                close()
                return micPcm16k
            }
        }
        return out
    }

    private fun runHopLocked(
        tfl1: Interpreter,
        tfl2: Interpreter,
        micSrc: FloatArray,
        micStart: Int,
        lpbSrc: FloatArray,
        lpbStart: Int
    ): FloatArray {
        // ৫১২ বাফারে ৩৮৪ কন্টেক্সট শিফট + নতুন ১২৮ স্যাম্পল যোগ
        System.arraycopy(micBuffer512, BLOCK_HOP, micBuffer512, 0, CONTEXT_SAMPLES)
        System.arraycopy(micSrc, micStart, micBuffer512, CONTEXT_SAMPLES, BLOCK_HOP)

        System.arraycopy(lpbBuffer512, BLOCK_HOP, lpbBuffer512, 0, CONTEXT_SAMPLES)
        System.arraycopy(lpbSrc, lpbStart, lpbBuffer512, CONTEXT_SAMPLES, BLOCK_HOP)

        // ১. ৫১২-পয়েন্ট রিয়েল FFT (near-end ও far-end)
        System.arraycopy(micBuffer512, 0, fftRe, 0, BLOCK_LEN)
        fftIm.fill(0f)
        fft512(fftRe, fftIm, inverse = false)

        System.arraycopy(lpbBuffer512, 0, lpbRe, 0, BLOCK_LEN)
        lpbIm.fill(0f)
        fft512(lpbRe, lpbIm, inverse = false)

        for (k in 0 until FFT_BINS) {
            micMag[k] = hypot(fftRe[k], fftIm[k])
            lpbMag[k] = hypot(lpbRe[k], lpbIm[k])
        }

        // ২. Stage 1 Inference (Frequency-Domain Masking)
        m1MicBuf.clear()
        m1MicBuf.asFloatBuffer().put(micMag)
        m1MicBuf.rewind()

        m1LpbBuf.clear()
        m1LpbBuf.asFloatBuffer().put(lpbMag)
        m1LpbBuf.rewind()

        m1StateInBuf.clear()
        m1StateInBuf.asFloatBuffer().put(m1State)
        m1StateInBuf.rewind()

        m1MaskOutBuf.clear()
        m1StateOutBuf.clear()

        val in1 = arrayOfNulls<Any>(3)
        in1[m1MicInIdx] = m1MicBuf
        in1[m1LpbInIdx] = m1LpbBuf
        in1[m1StateInIdx] = m1StateInBuf

        val out1 = HashMap<Int, Any>(2)
        out1[m1MaskOutIdx] = m1MaskOutBuf
        out1[m1StateOutIdx] = m1StateOutBuf

        tfl1.runForMultipleInputsOutputs(in1, out1)

        m1MaskOutBuf.rewind()
        m1MaskOutBuf.asFloatBuffer().get(maskOut)
        m1StateOutBuf.rewind()
        m1StateOutBuf.asFloatBuffer().get(m1State)

        // ৩. মাস্ক প্রয়োগ ও হার্মিশিয়ান সিমেট্রি রেখে IFFT
        for (k in 0 until FFT_BINS) {
            val m = maskOut[k]
            fftRe[k] *= m
            fftIm[k] *= m
            if (k in 1 until (FFT_BINS - 1)) {
                fftRe[BLOCK_LEN - k] = fftRe[k]
                fftIm[BLOCK_LEN - k] = -fftIm[k]
            }
        }
        fftIm[0] = 0f
        fftIm[FFT_BINS - 1] = 0f
        fft512(fftRe, fftIm, inverse = true)
        System.arraycopy(fftRe, 0, estTime512, 0, BLOCK_LEN)

        // ৪. Stage 2 Inference (Time-Domain Refinement)
        m2MicBuf.clear()
        m2MicBuf.asFloatBuffer().put(estTime512)
        m2MicBuf.rewind()

        m2LpbBuf.clear()
        m2LpbBuf.asFloatBuffer().put(lpbBuffer512)
        m2LpbBuf.rewind()

        m2StateInBuf.clear()
        m2StateInBuf.asFloatBuffer().put(m2State)
        m2StateInBuf.rewind()

        m2WaveOutBuf.clear()
        m2StateOutBuf.clear()

        val in2 = arrayOfNulls<Any>(3)
        in2[m2MicInIdx] = m2MicBuf
        in2[m2LpbInIdx] = m2LpbBuf
        in2[m2StateInIdx] = m2StateInBuf

        val out2 = HashMap<Int, Any>(2)
        out2[m2WaveOutIdx] = m2WaveOutBuf
        out2[m2StateOutIdx] = m2StateOutBuf

        tfl2.runForMultipleInputsOutputs(in2, out2)

        m2WaveOutBuf.rewind()
        m2WaveOutBuf.asFloatBuffer().get(cleanBlock512)
        m2StateOutBuf.rewind()
        m2StateOutBuf.asFloatBuffer().get(m2State)

        // ৫. ওভারল্যাপ-অ্যাড (১২৮-স্যাম্পল হপ আউটপুট)
        System.arraycopy(outBuffer512, BLOCK_HOP, outBuffer512, 0, CONTEXT_SAMPLES)
        outBuffer512.fill(0f, CONTEXT_SAMPLES, BLOCK_LEN)
        for (i in 0 until BLOCK_LEN) {
            outBuffer512[i] += cleanBlock512[i]
        }

        val hopResult = FloatArray(BLOCK_HOP)
        for (i in 0 until BLOCK_HOP) {
            hopResult[i] = outBuffer512[i].coerceIn(-1f, 1f)
        }
        return hopResult
    }

    fun close() {
        synchronized(lock) {
            isAvailable = false
            runCatching { model1?.close() }
            runCatching { model2?.close() }
            model1 = null
            model2 = null
            reset()
        }
    }

    companion object {
        private const val TAG = "DtlnAecRunner"
        const val ASSET_DIR = "aec"
        const val MODEL1_NAME = "dtln_aec_128_1.tflite"
        const val MODEL2_NAME = "dtln_aec_128_2.tflite"

        const val BLOCK_LEN = 512
        const val BLOCK_HOP = 128
        const val CONTEXT_SAMPLES = BLOCK_LEN - BLOCK_HOP // 384
        const val FFT_BINS = BLOCK_LEN / 2 + 1 // 257
        const val LSTM_STATE_SIZE = 512 // [1, 2, 128, 2]

        internal data class TensorSpec(
            val index: Int,
            val name: String,
            val shape: IntArray,
            val numElements: Int
        )

        internal data class ModelIoMapping(
            val micInIdx: Int,
            val lpbInIdx: Int,
            val stateInIdx: Int,
            val signalOutIdx: Int,
            val stateOutIdx: Int
        )

        /**
         * dtln_aec_128_2-এ টাইম সিগন্যাল ([1,1,512]) এবং LSTM স্টেট ([1,2,128,2]) দুটোরই
         * numElements == 512; তাই শুধু element count না দেখে টেন্সর শেপ (4D বনাম 3D) দেখে আলাদা করা হয়।
         */
        internal fun isLstmStateTensor(shape: IntArray, numElements: Int): Boolean =
            (shape.size == 4 && shape[1] == 2 && shape[2] == 128 && shape[3] == 2) ||
                (shape.size > 1 && shape.contentEquals(intArrayOf(1, 2, 128, 2))) ||
                (shape.isEmpty() && numElements == LSTM_STATE_SIZE)

        internal fun resolveModelMapping(
            inputs: List<TensorSpec>,
            outputs: List<TensorSpec>,
            signalWidth: Int,
            micNameHint: String,
            lpbNameHint: String
        ): ModelIoMapping {
            val stateInSpec = inputs.firstOrNull { isLstmStateTensor(it.shape, it.numElements) }
                ?: error("DTLN state input tensor [1,2,128,2] not found among inputs=${inputs.map { it.name }}")

            val signalInputs = inputs.filter { spec ->
                spec.index != stateInSpec.index && (
                    (spec.shape.size == 3 && spec.shape.lastOrNull() == signalWidth) ||
                        (!isLstmStateTensor(spec.shape, spec.numElements) && spec.numElements == signalWidth)
                    )
            }
            check(signalInputs.size == 2) {
                "Expected 2 DTLN signal inputs of width=$signalWidth, found=${signalInputs.size}"
            }

            val micInIdx = signalInputs.firstOrNull {
                it.name.lowercase().contains(micNameHint)
            }?.index ?: signalInputs[0].index
            val lpbInIdx = signalInputs.firstOrNull {
                it.index != micInIdx && it.name.lowercase().contains(lpbNameHint)
            }?.index ?: signalInputs.firstOrNull { it.index != micInIdx }?.index
                ?: error("DTLN lpb input slot not distinct")

            check(setOf(micInIdx, lpbInIdx, stateInSpec.index).size == 3) {
                "DTLN input index collision: mic=$micInIdx lpb=$lpbInIdx state=${stateInSpec.index}"
            }

            val stateOutSpec = outputs.firstOrNull { isLstmStateTensor(it.shape, it.numElements) }
                ?: error("DTLN state output tensor [1,2,128,2] not found")
            val signalOutSpec = outputs.firstOrNull { spec ->
                spec.index != stateOutSpec.index && (
                    (spec.shape.size == 3 && spec.shape.lastOrNull() == signalWidth) ||
                        (!isLstmStateTensor(spec.shape, spec.numElements) && spec.numElements == signalWidth)
                    )
            } ?: error("DTLN signal output tensor width=$signalWidth not found")

            check(signalOutSpec.index != stateOutSpec.index) {
                "DTLN output index collision: sig=${signalOutSpec.index} state=${stateOutSpec.index}"
            }

            return ModelIoMapping(
                micInIdx = micInIdx,
                lpbInIdx = lpbInIdx,
                stateInIdx = stateInSpec.index,
                signalOutIdx = signalOutSpec.index,
                stateOutIdx = stateOutSpec.index
            )
        }

        private val BIT_REV = IntArray(BLOCK_LEN).apply {
            for (i in 0 until BLOCK_LEN) {
                var x = i
                var r = 0
                repeat(9) {
                    r = (r shl 1) or (x and 1)
                    x = x ushr 1
                }
                this[i] = r
            }
        }

        /** প্রি-অ্যালোকেটেড টেবিল ছাড়া বাটারফ্লাই স্টাইলে ফাস্ট ইন-প্লেস 512-পয়েন্ট Radix-2 FFT / IFFT। */
        internal fun fft512(re: FloatArray, im: FloatArray, inverse: Boolean) {
            val n = BLOCK_LEN
            for (i in 0 until n) {
                val j = BIT_REV[i]
                if (j > i) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var size = 2
            val dir = if (inverse) 1.0 else -1.0
            while (size <= n) {
                val half = size / 2
                val angleStep = dir * (2.0 * PI / size)
                val wStepRe = cos(angleStep).toFloat()
                val wStepIm = sin(angleStep).toFloat()
                var start = 0
                while (start < n) {
                    var wRe = 1f
                    var wIm = 0f
                    for (k in 0 until half) {
                        val even = start + k
                        val odd = even + half
                        val tRe = wRe * re[odd] - wIm * im[odd]
                        val tIm = wRe * im[odd] + wIm * re[odd]
                        re[odd] = re[even] - tRe
                        im[odd] = im[even] - tIm
                        re[even] += tRe
                        im[even] += tIm
                        val nextWRe = wRe * wStepRe - wIm * wStepIm
                        wIm = wRe * wStepIm + wIm * wStepRe
                        wRe = nextWRe
                    }
                    start += size
                }
                size = size shl 1
            }
            if (inverse) {
                val invN = 1f / n.toFloat()
                for (i in 0 until n) {
                    re[i] *= invN
                    im[i] *= invN
                }
            }
        }
    }
}
