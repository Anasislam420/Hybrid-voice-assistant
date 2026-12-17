# PROJECT_STATE.md — ANAS AI (`com.anas.ai`)

- **Current Branch:** `feature/wake-word` (branched from `main` @ `d853775` / `84530e5`)
- **Latest Verified CI Build (`main`):** GitHub Actions Run `49952700057` (`completed / success`)
- **Implemented Modules:**
  - Real-time Gemini Live voice session (`AssistantEngine`, `GeminiLiveClient`)
  - Mode-scoped SQLite chat history & `GlobalUserMemory` (`ConversationRepository`, `SystemPromptBuilder`)
  - Phase 1 Audio Pipeline (`AudioRecorder` 16kHz 40ms chunks, AEC/NS/AGC, 4s `CircularAudioRingBuffer`, `preRollQueue`, `VoiceService`, `BootReceiver` tappable boot notification)
  - Automation (`JarvisAccessibilityService`, `RootOperation`), WhatsApp Agent, Calling Agent, AURELIA AIDL Bridge, Proactive/Comic/Girlfriend/Email modules
- **Implemented (Step 4):**
  - `SecureKeyStore`: `wakeWordEnabled` (default `false`), `wakeWordThreshold`, `wakeWordGateThreshold`.
  - `SettingsActivity` + `activity_settings.xml`: Wake-word on/off switch (default off), status readout, `hey_anas.tflite` file importer (`WakeWordModelResolver.isValidTfliteBytes`), Battery Optimization exemption button, and Default Digital Assistant shortcut.
  - `VoiceService`: Notification Stop button disables wake-word & stops session; live status text for `LISTENING` / `PAUSED_FOR_CALL`.
  - `AssistantEngine`: `AudioManager.AudioRecordingCallback` pauses wake-word when phone call / `CallAudioRecorder` / external app uses mic and resumes afterward; post-speech `800ms` self-trigger suppression while `AudioPlayer` speaks.
  - `MainActivity`: starts background wake-word service only while app is visible in foreground (`onResume`).
- **Pending:** Step 5 (Train & import/bundle `hey_anas.tflite` via Colab), Step 6 (Real-device benchmark: 1m/3m 50x detection, 1h TV false-trigger, latency, screen-off battery).
