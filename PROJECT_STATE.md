# PROJECT_STATE.md — ANAS AI (`com.anas.ai`)

- **Current Branch:** `feature/wake-word` (branched from `main` @ `d853775` / `84530e5`)
- **Latest Verified CI Build (`main`):** GitHub Actions Run `49952700057` (`completed / success`)
- **Implemented Modules:**
  - Real-time Gemini Live voice session (`AssistantEngine`, `GeminiLiveClient`)
  - Mode-scoped SQLite chat history & `GlobalUserMemory` (`ConversationRepository`, `SystemPromptBuilder`)
  - Phase 1 Audio Pipeline (`AudioRecorder` 16kHz 40ms chunks, AEC/NS/AGC, 4s `CircularAudioRingBuffer`, `preRollQueue`, `VoiceService`, `BootReceiver` tappable boot notification)
  - Automation (`JarvisAccessibilityService`, `RootOperation`), WhatsApp Agent, Calling Agent, AURELIA AIDL Bridge, Proactive/Comic/Girlfriend/Email modules
- **Implemented (Step 3 + Assistant + Far-Field Fix):**
  - `ZeroDropHandoffManager` (`OFF -> LISTENING -> DETECTED -> CONNECTING -> SESSION -> LISTENING`) wired into `AssistantEngine` & `GeminiLiveClient` (buffers audio until `setupComplete`, flushes chronologically, handles overflow/timeout/failure, zero network audio before `DETECTED`).
  - `WakeWordModelResolver` (loads user-trained `hey_anas.tflite` from `filesDir` or `assets`, with debug-only fallback).
  - Official Android Digital Assistant registration (`AnasVoiceInteractionService`, `ACTION_ASSIST`, `ACTION_VOICE_COMMAND`, `SEARCH_LONG_PRESS`).
  - Far-field sensitivity tuning (`VOICE_RECOGNITION` default, `0.0025f` gate, `0.35f` threshold).
- **Pending:** Step 4 (Settings UI switch, notification Stop, call-pause & self-trigger suppression), Step 5 (Train & bundle `hey_anas.tflite` via Colab), Step 6 (Real-device benchmark).
