# PROJECT_STATE.md — ANAS AI (`com.anas.ai`)

- **Current Branch:** `feature/wake-word` (branched from `main` @ `d853775` / `84530e5`)
- **Latest Verified CI Build (`main`):** GitHub Actions Run `49952700057` (`completed / success`)
- **Implemented Modules:**
  - Real-time Gemini Live voice session (`AssistantEngine`, `GeminiLiveClient`)
  - Mode-scoped SQLite chat history & `GlobalUserMemory` (`ConversationRepository`, `SystemPromptBuilder`)
  - Phase 1 Audio Pipeline (`AudioRecorder` 16kHz 40ms chunks, AEC/NS/AGC, 4s `CircularAudioRingBuffer`, `preRollQueue`, `VoiceService`, `BootReceiver` tappable boot notification)
  - Automation (`JarvisAccessibilityService`, `RootOperation`), WhatsApp Agent, Calling Agent, AURELIA AIDL Bridge, Proactive/Comic/Girlfriend/Email modules
- **Implemented (Step 2):** `AdaptiveEnergyGate` (configurable/adaptive threshold, hangover, ~2s pre-roll), `WakeWordHubController` (wired to `AudioRecorder` 40ms chunks without touching `CallAudioRecorder`, `POOL_CAPACITY = 64`), and debug-only `WakeWordDebugTestActivity` (with `hey_jarvis` in `src/debug` + `androidTest` only).
- **Pending:** Step 3 (Zero-Drop Handoff State Machine), Step 4 (Background/Settings/Call Pause), Step 5 ("Hey Anas" training/model), Step 6 (Device Benchmarks).
