package com.anas.ai.calling.audio

import android.media.AudioDeviceInfo
import com.anas.ai.audio.AudioPlayer
import kotlinx.coroutines.CoroutineScope

/**
 * Wraps ANAS AI's existing 24 kHz mono PCM16 AudioPlayer for speakerphone call responses.
 */
class CallResponsePlayer(
    private val onLevel: (Float) -> Unit
) {
    private val delegate = AudioPlayer(onLevel)

    fun start(scope: CoroutineScope, preferredSpeaker: AudioDeviceInfo?) {
        delegate.start(scope, preferredSpeaker)
    }

    fun enqueue(pcm24k: ByteArray) {
        delegate.enqueue(pcm24k)
    }

    fun pendingMs(): Long = delegate.pendingMs()

    fun flush() {
        delegate.flush()
    }

    fun stop() {
        delegate.stop()
    }
}
