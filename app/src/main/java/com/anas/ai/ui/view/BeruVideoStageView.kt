package com.anas.ai.ui.view

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.util.AttributeSet
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import com.anas.ai.R

/**
 * বিরু (Beru) মোডের ফুল-স্ক্রিন ভিডিও স্টেজ:
 * ১) প্রথমে `res/raw/beru_entry.mp4` সাউন্ডসহ (1.0f) একবার চলে।
 * ২) এন্ট্রি শেষ হলে (অথবা এন্ট্রি ফাইল না থাকলে / এরর হলে) ফ্লিকার ছাড়া সরাসরি
 *    `res/raw/beru_idle.mp4` সবসময় মিউট (0.0f) ও লুপে দৃশ্যমান `TextureView`-তে চলে।
 * ৩) ফাইল অনুপস্থিত থাকলে ক্র্যাশ না করে শ্যাডো ডার্ক ব্যাকগ্রাউন্ড দেখিয়ে বিস্তারিত Log.e লগ করে।
 */
class BeruVideoStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class Phase { STOPPED, ENTRY, IDLE }

    var onEntryStateChanged: ((isEntryPlaying: Boolean) -> Unit)? = null

    private val idleTextureView = TextureView(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        alpha = 1f
        visibility = View.VISIBLE
    }
    private val entryTextureView = TextureView(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        alpha = 1f
        visibility = View.GONE
    }

    private var idleSurface: Surface? = null
    private var entrySurface: Surface? = null
    private var idleSurfaceReady = false
    private var entrySurfaceReady = false

    private var idlePlayer: MediaPlayer? = null
    private var entryPlayer: MediaPlayer? = null
    private var idlePrepared = false
    private var entryPrepared = false
    private var pendingStart = false

    var phase: Phase = Phase.STOPPED
        private set

    init {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.parseColor("#06050D"),
                Color.parseColor("#0E091E"),
                Color.parseColor("#05040A")
            )
        )
        addView(idleTextureView)
        addView(entryTextureView)

        idleTextureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                Log.i(TAG, "idleTextureView surface available (${width}x$height), phase=$phase")
                idleSurface = Surface(st)
                idleSurfaceReady = true
                if (pendingStart && phase != Phase.STOPPED) {
                    prepareIdlePlayerIfNeeded(startImmediately = (phase == Phase.IDLE))
                }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                idlePlayer?.let { mp ->
                    if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                        applyCenterCrop(idleTextureView, mp.videoWidth, mp.videoHeight)
                    }
                }
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                idleSurfaceReady = false
                releaseIdlePlayer()
                idleSurface?.release()
                idleSurface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }

        entryTextureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                Log.i(TAG, "entryTextureView surface available (${width}x$height), phase=$phase")
                entrySurface = Surface(st)
                entrySurfaceReady = true
                if (pendingStart && phase == Phase.ENTRY) {
                    prepareAndPlayEntryPlayer()
                }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                entryPlayer?.let { mp ->
                    if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                        applyCenterCrop(entryTextureView, mp.videoWidth, mp.videoHeight)
                    }
                }
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                entrySurfaceReady = false
                releaseEntryPlayer()
                entrySurface?.release()
                entrySurface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    fun startSequence() {
        release()
        pendingStart = true

        val entryResId = resolveRawRes("beru_entry")
        val idleResId = resolveRawRes("beru_idle")
        Log.i(TAG, "startSequence: entryResId=$entryResId, idleResId=$idleResId, entrySurfaceReady=$entrySurfaceReady, idleSurfaceReady=$idleSurfaceReady")

        if (idleResId == 0) {
            Log.e(TAG, "R.raw.beru_idle could not be resolved (resId=0). Verify app/src/main/res/raw/beru_idle.mp4 is readable (chmod 644) and bundled in APK.")
        }

        if (entryResId != 0) {
            phase = Phase.ENTRY
            idleTextureView.alpha = 1f
            idleTextureView.visibility = View.VISIBLE
            entryTextureView.alpha = 1f
            entryTextureView.visibility = View.VISIBLE
            entryTextureView.bringToFront()
            onEntryStateChanged?.invoke(true)

            if (idleResId != 0 && idleSurfaceReady) {
                prepareIdlePlayerIfNeeded(startImmediately = false)
            }
            if (entrySurfaceReady) {
                prepareAndPlayEntryPlayer()
            }
        } else {
            Log.e(TAG, "R.raw.beru_entry could not be resolved (resId=0). Falling back directly to idle video.")
            phase = Phase.IDLE
            entryTextureView.visibility = View.GONE
            idleTextureView.alpha = 1f
            idleTextureView.visibility = View.VISIBLE
            idleTextureView.bringToFront()
            onEntryStateChanged?.invoke(false)

            if (idleResId != 0 && idleSurfaceReady) {
                prepareIdlePlayerIfNeeded(startImmediately = true)
            }
        }
    }

    fun pausePlayback() {
        try {
            if (entryPlayer?.isPlaying == true) entryPlayer?.pause()
        } catch (_: Throwable) {}
        try {
            if (idlePlayer?.isPlaying == true) idlePlayer?.pause()
        } catch (_: Throwable) {}
    }

    fun resumePlayback() {
        when (phase) {
            Phase.ENTRY -> {
                if (entryPrepared) {
                    try {
                        entryTextureView.alpha = 1f
                        entryTextureView.visibility = View.VISIBLE
                        entryTextureView.bringToFront()
                        entryPlayer?.setVolume(1f, 1f)
                        entryPlayer?.start()
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to resume beru_entry: ${t.message}", t)
                        transitionToIdle()
                    }
                } else if (pendingStart && entrySurfaceReady) {
                    prepareAndPlayEntryPlayer()
                }
            }
            Phase.IDLE -> {
                idleTextureView.alpha = 1f
                idleTextureView.visibility = View.VISIBLE
                idleTextureView.bringToFront()
                if (idlePrepared) {
                    try {
                        idlePlayer?.setVolume(0f, 0f)
                        idlePlayer?.start()
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to resume beru_idle: ${t.message}", t)
                    }
                } else if (pendingStart && idleSurfaceReady) {
                    prepareIdlePlayerIfNeeded(startImmediately = true)
                }
            }
            Phase.STOPPED -> Unit
        }
    }

    fun release() {
        pendingStart = false
        val wasEntry = phase == Phase.ENTRY
        phase = Phase.STOPPED
        releaseEntryPlayer()
        releaseIdlePlayer()
        entryTextureView.visibility = View.GONE
        if (wasEntry) {
            onEntryStateChanged?.invoke(false)
        }
    }

    private fun prepareAndPlayEntryPlayer() {
        val entryResId = resolveRawRes("beru_entry")
        val surf = entrySurface
        if (entryResId == 0 || surf == null || !entrySurfaceReady) {
            Log.e(TAG, "Cannot prepare beru_entry: resId=$entryResId, surface=$surf, ready=$entrySurfaceReady -> transitioning to idle.")
            transitionToIdle()
            return
        }
        releaseEntryPlayer()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                setRawDataSource(this, entryResId)
                setSurface(surf)
                isLooping = false
                setVolume(1f, 1f)
                setOnVideoSizeChangedListener { _, w, h ->
                    applyCenterCrop(entryTextureView, w, h)
                }
                setOnPreparedListener { prepared ->
                    entryPrepared = true
                    Log.i(TAG, "beru_entry onPrepared (${prepared.videoWidth}x${prepared.videoHeight}, dur=${prepared.duration}ms)")
                    if (phase == Phase.ENTRY) {
                        entryTextureView.alpha = 1f
                        entryTextureView.visibility = View.VISIBLE
                        entryTextureView.bringToFront()
                        if (prepared.videoWidth > 0 && prepared.videoHeight > 0) {
                            applyCenterCrop(entryTextureView, prepared.videoWidth, prepared.videoHeight)
                        }
                        prepared.setVolume(1f, 1f)
                        prepared.start()
                    }
                }
                setOnCompletionListener {
                    Log.i(TAG, "beru_entry onCompletion -> switching to beru_idle")
                    post { transitionToIdle() }
                }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "beru_entry MediaPlayer onError: what=$what, extra=$extra -> falling back to beru_idle")
                    post { transitionToIdle() }
                    true
                }
                prepareAsync()
            }
            entryPlayer = mp
        } catch (t: Throwable) {
            Log.e(TAG, "Exception preparing beru_entry: ${t.message}", t)
            transitionToIdle()
        }
    }

    private fun prepareIdlePlayerIfNeeded(startImmediately: Boolean) {
        val idleResId = resolveRawRes("beru_idle")
        val surf = idleSurface
        if (idleResId == 0 || surf == null || !idleSurfaceReady) {
            if (idleResId == 0) {
                Log.e(TAG, "Cannot prepare beru_idle: resId=0")
            }
            return
        }
        if (idlePlayer != null) {
            if (startImmediately && idlePrepared) {
                try {
                    idleTextureView.alpha = 1f
                    idleTextureView.visibility = View.VISIBLE
                    idleTextureView.bringToFront()
                    idlePlayer?.setVolume(0f, 0f)
                    idlePlayer?.start()
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed starting prepared beru_idle: ${t.message}", t)
                }
            }
            return
        }
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                setRawDataSource(this, idleResId)
                setSurface(surf)
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, w, h ->
                    applyCenterCrop(idleTextureView, w, h)
                }
                setOnPreparedListener { prepared ->
                    idlePrepared = true
                    prepared.isLooping = true
                    prepared.setVolume(0f, 0f)
                    Log.i(TAG, "beru_idle onPrepared (${prepared.videoWidth}x${prepared.videoHeight}, phase=$phase)")
                    if (prepared.videoWidth > 0 && prepared.videoHeight > 0) {
                        applyCenterCrop(idleTextureView, prepared.videoWidth, prepared.videoHeight)
                    }
                    if (phase == Phase.IDLE) {
                        idleTextureView.alpha = 1f
                        idleTextureView.visibility = View.VISIBLE
                        idleTextureView.bringToFront()
                        prepared.start()
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "beru_idle MediaPlayer onError: what=$what, extra=$extra")
                    releaseIdlePlayer()
                    true
                }
                prepareAsync()
            }
            idlePlayer = mp
        } catch (t: Throwable) {
            Log.e(TAG, "Exception preparing beru_idle: ${t.message}", t)
            releaseIdlePlayer()
        }
    }

    private fun transitionToIdle() {
        if (phase == Phase.STOPPED) return
        phase = Phase.IDLE
        onEntryStateChanged?.invoke(false)

        entryTextureView.visibility = View.GONE
        idleTextureView.alpha = 1f
        idleTextureView.visibility = View.VISIBLE
        idleTextureView.bringToFront()

        if (idlePlayer == null && idleSurfaceReady) {
            prepareIdlePlayerIfNeeded(startImmediately = true)
        } else if (idlePrepared) {
            try {
                idlePlayer?.setVolume(0f, 0f)
                idlePlayer?.start()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start beru_idle during transition: ${t.message}", t)
            }
        }

        releaseEntryPlayer()
    }

    private fun setRawDataSource(mp: MediaPlayer, resId: Int) {
        try {
            val afd = context.resources.openRawResourceFd(resId)
            if (afd != null) {
                afd.use {
                    mp.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                return
            }
        } catch (t: Throwable) {
            Log.w(TAG, "openRawResourceFd fallback to URI for resId=$resId: ${t.message}")
        }
        mp.setDataSource(context, Uri.parse("android.resource://${context.packageName}/$resId"))
    }

    private fun releaseEntryPlayer() {
        entryPrepared = false
        try { entryPlayer?.stop() } catch (_: Throwable) {}
        try { entryPlayer?.release() } catch (_: Throwable) {}
        entryPlayer = null
    }

    private fun releaseIdlePlayer() {
        idlePrepared = false
        try { idlePlayer?.stop() } catch (_: Throwable) {}
        try { idlePlayer?.release() } catch (_: Throwable) {}
        idlePlayer = null
    }

    private fun applyCenterCrop(view: TextureView, videoWidth: Int, videoHeight: Int) {
        val viewWidth = view.width
        val viewHeight = view.height
        if (viewWidth <= 0 || viewHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) return

        val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
        val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()

        val scaleX: Float
        val scaleY: Float
        if (viewRatio > videoRatio) {
            scaleX = 1f
            scaleY = (viewWidth.toFloat() / videoWidth.toFloat()) * (videoHeight.toFloat() / viewHeight.toFloat())
        } else {
            scaleX = (viewHeight.toFloat() / videoHeight.toFloat()) * (videoWidth.toFloat() / viewWidth.toFloat())
            scaleY = 1f
        }

        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        view.setTransform(matrix)
    }

    private fun resolveRawRes(name: String): Int {
        try {
            val field = R.raw::class.java.getField(name)
            val id = field.getInt(null)
            if (id != 0) return id
        } catch (_: Throwable) {
        }
        val dynamicId = context.resources.getIdentifier(name, "raw", context.packageName)
        if (dynamicId == 0) {
            Log.e(TAG, "Raw resource '$name' not found in R.raw or Resources.")
        }
        return dynamicId
    }

    companion object {
        private const val TAG = "BeruVideoStageView"
    }
}
