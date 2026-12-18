# CHANGELOG.md — ANAS AI (`com.anas.ai`)

## [Unreleased] - `feature/wake-word`
- (UI Redesign - Complete) Implemented Procedural Earth Globe VFX (`ProceduralEarthGlobeView`), redesigned `MainActivity` + `DrawerLayout` Glass Sidebar, grouped & searchable `SettingsActivity` + `SettingsDetailActivity` preserving all settings, `AppLockManager`, unified Glass theme/transitions across `ChatActivity`, `AvatarActivity`, `VisionActivity`, `MemoryActivity`, `AppsActivity`, `RoutinesActivity`, `ProfileActivity`, and Calling Agent screens.
- (UI Redesign - Step 1) Added Central Glass Design System (`Theme.kt`, Light default sky-blue/soft-pink + deep navy + Dark tokens), `SkyPinkGradientBackgroundView`, `GlassCardView`, `GlassButtonView`, `GlassListItemView`, `GlassTopBarView`, `GlassBottomNavView`, `DesignSystemTest`, and standalone `DesignPreviewActivity`.
- Fixed `BootReceiver` to post a tappable ready notification (`VoiceService.notifyBootReady`) instead of starting a `microphone` foreground service directly on boot (Android 14+ compliance).
- Added `AGENT_RULES.md`, `PROJECT_STATE.md`, `ARCHITECTURE.md`, and `CHANGELOG.md`.
- Bundled trained `hey_anas.tflite` (`205 KB`) in `assets/wakeword/`, added wake-word threshold slider to `SettingsActivity`, added `HeyAnasModelStep5InstrumentedTest`, and removed `app/src/debug/` test launcher icon & debug models (~2.1 MB lighter).
- (Step 4) Added Settings wake-word toggle (default off), `hey_anas.tflite` importer, Battery Optimization & Default Assistant shortcuts, notification Stop/status, `AudioRecordingCallback` call-pause/resume (without modifying `CallAudioRecorder`), and post-speech self-trigger suppression.
- (Step 3) Added `ZeroDropHandoffManager` (`OFF -> LISTENING -> DETECTED -> CONNECTING -> SESSION -> LISTENING`) & `WakeWordModelResolver` (`hey_anas.tflite`), wired into `AssistantEngine` and `GeminiLiveClient` (`setupComplete` flush, timeout/overflow handling).
- Added Official Android Digital Assistant registration (`AnasVoiceInteractionService`, `ACTION_ASSIST`, `ACTION_VOICE_COMMAND`) and far-field wake-word tuning (`VOICE_RECOGNITION`, `0.0025f` gate, `0.35f` threshold).
- (Step 2) Connected `WakeWordEngine` to `AudioRecorder` via `WakeWordHubController` + `AdaptiveEnergyGate` (hangover + ~2s pre-roll reset/flush, `POOL_CAPACITY=64`), and added debug-only `WakeWordDebugTestActivity`.
- (Step 1) Added LiteRT/TFLite on-device `WakeWordEngine` & `OpenWakeWordEngine` pipeline (`melspectrogram` → `embedding_model` → `classifier`) with 1280-sample (80ms) accumulation, separate inference thread, zero hot-loop allocation, and Python-vs-Android parity verification.

## [2.0.0] - `main`
- Implemented Mode-Scoped SQLite Chat History & Context Isolation (`modeId`), `GlobalUserMemory`, `IdleTimer` + Time-Awareness, and updated Girlfriend Mode persona.
- Implemented Phase 1 Low-Latency Audio Pipeline (`CircularAudioRingBuffer`, `preRollQueue`, AEC/NS/AGC, `VoiceService` `WakeLock`, Dead Mic recovery).
- Fixed 3 pre-existing `ComicEntertainmentEngine` unit tests and updated `README.md`.
