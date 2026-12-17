# AGENT_RULES.md — ANAS AI (`com.anas.ai`)

1. **No Rewrite / No Regressions:** Do not rewrite working features or break existing functionality (`AssistantEngine`, `CallingAgentManager`, `MessagingAutomationManager`, `AureliaBridgeClient`, `AudioRecorder` 40ms chunks).
2. **Isolation of Calling Agent:** Do not modify `CallAudioRecorder` or calling agent audio pipelines; during active calls, pause wake-word detection cleanly.
3. **Branching Policy:** Work on `feature/wake-word`. Never merge into `main` without explicit user approval and a green GitHub Actions build.
4. **Verify Official Specs:** Never guess model shapes, mel scaling, or APIs—inspect the official `openWakeWord` source and `.tflite` model metadata/shapes directly.
5. **No Third-Party APK Assets:** Never copy models or code from any third-party APK.
6. **Honest Reporting:** Never claim anything works unless tested and verified in output/logs. Report changed files, build/test results, APK size delta, and open issues after each step.
