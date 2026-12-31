# ANAS AI — Complete Gemini Live Voice Engine Replacement Report

- **Target App:** `ANAS AI` (`com.anas.ai`)
- **Branch:** `feature/wake-word` (base commit `c67cbee`)
- **Source Package:** `GeminiLiveVoiceSource.zip` (read-only extraction to scratch directory; original ZIP untouched)
- **Status:** Source-level replacement & static consistency review complete.
- **Verification Constraint:** **No APK build, Gradle sync, Gradle build, unit/instrumentation tests, GitHub Actions, or CI were run**, per explicit user instruction. Runtime behavior is **not yet verified on device**.

---

## 1. Old Voice Engine Files Removed

The following 7 old voice engine files were permanently deleted so no old voice engine remains active as a hidden fallback:

1. `app/src/main/java/com/anas/ai/gemini/GeminiLiveClient.kt`
2. `app/src/main/java/com/anas/ai/audio/AudioRecorder.kt`
3. `app/src/main/java/com/anas/ai/audio/AudioPlayer.kt`
4. `app/src/main/java/com/anas/ai/audio/DualEchoCanceller.kt`
5. `app/src/main/java/com/anas/ai/audio/DtlnAecRunner.kt`
6. `app/src/main/java/com/anas/ai/audio/SileroVadRunner.kt`
7. `app/src/main/java/com/anas/ai/audio/SmartTurnDetector.kt`

*Kept intact (non-voice-transport helpers used by UI/settings/other modules):*
- `app/src/main/java/com/anas/ai/audio/AdaptiveMicNoiseGate.kt` (`MicNoiseGateLevel` referenced by `SecureKeyStore.kt` and `SettingsDetailActivity.kt`)
- `app/src/main/java/com/anas/ai/audio/CircularAudioRingBuffer.kt` (reused by new `AudioRecorder` for wake-word pre-roll & speaker verification)
- `app/src/main/java/com/anas/ai/audio/BeruBgmController.kt` & `BeruSfxController.kt` (Beru persona audio effects)

---

## 2. Old Classes Replaced

| Old Class | Replaced By |
| --- | --- |
| `com.anas.ai.gemini.GeminiLiveClient` | `com.anas.ai.voice.network.GeminiLiveWebSocket` (via `com.anas.ai.voice.VoiceEngineAdapter`) |
| `com.anas.ai.gemini.LiveEvent`, `FunctionCall`, `FunctionResponse` | `com.anas.ai.voice.LiveEvent`, `FunctionCall`, `FunctionResponse` |
| `com.anas.ai.audio.AudioRecorder`, `AudioFrame` | `com.anas.ai.voice.audio.AudioRecorder`, `com.anas.ai.voice.audio.AudioFrame` |
| `com.anas.ai.audio.AudioPlayer` | `com.anas.ai.voice.audio.AudioPlayer` |
| `com.anas.ai.audio.DualEchoCanceller` | Removed — replaced by `AudioSource.VOICE_COMMUNICATION` + hardware `AcousticEchoCanceler` / `NoiseSuppressor` / `AutomaticGainControl` |
| `com.anas.ai.audio.DtlnAecRunner` | Removed — neural DTLN overhead eliminated |
| `com.anas.ai.audio.SileroVadRunner` | Removed — replaced by Gemini Live server-side neural VAD |
| `com.anas.ai.audio.SmartTurnDetector` | Removed — replaced by Gemini Live server-side neural VAD |
| Manual `AudioManager.isSpeakerphoneOn` logic in `AssistantEngine` | `com.anas.ai.voice.audio.HeadsetAudioRouter` |

---

## 3. New Files Added (`app/src/main/java/com/anas/ai/voice/`)

1. `models/GeminiLiveModels.kt` — Protocol models & `GeminiConstants` (`MODEL_3_1_FLASH`, `MODEL_3_8_LIVE`, `MODEL_2_5_NATIVE_AUDIO`, `OWNER_VOICE_LEASE_MS = 120_000L`).
2. `models/ConversationState.kt` — Migrated `ConversationState` + `toAssistantState(isConnected)` adapter.
3. `models/ChatTurn.kt` — Migrated `ChatTurn`.
4. `audio/AudioUtils.kt` — Migrated `AudioFrequencyData`, `calculateRmsNormalized`, `analyzeFrequency`, plus `calculateRawRms` and `AudioFrame`.
5. `audio/AudioRecorder.kt` — `16 kHz` mono PCM16, `20 ms / 640 B`, `VOICE_COMMUNICATION`, `THREAD_PRIORITY_URGENT_AUDIO`, hardware AEC/NS/AGC, `CircularAudioRingBuffer` integration, enrollment lock (`acquireEnrollmentLock()` / `releaseEnrollmentLock()`), auto-recovery with FX re-attachment.
6. `audio/HeadsetAudioRouter.kt` — Bluetooth SCO/BLE, wired, USB, and loudspeaker routing with Android 12+ `BLUETOOTH_CONNECT` runtime permission checks and `RECEIVER_NOT_EXPORTED` on API 33+.
7. `audio/AudioPlayer.kt` — `24 kHz` mono PCM16, `AudioTrack.MODE_STREAM`, `max(minBufferSize * 8, 96_000)` (~2 s jitter headroom), standard performance mode, non-blocking `writeToTrackUnlocked()`, `flushGeneration` guard, `pendingMs()`, `awaitDrain()`, optional Beru voice effects (`BassBoost` / `PresetReverb`).
8. `audio/JarvisSoundEffects.kt` — `44.1 kHz` `MODE_STATIC` procedural earcons on a pooled single-thread daemon executor.
9. `network/GeminiLiveWebSocket.kt` — Full migrated WebSocket engine (`sharedClient` connection pool/DNS/TLS reuse, `9`-min seamless renewal, `500 ms` reconnect backoff, `sendAudioStreamEnd()` no-op, `x-goog-api-key` header, ANAS AI `ToolDispatcher` + `googleSearch`, `input_audio_transcription`/`output_audio_transcription`, `session_resumption`/`goAway`, `1007` minimal compat fallback, `1008` model fallback `3.1 -> 3.8`, `1 FPS` rate-limited `sendMediaChunk`/`sendImageFrame`, `3.1`-safe `realtimeInput` text/image turns).
10. `speech/VoskModelManager.kt` — Optional offline Vosk manager with `hasAssetFolder()` guard so missing 83 MB English-only assets skip cleanly without crashing.
11. `speech/OwnerVoiceManager.kt` — Migrated speaker verification engine with `OwnerVoiceProfileSource` adapter interface, `verifySpeakerAudioAsync()` on `Dispatchers.Default` (capped at `96_000` bytes / ~3 s), and unified `OWNER_VOICE_LEASE_MS = 120_000L`.
12. `VoiceEngineAdapter.kt` — Thin adapter exposing `SharedFlow<LiveEvent>`, `FunctionCall`, `FunctionResponse`, pre-roll queueing before `setupComplete`, and clean delegation to `GeminiLiveWebSocket`.

---

## 4. Existing Files Modified

1. `app/src/main/java/com/anas/ai/core/AssistantEngine.kt` — Wired `VoiceEngineAdapter`, new `AudioRecorder` (20 ms / 640 B), new `AudioPlayer` (24 kHz 96 KB), and `HeadsetAudioRouter`; removed `DualEchoCanceller`, `SileroVadRunner`, `SmartTurnDetector`; updated `HEADSET_BARGE_IN_FRAMES = 6` (120 ms) and `BARGE_IN_FRAMES = 8` (160 ms) for 20 ms chunks; added `SPEAKER_BARGE_IN_RMS = 0.085f`; preserved all non-voice features, wake word, speaker gate, Beru BGM/SFX, tool execution, quota fallback (`3.1 -> 2.5`), and mode switching.
2. `app/src/main/java/com/anas/ai/gaming/ludo/LudoLiveVoiceEngine.kt` — Switched `activeClient`/`standbyClient` to `VoiceEngineAdapter`, `AudioPlayer` to `com.anas.ai.voice.audio.AudioPlayer`, `player.release()` on teardown, and `chunkBytes = 640`.
3. `app/src/main/java/com/anas/ai/calling/ai/GeminiLiveCallEngine.kt` — Switched to `VoiceEngineAdapter` & `com.anas.ai.voice.LiveEvent`.
4. `app/src/main/java/com/anas/ai/calling/audio/CallResponsePlayer.kt` — Switched to `com.anas.ai.voice.audio.AudioPlayer`.
5. `app/src/main/java/com/anas/ai/calling/audio/CallAudioRecorder.kt` — Switched `AudioRecorder` import to `com.anas.ai.voice.audio.AudioRecorder`.
6. `app/src/main/java/com/anas/ai/calling/testing/AudioLoopbackTest.kt` — Switched `AudioRecorder` import to `com.anas.ai.voice.audio.AudioRecorder`.
7. `app/src/main/java/com/anas/ai/calling/testing/CallingAgentTestManager.kt` — Switched to `VoiceEngineAdapter` & `com.anas.ai.voice.LiveEvent`.
8. `app/src/main/java/com/anas/ai/wakeword/WakeWordHubController.kt` — Switched to `com.anas.ai.voice.audio.{AudioFrame, AudioRecorder}` and adapted `startHub` to `setChunkListener` + `start(scope)`.
9. `app/src/main/java/com/anas/ai/voiceid/LiveSpeakerGate.kt` — Updated `AudioFrame` import to `com.anas.ai.voice.audio.AudioFrame`.
10. `app/src/main/java/com/anas/ai/voiceid/OwnerVoiceEnrollDialog.kt` — Switched `AudioRecorder` import, chunk size to `AudioRecorder.CHUNK_SIZE_BYTES` (640 B / 20 ms), and guarded mic ownership with `AudioRecorder.acquireEnrollmentLock()` / `releaseEnrollmentLock()`.
11. `app/build.gradle.kts` — Added Gson, JNA, and Vosk dependencies.
12. `app/proguard-rules.pro` — Added keep rules for `com.anas.ai.voice.models.**`, `org.vosk.**`, `com.sun.jna.**`, `net.java.dev.jna.**`, and `-dontwarn java.awt.**`.
13. `app/src/main/AndroidManifest.xml` — Added `BLUETOOTH` (`maxSdkVersion="30"`) and `BLUETOOTH_CONNECT`.

---

## 5. External Source Files Reused & Source Bugs Fixed

From `VOICE_PIPELINE_MIGRATION/` in `GeminiLiveVoiceSource.zip`:
- `source/realtime_engine/GeminiLiveWebSocket.kt` → `voice/network/GeminiLiveWebSocket.kt`
- `source/audio_input/AudioRecorder.kt` → `voice/audio/AudioRecorder.kt`
- `source/audio_input/AudioUtils.kt` → `voice/audio/AudioUtils.kt`
- `source/audio_input/HeadsetAudioRouter.kt` → `voice/audio/HeadsetAudioRouter.kt`
- `source/audio_output/AudioPlayer.kt` → `voice/audio/AudioPlayer.kt`
- `source/audio_output/JarvisSoundEffects.kt` → `voice/audio/JarvisSoundEffects.kt`
- `source/models/{GeminiLiveModels,ConversationState,ChatTurn}.kt` → `voice/models/`
- `source/speech_recognition/{VoskModelManager,OwnerVoiceManager}.kt` → `voice/speech/`
- `resources/config/proguard-rules.voice.pro` → merged into `app/proguard-rules.pro`

**Not migrated (strict scope boundary):** External UI, layouts, themes, branding, navigation, `AppPreferences.kt`, external 21 Jarvis tool declarations, unrelated automation, and 83 MB English-only Vosk model assets (`model-en-us` 68 MB + `model-spk` 15 MB).

**All 6 verified bugs from `LATENCY_ANALYSIS.md` fixed:**
1. `OwnerVoiceManager` blocking IO thread → `verifySpeakerAudioAsync()` runs on `Dispatchers.Default` with `MAX_VERIFY_PCM_BYTES = 96_000`.
2. Duplicate `AudioRecord` during enrollment → `AudioRecorder.acquireEnrollmentLock()` / `releaseEnrollmentLock()` single-owner guard applied in both `AudioRecorder` and `OwnerVoiceEnrollDialog`.
3. AEC/NS/AGC not re-attached after auto-recovery → `attachAudioEffects(newRecord.audioSessionId)` called on recovery.
4. 30 s vs 120 s owner voice lease mismatch → unified to `GeminiConstants.OWNER_VOICE_LEASE_MS = 120_000L`.
5. `AudioPlayer` holding `trackLock` during blocking `AudioTrack.write()` → `writeToTrackUnlocked()` releases lock during write with `flushGeneration` guard.
6. Missing Android 12+ `BLUETOOTH_CONNECT` runtime check → added permission check + `SecurityException` guards in `HeadsetAudioRouter` and manifest declaration.

---

## 6. Dependencies Added / Removed

**Added (`app/build.gradle.kts`):**
- `com.google.code.gson:gson:2.10.1`
- `net.java.dev.jna:jna:5.13.0@aar`
- `com.alphacephei:vosk-android:0.3.75@aar`

**Removed:** None (existing `okhttp3`, `litert`, `media3`, `camerax`, `firebase`, etc. retained because other features still depend on them).

---

## 7. Manifest & ProGuard Changes

- **`AndroidManifest.xml`:**
  - Added `<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />`
  - Added `<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />`
- **`app/proguard-rules.pro`:**
  - Added `-keep class com.anas.ai.voice.models.** { *; }`, `-keepattributes Signature`, `-keepattributes *Annotation*`
  - Added keep rules for `org.vosk.**`, `com.sun.jna.**`, `net.java.dev.jna.**`, and `-dontwarn java.awt.**`

---

## 8. Gemini Model & Protocol Configuration

- **Endpoint:** `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`
- **Auth:** `x-goog-api-key` HTTP header (API key never placed in URL or logs).
- **Default model (`SecureKeyStore.DEFAULT_MODEL`):** `gemini-3.1-flash-live-preview` (normalized to `models/gemini-3.1-flash-live-preview`).
- **Model fallbacks:**
  - `1007` before `setupComplete` → automatic single retry with minimal compatibility setup.
  - `1008` unsupported model → falls back to `models/gemini-3.8-live` when `autoReconnect` is enabled.
  - Quota exhaustion on `3.1` in `AssistantEngine` → falls back to `gemini-2.5-flash-native-audio-preview-12-2025`.
- **Thinking config:** `thinking_level: "minimal"` for `3.1`, `thinking_budget: 0` for `2.5` only (never sent for `3.8`).
- **Audio format:** Input `audio/pcm;rate=16000` (20 ms / 640 B chunks); Output `24 kHz` mono PCM16.
- **Turn-taking:** Server-side neural VAD (`sendAudioStreamEnd()` is a no-op).
- **Gemini 3.1 compatibility:** Text/image turns sent via `realtimeInput`; `client_content.turns` history injection skipped on `3.1` to prevent `1007`.

---

## 9. UI Preservation

Zero UI files, XML layouts, themes, colors, navigation, branding, Creative Studio screens, Chat screens, or Ludo screens were modified. All existing `StateFlow` contracts in `AssistantEngine` (`state`, `level`, `lastError`, `confirmation`, `isMicMuted`, `wakeWordState`, `activePersonality`, `speakerGateStatus`, `beruDramaticCue`) remain identical.

---

## 10. Persona Preservation & Voice Discrepancy Note

All 5 ANAS AI personas (`Models.kt:17-22`) and their system prompts (`SystemPromptBuilder.kt`) were preserved untouched:
- `ASSISTANT` (আলিয়া) → `Kore`
- `GIRLFRIEND` (মারি) → `Aoede` in `Models.kt:19`, with runtime default `SecureKeyStore.DEFAULT_GIRLFRIEND_VOICE = "Sulafat"` (user-selectable in Settings)
- `ROOT_PRO` (JARVIS) → `Charon`
- `COMIC` (লিয়া) → `Leda` in `Models.kt:21` (previously approved by user)
- `BERU` (বিরু) → `Fenrir`

*(Note: `COMIC` uses `Leda` and `GIRLFRIEND` defaults to `Sulafat` via `SecureKeyStore` rather than `Aoede`. Existing repository voice configuration was left intact.)*

---

## 11. Static Consistency Review & Remaining Issues

**Static checks performed (no Gradle/build/tests executed):**
- `grep` across `app/src/main/`: **0 stale imports or code references** to deleted classes (`GeminiLiveClient`, `com.anas.ai.audio.{AudioRecorder,AudioPlayer,DualEchoCanceller,DtlnAecRunner,SileroVadRunner,SmartTurnDetector}`, `com.jarvis.assistant`).
- Python brace/paren/block-comment balance & duplicate-import check across all **22** new/modified Kotlin files: **ALL CLEAN**.
- `GeminiLiveVoiceSource.zip`: verified **untouched** (`111075338` bytes, original timestamp).

**Remaining known items (must be handled before running CI/tests/release):**
1. **8 unit test files in `app/src/test/` still reference deleted old classes** and will need updating/removing before running `testDebugUnitTest`:
   - `app/src/test/java/com/anas/ai/AudioPipelinePhase1Test.kt`
   - `app/src/test/java/com/anas/ai/WakeWordGateStep2Test.kt`
   - `app/src/test/java/com/anas/ai/LowLatencyVoicePipelineTest.kt`
   - `app/src/test/java/com/anas/ai/GeminiLiveSearchGroundingTest.kt`
   - `app/src/test/java/com/anas/ai/vision/VisionSystemTest.kt`
   - `app/src/test/java/com/anas/ai/gemini/GeminiLiveModelFilterTest.kt`
   - `app/src/test/java/com/anas/ai/audio/DualEchoCancellerUpgradeTest.kt`
   - `app/src/test/java/com/anas/ai/audio/SileroAndDtlnTest.kt`
2. **83 MB English-only Vosk assets intentionally unbundled** (`model-en-us`, `model-spk`) to keep APK size ~66 MB and preserve ANAS AI's Bengali `hey_anas.tflite` wake word. `VoskModelManager` skips cleanly when absent.
3. **Runtime `BLUETOOTH_CONNECT` permission prompt:** On Android 12+, existing permission onboarding should request `BLUETOOTH_CONNECT` if users want Bluetooth headset SCO/BLE routing; otherwise `HeadsetAudioRouter` safely falls back to wired/USB/loudspeaker without crashing.
4. **Unused `.tflite` assets (`silero_vad.tflite`, `dtln_aec_128_1/2.tflite`)** remain on disk under `app/src/main/assets/` and can be removed later to shrink APK size if desired.
5. **Runtime verification pending:** No compilation, lint, unit tests, or device checks were run in this step.

---

## 12. Runtime Verification Checklist (Pending User Authorization)

When authorized to build and test on device:
1. Update/remove the 8 obsolete unit tests in `app/src/test/`.
2. Run Gradle sync, `testDebugUnitTest`, and `assembleDebug` (or GitHub Actions build).
3. Verify Gemini Live connection with `gemini-3.1-flash-live-preview`, `thinking_level: "minimal"`, and live transcripts in Chat UI.
4. Test 20 ms / 640 B streaming latency, instant barge-in (speakerphone + wired/BT headset), and `AudioPlayer.flush()` under continuous speech.
5. Test `HeadsetAudioRouter` on Android 12+ with and without `BLUETOOTH_CONNECT` granted.
6. Test wake word (`hey_anas.tflite`), `LiveSpeakerGate`, `OwnerVoiceEnrollDialog` enrollment lock, Ludo voice banter (`LudoLiveVoiceEngine`), Calling Agent (`GeminiLiveCallEngine`), and persona voice switching (`switch_persona`).
7. Confirm 9-minute session renewal & reconnect stability.
