<p align="center"><img src="docs/images/banner.png" alt="CrashReplay: crash in, 3D replay out, in seconds, on the phone" width="860"></p>

# CrashReplay

**Your phone is the crash black box.**

After a road crash in India it is usually one person's word against another's. Two-wheeler
riders, bike-taxi and delivery drivers rarely have a dashcam, memory is shaken right after a
crash, and too often the person who argues loudest wins, even when the fault was not theirs.

When a vehicle crashes, CrashReplay detects the impact, rebuilds the seconds before it,
and plays them back as a 3D replay showing speed, braking, swerving and which side was hit.
The rider speaks a statement; the app transcribes it, splits it into claims, and checks each
claim against the sensor data. A neutral report in English plus Hindi or Tamil is one tap
away. **All of this runs on the phone and works in airplane mode. Nothing leaves the phone
unless the rider chooses to send it.**

**It works on physics, not on who is louder.** Force, direction, speed and time decide what the
record shows. The AI only turns the rider's words into claims; plain code checks them, and the
app never says who is at fault.

> **Public showcase.** This repository shows the app, its architecture and its user
> interface. The core engine (crash detection, reconstruction, statement verification and
> Crash Match) is proprietary and is **not included**; see
> [`core/reconstruction/README.md`](core/reconstruction/README.md). The full source is
> available to evaluators on request. © 2026 Adarsh Velmurugan, all rights reserved; see
> [`LICENSE`](LICENSE).

## The rider's journey

| 1 · Live recording | 2 · Crash alert | 3 · 3D replay | 4 · Impact summary |
|---|---|---|---|
| <img src="docs/images/live-recording.jpg" width="190" alt="Live screen with the motion graph and ride counters"> | <img src="docs/images/crash-alert.jpg" width="190" alt="Are you OK? alert with Call 112 and I'm OK buttons"> | <img src="docs/images/replay-3d-real.jpg" width="190" alt="3D replay of the vehicle with the struck side glowing red"> | <img src="docs/images/impact-summary.jpg" width="190" alt="Speed and g-force graphs with a 7.9 g, left-side impact summary"> |

| 5 · Statement check | 6 · Evidence | 7 · Bilingual report | 8 · Send, with consent |
|---|---|---|---|
| <img src="docs/images/statement-real.jpg" width="190" alt="Spoken statement marked Not supported by the data"> | <img src="docs/images/evidence-photo.jpg" width="190" alt="Damage photo attached to the incident"> | <img src="docs/images/report-bilingual.jpg" width="190" alt="Incident report with English, Hindi and Tamil options"> | <img src="docs/images/send-consent.jpg" width="190" alt="Consent screen before anything leaves the phone"> |

| Crash Match: scan the other rider | Crash Match: result |
|---|---|
| <img src="docs/images/crash-match-scan.jpg" width="190" alt="Scanning the other rider's signed QR code"> | <img src="docs/images/crash-match-result.jpg" width="190" alt="Crash Match result listing each check as pass or fail"> |

These screens are from the working app on a Samsung Galaxy S24 FE, recorded during real tests in
November 2026. In the Crash Match test, both signatures were verified and two genuine records
taken 545 s apart were correctly flagged as not matching.

## What makes it different

1. **Evidence, not just an alert.** Phone crash alerts call for help but show nothing about how the crash happened. CrashReplay rebuilds the seconds before it: path, speed, braking, swerving, and which side was hit and how hard.
2. **It fact-checks the rider's own statement.** Each spoken claim, such as "I braked before it hit me", is marked "Consistent with the data", "Not supported by the data" or "The data cannot check this".
3. **The AI cannot judge.** The on-device language model only sorts words into a fixed list of claim types and never sees the sensor data. Plain app code makes every decision, so the AI cannot invent a finding.
4. **Offline first.** Recording, detection, replay, statement check and report need no network. The app goes online for one thing only: **Send to CrashReplay Cloud**, which the rider taps and confirms.
5. **Built for two-wheelers, on the rider's own phone.** No extra hardware; the replay works for a bike or a car. A phone on a mount can also act as the dashcam.
6. **Two phones can check each other.** With Crash Match, both riders swap signed QR codes, and the app tests whether the two records fit one collision.
7. **Useful every day, not only after a crash.** The Learn tab scores each saved ride for smoothness and says what to work on.
8. **Neutral and in Indian languages.** It never states who was at fault. Reports come in English plus Hindi or Tamil.

## How it works

```
Record ──► Detect ──► Rebuild ──► Replay ──► Evidence ──► Statement check ──► Report ──► (optional) Send
30 s ring   impact     path, speed,  top-down    photos,       speech → claims      neutral PDF,      only after the
buffer of   on the     braking,      and 3D      plate OCR     → checked against     English +         rider consents
IMU + GPS   phone      impact side   (bike/car)                the sensor data       Hindi/Tamil
```

- **Recorder:** a foreground service keeps a rolling 30 s buffer of accelerometer, gyroscope, rotation-vector and GPS data. Nothing is stored unless a crash is detected or the rider saves manually.
- **Dashcam (optional):** while the Live screen is open, the rear camera records the road beside the sensors, without sound. Video is kept only with a saved incident.
- **Engine (proprietary, not included):** detects the impact, rebuilds the event timeline with a confidence level on every value, verifies the rider's claims and runs Crash Match.
- **Statement check:** whisper.cpp transcribes the speech. Gemma 3 1B (via LiteRT-LM) labels each clause with a claim type from a closed list; the quote is always the rider's exact words.
- **Report:** prose written only from facts already checked, screened for fault language, with the SHA-256 fingerprint of the sensor record. Saved as a PDF.

## On-device stack

| Job | What runs | Where |
|---|---|---|
| Speech to text | [whisper.cpp](https://github.com/ggml-org/whisper.cpp), `ggml-base-q5_1` | CPU (arm64) |
| Claim labelling and report prose | Gemma 3 1B int4 via [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) | NPU on the Snapdragon 8 Elite Gen 5, otherwise GPU, falling back to CPU |
| Number-plate reading | ML Kit Text Recognition v2, bundled model | On-device |
| 3D replay | Custom OpenGL ES 3.0 renderer | GPU |
| Storage | Room, plus Tink AES-256-GCM files with a key held in the Android Keystore | On-device |

## Tested on real phones

| Measurement | Result | Phone |
|---|---|---|
| Fused motion sampling | 501 Hz | Samsung Galaxy S24 FE |
| GPS on a real ride | ±1 m, 65 satellites | Samsung Galaxy S24 FE, Chennai |
| Test knocks detected (Demo Mode) | 14 / 14 | Samsung Galaxy M17 (budget) |
| Impact to "Are you OK?", record saved | about 6 s | Samsung Galaxy S24 FE |
| Gemma 3 1B ready | 0.58 s on the NPU (4.1 s on the GPU) | Snapdragon 8 Elite Gen 5 phone |
| Spoken statement turned into claims | 0.64 s for 2 claims, both correct | Snapdragon 8 Elite Gen 5 phone |
| Speech to text, 5.3 s statement | 1.1 s | Snapdragon 8 Elite Gen 5 phone |

**Lesson from a 26-minute bike ride:** Demo thresholds raised two false alerts on the road. Now,
above 10 km/h with a recent GPS fix, the stricter road rules decide whatever the setting.

## CrashReplay Cloud (optional)

| Dashboard | Road-risk map (real ride, Saidapet, Chennai) |
|---|---|
| <img src="docs/images/cloud-dashboard.jpg" width="430" alt="Dashboard showing impact side, peak force, confidence and sensor graphs"> | <img src="docs/images/road-risk-map.jpg" width="430" alt="Map with a real ride's GPS route, two swerves and a pothole"> |

A web dashboard for fleets, driving schools and insurers, working only on records a rider has
chosen to send. It shows the replay and sensor graphs, checks the record against the
fingerprint on the rider's report, and adds a Gemini neutral summary, fleet coaching, a
road-risk map and a claim copilot in English, Hindi or Tamil. Python (FastAPI) on Google Cloud
Run, with Firestore and Cloud Storage. As on the phone, the AI describes and code decides.

## Project layout

| Module | Contents |
|---|---|
| `app` | Navigation, theme, About / Privacy screen, dependency wiring |
| `core/model` | Data classes and the trace format |
| `core/sensors` | Recorder service, ring buffer, CSV import and export |
| `core/reconstruction` | Shared data formats only; the engine is proprietary |
| `core/storage` | Room database and encrypted file store |
| `feature/live` | Live recording screen, dashcam and trace loader |
| `feature/replay`, `feature/replay3d` | Replay with graphs, Learn tab, Crash Match screens, sending to the cloud; 3D renderer |
| `feature/evidence` | Photos and number-plate OCR |
| `feature/statement` | Voice capture, transcription, claim checking UI |
| `feature/report` | Neutral bilingual report and PDF export |
| `ai/stt`, `ai/llm` | Speech-to-text and language-model interfaces, real implementations and fakes |
| `cloud/service` | CrashReplay Cloud dashboard |
| `testdata/synthetic` | Sample synthetic traces |

## Privacy

- Sensor recordings, dashcam clips, photos and statements are encrypted at rest (AES-256-GCM, Keystore-backed key), in app-private storage.
- Data leaves the phone only when the rider taps **Send** (after a consent screen) or **Share**. Nothing is sent automatically or in the background. No ads, no analytics.
- The app never states or implies who is at fault: "data shows", "consistent with", "not supported by the data".

## Licence

Copyright (c) 2026 Adarsh Velmurugan. All rights reserved. Published for viewing and
evaluation only; see [`LICENSE`](LICENSE).
