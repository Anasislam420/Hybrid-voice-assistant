package com.anas.ai.wakeword

import android.content.Context
import android.content.res.AssetManager
import android.os.SystemClock
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LiteRT (TFLite) ভিত্তিক ৩-ধাপের অন-ডিভাইস openWakeWord ইঞ্জিন:
 * melspectrogram.tflite -> embedding_model.tflite -> classifier.tflite
 *
 * - অডিও রিড থ্রেড থেকে আসা ৪০ms (বা যেকোনো সাইজের) PCM16 চাঙ্ককে 1280 sample (80ms)-এ জমায়
 * - হট-লুপে কোনো নতুন মেমরি অ্যালোকেশন ছাড়াই প্রি-অ্যালোকেটেড পুল দিয়ে আলাদা ইনফারেন্স থ্রেডে পাঠায়
 */
class OpenWakeWordEngine(
    private val melModelBuffer: ByteBuffer,
    private val embeddingModelBuffer: ByteBuffer,
    private val classifierModelBuffer: ByteBuffer,
    private val config: WakeWordConfig = WakeWordConfig(),
) : WakeWordEngine {

    private var melInterpreter: Interpreter? = null
    private var embeddingInterpreter: Interpreter? = null
    private var classifierInterpreter: Interpreter? = null

    private val pipeline = OpenWakeWordFeaturePipeline(config)
    private val running = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)

    // Pre-allocated frame pool for zero-allocation handoff between audio thread & inference thread
    private val freePool = ArrayBlockingQueue<FloatArray>(POOL_CAPACITY)
    private val pendingQueue = ArrayBlockingQueue<FloatArray>(POOL_CAPACITY)
    private var currentAccumBuffer: FloatArray? = null
    private var currentAccumCount = 0

    private var inferenceExecutor: ExecutorService? = null
    private var onDetectedCb: ((WakeWordDetection) -> Unit)? = null
    private var onScoreCb: ((Float) -> Unit)? = null

    override val isReady: Boolean get() = initialized.get()
    override val isRunning: Boolean get() = running.get()

    fun setThreshold(threshold: Float) {
        pipeline.runtimeThreshold = threshold.coerceIn(0.05f, 0.99f)
    }

    init {
        for (i in 0 until POOL_CAPACITY) {
            freePool.offer(FloatArray(config.frameSamples))
        }
        currentAccumBuffer = freePool.poll()
        initInterpreters()
    }

    private fun initInterpreters() {
        try {
            val opts = Interpreter.Options().apply {
                setNumThreads(config.numThreads)
            }
            val mel = Interpreter(melModelBuffer, opts)
            mel.resizeInput(0, intArrayOf(1, config.melContextSamples + config.frameSamples), true)
            mel.allocateTensors()

            val emb = Interpreter(embeddingModelBuffer, opts)
            emb.allocateTensors()

            val cls = Interpreter(classifierModelBuffer, opts)
            cls.allocateTensors()

            melInterpreter = mel
            embeddingInterpreter = emb
            classifierInterpreter = cls
            initialized.set(true)
            Log.i(TAG, "LiteRT openWakeWord interpreters initialized (${config.modelName})")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize LiteRT interpreters", t)
            initialized.set(false)
        }
    }

    override fun start(
        onDetected: (WakeWordDetection) -> Unit,
        onScore: ((Float) -> Unit)?
    ) {
        if (!initialized.get() || running.get()) return
        onDetectedCb = onDetected
        onScoreCb = onScore
        running.set(true)
        inferenceExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "AnasWakeWordInference").apply { priority = Thread.NORM_PRIORITY + 1 }
        }.also { exec ->
            exec.execute(::inferenceLoop)
        }
    }

    /**
     * অডিও রিড থ্রেড থেকে কল করা হয়:
     * কোনো ব্লকিং বা মেমরি অ্যালোকেশন ছাড়াই PCM16 বাইটগুলোকে 1280-sample ফ্রেমে জমায়।
     */
    override fun processPcm16(pcm16Le: ByteArray, lengthBytes: Int) {
        if (!running.get() || lengthBytes <= 1) return
        val totalSamples = lengthBytes / 2
        var sampleIdx = 0
        while (sampleIdx < totalSamples) {
            val buf = currentAccumBuffer ?: freePool.poll() ?: return // drop cleanly if inference is saturated
            currentAccumBuffer = buf

            val remainingInFrame = config.frameSamples - currentAccumCount
            val toCopy = minOf(remainingInFrame, totalSamples - sampleIdx)
            for (i in 0 until toCopy) {
                val bytePos = (sampleIdx + i) * 2
                val lo = pcm16Le[bytePos].toInt() and 0xFF
                val hi = pcm16Le[bytePos + 1].toInt()
                val s = ((hi shl 8) or lo).toShort()
                buf[currentAccumCount + i] = s.toFloat()
            }
            currentAccumCount += toCopy
            sampleIdx += toCopy

            if (currentAccumCount >= config.frameSamples) {
                currentAccumCount = 0
                currentAccumBuffer = null
                if (!pendingQueue.offer(buf)) {
                    // Queue full: recycle buffer without allocating
                    freePool.offer(buf)
                }
            }
        }
    }

    private fun inferenceLoop() {
        while (running.get()) {
            val frame = try {
                pendingQueue.take()
            } catch (_: InterruptedException) {
                break
            }
            if (!running.get()) {
                freePool.offer(frame)
                break
            }
            try {
                if (config.minInferenceRms > 0f && computeNormalizedRms(frame) < config.minInferenceRms) {
                    // ঐচ্ছিক RMS গেট চালু থাকলে অতি নীরব ফ্রেমে TFLite স্কিপ করে CPU সাশ্রয়
                    continue
                }
                val score = runInferenceOnFrame(frame)
                if (score != null) {
                    onScoreCb?.invoke(score)
                    val detection = pipeline.evaluateScore(score, SystemClock.elapsedRealtime())
                    if (detection != null) {
                        onDetectedCb?.invoke(detection)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Inference frame error: ${t.message}")
            } finally {
                freePool.offer(frame)
            }
        }
    }

    fun runInferenceOnFrame(frame1280: FloatArray): Float? {
        val mel = melInterpreter ?: return null
        val emb = embeddingInterpreter ?: return null
        val cls = classifierInterpreter ?: return null

        pipeline.prepareMelInput(frame1280)
        pipeline.melOutputByteBuffer.clear()
        mel.run(pipeline.melInputByteBuffer, pipeline.melOutputByteBuffer)

        pipeline.updateMelWindowAndPrepareEmbeddingInput()
        pipeline.embeddingOutputByteBuffer.clear()
        emb.run(pipeline.embeddingInputByteBuffer, pipeline.embeddingOutputByteBuffer)

        pipeline.updateFeatureWindowAndPrepareClassifierInput()
        pipeline.classifierOutputByteBuffer.clear()
        cls.run(pipeline.classifierInputByteBuffer, pipeline.classifierOutputByteBuffer)

        pipeline.classifierOutputByteBuffer.rewind()
        return pipeline.classifierOutputByteBuffer.asFloatBuffer().get(0)
    }

    override fun reset() {
        pipeline.reset()
        currentAccumCount = 0
        while (true) {
            val f = pendingQueue.poll() ?: break
            freePool.offer(f)
        }
    }

    override fun stop() {
        running.set(false)
        inferenceExecutor?.shutdownNow()
        inferenceExecutor = null
        reset()
    }

    override fun close() {
        stop()
        initialized.set(false)
        try { melInterpreter?.close() } catch (_: Throwable) {}
        try { embeddingInterpreter?.close() } catch (_: Throwable) {}
        try { classifierInterpreter?.close() } catch (_: Throwable) {}
        melInterpreter = null
        embeddingInterpreter = null
        classifierInterpreter = null
    }

    companion object {
        private const val TAG = "OpenWakeWordEngine"
        // 64 * 80ms = 5.12s capacity: accommodates ~2s pre-roll bursts (25 frames) with zero drops
        const val POOL_CAPACITY = 64
        const val MIN_WAKE_INFERENCE_RMS = 0.002f

        fun computeNormalizedRms(frame: FloatArray): Float {
            if (frame.isEmpty()) return 0f
            var sumSq = 0.0
            for (s in frame) {
                val norm = s / 32768.0
                sumSq += norm * norm
            }
            return kotlin.math.sqrt(sumSq / frame.size).toFloat()
        }

        fun fromAssets(
            context: Context,
            classifierAssetPath: String,
            config: WakeWordConfig = WakeWordConfig(),
            melAssetPath: String = "wakeword/melspectrogram.tflite",
            embeddingAssetPath: String = "wakeword/embedding_model.tflite",
        ): OpenWakeWordEngine {
            val am = context.assets
            return OpenWakeWordEngine(
                melModelBuffer = loadAssetBuffer(am, melAssetPath),
                embeddingModelBuffer = loadAssetBuffer(am, embeddingAssetPath),
                classifierModelBuffer = loadAssetBuffer(am, classifierAssetPath),
                config = config
            )
        }

        private fun loadAssetBuffer(assets: AssetManager, path: String): ByteBuffer {
            assets.openFd(path).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    return fis.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        afd.startOffset,
                        afd.declaredLength
                    )
                }
            }
        }

        fun fromBytes(bytes: ByteArray): ByteBuffer =
            ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
                put(bytes)
                rewind()
            }
    }
}
