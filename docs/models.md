# On-device models

Model files are never committed to git (`*.litertlm` is in `.gitignore`) and the app
never downloads them — it has no INTERNET permission (DESIGN.md constraint #1). They
are copied onto the phone once, with `adb`, into the app's own storage. With no model
installed the app says so, and everything that depends on one degrades honestly:
claim extraction reports that it could not run, and the report uses its standard
wording.

## Language model (claim extraction, report prose)

**Runtime:** LiteRT-LM `com.google.ai.edge.litertlm:litertlm-android:0.16.1`.
See `docs/decisions.md` for the choice and the Kotlin compatibility note.

**Model:** Gemma 3 1B instruction-tuned, from
[litert-community/Gemma3-1B-IT](https://huggingface.co/litert-community/Gemma3-1B-IT).
The repository is **gated**: sign in to Hugging Face and accept the Gemma licence on
that page before the files will download.

| File | Size | Runs on | Put it on |
|---|---|---|---|
| `gemma3-1b-it-int4.litertlm` | 584 MB | GPU, falling back to CPU | every phone |
| `Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm` | 694 MB | **NPU** of the Snapdragon 8 Elite Gen 5 only | iQOO 15 |

An NPU model is compiled for one exact chip. The file name carries it (`sm8850`), and
the app only tries the NPU when the name matches `Build.SOC_MODEL`. On any other phone
the file is ignored. Check the chip with:

```
adb shell getprop ro.soc.model      # iQOO 15: SM8850
```

**Test model while waiting for Gemma access:** `qwen3_0_6b_mixed_int4.litertlm` (498 MB,
Apache 2.0, ungated) from
[litert-community/Qwen3-0.6B](https://huggingface.co/litert-community/Qwen3-0.6B).
Good enough to prove the runtime works on a phone; Gemma is what the demo uses.

### Installing

No root, no `run-as`. The app looks in its own external files folder, which `adb` can
write to directly:

```
adb shell mkdir -p /sdcard/Android/data/com.crashreplay.app/files/models
adb push gemma3-1b-it-int4.litertlm /sdcard/Android/data/com.crashreplay.app/files/models/
# iQOO 15 only:
adb push Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm /sdcard/Android/data/com.crashreplay.app/files/models/
```

Git Bash on Windows rewrites `/sdcard/...` into a Windows path. Run
`export MSYS_NO_PATHCONV=1` first (see `docs/decisions.md`, adb section).

The folder is private to the app on Android 11+ and is deleted when the app is
uninstalled.

### Which accelerator it uses

The app tries, in order: the chip's own NPU model on the **NPU**, then the general
model on the **GPU**, then on the **CPU**. It reports the one that *actually loaded*.
`adb logcat -s CR/Llm` shows every attempt and why any failed.

### NPU — not yet working, and why

The NPU also needs Qualcomm's runtime libraries (`libQnnHtp.so` and friends), which
LiteRT-LM does not ship. They come from the QAIRT SDK or the
`com.qualcomm.qti:qnn-runtime` Maven package. This can only be tested on a Snapdragon
phone; the development phone is an Exynos Samsung. Until it is done and measured on
the iQOO 15, the app runs Gemma on the GPU and says so.

## Speech to text

**Runtime:** whisper.cpp **v1.9.4**, compiled from the `third_party/whisper.cpp` git
submodule (pinned to that tag) into `libcrwhisper.so` by
`ai/stt/src/main/cpp/CMakeLists.txt`. CPU only, arm64, ARMv8.2 with fp16 and
dot-product. Needs NDK `27.0.12077973` and CMake `3.22.1` in the Android SDK. After a
fresh clone run `git submodule update --init --depth 1`.

**Model:** `ggml-base-q5_1.bin` (60 MB, MIT, ungated) from
[ggerganov/whisper.cpp](https://huggingface.co/ggerganov/whisper.cpp). Multilingual,
so it can hear Hindi and Tamil too; the app asks for English by default because the
claim extractor reads English.

```
adb push ggml-base-q5_1.bin /sdcard/Android/data/com.crashreplay.app/files/models/
```

The app picks any `ggml-*.bin` in that folder. Audio is recorded at 16 kHz mono, held
in memory only while it is transcribed, and never written to disk; the transcript is
what the rider confirms and what becomes evidence. `adb logcat -s CR/Stt CR/Whisper`
shows load time, transcription time and the CPU features in use.
