---
name: offline-tts
description: Speak text with a free voice that runs on the phone (Kokoro and Piper, no credits, no internet after a one-time model download), for voiceovers.
metadata:
  version: "1.0.0"
  channel: cli
---

# Offline TTS

Use when the person wants a voiceover, narration, or any spoken text, and the voice should be free and on the phone: no credits, no account, no internet once the model is on the phone.

## What it is

The `offline_tts` tool speaks text through Sherpa-ONNX, the same engine VoxSherpa-TTS (GPL-3.0) uses. Two engines:

- **Kokoro-82M** (default): studio-grade neural voice, 53 speakers, Hindi and English from one model. Default speakers are Adam (American English, male) and Omega (Hindi, male).
- **Piper**: fast and light VITS voice, Amy for English and Pratham for Hindi.

## First use downloads the model once

The models are not in the app. The first call for an engine whose model is not on the phone yet reports what is missing and how big it is, and does not download on its own. Call again with the same text and `download: true` to fetch it (needs internet for that one download):

- Kokoro: about 354 MB (model.onnx 310 MB, voices.bin 27 MB, tokens.txt). One model covers Hindi and English.
- Piper: about 63 MB per language (English Amy, Hindi Pratham).

After that, synthesis is fully offline. The model files stay in the app files dir under `offline-tts`. The espeak-ng phoneme data the engines need ships inside the app (the same file VoxSherpa-TTS bundles).

## How to speak a voiceover script

Speak line by line, one tool call per line, up to 4,000 characters per call. Each call returns a real WAV file path and duration under the session attachments folder. Mix the lines over the video afterwards with the video tools, in line order.

```
offline_tts, text: "In 1932, Australia's army took machine guns into a war against birds.", language: "en", voice: "kokoro"
offline_tts, text: "1932. The Great Depression.", language: "en", voice: "kokoro", speaker: "am_fenrir"
offline_tts, text: "1932 में, ऑस्ट्रेलिया की सेना ने पक्षियों के खिलाफ जंग छेड़ दी।", language: "hi", voice: "kokoro", speaker: "hm_omega"
offline_tts, text: "Same line, fast voice.", language: "en", voice: "piper", speed: 1.15
```

Arguments:

- `text` (required): the text to speak.
- `language`: `hi` for Hindi, `en` for English (default `en`).
- `voice`: `kokoro` for studio-grade (default) or `piper` for fast and light.
- `speaker` (Kokoro only): a voice key. English: am_adam, am_fenrir, am_michael, am_eric, af_heart, af_bella, af_nova, bf_emma, bm_george. Hindi: hf_alpha, hf_beta, hm_omega, hm_psi. Omit it for the default speaker of the language.
- `speed`: 0.5 to 2.0 (default 1.0). Above 1.0 speaks faster, below 1.0 slower.
- `download`: true to fetch a missing model now, false (default) to only report what is missing.

## Honest limits, read this first

- Kokoro is studio quality but slow on a budget phone: roughly 60 to 90 seconds of compute per minute of audio on a mid-range phone, and the model uses a few hundred MB of memory while loaded. Piper is much faster and lighter, and sounds plainer.
- The first download needs internet and storage: 354 MB for Kokoro, about 63 MB per Piper language. Tell the person the size before downloading.
- The tool never returns a fake file. When the model is missing it says so and tells you how to download it. When synthesis fails it says so. When a call returns a WAV path, the file exists and holds the spoken text.
- The voices are the Kokoro and Piper voices, not a clone of any real person. Do not present them as someone's voice.
- Kokoro model files come from HuggingFace (`csukuangfj/kokoro-multi-lang-v1_0`, Apache-2.0). Piper voices come from HuggingFace (`rhasspy/piper-voices`, MIT and CC BY-NC-SA-4.0 depending on the voice). The Sherpa-ONNX runtime is Apache-2.0.
