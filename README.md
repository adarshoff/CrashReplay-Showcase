<p align="center"><img src="docs/images/banner.png" alt="CrashReplay: crash in, 3D replay out, in seconds, on the phone" width="860"></p>

# CrashReplay

**Your phone is the crash black box.**

When a vehicle crashes, CrashReplay detects the impact, rebuilds the seconds before it,
and plays them back as a 3D replay showing speed, braking, swerving and which side was hit.
The rider speaks a statement; the app transcribes it, splits it into claims, and checks each
claim against the sensor data. A neutral report in English plus Hindi or Tamil is one tap
away. **Detection, replay, statement check and report all run on the phone, even in
airplane mode.** Data leaves the phone only if the rider chooses to send it.

> **Public showcase.** This repository shows the app, its architecture and its user
> interface. The core engine (crash detection, reconstruction, statement verification and
> Crash Match) is proprietary and is **not included**; see
> [`core/reconstruction/README.md`](core/reconstruction/README.md). The full source is
> available to evaluators on request. © 2026 Adarsh Velmurugan, all rights reserved; see
> [`LICENSE`](LICENSE).

## Screenshots

| Top-down replay | 3D, two-wheeler | 3D, car |
|---|---|---|
| <img src="docs/images/replay-topdown.png" width="250" alt="Top-down replay with route, impact point and speed graph"> | <img src="docs/images/replay-3d-bike.png" width="250" alt="3D replay of a two-wheeler with its struck left side glowing red"> | <img src="docs/images/replay-3d-car.png" width="250" alt="3D replay of a car with its struck left side glowing red"> |

| Statement, fact-checked | Report | About and privacy |
|---|---|---|
| <img src="docs/images/statement-check.png" width="250" alt="Spoken statement split into claims and checked against the sensor data"> | <img src="docs/images/report.png" width="250" alt="Incident report header"> | <img src="docs/images/about-privacy.png" width="250" alt="About screen showing when data can leave the phone"> |

## What makes it different

1. **Evidence, not just an alert.** Phone crash alerts call for help but show nothing about how the crash happened. CrashReplay rebuilds the seconds before it: path, speed, braking, swerving, and which side was hit and how hard.
2. **It fact-checks the rider's own statement.** Each spoken claim, such as "I braked before it hit me", is checked against the sensor data and marked Confirmed, Not supported or Unknown.
3. **The AI cannot judge.** The language model only sorts words into a fixed list of claim types. Plain app code makes every decision, so the AI cannot invent a finding.
4. **Crash Match.** Two riders swap signed QR codes, and the app checks both phones' records against each other.
5. **Built for two-wheelers, on the rider's own phone.** No dashcam or extra hardware; the replay works for a bike or a car.
6. **Neutral and in Indian languages.** It never states who was at fault. Reports come in English plus Hindi or Tamil.

## How it works

```
Record ──► Detect ──► Rebuild ──► Replay ──► Evidence ──► Statement check ──► Report
30 s ring   impact     path, speed,  top-down    photos,       speech → claims      neutral PDF,
buffer of   on the     braking,      and 3D      plate OCR     → checked against     English +
IMU + GPS   phone      impact side   (bike/car)                the sensor data       Hindi/Tamil
```

- **Recorder:** a foreground service keeps a rolling 30 s buffer of accelerometer, gyroscope, rotation-vector and GPS data. Nothing is stored unless a crash is detected or the user saves manually.
- **Engine (proprietary, not included):** detects the impact, rebuilds the event timeline with a confidence level on every value, and verifies the rider's claims.
- **Statement check:** whisper.cpp transcribes the speech. Gemma 3 1B (via LiteRT-LM) labels each clause with a claim type from a closed list; the quote is always the rider's exact words.
- **Report:** prose written only from facts already checked, screened for fault language, saved as a PDF.
- **CrashReplay Cloud (optional):** after a consent screen, the rider can send a record to a dashboard for a fleet or insurer (`cloud/service`).

## On-device stack

| Job | What runs | Where |
|---|---|---|
| Speech to text | [whisper.cpp](https://github.com/ggml-org/whisper.cpp), `ggml-base-q5_1` | CPU |
| Claim labelling and report prose | Gemma 3 1B int4 via [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) | NPU, GPU or CPU |
| Number-plate reading | ML Kit Text Recognition v2, bundled model | On-device |
| 3D replay | Custom OpenGL ES 3.0 renderer | GPU |
| Storage | Room, plus Tink AES-256-GCM files with a key held in the Android Keystore | On-device |

## Project layout

| Module | Contents |
|---|---|
| `app` | Navigation, theme, About / Privacy screen, dependency wiring |
| `core/model` | Data classes and the trace format |
| `core/sensors` | Recorder service, ring buffer, CSV import and export |
| `core/reconstruction` | Shared data formats only; the engine is proprietary |
| `core/storage` | Room database and encrypted file store |
| `feature/live` | Live recording screen and trace loader |
| `feature/replay`, `feature/replay3d` | Top-down replay with graphs; 3D replay renderer; Crash Match screens |
| `feature/evidence` | Photos and number-plate OCR |
| `feature/statement` | Voice capture, transcription, claim checking UI |
| `feature/report` | Neutral bilingual report and PDF export |
| `ai/stt`, `ai/llm` | Speech-to-text and language-model interfaces, real implementations and fakes |
| `cloud/service` | Optional dashboard for records riders choose to share |
| `testdata/synthetic` | Sample synthetic traces |

## Privacy

- Sensor recordings, photos and statements are encrypted at rest (AES-256-GCM, Keystore-backed key), in app-private storage.
- Data leaves the phone only when the rider taps Send or Share, after a consent screen. No ads or analytics.
- The app never states or implies who is at fault: "data shows", "consistent with", "not supported by the data".

## Licence

Copyright (c) 2026 Adarsh Velmurugan. All rights reserved. Published for viewing and
evaluation only; see [`LICENSE`](LICENSE).
