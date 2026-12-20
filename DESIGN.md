# CrashReplay — Design Guide

## What we are building
CrashReplay is an Android app that turns one phone into an offline "black box" for
riders (two-wheelers first, cars second). It keeps a rolling 30-second buffer of motion
and location data. When it detects an impact, it saves the seconds before and after,
reconstructs what happened on-device, and shows a replay with speed, braking, swerving,
and impact direction/force. The rider can add photos, a number-plate scan and a spoken
statement. A local LLM checks the statement against the sensor timeline and writes a
neutral incident report in English plus one Indian language.

Target: iQOO Hackathon 2026 (phone-first, on-device AI). Demo device: iQOO 15
(Snapdragon, NPU). Only ONE phone is available.

## Non-negotiable constraints
1. **Offline first, cloud only on the rider's tap.** Detection, alert, replay, statement
   check and report run fully on the device and must keep working in airplane mode.
   The one network call is "Send to CrashReplay Cloud" (feature/replay/cloud), started by
   the rider after a consent dialog. No background sync, no analytics or ad SDKs; the
   build blocks ad/tracking permissions. CrashReplay Cloud lives in `cloud/`
   (docs/decisions.md, 2026-11-20).
2. **Neutral evidence only.** The app never states or implies who is at fault.
   Wording: "data shows", "consistent with", "not supported by data". Never "you caused".
3. **Privacy.** Incidents are stored only in app-private storage, encrypted at rest.
   Data leaves the phone only via an explicit user "Share" action.
4. **Develop without crashing anything.** Every pipeline stage must run from a recorded
   or synthetic CSV trace ("Trace Replay mode"), not only from live sensors.
5. **Honest AI.** The LLM never judges numbers. It only (a) extracts claims into a fixed
   enum and (b) writes prose from already-verified facts. Kotlin code does verification.

## Tech stack
- Kotlin, Jetpack Compose (Material 3), Coroutines + Flow, Hilt for DI
- Gradle Kotlin DSL with a version catalog (`gradle/libs.versions.toml`)
- Sensors: `SensorManager` — `TYPE_ACCELEROMETER`, `TYPE_GYROSCOPE`,
  `TYPE_ROTATION_VECTOR`, `TYPE_LINEAR_ACCELERATION` (fallback: compute from gravity)
  - Request `HIGH_SAMPLING_RATE_SENSORS` so rates above ~200 Hz are allowed
- Location: `LocationManager` GPS provider (works offline)
- Background recording: foreground service with `foregroundServiceType="location"`
- Storage: Room (incident metadata) + files (raw traces, photos); Jetpack Security / Keystore for encryption
- Camera: CameraX; OCR: ML Kit Text Recognition v2 (on-device, bundled model)
- Speech-to-text: whisper.cpp (tiny/base) via JNI, behind `SpeechToText` interface
- Local LLM: small Gemma / Llama 3.2 1B–3B class model behind `LocalLlm` interface.
  Verify the currently recommended Android runtime before integrating (Google AI Edge /
  LiteRT-LM, MediaPipe LLM Inference, llama.cpp, or Qualcomm AI Hub/QNN for the NPU).
  Prefer NPU; fall back to GPU/CPU.
- Replay: Compose Canvas top-down 2D replay first; optional 3D later (e.g. SceneView/Filament)
- Report: Android `PdfDocument`, shared via the system share sheet

Models are NOT bundled in git. They are pushed to the device with adb into app storage
(see `docs/models.md`). The app shows a clear "model missing" screen if absent.

## Module layout
```
:app                    Navigation, DI wiring, theme, demo mode
:core:model             Data classes, JSON schemas (pure Kotlin)
:core:sensors           Recorder service, ring buffer, CSV import/export
:core:reconstruction    PURE Kotlin/JVM: frame alignment, fusion, detector, event timeline
:core:storage           Room DB, encrypted file store
:feature:live           Live recording screen + sensor debug view
:feature:replay         Replay screen (map/top-down animation, graphs, event markers)
:feature:evidence       CameraX photos, plate OCR
:feature:statement      Voice capture, STT, claim extraction, verification UI
:feature:report         LLM summary, bilingual text, PDF export
:ai:stt                 SpeechToText interface + whisper.cpp impl + fake
:ai:llm                 LocalLlm interface + runtime impl + fake
testdata/               CSV traces (recorded + synthetic)
docs/                   models.md, demo-script.md, decisions.md
```
`:core:reconstruction` must have zero Android dependencies so it is fast to unit-test.

## Core data model
```kotlin
data class ImuSample(
    val tNanos: Long,
    val ax: Float, val ay: Float, val az: Float,          // m/s², device frame, RAW (includes gravity)
    val lax: Float, val lay: Float, val laz: Float,       // m/s², device frame, gravity removed
    val gx: Float, val gy: Float, val gz: Float,          // rad/s, device frame
    val qw: Float, val qx: Float, val qy: Float, val qz: Float // rotation vector quaternion
)
data class GpsSample(val tNanos: Long, val lat: Double, val lon: Double,
                     val speedMps: Float?, val bearingDeg: Float?, val accuracyM: Float)
```

Both acceleration triples are recorded, because they serve different rules and neither
substitutes for the other:
- `ax,ay,az` = `TYPE_ACCELEROMETER`. Free fall is `|a_raw| ≈ 0`, so **drop rejection
  needs raw** — it is invisible in linear acceleration.
- `lax,lay,laz` = `TYPE_LINEAR_ACCELERATION`. Used by the **detector** (horizontal peak)
  and by **reconstruction** (rotate to earth frame). If the device does not report the
  sensor, fall back to computing it as `raw - rotate(q, [0,0,g])` and note it in the
  trace header.

CSV trace format (header required):
`t_nanos,ax,ay,az,lax,lay,laz,gx,gy,gz,qw,qx,qy,qz,lat,lon,speed_mps,bearing_deg,gps_acc_m`
(GPS columns empty on rows without a fix.)

## Pipeline
1. **Recorder** — foreground service fills a 30 s ring buffer (IMU + GPS). Nothing persists
   unless a trigger fires. Also a manual "Save last 30 s" button.
2. **Detector** — v1 rules, v2 optional tiny classifier. Trigger when horizontal linear
   acceleration peak exceeds a threshold with a sharp jerk, followed by a speed drop or a
   large orientation change. Thresholds live in `DetectorConfig` with presets:
   `ROAD` (realistic) and `DEMO` (low, so an office-chair bump triggers). Save 20 s before + 10 s after.
3. **Reconstruction**
   - Rotate device-frame acceleration to earth frame using the rotation-vector quaternion.
   - Estimate vehicle forward axis: GPS bearing when speed > 10 km/h; otherwise the
     direction of the first sustained horizontal acceleration (demo: push forward first).
   - Fuse IMU with GPS speed (complementary or simple Kalman filter). Indoors with no GPS,
     use zero-velocity at the start of the window and IMU-only integration over short spans.
   - Output an `EventTimeline` (below). Mark every value with a confidence level.
4. **Replay** — animated top-down path, speed and g-force graphs, event markers, scrubber.
5. **Evidence** — photos with timestamps; plate OCR with user confirmation (never auto-trust).
6. **Statement check** — STT transcript → LLM extracts claims (fixed enum, JSON only) →
   Kotlin rules verify each against the timeline → `CONFIRMED`, `NOT_SUPPORTED`, `UNKNOWN`.
7. **Report** — LLM writes neutral prose from verified facts only; English + selected
   Indian language; PDF with replay snapshot, graphs, photos, disclaimer.

## EventTimeline JSON (contract between reconstruction, UI and LLM)
```json
{
  "incidentId": "inc_2026-10-10T14-03-22",
  "impactTimeMs": 0,
  "gpsAvailable": false,
  "impact": { "peakG": 2.1, "directionDeg": 172, "zone": "FRONT", "confidence": "MEDIUM" },
  "events": [
    { "tMs": -2400, "type": "HARD_BRAKE",  "peakG": 0.55, "confidence": "HIGH" },
    { "tMs": -900,  "type": "SWERVE_LEFT", "yawRateDps": 48, "confidence": "MEDIUM" },
    { "tMs": 0,     "type": "IMPACT",      "peakG": 2.1, "confidence": "HIGH" },
    { "tMs": 1200,  "type": "STOPPED",     "confidence": "HIGH" }
  ],
  "speedSeriesKmh": [ { "tMs": -5000, "v": 18.2 } ],
  "notes": ["No GPS fix; speed estimated from IMU over a short window."]
}
```
Event types enum: `HARD_BRAKE, HARD_ACCEL, SWERVE_LEFT, SWERVE_RIGHT, IMPACT, STOPPED, FALL_OVER`.
Impact zones: `FRONT, REAR, LEFT, RIGHT, UNKNOWN`.

Claim types enum (LLM extraction target): `BRAKED_BEFORE_IMPACT, WAS_STATIONARY,
SPEED_BELOW_X, SWERVED_LEFT, SWERVED_RIGHT, HIT_FROM_REAR, HIT_FROM_FRONT, HIT_FROM_SIDE, OTHER`.

## Coding rules
- Plan before coding any multi-file change; list files you will touch.
- Small, reviewable commits with conventional messages (`feat(sensors): ...`).
- No work on the main thread; sensor callbacks go to a dedicated `HandlerThread`.
- Every algorithm in `:core:reconstruction` ships with unit tests using `testdata/` traces.
- Keep AI behind interfaces with fake implementations so UI and tests run without models.
- Log with a `CR/` tag prefix (`CR/Detector`, `CR/Fusion`) for easy `adb logcat` filtering.
- UI copy must be neutral and plain; support English + Hindi + Tamil string resources.
- Do not add new dependencies without noting why in `docs/decisions.md`.

## Commands
```
./gradlew assembleDebug                 # build
./gradlew installDebug                  # install on connected phone (adb)
./gradlew test                          # JVM unit tests
./gradlew :core:reconstruction:test     # fast algorithm tests
adb logcat -s "CR/Detector" "CR/Fusion" # filtered logs
adb push model.bin /sdcard/Download/    # then import in app (see docs/models.md)
```

## Demo definition of done
- Airplane mode ON: detection, replay and report all work offline (About / Privacy screen says when data can leave).
- Phone strapped to a rolling chair: push, brake, swerve, bump a cushion → detector fires.
- Replay appears within ~5 s showing path, brake and swerve markers, impact direction.
- Teammate says "I braked before hitting it" → claim shown as CONFIRMED or NOT_SUPPORTED.
- One tap generates a bilingual PDF report.
