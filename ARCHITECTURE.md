# ARCHITECTURE.md — ANAS AI (`com.anas.ai`)

## Package Overview
- `core/`: `AssistantEngine` (session, state, reconnect, idle timer, barge-in, tool dispatch), `ConversationRepository` (mode-scoped SQLite `mode_id`), `GlobalUserMemory`, `SystemPromptBuilder`, `SecureKeyStore`, `VoiceService`, `BootReceiver`.
- `gemini/`: `GeminiLiveClient` (OkHttp WebSocket `BidiGenerateContent`, `preRollQueue`, `clientContent` history/events), `GeminiKeyValidator`.
- `audio/`: `AudioRecorder` (16 kHz mono PCM16, 40ms / 640-sample chunks, `VOICE_COMMUNICATION`, AEC/NS/AGC, 4s `CircularAudioRingBuffer`, dead-mic detection), `AudioPlayer` (24 kHz PCM16).
- `wakeword/` *(Step 1)*: `WakeWordEngine` interface, `OpenWakeWordEngine` (LiteRT/TFLite 3-stage pipeline: `melspectrogram` → `embedding_model` → `classifier`, 1280-sample accumulation, dedicated single-thread inference executor).
- `automation/` & `root/`: `JarvisAccessibilityService`, `AutomationCoordinator`, `ToolDispatcher`, `RootOperation`.
- `messaging/`, `calling/`, `bridge/aurelia/`, `proactive/`, `comic/`, `girlfriend/`, `email/`, `character/`, `ui/`.
