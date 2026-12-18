# PROJECT_STATE.md — ANAS AI (`com.anas.ai`)

- **Current Branch:** `feature/wake-word` (branched from `main` @ `d853775` / `84530e5`)
- **Latest Verified CI Build (`main`):** GitHub Actions Run `49952700057` (`completed / success`)
- **Implemented Modules:**
  - Real-time Gemini Live voice session (`AssistantEngine`, `GeminiLiveClient`)
  - Mode-scoped SQLite chat history & `GlobalUserMemory` (`ConversationRepository`, `SystemPromptBuilder`)
  - Phase 1 Audio Pipeline (`AudioRecorder` 16kHz 40ms chunks, AEC/NS/AGC, 4s `CircularAudioRingBuffer`, `preRollQueue`, `VoiceService`, `BootReceiver` tappable boot notification)
  - Automation (`JarvisAccessibilityService`, `RootOperation`), WhatsApp Agent, Calling Agent, AURELIA AIDL Bridge, Proactive/Comic/Girlfriend/Email modules
- **Implemented (Step 5 Prep & Cleanup — Local Unpushed):**
  - Bundled user-trained `hey_anas.tflite` (`205 KB`, `[1, 16, 96]`) in `app/src/main/assets/wakeword/hey_anas.tflite`.
  - Added Wake-Word Sensitivity (`Threshold`) SeekBar in `SettingsActivity` (`0.10..0.85`) + live `OpenWakeWordEngine.setThreshold(...)` + `WakeWordHubController.lastDetectionLatencyMs`.
  - Removed `app/src/debug/` (`WakeWordDebugTestActivity` second launcher icon + `hey_jarvis`/`alexa` debug assets ~2.1 MB) to keep APK clean and lightweight.
  - Added `HeyAnasModelStep5InstrumentedTest.kt` for CI emulator parity verification.
- **Implemented (UI Design System — Step 1):**
  - Central glass design system in `app/src/main/java/com/anas/ai/ui/design/Theme.kt` (Light default: sky blue + soft pink gradient, deep navy text; separate Dark tokens; API 31+ blur with solid fallback; Bengali safe typography helpers).
  - Reusable components: `SkyPinkGradientBackgroundView`, `GlassCardView`, `GlassButtonView`, `GlassListItemView`, `GlassTopBarView`, `GlassBottomNavView`.
  - Standalone preview screen `DesignPreviewActivity` (`activity_design_preview.xml`) without extra launcher icon or modifying existing screens.
- **Pending:** User review of `DesignPreviewActivity` before migrating `MainActivity` & other screens; Step 6 phone benchmarks.
