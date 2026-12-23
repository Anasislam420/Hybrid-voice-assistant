/**
 * ANAS AI 3.0 — Production Offline Bundle for Android WebView
 * Generated for local Android WebView asset loading (`file:///android_asset/` or `WebViewAssetLoader`)
 */
(function() {
  'use strict';

  // --- Module: src/emotion/EmotionController.js ---
/**
 * EmotionController - Finite State Machine for ANAS AI 3.0 Anime Character
 * Supports explicit emotion states, smooth parameter interpolation, and event listeners.
 */
const EMOTION_STATES = Object.freeze({
  IDLE: 'IDLE',
  LISTENING: 'LISTENING',
  THINKING: 'THINKING',
  SPEAKING: 'SPEAKING',
  HAPPY: 'HAPPY',
  LAUGHING: 'LAUGHING',
  SAD: 'SAD',
  ANGRY: 'ANGRY',
  SURPRISED: 'SURPRISED',
  CONFUSED: 'CONFUSED',
  ERROR: 'ERROR'
});
const EMOTION_PRESETS = Object.freeze({
  IDLE: {
    eyeOpenL: 1.0,
    eyeOpenR: 1.0,
    eyeSmile: 0.08,
    browY: 0.0,
    browAngle: 0.0,
    pupilScale: 1.0,
    gazeX: 0.0,
    gazeY: 0.0,
    mouthSmile: 0.15,
    mouthOpenBase: 0.0,
    mouthWidth: 1.0,
    headTilt: 0.0,
    headNodSpeed: 1.0,
    breathSpeed: 1.0,
    blushOpacity: 0.12,
    auraColor: '#00f2fe',
    auraSecondary: '#7c3aed',
    transitionMs: 420
  },
  LISTENING: {
    eyeOpenL: 1.06,
    eyeOpenR: 1.06,
    eyeSmile: 0.12,
    browY: -2.5,
    browAngle: -2.0,
    pupilScale: 1.08,
    gazeX: 0.0,
    gazeY: -0.05,
    mouthSmile: 0.2,
    mouthOpenBase: 0.03,
    mouthWidth: 0.98,
    headTilt: 3.5,
    headNodSpeed: 1.25,
    breathSpeed: 1.2,
    blushOpacity: 0.18,
    auraColor: '#06b6d4',
    auraSecondary: '#3b82f6',
    transitionMs: 320
  },
  THINKING: {
    eyeOpenL: 0.88,
    eyeOpenR: 0.95,
    eyeSmile: 0.0,
    browY: -1.5,
    browAngle: 6.0,
    pupilScale: 0.96,
    gazeX: 0.55,
    gazeY: -0.5,
    mouthSmile: -0.05,
    mouthOpenBase: 0.02,
    mouthWidth: 0.85,
    headTilt: -5.5,
    headNodSpeed: 0.7,
    breathSpeed: 0.85,
    blushOpacity: 0.08,
    auraColor: '#a855f7',
    auraSecondary: '#6366f1',
    transitionMs: 450
  },
  SPEAKING: {
    eyeOpenL: 1.02,
    eyeOpenR: 1.02,
    eyeSmile: 0.16,
    browY: -1.5,
    browAngle: -1.0,
    pupilScale: 1.03,
    gazeX: 0.0,
    gazeY: 0.0,
    mouthSmile: 0.22,
    mouthOpenBase: 0.1,
    mouthWidth: 1.02,
    headTilt: 1.5,
    headNodSpeed: 1.4,
    breathSpeed: 1.15,
    blushOpacity: 0.16,
    auraColor: '#38bdf8',
    auraSecondary: '#818cf8',
    transitionMs: 260
  },
  HAPPY: {
    eyeOpenL: 0.82,
    eyeOpenR: 0.82,
    eyeSmile: 0.78,
    browY: -4.0,
    browAngle: -6.0,
    pupilScale: 1.12,
    gazeX: 0.0,
    gazeY: 0.0,
    mouthSmile: 0.85,
    mouthOpenBase: 0.18,
    mouthWidth: 1.12,
    headTilt: 4.0,
    headNodSpeed: 1.35,
    breathSpeed: 1.15,
    blushOpacity: 0.45,
    auraColor: '#2dd4bf',
    auraSecondary: '#38bdf8',
    transitionMs: 380
  },
  LAUGHING: {
    eyeOpenL: 0.25,
    eyeOpenR: 0.25,
    eyeSmile: 1.0,
    browY: -5.0,
    browAngle: -8.0,
    pupilScale: 1.1,
    gazeX: 0.0,
    gazeY: 0.05,
    mouthSmile: 1.0,
    mouthOpenBase: 0.65,
    mouthWidth: 1.18,
    headTilt: 6.5,
    headNodSpeed: 2.2,
    breathSpeed: 1.6,
    blushOpacity: 0.58,
    auraColor: '#34d399',
    auraSecondary: '#22d3ee',
    transitionMs: 300
  },
  SAD: {
    eyeOpenL: 0.72,
    eyeOpenR: 0.72,
    eyeSmile: -0.2,
    browY: 3.5,
    browAngle: -14.0,
    pupilScale: 0.92,
    gazeX: -0.15,
    gazeY: 0.48,
    mouthSmile: -0.65,
    mouthOpenBase: 0.02,
    mouthWidth: 0.86,
    headTilt: -6.0,
    headNodSpeed: 0.55,
    breathSpeed: 0.75,
    blushOpacity: 0.05,
    auraColor: '#3b82f6',
    auraSecondary: '#1d4ed8',
    transitionMs: 550
  },
  ANGRY: {
    eyeOpenL: 0.86,
    eyeOpenR: 0.86,
    eyeSmile: -0.35,
    browY: 4.5,
    browAngle: 18.0,
    pupilScale: 0.86,
    gazeX: 0.0,
    gazeY: -0.08,
    mouthSmile: -0.75,
    mouthOpenBase: 0.08,
    mouthWidth: 0.92,
    headTilt: -2.0,
    headNodSpeed: 1.5,
    breathSpeed: 1.45,
    blushOpacity: 0.22,
    auraColor: '#f43f5e',
    auraSecondary: '#9333ea',
    transitionMs: 320
  },
  SURPRISED: {
    eyeOpenL: 1.28,
    eyeOpenR: 1.28,
    eyeSmile: 0.0,
    browY: -8.5,
    browAngle: -3.0,
    pupilScale: 0.78,
    gazeX: 0.0,
    gazeY: -0.1,
    mouthSmile: 0.0,
    mouthOpenBase: 0.58,
    mouthWidth: 0.78,
    headTilt: -1.5,
    headNodSpeed: 1.3,
    breathSpeed: 1.35,
    blushOpacity: 0.28,
    auraColor: '#38bdf8',
    auraSecondary: '#c084fc',
    transitionMs: 220
  },
  CONFUSED: {
    eyeOpenL: 0.82,
    eyeOpenR: 1.12,
    eyeSmile: -0.1,
    browY: -1.0,
    browAngle: 11.0,
    pupilScale: 0.98,
    gazeX: 0.28,
    gazeY: -0.2,
    mouthSmile: -0.28,
    mouthOpenBase: 0.06,
    mouthWidth: 0.84,
    headTilt: 8.5,
    headNodSpeed: 0.85,
    breathSpeed: 0.95,
    blushOpacity: 0.14,
    auraColor: '#818cf8',
    auraSecondary: '#fbbf24',
    transitionMs: 400
  },
  ERROR: {
    eyeOpenL: 0.65,
    eyeOpenR: 0.65,
    eyeSmile: -0.3,
    browY: 2.5,
    browAngle: -10.0,
    pupilScale: 0.8,
    gazeX: 0.0,
    gazeY: 0.2,
    mouthSmile: -0.5,
    mouthOpenBase: 0.12,
    mouthWidth: 0.9,
    headTilt: -4.0,
    headNodSpeed: 0.5,
    breathSpeed: 0.6,
    blushOpacity: 0.0,
    auraColor: '#ef4444',
    auraSecondary: '#b91c1c',
    transitionMs: 280
  }
});
class EmotionController {
  constructor(initialState = EMOTION_STATES.IDLE) {
    this.currentState = EMOTION_STATES[initialState] ? initialState : EMOTION_STATES.IDLE;
    this.previousState = this.currentState;
    this.currentParams = { ...EMOTION_PRESETS[this.currentState] };
    this.startParams = { ...this.currentParams };
    this.targetParams = { ...this.currentParams };
    this.transitionDuration = 350;
    this.transitionElapsed = 350;
    this.listeners = new Set();
  }

  getState() {
    return this.currentState;
  }

  getSupportedStates() {
    return Object.keys(EMOTION_STATES);
  }

  setEmotion(nextState, options = {}) {
    const normalized = String(nextState || '').toUpperCase().trim();
    if (!EMOTION_PRESETS[normalized]) {
      console.warn(`[EmotionController] Unknown emotion state "${nextState}", falling back to IDLE.`);
      return this.setEmotion(EMOTION_STATES.IDLE, options);
    }

    if (this.currentState === normalized && !options.force) {
      return this.currentParams;
    }

    this.previousState = this.currentState;
    this.currentState = normalized;
    this.startParams = { ...this.currentParams };
    this.targetParams = { ...EMOTION_PRESETS[normalized] };
    this.transitionDuration = options.durationMs ?? this.targetParams.transitionMs ?? 350;
    this.transitionElapsed = 0;

    this._emit({
      state: this.currentState,
      previousState: this.previousState,
      preset: this.targetParams
    });

    return this.targetParams;
  }

  /**
   * Apply structured emotion metadata from AI response (never inferred from raw audio volume)
   */
  applyMetadata(metadata) {
    if (!metadata || typeof metadata !== 'object') return;
    if (metadata.emotion && EMOTION_PRESETS[String(metadata.emotion).toUpperCase()]) {
      this.setEmotion(String(metadata.emotion).toUpperCase());
    }
  }

  update(deltaMs) {
    if (this.transitionElapsed < this.transitionDuration) {
      this.transitionElapsed = Math.min(this.transitionDuration, this.transitionElapsed + deltaMs);
      const t = this.transitionDuration > 0 ? this.transitionElapsed / this.transitionDuration : 1;
      // Smooth cubic ease-out
      const ease = 1 - Math.pow(1 - t, 3);

      const numericKeys = [
        'eyeOpenL', 'eyeOpenR', 'eyeSmile', 'browY', 'browAngle',
        'pupilScale', 'gazeX', 'gazeY', 'mouthSmile', 'mouthOpenBase',
        'mouthWidth', 'headTilt', 'headNodSpeed', 'breathSpeed', 'blushOpacity'
      ];

      for (const key of numericKeys) {
        const startVal = this.startParams[key] ?? 0;
        const endVal = this.targetParams[key] ?? 0;
        this.currentParams[key] = startVal + (endVal - startVal) * ease;
      }

      this.currentParams.auraColor = this.targetParams.auraColor;
      this.currentParams.auraSecondary = this.targetParams.auraSecondary;
    }
    return this.currentParams;
  }

  onChange(listener) {
    if (typeof listener === 'function') {
      this.listeners.add(listener);
      return () => this.listeners.delete(listener);
    }
    return () => {};
  }

  _emit(payload) {
    for (const listener of this.listeners) {
      try {
        listener(payload);
      } catch (err) {
        console.error('[EmotionController] Listener error:', err);
      }
    }
  }
}


  // --- Module: src/lipsync/LipSyncController.js ---
/**
 * LipSyncController - Voice-Synchronized Lip-Sync & Viseme Interpolation Engine
 *
 * IMPORTANT ARCHITECTURE NOTE:
 * 1. Primary path: Accepts explicit phoneme/viseme timestamp schedules or live viseme events
 *    from a speech engine via `onVisemeEvent(viseme, timestamp)` or `loadVisemeSchedule(schedule)`.
 * 2. Fallback path: Real-time audio amplitude envelope analysis when phoneme timing is unavailable.
 *    Amplitude-based animation is explicitly treated as an energy envelope fallback and does NOT
 *    claim phoneme recognition from raw volume alone.
 */
const VISEME_POSES = Object.freeze({
  SIL: { open: 0.0, width: 1.0, round: 0.0, label: 'SIL (Closed)' },
  A:   { open: 0.85, width: 1.08, round: 0.15, label: 'A (Ah)' },
  E:   { open: 0.50, width: 1.22, round: 0.05, label: 'E (Eh)' },
  I:   { open: 0.32, width: 1.28, round: 0.0,  label: 'I (Ee)' },
  O:   { open: 0.72, width: 0.74, round: 0.85, label: 'O (Oh)' },
  U:   { open: 0.42, width: 0.62, round: 0.95, label: 'U (Oo)' },
  M:   { open: 0.0,  width: 0.94, round: 0.1,  label: 'M/B/P (Closed Consonant)' },
  F:   { open: 0.18, width: 1.04, round: 0.1,  label: 'F/V (Labiodental)' },
  L:   { open: 0.38, width: 1.05, round: 0.2,  label: 'L/D/T (Alveolar)' }
});
class LipSyncController {
  constructor(options = {}) {
    this.isSpeaking = false;
    this.mode = 'IDLE'; // 'IDLE' | 'VISEME_TIMED' | 'AMPLITUDE_FALLBACK'
    this.currentViseme = 'SIL';
    this.currentPose = { ...VISEME_POSES.SIL };
    this.targetPose = { ...VISEME_POSES.SIL };
    this.amplitude = 0.0;
    this.visemeSchedule = [];
    this.playbackStartTimeMs = 0;
    this.smoothingFactor = options.smoothingFactor ?? 0.26;
    this.onSpeechStartCallback = options.onSpeechStart || null;
    this.onSpeechEndCallback = options.onSpeechEnd || null;
    this.listeners = new Set();
  }

  /**
   * Called when assistant speech playback starts.
   * @param {Object} config - { mode: 'VISEME_TIMED'|'AMPLITUDE_FALLBACK', schedule: Array }
   */
  startSpeech(config = {}) {
    this.isSpeaking = true;
    this.playbackStartTimeMs = performance.now();
    if (Array.isArray(config.schedule) && config.schedule.length > 0) {
      this.visemeSchedule = [...config.schedule].sort((a, b) => a.timeMs - b.timeMs);
      this.mode = 'VISEME_TIMED';
    } else {
      this.visemeSchedule = [];
      this.mode = config.mode || 'AMPLITUDE_FALLBACK';
    }
    if (typeof this.onSpeechStartCallback === 'function') {
      this.onSpeechStartCallback({ mode: this.mode });
    }
    this._emitState();
  }

  /**
   * Called when assistant speech playback finishes.
   * Immediately closes mouth to idle pose and triggers transition to listening/idle.
   */
  stopSpeech() {
    const wasSpeaking = this.isSpeaking;
    this.isSpeaking = false;
    this.mode = 'IDLE';
    this.amplitude = 0.0;
    this.visemeSchedule = [];
    this.currentViseme = 'SIL';
    this.targetPose = { ...VISEME_POSES.SIL };

    if (wasSpeaking && typeof this.onSpeechEndCallback === 'function') {
      this.onSpeechEndCallback();
    }
    this._emitState();
  }

  /**
   * Adapter method for explicit viseme timing events from native TTS / speech engine.
   * @param {string} visemeKey - One of SIL, A, E, I, O, U, M, F, L
   * @param {number} timestampMs - Optional timestamp
   */
  pushVisemeEvent(visemeKey, timestampMs = performance.now()) {
    const normalized = String(visemeKey || 'SIL').toUpperCase().trim();
    const pose = VISEME_POSES[normalized] || VISEME_POSES.SIL;
    if (!this.isSpeaking && normalized !== 'SIL') {
      this.isSpeaking = true;
      this.playbackStartTimeMs = timestampMs;
    }
    this.mode = 'VISEME_TIMED';
    this.currentViseme = VISEME_POSES[normalized] ? normalized : 'SIL';
    this.targetPose = { ...pose };
    this._emitState();
  }

  /**
   * Fallback amplitude input (0.0 to 1.0) from WebAudio Analyser or Native PCM RMS chunk.
   * Does not claim phoneme identification; shapes mouth opening smoothly with energy.
   */
  pushAudioAmplitude(normalizedLevel) {
    const clamped = Math.max(0.0, Math.min(1.0, Number(normalizedLevel) || 0.0));
    this.amplitude = clamped;

    if (!this.isSpeaking) return;

    // Only drive targetPose from amplitude if no active timed viseme schedule is overriding
    if (this.mode === 'AMPLITUDE_FALLBACK') {
      if (clamped < 0.04) {
        this.currentViseme = 'SIL';
        this.targetPose = { ...VISEME_POSES.SIL };
      } else {
        this.currentViseme = clamped > 0.55 ? 'A' : clamped > 0.30 ? 'O' : 'E';
        this.targetPose = {
          open: Math.min(0.92, clamped * 1.15),
          width: 0.96 + clamped * 0.14,
          round: clamped > 0.45 ? 0.35 : 0.15,
          label: `Amplitude Fallback (${Math.round(clamped * 100)}%)`
        };
      }
    }
  }

  /**
   * Per-frame update for smooth mouth pose interpolation
   */
  update(deltaMs, nowMs = performance.now()) {
    if (this.isSpeaking && this.mode === 'VISEME_TIMED' && this.visemeSchedule.length > 0) {
      const elapsedMs = nowMs - this.playbackStartTimeMs;
      let activeEntry = null;
      for (let i = 0; i < this.visemeSchedule.length; i++) {
        if (elapsedMs >= this.visemeSchedule[i].timeMs) {
          activeEntry = this.visemeSchedule[i];
        } else {
          break;
        }
      }
      if (activeEntry) {
        const vKey = String(activeEntry.viseme || 'SIL').toUpperCase();
        const pose = VISEME_POSES[vKey] || VISEME_POSES.SIL;
        this.currentViseme = vKey;
        this.targetPose = { ...pose };
        this.amplitude = pose.open * 0.85;
      }
    }

    if (!this.isSpeaking) {
      this.targetPose = { ...VISEME_POSES.SIL };
      this.amplitude = Math.max(0, this.amplitude * 0.75);
    }

    const alpha = Math.min(1.0, (deltaMs / 16.67) * this.smoothingFactor);
    this.currentPose.open += (this.targetPose.open - this.currentPose.open) * alpha;
    this.currentPose.width += (this.targetPose.width - this.currentPose.width) * alpha;
    this.currentPose.round += (this.targetPose.round - this.currentPose.round) * alpha;

    if (!this.isSpeaking && this.currentPose.open < 0.008) {
      this.currentPose.open = 0.0;
    }

    return {
      isSpeaking: this.isSpeaking,
      mode: this.mode,
      viseme: this.currentViseme,
      amplitude: this.amplitude,
      open: this.currentPose.open,
      width: this.currentPose.width,
      round: this.currentPose.round
    };
  }

  onChange(listener) {
    if (typeof listener === 'function') {
      this.listeners.add(listener);
      return () => this.listeners.delete(listener);
    }
    return () => {};
  }

  _emitState() {
    const snapshot = {
      isSpeaking: this.isSpeaking,
      mode: this.mode,
      viseme: this.currentViseme,
      amplitude: this.amplitude,
      pose: { ...this.currentPose }
    };
    for (const listener of this.listeners) {
      try {
        listener(snapshot);
      } catch (e) {
        console.error('[LipSyncController] Listener error:', e);
      }
    }
  }
}


  // --- Module: src/audio/AudioEngine.js ---
/**
 * AudioEngine - Local Audio Playback, Real-Time WebAudio Amplitude Analyzer,
 * and Explicit User-Triggered Microphone Listening Stream.
 *
 * Respects security & privacy rules:
 * - Never requests microphone automatically on load.
 * - Properly disposes AudioContext, MediaStreamTracks, and timers on cleanup/background.
 */
class AudioEngine {
  constructor(options = {}) {
    this.audioCtx = null;
    this.analyser = null;
    this.dataArray = null;
    this.activeAudioElement = null;
    this.micStream = null;
    this.micSource = null;
    this.isListeningMic = false;
    this.rafId = null;
    this.onAmplitude = options.onAmplitude || null;
    this.onPlaybackStart = options.onPlaybackStart || null;
    this.onPlaybackEnd = options.onPlaybackEnd || null;
  }

  _ensureAudioContext() {
    if (!this.audioCtx) {
      const AudioContextClass = window.AudioContext || window.webkitAudioContext;
      if (AudioContextClass) {
        this.audioCtx = new AudioContextClass();
        this.analyser = this.audioCtx.createAnalyser();
        this.analyser.fftSize = 256;
        this.analyser.smoothingTimeConstant = 0.65;
        this.dataArray = new Uint8Array(this.analyser.frequencyBinCount);
      }
    }
    if (this.audioCtx && this.audioCtx.state === 'suspended') {
      this.audioCtx.resume().catch(() => {});
    }
    return this.audioCtx;
  }

  /**
   * Play local bundled audio file (e.g., ./assets/audio/sample-greeting.wav)
   * and extract real-time amplitude envelope for lip-sync.
   */
  async playAudioUrl(url, options = {}) {
    this.stopPlayback();

    return new Promise((resolve) => {
      try {
        const audio = new Audio(url);
        audio.crossOrigin = 'anonymous';
        this.activeAudioElement = audio;

        const ctx = this._ensureAudioContext();
        if (ctx && this.analyser) {
          try {
            const source = ctx.createMediaElementSource(audio);
            source.connect(this.analyser);
            this.analyser.connect(ctx.destination);
          } catch (connectErr) {
            // Fallback if MediaElementSource cannot attach on file:// protocol
            console.info('[AudioEngine] Using fallback envelope for local file playback.');
          }
        }

        audio.onplay = () => {
          if (typeof this.onPlaybackStart === 'function') {
            this.onPlaybackStart({ url, schedule: options.schedule || null });
          }
          this._startAmplitudeLoop();
        };

        const handleFinish = () => {
          this._stopAmplitudeLoop();
          this.activeAudioElement = null;
          if (typeof this.onPlaybackEnd === 'function') {
            this.onPlaybackEnd();
          }
          resolve({ completed: true });
        };

        audio.onended = handleFinish;
        audio.onerror = () => {
          console.warn('[AudioEngine] Audio element fallback triggered.');
          handleFinish();
        };

        const playPromise = audio.play();
        if (playPromise !== undefined) {
          playPromise.catch(() => {
            handleFinish();
          });
        }
      } catch (err) {
        console.warn('[AudioEngine] Playback error:', err);
        if (typeof this.onPlaybackEnd === 'function') {
          this.onPlaybackEnd();
        }
        resolve({ completed: false, error: err });
      }
    });
  }

  stopPlayback() {
    this._stopAmplitudeLoop();
    if (this.activeAudioElement) {
      try {
        this.activeAudioElement.pause();
        this.activeAudioElement.currentTime = 0;
      } catch (e) {}
      this.activeAudioElement = null;
      if (typeof this.onPlaybackEnd === 'function') {
        this.onPlaybackEnd();
      }
    }
  }

  /**
   * Feed raw audio chunk or normalized RMS value from Android native bridge
   */
  processExternalAudioChunk(chunkData) {
    if (typeof chunkData === 'number') {
      const level = Math.max(0, Math.min(1, chunkData));
      if (typeof this.onAmplitude === 'function') {
        this.onAmplitude(level);
      }
      return level;
    }
    if (Array.isArray(chunkData) && chunkData.length > 0) {
      let sumSq = 0;
      for (let i = 0; i < chunkData.length; i++) {
        const sample = Number(chunkData[i]) || 0;
        sumSq += sample * sample;
      }
      const rms = Math.sqrt(sumSq / chunkData.length);
      const normalized = Math.min(1.0, rms * 2.8);
      if (typeof this.onAmplitude === 'function') {
        this.onAmplitude(normalized);
      }
      return normalized;
    }
    return 0;
  }

  /**
   * Explicitly invoked ONLY on user tap-to-talk if optional browser mic waveform is requested.
   * In Android WebView production, the host app owns microphone recording and sends state via bridge.
   */
  async startMicrophoneMonitor() {
    if (this.isListeningMic) return true;
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      return false;
    }
    try {
      const ctx = this._ensureAudioContext();
      this.micStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
      this.micSource = ctx.createMediaStreamSource(this.micStream);
      this.micSource.connect(this.analyser);
      this.isListeningMic = true;
      this._startAmplitudeLoop();
      return true;
    } catch (err) {
      // Gracefully fallback if permission denied or handled natively by Android host
      this.isListeningMic = false;
      return false;
    }
  }

  stopMicrophoneMonitor() {
    this.isListeningMic = false;
    if (this.micSource) {
      try {
        this.micSource.disconnect();
      } catch (e) {}
      this.micSource = null;
    }
    if (this.micStream) {
      this.micStream.getTracks().forEach((track) => track.stop());
      this.micStream = null;
    }
    if (!this.activeAudioElement) {
      this._stopAmplitudeLoop();
    }
  }

  _startAmplitudeLoop() {
    this._stopAmplitudeLoop();
    const tick = () => {
      if (!this.analyser || !this.dataArray) return;
      this.analyser.getByteTimeDomainData(this.dataArray);
      let sumSquares = 0;
      for (let i = 0; i < this.dataArray.length; i++) {
        const normalized = (this.dataArray[i] - 128) / 128.0;
        sumSquares += normalized * normalized;
      }
      const rms = Math.sqrt(sumSquares / this.dataArray.length);
      const scaled = Math.min(1.0, rms * 3.8);
      if (typeof this.onAmplitude === 'function') {
        this.onAmplitude(scaled);
      }
      if (this.activeAudioElement || this.isListeningMic) {
        this.rafId = requestAnimationFrame(tick);
      }
    };
    this.rafId = requestAnimationFrame(tick);
  }

  _stopAmplitudeLoop() {
    if (this.rafId) {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
    if (typeof this.onAmplitude === 'function') {
      this.onAmplitude(0.0);
    }
  }

  dispose() {
    this.stopPlayback();
    this.stopMicrophoneMonitor();
    if (this.audioCtx) {
      try {
        this.audioCtx.close();
      } catch (e) {}
      this.audioCtx = null;
    }
  }
}


  // --- Module: src/bridge/AssistantBridge.js ---
/**
 * AssistantBridge - Provider-Agnostic Integration Contract for ANAS AI 3.0
 *
 * Defines the strict internal contract between the UI module and any host adapter
 * (MockAssistantAdapter for standalone demo, or AndroidWebViewAdapter for native integration).
 *
 * Security & Validation:
 * - Validates all incoming messages against an explicit allowlist of operations.
 * - Rejects unknown commands, unvalidated objects, or attempts to execute arbitrary code.
 */
const CONNECTION_STATES = Object.freeze({
  CONNECTED: 'CONNECTED',
  DISCONNECTED: 'DISCONNECTED',
  DEMO_MODE: 'DEMO_MODE'
});
const ALLOWED_INBOUND_EVENTS = Object.freeze([
  'ASSISTANT_AUDIO_START',
  'ASSISTANT_AUDIO_END',
  'AUDIO_CHUNK',
  'VISEME_EVENT',
  'EMOTION_CHANGE',
  'LISTENING_STATE_CHANGE',
  'CONNECTION_STATE_CHANGE',
  'ASSISTANT_MESSAGE'
]);
const ALLOWED_OUTBOUND_ACTIONS = Object.freeze([
  'USER_MESSAGE',
  'START_LISTENING_REQUEST',
  'STOP_LISTENING_REQUEST',
  'QUICK_ACTION_TRIGGER',
  'CHARACTER_INTERACTION',
  'UI_READY'
]);
class AssistantBridge {
  constructor() {
    this.adapter = null;
    this.connectionState = CONNECTION_STATES.DEMO_MODE;
    this.isListening = false;
    this.handlers = {
      onUserMessage: new Set(),
      onAssistantMessage: new Set(),
      onAssistantAudioStart: new Set(),
      onAssistantAudioEnd: new Set(),
      onAudioChunk: new Set(),
      onVisemeEvent: new Set(),
      onEmotionChange: new Set(),
      onListeningStateChange: new Set(),
      onConnectionStateChange: new Set()
    };
  }

  /**
   * Attach an adapter (MockAssistantAdapter or AndroidWebViewAdapter)
   */
  setAdapter(adapter) {
    if (this.adapter && typeof this.adapter.detach === 'function') {
      this.adapter.detach();
    }
    this.adapter = adapter;
    if (this.adapter && typeof this.adapter.attach === 'function') {
      this.adapter.attach(this);
    }
  }

  // --- Outbound Calls (UI -> Host / Adapter) ---

  sendUserMessage(text) {
    const cleanText = String(text || '').trim().slice(0, 2000);
    if (!cleanText) return false;
    this._emit('onUserMessage', cleanText);
    if (this.adapter && typeof this.adapter.sendToHost === 'function') {
      this.adapter.sendToHost({
        action: 'USER_MESSAGE',
        payload: { text: cleanText, timestamp: Date.now() }
      });
    }
    return true;
  }

  requestListeningToggle(shouldListen) {
    const target = Boolean(shouldListen);
    const action = target ? 'START_LISTENING_REQUEST' : 'STOP_LISTENING_REQUEST';
    if (this.adapter && typeof this.adapter.sendToHost === 'function') {
      this.adapter.sendToHost({
        action,
        payload: { timestamp: Date.now() }
      });
    }
  }

  sendQuickAction(actionKey) {
    const allowedActions = ['CHAT', 'VISION', 'AUTOMATION', 'TOOLS'];
    const normalized = String(actionKey || '').toUpperCase();
    if (!allowedActions.includes(normalized)) return false;
    if (this.adapter && typeof this.adapter.sendToHost === 'function') {
      this.adapter.sendToHost({
        action: 'QUICK_ACTION_TRIGGER',
        payload: { category: normalized, timestamp: Date.now() }
      });
    }
    return true;
  }

  sendCharacterInteraction(interactionType = 'HEAD_PAT') {
    const allowed = ['HEAD_PAT', 'TAP_FACE', 'WAVE', 'GREET'];
    const normalized = allowed.includes(interactionType) ? interactionType : 'TAP_FACE';
    if (this.adapter && typeof this.adapter.sendToHost === 'function') {
      this.adapter.sendToHost({
        action: 'CHARACTER_INTERACTION',
        payload: { interaction: normalized, timestamp: Date.now() }
      });
    }
  }

  // --- Inbound Contract Methods (Host / Adapter -> UI) ---

  onAssistantMessage(messageObj) {
    if (!messageObj || typeof messageObj.text !== 'string') return;
    this._emit('onAssistantMessage', {
      text: messageObj.text.slice(0, 4000),
      emotion: messageObj.emotion || null,
      timestamp: messageObj.timestamp || Date.now()
    });
    if (messageObj.emotion) {
      this.onEmotionChange(messageObj.emotion);
    }
  }

  onAssistantAudioStart(meta = {}) {
    this._emit('onAssistantAudioStart', meta);
  }

  onAssistantAudioEnd() {
    this._emit('onAssistantAudioEnd');
  }

  onAudioChunk(audioData) {
    this._emit('onAudioChunk', audioData);
  }

  onVisemeEvent(viseme, timestamp = performance.now()) {
    if (typeof viseme !== 'string') return;
    this._emit('onVisemeEvent', { viseme: viseme.slice(0, 8), timestamp: Number(timestamp) || performance.now() });
  }

  onEmotionChange(emotion) {
    if (typeof emotion !== 'string') return;
    this._emit('onEmotionChange', emotion.toUpperCase().trim());
  }

  onListeningStateChange(isListening) {
    this.isListening = Boolean(isListening);
    this._emit('onListeningStateChange', this.isListening);
  }

  onConnectionStateChange(state) {
    const normalized = String(state || '').toUpperCase().trim();
    if (CONNECTION_STATES[normalized]) {
      this.connectionState = normalized;
      this._emit('onConnectionStateChange', this.connectionState);
    }
  }

  /**
   * Secure dispatcher for raw JSON messages coming from Android evaluateJavascript
   */
  receiveHostEvent(rawMessage) {
    try {
      const msg = typeof rawMessage === 'string' ? JSON.parse(rawMessage) : rawMessage;
      if (!msg || typeof msg !== 'object') return false;
      const eventType = String(msg.type || '').toUpperCase();
      if (!ALLOWED_INBOUND_EVENTS.includes(eventType)) {
        console.warn(`[AssistantBridge] Blocked non-allowlisted inbound event: ${eventType}`);
        return false;
      }

      const payload = msg.payload || {};
      switch (eventType) {
        case 'ASSISTANT_AUDIO_START':
          this.onAssistantAudioStart(payload);
          break;
        case 'ASSISTANT_AUDIO_END':
          this.onAssistantAudioEnd();
          break;
        case 'AUDIO_CHUNK':
          this.onAudioChunk(payload.chunk ?? payload.rms ?? 0);
          break;
        case 'VISEME_EVENT':
          this.onVisemeEvent(payload.viseme || 'SIL', payload.timestamp);
          break;
        case 'EMOTION_CHANGE':
          this.onEmotionChange(payload.emotion || 'IDLE');
          break;
        case 'LISTENING_STATE_CHANGE':
          this.onListeningStateChange(Boolean(payload.isListening));
          break;
        case 'CONNECTION_STATE_CHANGE':
          this.onConnectionStateChange(payload.state || 'CONNECTED');
          break;
        case 'ASSISTANT_MESSAGE':
          this.onAssistantMessage(payload);
          break;
      }
      return true;
    } catch (err) {
      console.error('[AssistantBridge] Failed to parse inbound host event:', err);
      return false;
    }
  }

  subscribe(eventKey, callback) {
    if (this.handlers[eventKey] && typeof callback === 'function') {
      this.handlers[eventKey].add(callback);
      return () => this.handlers[eventKey].delete(callback);
    }
    return () => {};
  }

  _emit(eventKey, data) {
    const set = this.handlers[eventKey];
    if (!set) return;
    for (const cb of set) {
      try {
        cb(data);
      } catch (e) {
        console.error(`[AssistantBridge] Handler error on ${eventKey}:`, e);
      }
    }
  }
}


  // --- Module: src/adapters/MockAssistantAdapter.js ---
/**
 * MockAssistantAdapter - Standalone Demo & Development Testing Adapter
 *
 * Clearly labeled as DEMO MODE:
 * - Works 100% offline without any API keys or external servers.
 * - Provides simulated speech with timed viseme schedules and local WAV playback.
 * - Allows full interactive testing of all emotions, listening states, quick actions,
 *   and character interactions.
 */
const SAMPLE_VISEME_SCHEDULE = [
  { timeMs: 0,    viseme: 'SIL' },
  { timeMs: 100,  viseme: 'A' },
  { timeMs: 240,  viseme: 'L' },
  { timeMs: 360,  viseme: 'A' },
  { timeMs: 520,  viseme: 'M' },
  { timeMs: 680,  viseme: 'E' },
  { timeMs: 850,  viseme: 'I' },
  { timeMs: 1080, viseme: 'O' },
  { timeMs: 1260, viseme: 'I' },
  { timeMs: 1480, viseme: 'A' },
  { timeMs: 1680, viseme: 'O' },
  { timeMs: 1920, viseme: 'U' },
  { timeMs: 2150, viseme: 'SIL' },
  { timeMs: 2300, viseme: 'I' },
  { timeMs: 2520, viseme: 'E' },
  { timeMs: 2780, viseme: 'A' },
  { timeMs: 3050, viseme: 'O' },
  { timeMs: 3320, viseme: 'M' },
  { timeMs: 3500, viseme: 'SIL' }
];

const DEMO_RESPONSES = [
  {
    match: /(তোমার ডেভলপার কে|ডেভলপার কে|কে তৈরি করেছে|কে বানিয়েছে|কে বানিয়েছে|developer|creator|who made you|who created you)/i,
    text: 'আমাকে আনাচ গাজী (Md. Gazi Anas) তৈরি করেছেন।',
    emotion: 'HAPPY'
  },
  {
    match: /(তুমি কে|তোমার নাম কি|তোমার নাম|who are you|your name)/i,
    text: 'আমার নাম মারি; এছাড়া এই অ্যাপে আলিয়া, জার্ভিস, লিয়া ও বিরু মোড রয়েছে।',
    emotion: 'HAPPY'
  },
  {
    match: /(hello|hi|hey|সালাম|হ্যালো|কেমন)/i,
    text: 'হ্যালো! আমি ANAS AI 3.0 আপনার ইন্টারঅ্যাক্টিভ অ্যানিমে অ্যাসিস্ট্যান্ট। আজ আপনাকে কীভাবে সাহায্য করতে পারি?',
    emotion: 'HAPPY'
  },
  {
    match: /(joke|laugh|হাসি|মজা)/i,
    text: 'হা হা! আপনার সাথে কথা বলে দারুণ লাগছে! সিস্টেম এবং মুড দুটোই এখন একদম ফুরফুরে।',
    emotion: 'LAUGHING'
  },
  {
    match: /(sad|মন খারাপ|দুঃখ)/i,
    text: 'ওহ, শুনে মনটা খারাপ হয়ে গেল। চিন্তা করবেন না, আমি সবসময় আপনার পাশে আছি।',
    emotion: 'SAD'
  },
  {
    match: /(angry|রাগ|বিরক্ত)/i,
    text: 'সতর্কতা! সিস্টেম প্রোটোকল অনুযায়ী আমি কিন্তু এখন ভীষণ সিরিয়াস মোডে আছি!',
    emotion: 'ANGRY'
  },
  {
    match: /(wow|surprise|অবাক|সত্যি)/i,
    text: 'বলছেন কী! এটা তো সত্যিই চমৎকার একটি খবর!',
    emotion: 'SURPRISED'
  },
  {
    match: /(confuse|বুঝতে পারছি না|জটিল)/i,
    text: 'হুম... বিষয়টি একটু জটিল মনে হচ্ছে। আমাকে আরেকটু পরিষ্কার করে বলবেন কি?',
    emotion: 'CONFUSED'
  }
];
class MockAssistantAdapter {
  constructor(options = {}) {
    this.bridge = null;
    this.audioEngine = options.audioEngine || null;
    this.timers = new Set();
    this.sampleAudioUrl = options.sampleAudioUrl || './assets/audio/sample-greeting.wav';
  }

  attach(bridge) {
    this.bridge = bridge;
    this.bridge.onConnectionStateChange(CONNECTION_STATES.DEMO_MODE);
  }

  detach() {
    this._clearTimers();
    this.bridge = null;
  }

  sendToHost(message) {
    if (!this.bridge || !message) return;

    switch (message.action) {
      case 'USER_MESSAGE':
        this._handleDemoUserMessage(message.payload?.text || '');
        break;

      case 'START_LISTENING_REQUEST':
        this.bridge.onListeningStateChange(true);
        this.bridge.onEmotionChange('LISTENING');
        break;

      case 'STOP_LISTENING_REQUEST':
        this.bridge.onListeningStateChange(false);
        this.bridge.onEmotionChange('IDLE');
        break;

      case 'QUICK_ACTION_TRIGGER':
        this._handleQuickAction(message.payload?.category);
        break;

      case 'CHARACTER_INTERACTION':
        this._handleCharacterInteraction(message.payload?.interaction);
        break;
    }
  }

  _handleDemoUserMessage(userText) {
    this._clearTimers();
    this.bridge.onListeningStateChange(false);
    this.bridge.onEmotionChange('THINKING');

    const t1 = setTimeout(() => {
      if (!this.bridge) return;
      let chosen = {
        text: `ডেমো মোড রেসপন্স: "${userText}" — আপনার নির্দেশনা পেয়েছি। অ্যান্ড্রয়েড ব্রিজ সংযুক্ত হলে এটি সরাসরি ANAS AI 3.0 ভয়েস ইঞ্জিন থেকে পরিচালিত হবে।`,
        emotion: 'HAPPY'
      };

      for (const item of DEMO_RESPONSES) {
        if (item.match.test(userText)) {
          chosen = item;
          break;
        }
      }

      this.bridge.onAssistantMessage({
        text: chosen.text,
        emotion: chosen.emotion,
        timestamp: Date.now()
      });

      this.triggerSampleSpeech({ emotion: chosen.emotion });
    }, 650);

    this.timers.add(t1);
  }

  _handleQuickAction(category) {
    const map = {
      CHAT: {
        text: 'চ্যাট মডিউল প্রস্তুত। আপনি ভয়েস বা টেক্সট দিয়ে কথা বলতে পারেন।',
        emotion: 'HAPPY'
      },
      VISION: {
        text: 'ভিশন প্রোটোকল স্ট্যান্ডবাই মোডে আছে। নেটিভ অ্যান্ড্রয়েড ক্যামেরা ইনপুট সংযুক্ত হলে বিশ্লেষণ শুরু হবে।',
        emotion: 'SURPRISED'
      },
      AUTOMATION: {
        text: 'অটোমেশন ইঞ্জিন প্রস্তুত। অ্যান্ড্রয়েড হোস্ট অ্যাপের মাধ্যমে UI অটোমেশন কমান্ড পরিচালিত হবে।',
        emotion: 'THINKING'
      },
      TOOLS: {
        text: 'সিস্টেম টুলস ও ইমোশন টেস্টার সক্রিয়। নিচের কন্ট্রোলগুলো দিয়ে সব অঙ্গভঙ্গি পরীক্ষা করতে পারেন।',
        emotion: 'HAPPY'
      }
    };
    const item = map[category] || map.CHAT;
    this.bridge.onAssistantMessage({
      text: item.text,
      emotion: item.emotion,
      timestamp: Date.now()
    });
    this.triggerSampleSpeech({ emotion: item.emotion });
  }

  _handleCharacterInteraction(type) {
    if (!this.bridge) return;
    if (type === 'HEAD_PAT') {
      this.bridge.onEmotionChange('LAUGHING');
      this.bridge.onAssistantMessage({
        text: 'হিহি! ধন্যবাদ! আপনার এই সৌহার্দ্যপূর্ণ আচরণটি আমার খুব ভালো লেগেছে!',
        emotion: 'LAUGHING',
        timestamp: Date.now()
      });
    } else {
      this.bridge.onEmotionChange('HAPPY');
      this.bridge.onAssistantMessage({
        text: 'আমি এখানেই আছি এবং আপনার দিকে মনোযোগ দিচ্ছি! বলুন কীভাবে সাহায্য করতে পারি?',
        emotion: 'HAPPY',
        timestamp: Date.now()
      });
    }
    this.triggerSampleSpeech({ emotion: type === 'HEAD_PAT' ? 'LAUGHING' : 'HAPPY' });
  }

  /**
   * Triggers local WAV playback with timed viseme synchronization,
   * and transitions cleanly back to LISTENING/IDLE when speech ends.
   */
  triggerSampleSpeech(options = {}) {
    if (!this.bridge) return;
    this._clearTimers();

    const postEmotion = options.emotion || 'HAPPY';
    this.bridge.onEmotionChange('SPEAKING');
    this.bridge.onAssistantAudioStart({
      mode: 'VISEME_TIMED',
      schedule: SAMPLE_VISEME_SCHEDULE,
      source: 'LOCAL_DEMO_WAV'
    });

    if (this.audioEngine) {
      this.audioEngine.playAudioUrl(this.sampleAudioUrl, {
        schedule: SAMPLE_VISEME_SCHEDULE
      }).then(() => {
        if (!this.bridge) return;
        this.bridge.onAssistantAudioEnd();
        this.bridge.onEmotionChange(postEmotion);
      });
    } else {
      const tEnd = setTimeout(() => {
        if (!this.bridge) return;
        this.bridge.onAssistantAudioEnd();
        this.bridge.onEmotionChange(postEmotion);
      }, 3600);
      this.timers.add(tEnd);
    }
  }

  _clearTimers() {
    for (const t of this.timers) {
      clearTimeout(t);
    }
    this.timers.clear();
  }
}


  // --- Module: src/adapters/AndroidWebViewAdapter.js ---
/**
 * AndroidWebViewAdapter - Secure Native-to-Web & Web-to-Native Bridge Adapter
 *
 * Connects the ANAS AI 3.0 Anime UI to an existing Android Kotlin/Java host app
 * via `window.AnasAndroidBridge` (@JavascriptInterface) and `window.ANAS_HOST_DISPATCH`.
 *
 * Security Safeguards:
 * - Strictly allowlists outbound actions and inbound event types.
 * - Never exposes eval, arbitrary file paths, shell commands, or API keys.
 */
class AndroidWebViewAdapter {
  constructor(options = {}) {
    this.bridge = null;
    this.nativeInterfaceName = options.nativeInterfaceName || 'AnasAndroidBridge';
  }

   isNativeBridgeAvailable() {
    return Boolean(
      typeof window !== 'undefined' &&
      window[this.nativeInterfaceName] &&
      typeof window[this.nativeInterfaceName].postMessage === 'function'
    );
  }

  attach(bridge) {
    this.bridge = bridge;

    // Expose secure global entry point for Android WebView evaluateJavascript calls
    window.ANAS_HOST_DISPATCH = (rawPayload) => {
      if (!this.bridge) return false;
      return this.bridge.receiveHostEvent(rawPayload);
    };

    if (this.isNativeBridgeAvailable()) {
      this.bridge.onConnectionStateChange(CONNECTION_STATES.CONNECTED);
      this.sendToHost({
        action: 'UI_READY',
        payload: { version: '3.0.0', timestamp: Date.now() }
      });
    } else {
      this.bridge.onConnectionStateChange(CONNECTION_STATES.DISCONNECTED);
    }
  }

  detach() {
    if (typeof window !== 'undefined' && window.ANAS_HOST_DISPATCH) {
      delete window.ANAS_HOST_DISPATCH;
    }
    this.bridge = null;
  }

  sendToHost(message) {
    if (!message || !ALLOWED_OUTBOUND_ACTIONS.includes(message.action)) {
      console.warn('[AndroidWebViewAdapter] Blocked non-allowlisted outbound action:', message?.action);
      return false;
    }

    const nativeObj = typeof window !== 'undefined' ? window[this.nativeInterfaceName] : null;
    if (nativeObj && typeof nativeObj.postMessage === 'function') {
      try {
        nativeObj.postMessage(JSON.stringify({
          action: message.action,
          payload: message.payload || {},
          timestamp: Date.now()
        }));
        return true;
      } catch (err) {
        console.error('[AndroidWebViewAdapter] Error posting to native bridge:', err);
        if (this.bridge) {
          this.bridge.onConnectionStateChange(CONNECTION_STATES.DISCONNECTED);
        }
        return false;
      }
    }
    return false;
  }
}


  // --- Module: src/character/CharacterAssetInterface.js ---
/**
 * CharacterAssetInterface - Replaceable Character Asset Abstraction
 *
 * Allows swapping the procedural layered 2D anime rig with a Live2D Cubism WebGL runtime
 * or VRM/Three.js 3D model without changing EmotionController, LipSyncController, or AssistantBridge.
 */
class CharacterAssetInterface {
  constructor() {
    this.isMounted = false;
  }

  mount(containerElement) {
    this.isMounted = true;
  }

  /**
   * @param {Object} renderState
   * @param {Object} renderState.emotion - Interpolated emotion parameters
   * @param {Object} renderState.lipsync - Interpolated mouth open/width/round/viseme
   * @param {Object} renderState.pointer - Normalized pointer look target {x, y}
   * @param {Object} renderState.settings - { scale, intensity, reducedMotion, lowPerfMode }
   * @param {number} renderState.timeMs - High-res timestamp
   * @param {number} renderState.deltaMs - Frame delta
   */
  renderFrame(renderState) {}

  setCustomAssetConfig(config) {}

  dispose() {
    this.isMounted = false;
  }
}


  // --- Module: src/character/AnimeCharacterRenderer.js ---
/**
 * AnimeCharacterRenderer - Procedural Multi-Layered 2D Anime Rig (SVG + Holographic Canvas)
 *
 * Implements CharacterAssetInterface with:
 * - Multi-layered rigged hair (back hair, side locks, bangs, ahoge) with spring sway physics
 * - Natural automatic eye blinking (with occasional double-blink) + pointer/user gaze tracking
 * - Expressive iris/pupils, dual specular eye highlights, upper/lower eyelids, dynamic eyebrows
 * - Multi-shape viseme mouth synthesizer (SIL, A, E, I, O, U, M, F, L) + smile/frown curvature
 * - Breathing chest/shoulder motion, head tilt, blush layer, holographic collar & audio aura
 * - Full support for Reduced Motion accessibility and Low-Performance mode
 */
class AnimeCharacterRenderer extends CharacterAssetInterface {
  constructor() {
    super();
    this.container = null;
    this.svgRoot = null;
    this.bgCanvas = null;
    this.bgCtx = null;
    this.els = {};
    this.particles = [];

    // Blink state machine
    this.blinkTimerMs = 0;
    this.nextBlinkIntervalMs = 2800;
    this.blinkDurationMs = 150;
    this.isBlinking = false;
    this.blinkValue = 0; // 0 = open, 1 = closed

    // Smooth look target
    this.smoothLookX = 0;
    this.smoothLookY = 0;
  }

  mount(containerElement) {
    super.mount(containerElement);
    this.container = containerElement;
    this.container.innerHTML = this._buildStageMarkup();

    this.bgCanvas = this.container.querySelector('#anas-holo-canvas');
    this.svgRoot = this.container.querySelector('#anas-character-svg');

    if (this.bgCanvas) {
      this.bgCtx = this.bgCanvas.getContext('2d');
      this._initParticles(32);
      this._resizeCanvas();
      this._boundResize = () => this._resizeCanvas();
      window.addEventListener('resize', this._boundResize);
    }

    // Cache rigged SVG DOM nodes for zero-allocation 60FPS updates
    const ids = [
      'rig-root', 'rig-upper-body', 'rig-shoulders', 'rig-head-group',
      'hair-back-group', 'hair-side-left', 'hair-side-right', 'hair-bangs', 'hair-ahoge',
      'eye-left-group', 'eye-right-group', 'iris-left', 'iris-right',
      'pupil-left', 'pupil-right', 'eyelid-top-left', 'eyelid-top-right',
      'brow-left', 'brow-right', 'blush-group',
      'mouth-interior', 'mouth-upper-lip', 'mouth-lower-lip', 'mouth-tongue',
      'holo-ring-outer', 'holo-ring-inner', 'core-gem-glow', 'headset-led-left', 'headset-led-right'
    ];
    for (const id of ids) {
      this.els[id] = this.svgRoot.querySelector(`#${id}`);
    }
  }

  _resizeCanvas() {
    if (!this.bgCanvas || !this.container) return;
    const rect = this.container.getBoundingClientRect();
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    this.bgCanvas.width = Math.max(320, rect.width) * dpr;
    this.bgCanvas.height = Math.max(480, rect.height) * dpr;
    if (this.bgCtx) {
      this.bgCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }
  }

  _initParticles(count) {
    this.particles = [];
    for (let i = 0; i < count; i++) {
      this.particles.push({
        x: Math.random() * 450,
        y: Math.random() * 800,
        r: 1.0 + Math.random() * 2.2,
        vx: (Math.random() - 0.5) * 0.25,
        vy: -0.2 - Math.random() * 0.45,
        alpha: 0.15 + Math.random() * 0.55,
        phase: Math.random() * Math.PI * 2
      });
    }
  }

  _buildStageMarkup() {
    return `
      <div class="character-stage-inner">
        <canvas id="anas-holo-canvas" class="holo-particles-canvas" aria-hidden="true"></canvas>
        <div class="holo-aura-backdrop" id="holo-aura-backdrop"></div>

        <svg id="anas-character-svg" class="character-svg" viewBox="0 0 500 720" preserveAspectRatio="xMidYMid meet" role="img" aria-label="ANAS AI 3.0 Interactive Anime Companion">
          <defs>
            <!-- Skin Gradients -->
            <linearGradient id="skinGrad" x1="0%" y1="0%" x2="0%" y2="100%">
              <stop offset="0%" stop-color="#fff3ee" />
              <stop offset="65%" stop-color="#fde4dc" />
              <stop offset="100%" stop-color="#f5c6b8" />
            </linearGradient>
            <linearGradient id="neckShadowGrad" x1="0%" y1="0%" x2="0%" y2="100%">
              <stop offset="0%" stop-color="#e3a89b" stop-opacity="0.75" />
              <stop offset="100%" stop-color="#f8d5c8" stop-opacity="0.0" />
            </linearGradient>

            <!-- Anime Hair Gradients (Cyber Indigo / Silver-Violet / Cyan tips) -->
            <linearGradient id="hairMainGrad" x1="15%" y1="0%" x2="85%" y2="100%">
              <stop offset="0%" stop-color="#2e2a5a" />
              <stop offset="45%" stop-color="#1b1938" />
              <stop offset="82%" stop-color="#131633" />
              <stop offset="100%" stop-color="#0ea5e9" />
            </linearGradient>
            <linearGradient id="hairBackGrad" x1="0%" y1="0%" x2="0%" y2="100%">
              <stop offset="0%" stop-color="#191636" />
              <stop offset="70%" stop-color="#0f0e26" />
              <stop offset="100%" stop-color="#0284c7" />
            </linearGradient>
            <linearGradient id="hairHighlightGrad" x1="0%" y1="0%" x2="100%" y2="0%">
              <stop offset="0%" stop-color="#38bdf8" stop-opacity="0.0" />
              <stop offset="50%" stop-color="#7dd3fc" stop-opacity="0.65" />
              <stop offset="100%" stop-color="#c084fc" stop-opacity="0.0" />
            </linearGradient>

            <!-- Expressive Iris Gradient -->
            <radialGradient id="irisGrad" cx="50%" cy="60%" r="55%">
              <stop offset="0%" stop-color="#67e8f9" />
              <stop offset="45%" stop-color="#0284c7" />
              <stop offset="80%" stop-color="#3b0764" />
              <stop offset="100%" stop-color="#0f172a" />
            </radialGradient>

            <!-- Futuristic Cyber Outfit Gradients -->
            <linearGradient id="suitGrad" x1="0%" y1="0%" x2="100%" y2="100%">
              <stop offset="0%" stop-color="#1e293b" />
              <stop offset="55%" stop-color="#0f172a" />
              <stop offset="100%" stop-color="#090d16" />
            </linearGradient>
            <linearGradient id="cyanNeonGrad" x1="0%" y1="0%" x2="100%" y2="0%">
              <stop offset="0%" stop-color="#06b6d4" />
              <stop offset="50%" stop-color="#38bdf8" />
              <stop offset="100%" stop-color="#8b5cf6" />
            </linearGradient>

            < radialGradient id="blushGrad" cx="50%" cy="50%" r="50%">
              <stop offset="0%" stop-color="#fb7185" stop-opacity="0.7" />
              <stop offset="100%" stop-color="#fb7185" stop-opacity="0.0" />
            </radialGradient>

            <!-- Eye Clip Paths -->
            <clipPath id="eyeClipLeft">
              <path d="M168,262 C180,242 212,242 224,262 C214,282 180,282 168,262 Z" />
            </clipPath>
            <clipPath id="eyeClipRight">
              <path d="M276,262 C288,242 320,242 332,262 C320,282 288,282 276,262 Z" />
            </clipPath>
          </defs>

          <!-- Holographic Background Rings Behind Character -->
          <g id="holo-rings-layer" opacity="0.48">
            <circle id="holo-ring-outer" cx="250" cy="290" r="195" fill="none" stroke="url(#cyanNeonGrad)" stroke-width="1.5" stroke-dasharray="18 10 6 10" />
            <circle id="holo-ring-inner" cx="250" cy="290" r="158" fill="none" stroke="#38bdf8" stroke-width="1" stroke-dasharray="4 14" opacity="0.65" />
          </g>

          <!-- Master Character Rig Root -->
          <g id="rig-root">
            <!-- Back Long Hair Layer -->
            <g id="hair-back-group">
              <path d="M135,190 C102,290 92,450 118,595 C140,565 158,495 166,435 C175,500 205,575 250,605 C295,575 325,500 334,435 C342,495 360,565 382,595 C408,450 398,290 365,190 Z" fill="url(#hairBackGrad)" />
              <path d="M118,595 C132,540 145,480 154,420" stroke="#0ea5e9" stroke-width="2" fill="none" opacity="0.45" />
              <path d="M382,595 C368,540 355,480 346,420" stroke="#0ea5e9" stroke-width="2" fill="none" opacity="0.45" />
            </g>

            <!-- Upper Body & Breathing Torso Group -->
            <g id="rig-upper-body">
              <!-- Neck -->
              <path d="M225,355 L225,425 L275,425 L275,355 Z" fill="url(#skinGrad)" />
              <path d="M225,362 C240,382 260,382 275,362 L275,398 L225,398 Z" fill="url(#neckShadowGrad)" />

              <!-- CyberChoker -->
              <path d="M223,392 Q250,403 277,392 L278,402 Q250,413 222,402 Z" fill="#0f172a" stroke="#38bdf8" stroke-width="1.4" />
              <circle cx="250" cy="398" r="4" fill="#00f2fe" />

              <!-- Shoulders & Futuristic Jacket -->
              <g id="rig-shoulders">
                <!-- Base Shoulders & Chest -->
                <path d="M108,525 C118,452 162,422 218,416 L250,445 L282,416 C338,422 382,452 392,525 L412,695 L88,695 Z" fill="url(#suitGrad)" stroke="#334155" stroke-width="1.5" />

                <!-- Inner V-Neck Skin & Tech Bodysuit -->
                <path d="M218,416 L250,478 L282,416 Q250,424 218,416 Z" fill="url(#skinGrad)" />
                <path d="M202,422 L250,510 L298,422 L318,430 L250,552 L182,430 Z" fill="#0f172a" stroke="url(#cyanNeonGrad)" stroke-width="2" />

                <!-- Glowing Cyber Seam Lines -->
                <path d="M145,468 L195,535 L185,680" fill="none" stroke="#06b6d4" stroke-width="2" opacity="0.75" />
                <path d="M355,468 L305,535 L315,680" fill="none" stroke="#06b6d4" stroke-width="2" opacity="0.75" />

                <!-- Central AI Core Crystal on Chest -->
                <polygon points="250,486 268,512 250,542 232,512" fill="#0284c7" stroke="#bae6fd" stroke-width="2" />
                <polygon id="core-gem-glow" points="250,493 261,512 250,533 239,512" fill="#67e8f9" opacity="0.9" />
              </g>

              <!-- Head & Facial Rig Group (Pivots at Neck 250, 365) -->
              <g id="rig-head-group">
                <!-- Ears -->
                <path d="M148,255 C135,252 132,278 144,295 C148,302 154,300 156,294 Z" fill="url(#skinGrad)" />
                <path d="M352,255 C365,252 368,278 356,295 C352,302 346,300 344,294 Z" fill="url(#skinGrad)" />

                <!-- Anime Face Contour -->
                <path d="M150,205 C148,265 158,318 192,350 C215,370 238,380 250,382 C262,380 285,370 308,350 C342,318 352,265 350,205 C346,142 305,115 250,115 C195,115 154,142 150,205 Z" fill="url(#skinGrad)" stroke="#eab5a6" stroke-width="1.2" />

                <!-- Cheek Blush Layer -->
                <g id="blush-group" opacity="0.18">
                  <ellipse cx="182" cy="296" rx="22" ry="11" fill="url(#blushGrad)" />
                  <ellipse cx="318" cy="296" rx="22" ry="11" fill="url(#blushGrad)" />
                  <!-- Anime blush hash lines -->
                  <line x1="174" y1="294" x2="180" y2="299" stroke="#fb7185" stroke-width="1.5" opacity="0.6" />
                  <line x1="184" y1="293" x2="190" y2="298" stroke="#fb7185" stroke-width="1.5" opacity="0.6" />
                  <line x1="312" y1="294" x2="318" y2="299" stroke="#fb7185" stroke-width="1.5" opacity="0.6" />
                  <line x1="322" y1="293" x2="328" y2="298" stroke="#fb7185" stroke-width="1.5" opacity="0.6" />
                </g>

                <!-- Subtle Anime Nose -->
                <path d="M248,284 L245,297 L253,299" fill="none" stroke="#d99b8c" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
                <circle cx="251" cy="294" r="2.2" fill="#ffffff" opacity="0.6" />

                <!-- LEFT EYE RIG -->
                <g id="eye-left-group">
                  <g clip-path="url(#eyeClipLeft)">
                    <!-- Sclera -->
                    <path d="M166,262 C178,238 214,238 226,262 C214,286 178,286 166,262 Z" fill="#ffffff" />
                    <!-- Iris & Pupil (Moves with Gaze Tracking) -->
                    <g id="iris-left">
                      <ellipse cx="196" cy="263" rx="16.5" ry="18.5" fill="url(#irisGrad)" />
                      <ellipse id="pupil-left" cx="196" cy="264" rx="7.5" ry="8.8" fill="#090d16" />
                      <!-- Dual Anime Eye Highlights -->
                      <circle cx="189" cy="254" r="5.2" fill="#ffffff" opacity="0.95" />
                      <circle cx="204" cy="271" r="2.6" fill="#ffffff" opacity="0.85" />
                      <path d="M187,273 Q196,279 205,273" fill="none" stroke="#67e8f9" stroke-width="2" opacity="0.8" />
                    </g>
                    <!-- Upper Eyelid Shadow -->
                    <path d="M164,250 Q196,240 228,250 L228,257 Q196,247 164,257 Z" fill="#1e1b4b" opacity="0.25" />
                  </g>
                  <!-- Dynamic Upper Eyelash Line -->
                  <path id="eyelid-top-left" d="M165,260 C177,240 213,240 225,260" fill="none" stroke="#1e1b4b" stroke-width="4.5" stroke-linecap="round" />
                  <path d="M163,257 L157,251 M172,248 L168,242" stroke="#1e1b4b" stroke-width="2.5" stroke-linecap="round" />
                  <!-- Lower Eyelash hint -->
                  <path d="M175,278 Q196,283 216,277" fill="none" stroke="#9f6f63" stroke-width="1.6" stroke-linecap="round" />
                </g>

                <!-- RIGHT EYE RIG -->
                <g id="eye-right-group">
                  <g clip-path="url(#eyeClipRight)">
                    <!-- Sclera -->
                    <path d="M274,262 C286,238 322,238 334,262 C322,286 286,286 274,262 Z" fill="#ffffff" />
                    <!-- Iris & Pupil -->
                    <g id="iris-right">
                      <ellipse cx="304" cy="263" rx="16.5" ry="18.5" fill="url(#irisGrad)" />
                      <ellipse id="pupil-right" cx="304" cy="264" rx="7.5" ry="8.8" fill="#090d16" />
                      <!-- Dual Anime Eye Highlights -->
                      <circle cx="297" cy="254" r="5.2" fill="#ffffff" opacity="0.95" />
                      <circle cx="312" cy="271" r="2.6" fill="#ffffff" opacity="0.85" />
                      <path d="M295,273 Q304,279 313,273" fill="none" stroke="#67e8f9" stroke-width="2" opacity="0.8" />
                    </g>
                    <!-- Upper Eyelid Shadow -->
                    <path d="M272,250 Q304,240 336,250 L336,257 Q304,247 272,257 Z" fill="#1e1b4b" opacity="0.25" />
                  </g>
                  <!-- Dynamic Upper Eyelash Line -->
                  <path id="eyelid-top-right" d="M275,260 C287,240 323,240 335,260" fill="none" stroke="#1e1b4b" stroke-width="4.5" stroke-linecap="round" />
                  <path d="M337,257 L343,251 M328,248 L332,242" stroke="#1e1b4b" stroke-width="2.5" stroke-linecap="round" />
                  <!-- Lower Eyelash hint -->
                  <path d="M284,277 Q304,283 325,278" fill="none" stroke="#9f6f63" stroke-width="1.6" stroke-linecap="round" />
                </g>

                <!-- Expressive Eyebrows -->
                <path id="brow-left" d="M168,230 Q196,221 222,231" fill="none" stroke="#2e2a5a" stroke-width="3.4" stroke-linecap="round" />
                <path id="brow-right" d="M278,231 Q304,221 332,230" fill="none" stroke="#2e2a5a" stroke-width="3.4" stroke-linecap="round" />

                <!-- DYNAMIC VISEME MOUTH RIG -->
                <g id="mouth-group">
                  <path id="mouth-interior" d="M234,330 Q250,330 266,330 Q250,330 234,330 Z" fill="#881337" opacity="0" />
                  <path id="mouth-tongue" d="M240,334 Q250,330 260,334 Q250,342 240,334 Z" fill="#fb7185" opacity="0" />
                  <path id="mouth-upper-lip" d="M232,330 Q250,334 268,330" fill="none" stroke="#be123c" stroke-width="2.6" stroke-linecap="round" />
                  <path id="mouth-lower-lip" d="M235,331 Q250,335 265,331" fill="none" stroke="#e11d48" stroke-width="1.8" stroke-linecap="round" opacity="0.4" />
                </g>

                <!-- Side Hair Locks (Left & Right with Secondary Physics Sway) -->
                <g id="hair-side-left">
                  <path d="M152,165 C128,230 124,335 142,445 C156,410 166,350 164,280 C162,230 165,195 175,165 Z" fill="url(#hairMainGrad)" />
                  <path d="M138,240 C130,310 135,380 148,430" fill="none" stroke="#38bdf8" stroke-width="1.8" opacity="0.55" />
                </g>
                <g id="hair-side-right">
                  <path d="M348,165 C372,230 376,335 358,445 C344,410 334,350 336,280 C338,230 335,195 325,165 Z" fill="url(#hairMainGrad)" />
                  <path d="M362,240 C370,310 365,380 352,430" fill="none" stroke="#38bdf8" stroke-width="1.8" opacity="0.55" />
                </g>

                <!-- Front Hair Bangs & Crown -->
                <g id="hair-bangs">
                  <path d="M142,198 C144,122 192,92 250,92 C308,92 356,122 358,198 C345,172 332,218 318,242 C312,202 298,178 286,236 C275,194 262,175 250,238 C238,175 225,194 214,236 C202,178 188,202 182,242 C168,218 155,172 142,198 Z" fill="url(#hairMainGrad)" />
                  <!-- Anime Hair Halo Highlight Band -->
                  <path d="M172,165 Q210,152 250,162 Q290,152 328,165 Q290,178 250,170 Q210,178 172,165 Z" fill="url(#hairHighlightGrad)" />
                </g>

                <!-- Expressive Top Ahoge (Hair Antenna) -->
                <g id="hair-ahoge">
                  <path d="M248,95 C235,55 268,38 286,56 C268,58 258,74 254,95 Z" fill="url(#hairMainGrad)" stroke="#38bdf8" stroke-width="1.2" />
                </g>

                <!-- Futuristic Neural Headset / Valkyrie Visor Clips -->
                <g id="cyber-headset">
                  <polygon points="135,195 162,172 156,222 130,215" fill="#0f172a" stroke="#38bdf8" stroke-width="2" />
                  <circle id="headset-led-left" cx="147" cy="198" r="4.5" fill="#00f2fe" />
                  <polygon points="365,195 338,172 344,222 370,215" fill="#0f172a" stroke="#38bdf8" stroke-width="2" />
                  <circle id="headset-led-right" cx="353" cy="198" r="4.5" fill="#00f2fe" />
                </g>
              </g>
            </g>
          </g>
        </svg>
      </div>
    `;
  }

  renderFrame(state) {
    if (!this.isMounted || !this.svgRoot) return;

    const { emotion, lipsync, pointer, settings, timeMs, deltaMs } = state;
    const reducedMotion = Boolean(settings?.reducedMotion);
    const lowPerfMode = Boolean(settings?.lowPerfMode);
    const animIntensity = reducedMotion ? 0.15 : (settings?.intensity ?? 1.0);
    const charScale = settings?.scale ?? 1.0;

    // 1. Update automatic natural eye blinking
    this._updateBlink(deltaMs, reducedMotion);

    // 2. Smoothly interpolate pointer/user gaze
    const targetGazeX = (pointer?.x ?? 0) * 0.65 + (emotion.gazeX ?? 0) * 0.85;
    const targetGazeY = (pointer?.y ?? 0) * 0.55 + (emotion.gazeY ?? 0) * 0.85;
    this.smoothLookX += (targetGazeX - this.smoothLookX) * 0.14;
    this.smoothLookY += (targetGazeY - this.smoothLookY) * 0.14;

    // 3. Procedural breathing & head motion
    const tSec = timeMs * 0.001;
    const breathFreq = 1.6 * (emotion.breathSpeed || 1.0);
    const breathOffset = Math.sin(tSec * breathFreq) * 4.2 * animIntensity;
    const headSwayX = Math.sin(tSec * 0.9) * 2.8 * animIntensity + this.smoothLookX * 4.5;
    const headBobY = Math.cos(tSec * 1.8 * (emotion.headNodSpeed || 1.0)) * 2.2 * animIntensity;
    const speakingNod = lipsync.isSpeaking ? Math.sin(tSec * 11.0) * (lipsync.open * 2.8) * animIntensity : 0;
    const totalHeadTilt = (emotion.headTilt || 0) * animIntensity + Math.sin(tSec * 0.75) * 1.4 * animIntensity + this.smoothLookX * 3.0;

    // Apply transforms to rigged SVG groups
    if (this.els['rig-root']) {
      this.els['rig-root'].setAttribute(
        'transform',
        `translate(250, 380) scale(${charScale.toFixed(3)}) translate(-250, -380)`
      );
    }

    if (this.els['rig-upper-body']) {
      this.els['rig-upper-body'].setAttribute(
        'transform',
        `translate(0, ${breathOffset.toFixed(2)})`
      );
    }

    if (this.els['rig-head-group']) {
      this.els['rig-head-group'].setAttribute(
        'transform',
        `translate(${headSwayX.toFixed(2)}, ${(headBobY + speakingNod).toFixed(2)}) rotate(${totalHeadTilt.toFixed(2)}, 250, 365)`
      );
    }

    // 4. Secondary hair sway physics
    const hairWave = Math.sin(tSec * 1.4 - 0.6) * 2.6 * animIntensity - totalHeadTilt * 0.35;
    if (this.els['hair-side-left']) {
      this.els['hair-side-left'].setAttribute('transform', `rotate(${hairWave.toFixed(2)}, 155, 175)`);
    }
    if (this.els['hair-side-right']) {
      this.els['hair-side-right'].setAttribute('transform', `rotate(${(-hairWave).toFixed(2)}, 345, 175)`);
    }
    if (this.els['hair-ahoge']) {
      const ahogeWag = Math.sin(tSec * 2.8) * 6.5 * animIntensity + (emotion.eyeSmile * 8);
      this.els['hair-ahoge'].setAttribute('transform', `rotate(${ahogeWag.toFixed(2)}, 250, 95)`);
    }

    // 5. Eye openness, blinking, and iris tracking
    const effectiveEyeL = Math.max(0.06, emotion.eyeOpenL * (1.0 - this.blinkValue));
    const effectiveEyeR = Math.max(0.06, emotion.eyeOpenR * (1.0 - this.blinkValue));

    if (this.els['eye-left-group']) {
      this.els['eye-left-group'].setAttribute(
        'transform',
        `translate(196, 262) scale(1, ${effectiveEyeL.toFixed(3)}) translate(-196, -262)`
      );
    }
    if (this.els['eye-right-group']) {
      this.els['eye-right-group'].setAttribute(
        'transform',
        `translate(304, 262) scale(1, ${effectiveEyeR.toFixed(3)}) translate(-304, -262)`
      );
    }

    const irisOffsetX = this.smoothLookX * 6.5;
    const irisOffsetY = this.smoothLookY * 4.5;
    const pScale = emotion.pupilScale || 1.0;

    if (this.els['iris-left']) {
      this.els['iris-left'].setAttribute(
        'transform',
        `translate(${(196 + irisOffsetX).toFixed(2)}, ${(263 + irisOffsetY).toFixed(2)}) scale(${pScale.toFixed(3)}) translate(-196, -263)`
      );
    }
    if (this.els['iris-right']) {
      this.els['iris-right'].setAttribute(
        'transform',
        `translate(${(304 + irisOffsetX).toFixed(2)}, ${(263 + irisOffsetY).toFixed(2)}) scale(${pScale.toFixed(3)}) translate(-304, -263)`
      );
    }

    // 6. Eyebrows (position + angle)
    const browY = emotion.browY || 0;
    const browAngle = emotion.browAngle || 0;
    if (this.els['brow-left']) {
      this.els['brow-left'].setAttribute(
        'transform',
        `translate(0, ${browY.toFixed(2)}) rotate(${browAngle.toFixed(2)}, 196, 228)`
      );
    }
    if (this.els['brow-right']) {
      this.els['brow-right'].setAttribute(
        'transform',
        `translate(0, ${browY.toFixed(2)}) rotate(${(-browAngle).toFixed(2)}, 304, 228)`
      );
    }

    // 7. Blush opacity
    if (this.els['blush-group']) {
      this.els['blush-group'].setAttribute('opacity', (emotion.blushOpacity ?? 0.15).toFixed(2));
    }

    // 8. Dynamic Mouth Viseme + Emotion Smile/Frown Synthesis
    this._updateMouthGeometry(emotion, lipsync);

    // 9. Holographic rings & LED pulse
    if (!lowPerfMode && !reducedMotion) {
      if (this.els['holo-ring-outer']) {
        this.els['holo-ring-outer'].setAttribute('transform', `rotate(${(tSec * 12) % 360}, 250, 290)`);
      }
      if (this.els['holo-ring-inner']) {
        this.els['holo-ring-inner'].setAttribute('transform', `rotate(${(-tSec * 18) % 360}, 250, 290)`);
      }
    }

    const ledColor = emotion.auraColor || '#00f2fe';
    if (this.els['headset-led-left']) this.els['headset-led-left'].setAttribute('fill', ledColor);
    if (this.els['headset-led-right']) this.els['headset-led-right'].setAttribute('fill', ledColor);
    if (this.els['core-gem-glow']) this.els['core-gem-glow'].setAttribute('fill', ledColor);

    // 10. Render background particle canvas (skipped in lowPerfMode)
    this._renderParticlesCanvas(tSec, ledColor, lowPerfMode || reducedMotion, lipsync.amplitude);
  }

  _updateBlink(deltaMs, reducedMotion) {
    if (reducedMotion) {
      this.blinkValue = 0;
      return;
    }
    this.blinkTimerMs += deltaMs;
    if (!this.isBlinking && this.blinkTimerMs >= this.nextBlinkIntervalMs) {
      this.isBlinking = true;
      this.blinkTimerMs = 0;
    }

    if (this.isBlinking) {
      const progress = this.blinkTimerMs / this.blinkDurationMs;
      if (progress >= 1.0) {
        this.isBlinking = false;
        this.blinkValue = 0;
        this.blinkTimerMs = 0;
        // Occasional natural double-blink
        this.nextBlinkIntervalMs = Math.random() < 0.18 ? 260 : 2400 + Math.random() * 2800;
      } else {
        this.blinkValue = Math.sin(progress * Math.PI);
      }
    }
  }

  _updateMouthGeometry(emotion, lipsync) {
    const baseOpen = emotion.mouthOpenBase || 0;
    const speechOpen = lipsync.isSpeaking ? lipsync.open : 0;
    const totalOpen = Math.min(1.0, Math.max(baseOpen, speechOpen));

    const smileFactor = emotion.mouthSmile ?? 0.15; // -1 (sad/angry) to +1 (happy/laughing)
    const widthFactor = (emotion.mouthWidth || 1.0) * (lipsync.isSpeaking ? lipsync.width : 1.0);
    const halfW = 16.5 * Math.max(0.62, Math.min(1.35, widthFactor));

    const centerX = 250;
    const centerY = 330;
    const cornerY = centerY - smileFactor * 6.5;
    const topArchY = centerY - totalOpen * 4.5 + smileFactor * 2.0;
    const bottomDropY = centerY + totalOpen * 22.0 + Math.max(0, smileFactor * 4.0);

    const leftX = (centerX - halfW).toFixed(1);
    const rightX = (centerX + halfW).toFixed(1);
    const cY = cornerY.toFixed(1);
    const tY = topArchY.toFixed(1);
    const bY = bottomDropY.toFixed(1);

    if (this.els['mouth-upper-lip']) {
      this.els['mouth-upper-lip'].setAttribute(
        'd',
        `M${leftX},${cY} Q${centerX},${tY} ${rightX},${cY}`
      );
    }

    if (totalOpen > 0.06) {
      if (this.els['mouth-interior']) {
        this.els['mouth-interior'].setAttribute(
          'd',
          `M${leftX},${cY} Q${centerX},${tY} ${rightX},${cY} Q${centerX},${bY} ${leftX},${cY} Z`
        );
        this.els['mouth-interior'].setAttribute('opacity', '0.95');
      }
      if (this.els['mouth-tongue']) {
        const tongueTop = (centerY + totalOpen * 6.0).toFixed(1);
        const tongueBot = (bottomDropY - 2.5).toFixed(1);
        this.els['mouth-tongue'].setAttribute(
          'd',
          `M${(centerX - halfW * 0.55).toFixed(1)},${tongueTop} Q${centerX},${(tongueTop - 3)} ${(centerX + halfW * 0.55).toFixed(1)},${tongueTop} Q${centerX},${tongueBot} ${(centerX - halfW * 0.55).toFixed(1)},${tongueTop} Z`
        );
        this.els['mouth-tongue'].setAttribute('opacity', Math.min(0.9, totalOpen * 1.2).toFixed(2));
      }
      if (this.els['mouth-lower-lip']) {
        this.els['mouth-lower-lip'].setAttribute(
          'd',
          `M${(centerX - halfW * 0.75).toFixed(1)},${(bottomDropY - 1.5).toFixed(1)} Q${centerX},${(bottomDropY + 2.5).toFixed(1)} ${(centerX + halfW * 0.75).toFixed(1)},${(bottomDropY - 1.5).toFixed(1)}`
        );
        this.els['mouth-lower-lip'].setAttribute('opacity', '0.65');
      }
    } else {
      if (this.els['mouth-interior']) this.els['mouth-interior'].setAttribute('opacity', '0');
      if (this.els['mouth-tongue']) this.els['mouth-tongue'].setAttribute('opacity', '0');
      if (this.els['mouth-lower-lip']) this.els['mouth-lower-lip'].setAttribute('opacity', '0.25');
    }
  }

  _renderParticlesCanvas(tSec, auraColor, skipHeavyEffects, audioAmp) {
    if (!this.bgCtx || !this.bgCanvas) return;
    const width = this.bgCanvas.width / (Math.min(window.devicePixelRatio || 1, 2));
    const height = this.bgCanvas.height / (Math.min(window.devicePixelRatio || 1, 2));
    this.bgCtx.clearRect(0, 0, width, height);

    if (skipHeavyEffects) return;

    this.bgCtx.fillStyle = auraColor;
    for (const p of this.particles) {
      p.y += p.vy * (1 + audioAmp * 2.5);
      p.x += p.vx + Math.sin(tSec + p.phase) * 0.15;
      if (p.y < -10) {
        p.y = height + 10;
        p.x = Math.random() * width;
      }
      this.bgCtx.globalAlpha = p.alpha * (0.6 + 0.4 * Math.sin(tSec * 2 + p.phase));
      this.bgCtx.beginPath();
      this.bgCtx.arc(p.x, p.y, p.r, 0, Math.PI * 2);
      this.bgCtx.fill();
    }
    this.bgCtx.globalAlpha = 1.0;
  }

  dispose() {
    super.dispose();
    if (this._boundResize) {
      window.removeEventListener('resize', this._boundResize);
    }
    if (this.container) {
      this.container.innerHTML = '';
    }
  }
}


  // --- Module: src/animation/AnimationLoop.js ---
/**
 * AnimationLoop - Lifecycle-Aware Frame Scheduler for Android WebView & Browsers
 *
 * Features:
 * - Automatically pauses rendering when the tab/WebView is hidden (`visibilitychange`)
 *   or when `window.onAnasPause()` is called by Android Activity `onPause()`.
 * - Supports capping frame rate to 30 FPS in Low-Performance Mode or 60 FPS in Standard Mode.
 */
class AnimationLoop {
  constructor(callback) {
    this.callback = callback;
    this.isRunning = false;
    this.isPausedByLifecycle = false;
    this.lowPerfMode = false;
    this.rafId = null;
    this.lastFrameTime = 0;

    this._boundTick = (now) => this._tick(now);
    this._boundVisibility = () => {
      if (document.hidden) {
        this.pause();
      } else if (!this.isPausedByLifecycle) {
        this.resume();
      }
    };

    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', this._boundVisibility);
    }
  }

  setLowPerformanceMode(enabled) {
    this.lowPerfMode = Boolean(enabled);
  }

  start() {
    if (this.isRunning) return;
    this.isRunning = true;
    this.isPausedByLifecycle = false;
    this.lastFrameTime = performance.now();
    this.rafId = requestAnimationFrame(this._boundTick);
  }

  pause() {
    this.isRunning = false;
    if (this.rafId) {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
  }

  resume() {
    if (this.isRunning) return;
    this.isRunning = true;
    this.lastFrameTime = performance.now();
    this.rafId = requestAnimationFrame(this._boundTick);
  }

  _tick(now) {
    if (!this.isRunning) return;

    const minFrameInterval = this.lowPerfMode ? 33.3 : 14.0; // ~30 FPS vs ~60 FPS
    const deltaMs = now - this.lastFrameTime;

    if (deltaMs >= minFrameInterval) {
      this.lastFrameTime = now;
      try {
        this.callback(Math.min(deltaMs, 100), now);
      } catch (err) {
        console.error('[AnimationLoop] Frame error:', err);
      }
    }

    this.rafId = requestAnimationFrame(this._boundTick);
  }

  dispose() {
    this.pause();
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', this._boundVisibility);
    }
  }
}


  // --- Module: src/components/HomeScreenUI.js ---
/**
 * HomeScreenUI - Interactive Holographic HUD & Controls for ANAS AI 3.0
 *
 * Features:
 * - Minimal HUD chrome keeping the anime companion as the full-screen centerpiece
 * - Clear Connection Status Badge (CONNECTED / DISCONNECTED / DEMO MODE)
 * - Listening & Speaking status indicators with real-time 16-bar audio waveform
 * - Tap-to-Talk microphone toggle button (never auto-starts without user click)
 * - Text input & send bar
 * - Collapsible Conversation Transcript drawer
 * - Character Interaction button (Head-Pat / Greet) + Tap-on-Character reaction
 * - Dev / Testing Drawer for all 11 Emotion States & all 9 Viseme Mouth Shapes + Sample Voice test
 * - Settings Drawer (Character Scale, Animation Intensity, Low-Performance 30FPS Mode, Reduced Motion)
 * - Optional Quick Actions bar (Chat, Vision, Automation, Tools)
 */
class HomeScreenUI {
  constructor(options) {
    this.root = options.root;
    this.bridge = options.bridge;
    this.emotionController = options.emotionController;
    this.lipSyncController = options.lipSyncController;
    this.audioEngine = options.audioEngine;
    this.mockAdapter = options.mockAdapter;
    this.settings = options.settings;
    this.onSettingsChange = options.onSettingsChange || (() => {});

    this.transcriptMessages = [
      {
        sender: 'assistant',
        text: 'স্বাগতম! আমি ANAS AI 3.0। আপনার সাথে কথা বলতে এবং কাজ করতে আমি সম্পূর্ণ প্রস্তুত।',
        emotion: 'HAPPY',
        time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
      }
    ];

    this.els = {};
    this.waveformBars = [];
  }

  mount() {
    this.root.innerHTML = this._getTemplate();
    this._cacheElements();
    this._bindEvents();
    this._renderTranscript();
  }

  _getTemplate() {
    const emotionButtons = Object.keys(EMOTION_STATES)
      .map(
        (st) =>
          `<button type="button" class="chip-btn emotion-test-btn ${st === 'IDLE' ? 'active' : ''}" data-emotion="${st}">${st}</button>`
      )
      .join('');

    const visemeButtons = Object.keys(VISEME_POSES)
      .map(
        (v) =>
          `<button type="button" class="chip-btn viseme-test-btn" data-viseme="${v}" title="${VISEME_POSES[v].label}">${v}</button>`
      )
      .join('');

    return `
      <div class="anas-app-shell" id="anas-app-shell">
        <!-- Fullscreen Character Stage -->
        <main class="character-stage-container" id="character-stage-container" aria-label="Interactive Anime Character Stage"></main>

        <!-- Top Minimal HUD Bar -->
        <header class="hud-top-bar">
          <div class="brand-cluster">
            <div class="brand-title-row">
              <span class="brand-logo-dot"></span>
              <h1 class="brand-name">ANAS AI <span class="brand-ver">3.0</span></h1>
            </div>
            <div class="connection-badge mode-demo" id="connection-badge" role="status" aria-live="polite">
              <span class="conn-dot" id="conn-dot"></span>
              <span class="conn-text" id="conn-text">DEMO MODE</span>
            </div>
          </div>

          <div class="top-actions-cluster">
            <button type="button" class="icon-hud-btn" id="btn-character-interact" title="Interact / Head-Pat Character" aria-label="Interact with Character">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"/>
              </svg>
            </button>
            <button type="button" class="icon-hud-btn" id="btn-toggle-transcript" title="Show/Hide Conversation Transcript" aria-label="Toggle Transcript Panel" aria-expanded="false">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/>
              </svg>
            </button>
            <button type="button" class="icon-hud-btn" id="btn-toggle-dev" title="Emotion & Lip-Sync Dev Lab" aria-label="Toggle Emotion Testing Panel" aria-expanded="false">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <circle cx="12" cy="12" r="10"/><path d="M8 14s1.5 2 4 2 4-2 4-2"/><line x1="9" y1="9" x2="9.01" y2="9"/><line x1="15" y1="9" x2="15.01" y2="9"/>
              </svg>
            </button>
            <button type="button" class="icon-hud-btn" id="btn-toggle-settings" title="UI & Performance Settings" aria-label="Toggle Settings Panel" aria-expanded="false">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"/>
              </svg>
            </button>
          </div>
        </header>

        <!-- Live State Pill + Latest Subtitle Caption -->
        <section class="companion-status-overlay" aria-live="polite">
          <div class="state-pill-row">
            <span class="emotion-state-pill" id="emotion-state-pill">STATE: IDLE</span>
            <span class="voice-activity-pill hidden" id="voice-activity-pill">SPEAKING</span>
          </div>
          <div class="live-caption-bubble" id="live-caption-bubble">
            স্বাগতম! আমি ANAS AI 3.0। আপনার সাথে কথা বলতে এবং কাজ করতে আমি সম্পূর্ণ প্রস্তুত।
          </div>
        </section>

        <!-- Collapsible Conversation Transcript Drawer -->
        <aside class="floating-drawer hidden" id="drawer-transcript" aria-label="Conversation Transcript">
          <div class="drawer-header">
            <h2>কথোপকথনের বিবরণ (Transcript)</h2>
            <button type="button" class="drawer-close-btn" data-close="drawer-transcript" aria-label="Close Transcript">&times;</button>
          </div>
          <div class="transcript-list" id="transcript-list"></div>
        </aside>

        <!-- Collapsible Emotion & Viseme Testing Lab Drawer -->
        <aside class="floating-drawer hidden" id="drawer-dev" aria-label="Emotion and Lip-Sync Testing Controls">
          <div class="drawer-header">
            <h2>ইমোশন এবং লিপ-সিঙ্ক টেস্ট ল্যাব</h2>
            <button type="button" class="drawer-close-btn" data-close="drawer-dev" aria-label="Close Dev Panel">&times;</button>
          </div>
          <div class="drawer-body">
            <p class="drawer-label">Emotion States (Finite-State Machine):</p>
            <div class="chip-grid" id="emotion-chip-grid">${emotionButtons}</div>

            <p class="drawer-label">Viseme Mouth Poses (Phoneme/Viseme Adapter):</p>
            <div class="chip-grid" id="viseme-chip-grid">${visemeButtons}</div>

            <div class="dev-voice-actions">
              <button type="button" class="action-primary-btn" id="btn-test-sample-voice">
                ▶ টেস্ট ভয়েস ও লিপ-সিঙ্ক চালান (Simulated Speech)
              </button>
              <button type="button" class="action-secondary-btn" id="btn-stop-sample-voice">
                ■ ভয়েস থামান
              </button>
            </div>
          </div>
        </aside>

        <!-- Collapsible Settings Drawer -->
        <aside class="floating-drawer hidden" id="drawer-settings" aria-label="Settings Panel">
          <div class="drawer-header">
            <h2>সেটিংস ও পারফরম্যান্স (Settings)</h2>
            <button type="button" class="drawer-close-btn" data-close="drawer-settings" aria-label="Close Settings">&times;</button>
          </div>
          <div class="drawer-body">
            <label class="setting-row" for="slider-scale">
              <span>ক্যারেক্টার স্কেল (Scale): <strong id="val-scale">100%</strong></span>
              <input type="range" id="slider-scale" min="0.75" max="1.25" step="0.05" value="1.0" />
            </label>

            <label class="setting-row" for="slider-intensity">
              <span>অ্যানিমেশন তীব্রতা (Intensity): <strong id="val-intensity">100%</strong></span>
              <input type="range" id="slider-intensity" min="0.2" max="1.5" step="0.1" value="1.0" />
            </label>

            <label class="setting-toggle-row" for="chk-low-perf">
              <span>লো-পারফরম্যান্স মোড (30 FPS / No Particles)</span>
              <input type="checkbox" id="chk-low-perf" />
            </label>

            <label class="setting-toggle-row" for="chk-reduced-motion">
              <span>রিডিউসড মোশন অ্যাক্সেসিবিলিটি (Reduced Motion)</span>
              <input type="checkbox" id="chk-reduced-motion" />
            </label>

            <label class="setting-toggle-row" for="chk-quick-actions">
              <span>কুইক অ্যাকশন বার দেখান (Quick Actions)</span>
              <input type="checkbox" id="chk-quick-actions" checked />
            </label>
          </div>
        </aside>

        <!-- Bottom Interactive Control Deck -->
        <footer class="hud-bottom-deck">
          <!-- Optional Quick Actions Pill Row -->
          <div class="quick-actions-bar" id="quick-actions-bar">
            <button type="button" class="quick-pill" data-quick="CHAT">💬 Chat</button>
            <button type="button" class="quick-pill" data-quick="VISION">👁️ Vision</button>
            <button type="button" class="quick-pill" data-quick="AUTOMATION">⚡ Automation</button>
            <button type="button" class="quick-pill" data-quick="TOOLS">🛠️ Tools</button>
          </div>

          <!-- Voice Waveform & Tap-to-Talk Centerpiece -->
          <div class="voice-deck-row">
            <div class="waveform-container" id="waveform-container" aria-hidden="true">
              ${Array.from({ length: 16 })
                .map((_, idx) => `<span class="wave-bar" data-idx="${idx}"></span>`)
                .join('')}
            </div>

            <button type="button" class="tap-to-talk-btn" id="btn-tap-to-talk" aria-pressed="false" aria-label="Tap to Talk">
              <span class="mic-ring"></span>
              <svg class="mic-icon" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2">
                <path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z"/>
                <path d="M19 10v2a7 7 0 0 1-14 0v-2"/>
                <line x1="12" y1="19" x2="12" y2="23"/>
                <line x1="8" y1="23" x2="16" y2="23"/>
              </svg>
              <span class="mic-label" id="mic-label">TAP TO TALK</span>
            </button>
          </div>

          <!-- Text Input Bar -->
          <form class="message-input-form" id="message-input-form" autocomplete="off">
            <input
              type="text"
              id="message-input"
              class="message-input"
              placeholder="ANAS AI 3.0-কে মেসেজ লিখুন..."
              aria-label="Message ANAS AI 3.0"
              maxlength="1000"
            />
            <button type="submit" class="send-msg-btn" id="btn-send-msg" aria-label="Send Message">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2">
                <line x1="22" y1="2" x2="11" y2="13"/>
                <polygon points="22 2 15 22 11 13 2 9 22 2"/>
              </svg>
            </button>
          </form>
        </footer>
      </div>
    `;
  }

  _cacheElements() {
    const ids = [
      'character-stage-container', 'connection-badge', 'conn-dot', 'conn-text',
      'btn-character-interact', 'btn-toggle-transcript', 'btn-toggle-dev', 'btn-toggle-settings',
      'emotion-state-pill', 'voice-activity-pill', 'live-caption-bubble',
      'drawer-transcript', 'transcript-list', 'drawer-dev', 'drawer-settings',
      'btn-test-sample-voice', 'btn-stop-sample-voice',
      'slider-scale', 'val-scale', 'slider-intensity', 'val-intensity',
      'chk-low-perf', 'chk-reduced-motion', 'chk-quick-actions',
      'quick-actions-bar', 'waveform-container', 'btn-tap-to-talk', 'mic-label',
      'message-input-form', 'message-input', 'btn-send-msg'
    ];
    for (const id of ids) {
      this.els[id] = this.root.querySelector(`#${id}`);
    }
    this.waveformBars = Array.from(this.root.querySelectorAll('.wave-bar'));
  }

  getCharacterStageElement() {
    return this.els['character-stage-container'];
  }

  _bindEvents() {
    // 1. Drawer toggles
    const toggleDrawer = (drawerId, btnEl) => {
      const target = this.els[drawerId];
      if (!target) return;
      const isHidden = target.classList.contains('hidden');
      ['drawer-transcript', 'drawer-dev', 'drawer-settings'].forEach((id) => {
        if (this.els[id]) this.els[id].classList.add('hidden');
      });
      ['btn-toggle-transcript', 'btn-toggle-dev', 'btn-toggle-settings'].forEach((bId) => {
        if (this.els[bId]) this.els[bId].setAttribute('aria-expanded', 'false');
      });
      if (isHidden) {
        target.classList.remove('hidden');
        if (btnEl) btnEl.setAttribute('aria-expanded', 'true');
      }
    };

    this.els['btn-toggle-transcript']?.addEventListener('click', () =>
      toggleDrawer('drawer-transcript', this.els['btn-toggle-transcript'])
    );
    this.els['btn-toggle-dev']?.addEventListener('click', () =>
      toggleDrawer('drawer-dev', this.els['btn-toggle-dev'])
    );
    this.els['btn-toggle-settings']?.addEventListener('click', () =>
      toggleDrawer('drawer-settings', this.els['btn-toggle-settings'])
    );

    this.root.querySelectorAll('.drawer-close-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        const targetId = btn.getAttribute('data-close');
        if (this.els[targetId]) this.els[targetId].classList.add('hidden');
      });
    });

    // 2. Character interaction button & stage tap
    this.els['btn-character-interact']?.addEventListener('click', () => {
      this.bridge.sendCharacterInteraction('HEAD_PAT');
    });

    this.els['character-stage-container']?.addEventListener('click', (e) => {
      // Only trigger if tapping directly on the character stage
      if (e.target.closest('svg')) {
        this.bridge.sendCharacterInteraction('TAP_FACE');
      }
    });

    // 3. Tap-to-Talk microphone toggle (explicit user interaction only)
    this.els['btn-tap-to-talk']?.addEventListener('click', async () => {
      const nextListening = !this.bridge.isListening;
      if (nextListening) {
        this.audioEngine.stopPlayback();
        this.lipSyncController.stopSpeech();
        await this.audioEngine.startMicrophoneMonitor();
        this.bridge.requestListeningToggle(true);
      } else {
        this.audioEngine.stopMicrophoneMonitor();
        this.bridge.requestListeningToggle(false);
      }
    });

    // 4. Text input form submission
    this.els['message-input-form']?.addEventListener('submit', (e) => {
      e.preventDefault();
      const input = this.els['message-input'];
      if (!input) return;
      const text = input.value.trim();
      if (!text) return;
      input.value = '';
      this._appendTranscript('user', text);
      this.bridge.sendUserMessage(text);
    });

    // 5. Quick Actions
    this.root.querySelectorAll('.quick-pill').forEach((btn) => {
      btn.addEventListener('click', () => {
        const cat = btn.getAttribute('data-quick');
        this.bridge.sendQuickAction(cat);
      });
    });

    // 6. Dev Panel: Emotion buttons
    this.root.querySelectorAll('.emotion-test-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        const emo = btn.getAttribute('data-emotion');
        this.bridge.onEmotionChange(emo);
      });
    });

    // 7. Dev Panel: Viseme buttons
    this.root.querySelectorAll('.viseme-test-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        const vis = btn.getAttribute('data-viseme');
        this.root.querySelectorAll('.viseme-test-btn').forEach((b) => b.classList.remove('active'));
        btn.classList.add('active');
        if (vis === 'SIL') {
          this.lipSyncController.stopSpeech();
        } else {
          this.lipSyncController.pushVisemeEvent(vis, performance.now());
        }
      });
    });

    // 8. Dev Panel: Sample Voice & Lip-Sync test buttons
    this.els['btn-test-sample-voice']?.addEventListener('click', () => {
      if (this.mockAdapter) {
        this.mockAdapter.triggerSampleSpeech({ emotion: 'HAPPY' });
      }
    });

    this.els['btn-stop-sample-voice']?.addEventListener('click', () => {
      this.audioEngine.stopPlayback();
      this.lipSyncController.stopSpeech();
      this.bridge.onEmotionChange('IDLE');
    });

    // 9. Settings Controls
    this.els['slider-scale']?.addEventListener('input', (e) => {
      const val = parseFloat(e.target.value) || 1.0;
      this.settings.scale = val;
      if (this.els['val-scale']) this.els['val-scale'].textContent = `${Math.round(val * 100)}%`;
      this.onSettingsChange(this.settings);
    });

    this.els['slider-intensity']?.addEventListener('input', (e) => {
      const val = parseFloat(e.target.value) || 1.0;
      this.settings.intensity = val;
      if (this.els['val-intensity']) this.els['val-intensity'].textContent = `${Math.round(val * 100)}%`;
      this.onSettingsChange(this.settings);
    });

    this.els['chk-low-perf']?.addEventListener('change', (e) => {
      this.settings.lowPerfMode = Boolean(e.target.checked);
      this.onSettingsChange(this.settings);
    });

    this.els['chk-reduced-motion']?.addEventListener('change', (e) => {
      this.settings.reducedMotion = Boolean(e.target.checked);
      this.onSettingsChange(this.settings);
    });

    this.els['chk-quick-actions']?.addEventListener('change', (e) => {
      const show = Boolean(e.target.checked);
      if (this.els['quick-actions-bar']) {
        this.els['quick-actions-bar'].classList.toggle('hidden', !show);
      }
    });
  }

  updateEmotionBadge(stateName) {
    if (this.els['emotion-state-pill']) {
      this.els['emotion-state-pill'].textContent = `STATE: ${stateName}`;
    }
    this.root.querySelectorAll('.emotion-test-btn').forEach((btn) => {
      btn.classList.toggle('active', btn.getAttribute('data-emotion') === stateName);
    });
  }

  updateConnectionBadge(state) {
    const badge = this.els['connection-badge'];
    const text = this.els['conn-text'];
    if (!badge || !text) return;

    badge.classList.remove('mode-connected', 'mode-disconnected', 'mode-demo');
    if (state === 'CONNECTED') {
      badge.classList.add('mode-connected');
      text.textContent = 'CONNECTED';
    } else if (state === 'DISCONNECTED') {
      badge.classList.add('mode-disconnected');
      text.textContent = 'DISCONNECTED';
    } else {
      badge.classList.add('mode-demo');
      text.textContent = 'DEMO MODE';
    }
  }

  updateListeningUI(isListening) {
    const btn = this.els['btn-tap-to-talk'];
    const label = this.els['mic-label'];
    const pill = this.els['voice-activity-pill'];
    if (btn) {
      btn.classList.toggle('listening-active', isListening);
      btn.setAttribute('aria-pressed', String(isListening));
    }
    if (label) {
      label.textContent = isListening ? 'LISTENING...' : 'TAP TO TALK';
    }
    if (pill) {
      if (isListening) {
        pill.textContent = 'LISTENING';
        pill.classList.remove('hidden', 'pill-speaking');
        pill.classList.add('pill-listening');
      } else if (!this.lipSyncController.isSpeaking) {
        pill.classList.add('hidden');
      }
    }
  }

  updateSpeakingUI(isSpeaking, modeLabel = '') {
    const pill = this.els['voice-activity-pill'];
    if (!pill) return;
    if (isSpeaking) {
      pill.textContent = modeLabel === 'VISEME_TIMED' ? 'SPEAKING (VISEME SYNC)' : 'SPEAKING';
      pill.classList.remove('hidden', 'pill-listening');
      pill.classList.add('pill-speaking');
    } else if (!this.bridge.isListening) {
      pill.classList.add('hidden');
    }
  }

  updateWaveform(amplitude, isListening, isSpeaking, timeMs) {
    if (!this.waveformBars.length) return;
    const active = isListening || isSpeaking;
    const baseEnergy = active ? Math.max(0.18, amplitude) : 0.04;

    for (let i = 0; i < this.waveformBars.length; i++) {
      const bar = this.waveformBars[i];
      if (!active) {
        bar.style.transform = 'scaleY(0.15)';
        bar.style.opacity = '0.35';
      } else {
        const wave = Math.abs(Math.sin(timeMs * 0.008 + i * 0.55));
        const scaleY = Math.min(1.0, 0.15 + baseEnergy * wave * 1.15);
        bar.style.transform = `scaleY(${scaleY.toFixed(2)})`;
        bar.style.opacity = (0.45 + scaleY * 0.55).toFixed(2);
      }
    }
  }

  onAssistantReply(msgObj) {
    if (this.els['live-caption-bubble']) {
      this.els['live-caption-bubble'].textContent = msgObj.text;
    }
    this._appendTranscript('assistant', msgObj.text, msgObj.emotion);
  }

  _appendTranscript(sender, text, emotion = null) {
    this.transcriptMessages.push({
      sender,
      text,
      emotion,
      time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
    });
    this._renderTranscript();
  }

  _renderTranscript() {
    const list = this.els['transcript-list'];
    if (!list) return;
    list.innerHTML = this.transcriptMessages
      .map(
        (m) => `
        <div class="transcript-item ${m.sender === 'user' ? 'msg-user' : 'msg-assistant'}">
          <div class="msg-meta">
            <span class="msg-author">${m.sender === 'user' ? 'আপনি (User)' : 'ANAS AI 3.0'}</span>
            ${m.emotion ? `<span class="msg-emo-tag">${m.emotion}</span>` : ''}
            <span class="msg-time">${m.time}</span>
          </div>
          <div class="msg-body">${this._escapeHtml(m.text)}</div>
        </div>
      `
      )
      .join('');
    list.scrollTop = list.scrollHeight;
  }

  _escapeHtml(str) {
    return String(str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;');
  }
}


  // --- Module: src/main.js ---
/**
 * ANAS AI 3.0 - Interactive Anime Assistant UI Entry Point
 *
 * Connects:
 * - EmotionController (Finite-State Machine)
 * - LipSyncController (Viseme-timed + Amplitude Fallback)
 * - AudioEngine (Local WAV + WebAudio Analyser + User-Initiated Mic)
 * - AnimeCharacterRenderer (Modular Layered 2D Rig)
 * - AssistantBridge (AndroidWebViewAdapter auto-detection with MockAssistantAdapter fallback)
 * - HomeScreenUI (Responsive Portrait Touch HUD)
 */
function createAnasAssistantApp(rootElement) {
  const prefersReducedMotion =
    typeof window !== 'undefined' &&
    window.matchMedia &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  const settings = {
    scale: 1.0,
    intensity: 1.0,
    lowPerfMode: false,
    reducedMotion: Boolean(prefersReducedMotion)
  };

  const pointer = { x: 0, y: 0 };

  // 1. Initialize Controllers
  const emotionController = new EmotionController(EMOTION_STATES.IDLE);

  const lipSyncController = new LipSyncController({
    onSpeechStart: ({ mode }) => {
      ui.updateSpeakingUI(true, mode);
    },
    onSpeechEnd: () => {
      ui.updateSpeakingUI(false);
    }
  });

  const audioEngine = new AudioEngine({
    onAmplitude: (level) => {
      lipSyncController.pushAudioAmplitude(level);
    }
  });

  // 2. Initialize Bridge & Auto-Detect Native Android WebView vs Standalone Demo Mode
  const bridge = new AssistantBridge();
  const androidAdapter = new AndroidWebViewAdapter();
  const mockAdapter = new MockAssistantAdapter({
    audioEngine,
    sampleAudioUrl: './assets/audio/sample-greeting.wav'
  });

  // 3. Build Home Screen UI
  const ui = new HomeScreenUI({
    root: rootElement,
    bridge,
    emotionController,
    lipSyncController,
    audioEngine,
    mockAdapter,
    settings,
    onSettingsChange: (nextSettings) => {
      animLoop.setLowPerformanceMode(nextSettings.lowPerfMode);
    }
  });
  ui.mount();

  // 4. Mount Procedural 2D Anime Character Rig
  const characterRenderer = new AnimeCharacterRenderer();
  characterRenderer.mount(ui.getCharacterStageElement());

  // 5. Wire Bridge Events to Controllers & UI
  emotionController.onChange(({ state }) => {
    ui.updateEmotionBadge(state);
  });

  bridge.subscribe('onEmotionChange', (emotion) => {
    emotionController.setEmotion(emotion);
  });

  bridge.subscribe('onConnectionStateChange', (connState) => {
    ui.updateConnectionBadge(connState);
  });

  bridge.subscribe('onListeningStateChange', (isListening) => {
    ui.updateListeningUI(isListening);
    if (isListening) {
      emotionController.setEmotion(EMOTION_STATES.LISTENING);
    }
  });

  bridge.subscribe('onAssistantAudioStart', (meta = {}) => {
    emotionController.setEmotion(EMOTION_STATES.SPEAKING);
    lipSyncController.startSpeech({
      mode: meta.schedule ? 'VISEME_TIMED' : meta.mode || 'AMPLITUDE_FALLBACK',
      schedule: meta.schedule || null
    });
  });

  bridge.subscribe('onAssistantAudioEnd', () => {
    lipSyncController.stopSpeech();
    // Immediate transition to listening or idle after playback ends
    if (bridge.isListening) {
      emotionController.setEmotion(EMOTION_STATES.LISTENING);
    } else if (emotionController.getState() === EMOTION_STATES.SPEAKING) {
      emotionController.setEmotion(EMOTION_STATES.LISTENING);
    }
  });

  bridge.subscribe('onAudioChunk', (chunk) => {
    audioEngine.processExternalAudioChunk(chunk);
  });

  bridge.subscribe('onVisemeEvent', ({ viseme, timestamp }) => {
    lipSyncController.pushVisemeEvent(viseme, timestamp);
  });

  bridge.subscribe('onAssistantMessage', (msgObj) => {
    ui.onAssistantReply(msgObj);
  });

  // Attach appropriate adapter
  if (androidAdapter.isNativeBridgeAvailable()) {
    bridge.setAdapter(androidAdapter);
  } else {
    bridge.setAdapter(mockAdapter);
  }

  // 6. Pointer / Touch Gaze Tracking (Character looks toward user touch/cursor)
  const handlePointerMove = (clientX, clientY) => {
    const w = window.innerWidth || 360;
    const h = window.innerHeight || 720;
    pointer.x = Math.max(-1, Math.min(1, (clientX / w - 0.5) * 2));
    pointer.y = Math.max(-1, Math.min(1, (clientY / h - 0.42) * 2));
  };

  window.addEventListener('pointermove', (e) => {
    handlePointerMove(e.clientX, e.clientY);
  }, { passive: true });

  window.addEventListener('touchmove', (e) => {
    if (e.touches && e.touches[0]) {
      handlePointerMove(e.touches[0].clientX, e.touches[0].clientY);
    }
  }, { passive: true });

  // 7. Start Lifecycle-Aware Animation Loop
  const animLoop = new AnimationLoop((deltaMs, nowMs) => {
    const emotionParams = emotionController.update(deltaMs);
    const lipSyncState = lipSyncController.update(deltaMs, nowMs);

    characterRenderer.renderFrame({
      emotion: emotionParams,
      lipsync: lipSyncState,
      pointer,
      settings,
      timeMs: nowMs,
      deltaMs
    });

    ui.updateWaveform(
      lipSyncState.amplitude,
      bridge.isListening,
      lipSyncState.isSpeaking,
      nowMs
    );
  });

  animLoop.start();

  // Expose Android WebView Activity lifecycle hooks (`onPause` / `onResume`)
  window.onAnasPause = () => {
    animLoop.isPausedByLifecycle = true;
    animLoop.pause();
    audioEngine.stopPlayback();
    audioEngine.stopMicrophoneMonitor();
  };

  window.onAnasResume = () => {
    animLoop.isPausedByLifecycle = false;
    animLoop.resume();
  };

  return {
    bridge,
    emotionController,
    lipSyncController,
    audioEngine,
    characterRenderer,
    animLoop,
    ui,
    switchAdapter: (mode) => {
      if (mode === 'ANDROID') {
        bridge.setAdapter(androidAdapter);
      } else {
        bridge.setAdapter(mockAdapter);
      }
    }
  };
}

if (typeof document !== 'undefined') {
  document.addEventListener('DOMContentLoaded', () => {
    const root = document.getElementById('app');
    if (root) {
      window.ANAS_APP = createAnasAssistantApp(root);
    }
  });
}


  window.ANAS_CORE = {
    EMOTION_STATES,
    EMOTION_PRESETS,
    EmotionController,
    VISEME_POSES,
    LipSyncController,
    AudioEngine,
    CONNECTION_STATES,
    AssistantBridge,
    MockAssistantAdapter,
    AndroidWebViewAdapter,
    AnimeCharacterRenderer,
    AnimationLoop,
    HomeScreenUI,
    createAnasAssistantApp
  };
})();
