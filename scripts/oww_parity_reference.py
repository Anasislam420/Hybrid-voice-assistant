#!/usr/bin/env python3
"""
Generates deterministic 16kHz mono PCM16 WAV clips (silence, normal_speech, hey_jarvis)
and computes frame-wise (80ms / 1280 samples) reference scores using official Python openWakeWord.
Outputs WAVs + python_reference.json into app/src/androidTest/assets/wakeword_test/.
"""

import json
import os
import subprocess
import sys
import tempfile
import wave
import numpy as np
import openwakeword
from openwakeword.model import Model

OUT_DIR = os.path.join("app", "src", "androidTest", "assets", "wakeword_test")
MEL_PATH = os.path.join("app", "src", "main", "assets", "wakeword", "melspectrogram.tflite")
EMB_PATH = os.path.join("app", "src", "main", "assets", "wakeword", "embedding_model.tflite")
MODEL_PATH = os.path.join("app", "src", "androidTest", "assets", "wakeword", "hey_jarvis_v0.1.tflite")
SAMPLE_RATE = 16000
FRAME_SAMPLES = 1280


def write_wav_16k(path: str, samples: np.ndarray) -> None:
    samples_i16 = np.clip(samples, -32768, 32767).astype(np.int16)
    with wave.open(path, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SAMPLE_RATE)
        wf.writeframes(samples_i16.tobytes())


def synth_tts_16k(text: str, out_wav: str, lead_sil_sec: float = 2.0, trail_sil_sec: float = 1.0) -> None:
    with tempfile.TemporaryDirectory() as tmp:
        raw_mp3 = os.path.join(tmp, "tts.mp3")
        raw_wav = os.path.join(tmp, "tts.wav")
        used_gtts = False
        try:
            from gtts import gTTS
            gTTS(text=text, lang="en").save(raw_mp3)
            subprocess.run(
                ["ffmpeg", "-y", "-i", raw_mp3, "-ar", str(SAMPLE_RATE), "-ac", "1", "-sample_fmt", "s16", raw_wav],
                check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL
            )
            used_gtts = True
        except Exception as e:
            print(f"[warn] gTTS failed ({e}), falling back to espeak-ng")
            subprocess.run(
                ["espeak-ng", "-s", "145", "-w", raw_wav, text],
                check=True
            )
            resamp_wav = os.path.join(tmp, "tts_16k.wav")
            subprocess.run(
                ["ffmpeg", "-y", "-i", raw_wav, "-ar", str(SAMPLE_RATE), "-ac", "1", "-sample_fmt", "s16", resamp_wav],
                check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL
            )
            raw_wav = resamp_wav

        with wave.open(raw_wav, "rb") as wf:
            pcm = np.frombuffer(wf.readframes(wf.getnframes()), dtype=np.int16)

        lead = np.zeros(int(lead_sil_sec * SAMPLE_RATE), dtype=np.int16)
        trail = np.zeros(int(trail_sil_sec * SAMPLE_RATE), dtype=np.int16)
        combined = np.concatenate([lead, pcm, trail])
        # Pad to exact multiple of 1280 samples
        rem = len(combined) % FRAME_SAMPLES
        if rem != 0:
            combined = np.concatenate([combined, np.zeros(FRAME_SAMPLES - rem, dtype=np.int16)])
        write_wav_16k(out_wav, combined)
        print(f"Generated {out_wav} (tts={'gTTS' if used_gtts else 'espeak-ng'}, samples={len(combined)}, frames={len(combined)//FRAME_SAMPLES})")


def main() -> int:
    os.makedirs(OUT_DIR, exist_ok=True)

    silence_wav = os.path.join(OUT_DIR, "silence.wav")
    normal_wav = os.path.join(OUT_DIR, "normal_speech.wav")
    jarvis_wav = os.path.join(OUT_DIR, "hey_jarvis.wav")

    # 3.2 seconds (40 frames) of pure silence
    write_wav_16k(silence_wav, np.zeros(40 * FRAME_SAMPLES, dtype=np.int16))
    synth_tts_16k("The weather is nice today, let us go for a walk.", normal_wav, lead_sil_sec=2.0, trail_sil_sec=0.8)
    synth_tts_16k("Hey Jarvis", jarvis_wav, lead_sil_sec=2.0, trail_sil_sec=1.2)

    mdl = Model(
        wakeword_models=[MODEL_PATH],
        inference_framework="tflite",
        melspec_model_path=MEL_PATH,
        embedding_model_path=EMB_PATH,
    )
    mdl_name = list(mdl.models.keys())[0]

    clips = {}
    for name, wav_path in [("silence", silence_wav), ("normal_speech", normal_wav), ("hey_jarvis", jarvis_wav)]:
        mdl.reset()
        with wave.open(wav_path, "rb") as wf:
            pcm = np.frombuffer(wf.readframes(wf.getnframes()), dtype=np.int16)
        scores = []
        for i in range(0, len(pcm), FRAME_SAMPLES):
            chunk = pcm[i:i + FRAME_SAMPLES]
            if len(chunk) < FRAME_SAMPLES:
                break
            pred = mdl.predict(chunk)
            scores.append(float(pred[mdl_name]))
        clips[name] = scores
        print(f"[Python openWakeWord] {name}: frames={len(scores)}, max={max(scores):.6f}, min={min(scores):.6f}")

    ref_path = os.path.join(OUT_DIR, "python_reference.json")
    with open(ref_path, "w", encoding="utf-8") as f:
        json.dump({"model": mdl_name, "frame_samples": FRAME_SAMPLES, "clips": clips}, f, indent=2)
    print(f"Wrote reference scores to {ref_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
