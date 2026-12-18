package com.anas.ai.ui.view

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.util.AttributeSet
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout

/**
 * বিরু (Beru) মোডের ফুল-স্ক্রিন ভিডিও স্টেজ:
 * ১) প্রথমে `res/raw/beru_entry.mp4` সাউন্ডসহ (1.0f) একবার চলে।
 * ২) শেষ হওয়ার সাথে সাথে ফ্লিকার ছাড়া `res/raw/beru_idle.mp4` সবসময় মিউট (0.0f) ও লুপে চলতে থাকে।
 * ৩) ফাইল অনুপস্থিত থাকলে ক্র্যাশ না করে শ্যাডো ডার্ক ব্যাকগ্রাউন্ড দেখিয়ে লগ করে।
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
    }
    private val entryTextureView = TextureView(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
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
                idleSurface = Surface(st)
                idleSurfaceReady = true
                if (pendingStart && phase != Phase.STOPPED) {
                    prepareIdlePlayerIfNeeded(startImmediately = (phase == Phase.IDLE))
                }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                idlePlayer?.let { mp ->
                    applyCenterCrop(idleTextureView, mp.videoWidth, mp.videoHeight)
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
                entrySurface = Surface(st)
                entrySurfaceReady = true
                if (pendingStart && phase == Phase.ENTRY) {
                    prepareAndPlayEntryPlayer()
                }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                entryPlayer?.let { mp ->
                    applyCenterCrop(entryTextureView, mp.videoWidth, mp.videoHeight)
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

        if (idleResId == 0) {
            Log.i(TAG, "beru_idle.mp4 not found in res/raw; keeping shadow dark background.")
        }

        if (entryResId != 0) {
            phase = Phase.ENTRY
            entryTextureView.visibility = View.VISIBLE
            onEntryStateChanged?.invoke(true)
            if (idleResId != 0 && idleSurfaceReady) {
                prepareIdlePlayerIfNeeded(startImmediately = false)
            }
            if (entrySurfaceReady) {
                prepareAndPlayEntryPlayer()
            }
        } else {
            Log.i(TAG, "beru_entry.mp4 not found in res/raw; starting idle loop directly.")
            phase = Phase.IDLE
            entryTextureView.visibility = View.GONE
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
                        entryPlayer?.setVolume(1f, 1f)
                        entryPlayer?.start()
                    } catch (_: Throwable) {}
                } else if (pendingStart && entrySurfaceReady) {
                    prepareAndPlayEntryPlayer()
                }
            }
            Phase.IDLE -> {
                if (idlePrepared) {
                    try {
                        idlePlayer?.setVolume(0f, 0f)
                        idlePlayer?.start()
                    } catch (_: Throwable) {}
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
        if (entryResId == 0 || surf == null) {
            transitionToIdle()
            return
        }
        releaseEntryPlayer()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(context, rawUri(entryResId))
                setSurface(surf)
                isLooping = false
                setVolume(1f, 1f)
                setOnVideoSizeChangedListener { _, w, h ->
                    applyCenterCrop(entryTextureView, w, h)
                }
                setOnPreparedListener { prepared ->
                    entryPrepared = true
                    if (phase == Phase.ENTRY) {
                        prepared.setVolume(1f, 1f)
                        prepared.start()
                    }
                }
                setOnCompletionListener {
                    transitionToIdle()
                }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "beru_entry playback error: what=$what extra=$extra")
                    transitionToIdle()
                    true
                }
                prepareAsync()
            }
            entryPlayer = mp
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to prepare beru_entry: ${t.message}")
            transitionToIdle()
        }
    }

    private fun prepareIdlePlayerIfNeeded(startImmediately: Boolean) {
        val idleResId = resolveRawRes("beru_idle")
        val surf = idleSurface
        if (idleResId == 0 || surf == null) return
        if (idlePlayer != null) {
            if (startImmediately && idlePrepared) {
                try {
                    idlePlayer?.setVolume(0f, 0f)
                    idlePlayer?.start()
                } catch (_: Throwable) {}
            }
            return
        }
        try {
            val mp = MediaPlayer().apply {
                setDataSource(context, rawUri(idleResId))
                setSurface(surf)
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, w, h ->
                    applyCenterCrop(idleTextureView, w, h)
                }
                setOnPreparedListener { prepared ->
                    idlePrepared = true
                    prepared.setVolume(0f, 0f)
                    if (phase == Phase.IDLE) {
                        prepared.start()
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "beru_idle playback error: what=$what extra=$extra")
                    releaseIdlePlayer()
                    true
                }
                prepareAsync()
            }
            idlePlayer = mp
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to prepare beru_idle: ${t.message}")
            releaseIdlePlayer()
        }
    }

    private fun transitionToIdle() {
        if (phase == Phase.STOPPED) return
        phase = Phase.IDLE
        onEntryStateChanged?.invoke(false)

        if (idlePlayer == null && idleSurfaceReady) {
            prepareIdlePlayerIfNeeded(startImmediately = true)
        } else if (idlePrepared) {
            try {
                idlePlayer?.setVolume(0f, 0f)
                idlePlayer?.start()
            } catch (_: Throwable) {}
        }

        entryTextureView.visibility = View.GONE
        releaseEntryPlayer()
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

    private fun resolveRawRes(name: String): Int =
        context.resources.getIdentifier(name, "raw", context.packageName)

    private fun rawUri(resId: Int): Uri =
        Uri.parse("android.resource://${context.packageName}/$resId")

    companion object {
        private const val TAG = "BeruVideoStageView"
    }
}
