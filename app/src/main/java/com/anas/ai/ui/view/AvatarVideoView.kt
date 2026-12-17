package com.anas.ai.ui.view

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import com.anas.ai.R
import com.anas.ai.core.AssistantState

/**
 * High-performance, muted Video Avatar View for ANAS AI 3.0.
 * Automatically synchronizes with AssistantState (IDLE, LISTENING, THINKING, SPEAKING).
 */
class AvatarVideoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr), TextureView.SurfaceTextureListener {

    private val logTag = "AvatarVideoView"

    private val textureView: TextureView = TextureView(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }

    private var mediaPlayer: MediaPlayer? = null
    private var surface: Surface? = null
    private var isSurfaceAvailable = false

    private var currentState: AssistantState = AssistantState.OFFLINE
    private var currentResId: Int = 0
    private var loopStartMs: Int = 0
    private var loopEndMs: Int = -1
    private var isPlaying = false

    private val loopHandler = Handler(Looper.getMainLooper())
    private val loopRunnable = object : Runnable {
        override fun run() {
            checkSegmentLoop()
            if (isPlaying) {
                loopHandler.postDelayed(this, 40)
            }
        }
    }

    init {
        addView(textureView)
        textureView.surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(st)
        isSurfaceAvailable = true
        adjustTransform(width, height)
        applyState(currentState, force = true)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        adjustTransform(width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        isSurfaceAvailable = false
        releasePlayer()
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
        // Rendered frame callback
    }

    private fun adjustTransform(viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val videoWidth = 720f
        val videoHeight = 1280f

        val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
        val videoRatio = videoWidth / videoHeight

        val scaleX: Float
        val scaleY: Float

        if (viewRatio > videoRatio) {
            scaleX = 1f
            scaleY = (viewWidth / videoWidth) * (videoHeight / viewHeight)
        } else {
            scaleX = (viewHeight / videoHeight) * (videoWidth / viewWidth)
            scaleY = 1f
        }

        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        textureView.setTransform(matrix)
    }

    fun setAssistantState(state: AssistantState) {
        if (currentState == state && mediaPlayer != null && isPlaying) return
        currentState = state
        if (isSurfaceAvailable) {
            applyState(state)
        }
    }

    private fun applyState(state: AssistantState, force: Boolean = false) {
        val (targetResId, startMs, endMs) = when (state) {
            AssistantState.OFFLINE,
            AssistantState.CONNECTING -> {
                // Natural idle breathing segment (5.0s to 10.0s)
                Triple(R.raw.anas_idle_listening, 5000, 10000)
            }
            AssistantState.LISTENING -> {
                // Attentive listening posture segment (0.0s to 4.8s)
                Triple(R.raw.anas_idle_listening, 0, 4800)
            }
            AssistantState.THINKING -> {
                // Thinking neural processing loop
                Triple(R.raw.anas_thinking, 0, 10000)
            }
            AssistantState.SPEAKING -> {
                // Speaking / talking loop
                Triple(R.raw.anas_talking_loop, 0, 10000)
            }
        }

        loopStartMs = startMs
        loopEndMs = endMs

        if (!force && currentResId == targetResId && mediaPlayer != null) {
            // Same video file: seamless instant jump to loop segment
            try {
                mediaPlayer?.seekTo(loopStartMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                if (!isPlaying) {
                    mediaPlayer?.start()
                    isPlaying = true
                    loopHandler.post(loopRunnable)
                }
            } catch (e: Exception) {
                Log.w(logTag, "Seek failed, replaying asset", e)
                playAsset(targetResId)
            }
            return
        }

        playAsset(targetResId)
    }

    private fun playAsset(resId: Int) {
        val surf = surface ?: return
        loopHandler.removeCallbacks(loopRunnable)
        isPlaying = false

        try {
            val mp = mediaPlayer ?: MediaPlayer().also { mediaPlayer = it }
            mp.reset()
            mp.setSurface(surf)
            // Critical requirement: Ensure video audio track is 100% muted so it never clashes with Gemini Live audio
            mp.setVolume(0f, 0f)

            val afd = context.resources.openRawResourceFd(resId)
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()

            currentResId = resId

            mp.setOnPreparedListener { player ->
                try {
                    if (loopStartMs > 0) {
                        player.seekTo(loopStartMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                    }
                    player.start()
                    isPlaying = true
                    loopHandler.post(loopRunnable)
                } catch (e: Exception) {
                    Log.e(logTag, "Failed to start player after prepare", e)
                }
            }

            mp.setOnCompletionListener { player ->
                try {
                    player.seekTo(loopStartMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                    player.start()
                } catch (_: Exception) {}
            }

            mp.setOnErrorListener { _, what, extra ->
                Log.e(logTag, "MediaPlayer error: what=$what extra=$extra")
                true
            }

            mp.prepareAsync()
        } catch (e: Exception) {
            Log.e(logTag, "Error loading video asset $resId", e)
        }
    }

    private fun checkSegmentLoop() {
        val mp = mediaPlayer ?: return
        if (!isPlaying || loopEndMs <= 0) return
        try {
            val pos = mp.currentPosition
            if (pos >= loopEndMs || pos < loopStartMs - 500) {
                mp.seekTo(loopStartMs.toLong(), MediaPlayer.SEEK_CLOSEST)
            }
        } catch (_: Exception) {}
    }

    fun pausePlayback() {
        loopHandler.removeCallbacks(loopRunnable)
        isPlaying = false
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
            }
        } catch (_: Exception) {}
    }

    fun resumePlayback() {
        if (isSurfaceAvailable) {
            if (mediaPlayer != null) {
                try {
                    mediaPlayer?.start()
                    isPlaying = true
                    loopHandler.post(loopRunnable)
                } catch (_: Exception) {
                    applyState(currentState, force = true)
                }
            } else {
                applyState(currentState, force = true)
            }
        }
    }

    fun release() {
        pausePlayback()
        releasePlayer()
    }

    private fun releasePlayer() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        currentResId = 0
    }
}
