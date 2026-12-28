# TierRun

TierRun is an Android app that downloads GGUF language models from Hugging Face or a direct HTTPS link, plans how the model fits the phone's RAM, and runs a local chat with llama.cpp. Model weights stay on storage. Android loads the needed weight pages into RAM through memory mapping.

The app is built for Android 9 (API 28) and newer, with native code for `arm64-v8a` phones and `x86_64` emulators.

## What works

- Search Hugging Face for GGUF repositories, list single-file GGUF models, and download one at a time.
- Paste a direct HTTPS link to any `.gguf` file. Plain HTTP is refused.
- Resume partial downloads with HTTP Range requests. Progress runs in a foreground service with a notification.
- Read the GGUF header, metadata and tensor directory without loading weight data.
- Split tensors into an always-used hot core and cold expert weights for Mixture-of-Experts models.
- Build a RAM plan for the current phone, with a clear warning for how much RAM the model will use.
- Refuse to load when the context and working buffers cannot fit the safe RAM budget.
- Chat with streaming tokens, a Stop button, measured generation speed, and a low-memory guard that stops generation safely.
- Show the detected RAM, CPU, ABI and storage facts on the Device tab.

## What the RAM and storage tiers really do

This part is important, because it differs from the Strata desktop engine.

TierRun uses llama.cpp's memory map (`mmap`). The GGUF file stays on storage. When the engine reads a weight page, Android brings that page into RAM. Clean weight pages are file-backed, so the kernel can drop them when RAM gets tight and read them again later. The app never copies the whole model into RAM, and it never asks for `mlock`.

For a Mixture-of-Experts model, each token asks for only a few experts per layer. Expert weights that are not chosen are not read for that token. They stay on storage until a later token routes to them. This is the real "only the working part comes into RAM" behavior on Android.

For a dense model, every weight is used for every token. Storage streaming cannot skip layers. A large dense model can still run through `mmap`, but it will be slow and TierRun marks it as a tight plan.

Strata does more than `mmap`: its desktop engine targets specific MoE models, keeps an expert cache in GPU VRAM, pins all experts in system RAM, overlaps CPU and GPU work, and reads an n-gram table from SSD a step ahead. TierRun does not port that scheduler. Android phones have unified memory, no discrete VRAM pool, and no public API for the app to choose expert cache slots or issue an ahead-of-time expert prefetch. TierRun therefore tunes what llama.cpp and Android can safely control: context size, KV cache precision, thread count, batch size, lazy tensor reads, loading mode and the safe RAM budget.

TierRun does not promise a fixed speed. It reports the speed measured on the actual phone under each reply.

## How the planner works

All planner code is pure Kotlin in `app/src/main/java/com/tierrun/app/core/MemoryPlanner.kt`.

1. **Safe budget.** `reserve = max(384 MiB, 10% of total RAM, 1.25 × Android low-memory threshold)`, plus 128 MiB on low-RAM devices. `safe budget = min(available RAM, total RAM) - reserve`.
2. **Fixed RAM need.** `anonymous = KV cache + compute buffer estimate + 96 MiB app overhead`. This memory is not reclaimable like mapped file pages. If even the smallest context and `Q4_0` KV cache do not fit, the plan is **Blocked** and the Load button is disabled.
3. **Hot core and cold weights.** For MoE models, hot bytes are all non-expert tensors (attention, routers, shared experts, embeddings, output head, norms) plus header/metadata bytes. Cold bytes are tensors such as `blk.N.ffn_*_exps.weight`. For dense models, hot bytes equal the file size and cold bytes are zero.
4. **Context and KV precision.** The planner tries the requested context at `F16` KV, then `Q8_0`, then `Q4_0`, then lower context steps (`4096`, `2048`, `1024`, `512`, limited by the model's metadata and the chosen context cap).
5. **Plan levels.**
   - **Fits in safe RAM:** all weights, KV cache, buffers and app overhead fit.
   - **Streams from storage:** the hot core and fixed RAM need fit; some cold expert weights stay on storage and load on demand.
   - **Tight: hot core also streams:** fixed RAM need fits, but even the always-used core plus context is above the safe budget. File-backed weight pages will be reclaimed and read from storage. Loading is allowed with a strong warning and a "Load anyway" button.
   - **Blocked for safety:** fixed RAM need does not fit, Android reports low memory, or the ABI is unsupported.
6. **Threads.** TierRun reads the fast-core count (from CPU frequency files when available, otherwise half the cores) and caps threads by plan level and low-RAM status: up to 6 for a safe plan, 4 for streaming, 3 for tight or low-RAM.
7. **Load options.** Memory map on, `mlock` off, CPU only, one sequence, prompt RAM cache off. KV precision and on-demand tensor reads (`lazy-mode`) follow the plan.

The UI shows the result in the Plan dialog: planned RAM use, minimum working set, worst case if every file page is cached, KV bytes, compute buffers, tuned context, threads, batch sizes and warnings.

## How device detection works

- **RAM:** `ActivityManager.MemoryInfo` gives total RAM, available RAM, the low-memory threshold and the low-memory flag. `isLowRamDevice`, `memoryClass`, `largeMemoryClass` and the Java heap cap are also read.
- **CPU:** core count, ABI, SoC name, fast-core count from CPU frequency files (best effort), and ARM/x86 CPU feature flags from `/proc/cpuinfo` when readable.
- **Storage:** free and total space for app-specific external storage. The storage kind comes from `StorageManager` (internal or removable). The bus line is a best-effort guess from `/sys/block` names (`mmcblk`, `sd*`, `nvme*`).
- **What Android does not expose:** RAM generation and speed, exact UFS version, real random-read speed, and per-process memory limits for native mappings. TierRun does not invent those numbers.

## Downloads and storage

- Model files are stored in app-specific external storage at `Android/data/com.tierrun.app/files/Download/models`. No storage permission is needed. Uninstalling the app removes them.
- One download runs at a time. The foreground service keeps it alive while the app is in the background.
- Partial files are kept as `*.gguf.part` and resumed with an HTTP `Range` request. A cancel keeps the partial file so Resume can continue.
- Gated or private files are not supported. TierRun sends no Hugging Face token.
- Split GGUF files and vision projectors (`mmproj`) are not listed. Use a single-file text GGUF.
- Android 15 limits data-sync foreground services to about six hours. A download that runs longer must be resumed from the Downloads list.
- The app checks free space before and during a download and keeps a 64 MiB reserve.

## Build and test

Requirements: JDK 17 and Android SDK platform 35 with build-tools 35.0.0.

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK is signed with the local debug key. If a later CI build uses a different debug key, uninstall the old app before installing the new APK.

To run the optional test against a real GGUF file:

```bash
TIERRUN_REAL_GGUF=/path/to/model.gguf ./gradlew testDebugUnitTest --tests 'com.tierrun.app.core.RealGgufSmokeTest'
```

Without `TIERRUN_REAL_GGUF`, that test does nothing. The normal test run needs no model.

GitHub Actions builds, tests and uploads the debug APK on every push and pull request. See `.github/workflows/android.yml`.

## Verification status

Checked while building this project:

- `./gradlew testDebugUnitTest`: 16 tests pass. Fifteen cover the planner levels, budget math, KV quantization, context reduction, low-memory blocking, ABI blocking, thread caps, and a synthetic GGUF with MoE tensors. The sixteenth is the optional real-GGUF test, which also ran separately with the real model below.
- Real GGUF smoke test: `SmolLM2-135M-Instruct-Q4_K_M.gguf` parsed as 272 tensors, 30 layers, 3 KV heads, 64-wide keys, 8192 context, 103,668,480 hot bytes, 0 cold bytes, 1,785,664 header/metadata bytes. Byte totals match the file size.
- Same llama.cpp library and load settings (mmap, lazy on, CPU only, 2048 context, 256/128 batch) loaded the same model on desktop Linux and streamed a reply with both `Q8_0` and `Q4_0` KV cache. This checks the parameter combination, not Android speed.
- `./gradlew assembleDebug` succeeds. The APK is about 119 MB, includes `arm64-v8a` and `x86_64`, passes `zipalign -c -P 16 -v 4` for 16 KB pages, and has a valid APK Signature Scheme v2 signature.
- `./gradlew lintDebug` passes with 0 errors and 9 warnings (dependency update notices and advisory warnings).

Not checked here, because this workspace has no Android phone or KVM emulator:

- Installing and opening the APK on a device or emulator.
- On-device download, notification, resume, and foreground-service behavior.
- Native llama.cpp loading and chat on Android.
- Real tokens-per-second speed, thermal behavior, and memory guard behavior on a phone.
- A real Mixture-of-Experts GGUF. The MoE split is covered by a synthetic GGUF test only.

The first real test should be a small model such as a 0.5B Q4_K_M GGUF on the target phone. Check the Plan dialog, load, send a short message, and compare the reported speed and free RAM.

## Known limits

- CPU inference only. This build does not offload to a phone GPU or NPU.
- No fixed token speed and no guaranteed load on every device. A plan is a safety estimate, not a benchmark.
- The planner models the KV cache with the usual `2 × layers × KV heads × head width` formula. Architectures with MLA, recurrent state or unusual cache layouts will be estimated differently.
- Only single-file GGUF version 2 and 3 is supported. Version 1 and split files are refused or not listed.
- No checksum check on downloaded files. Download from sources you trust. A model is executable input for the native engine.
- The model directory is not selectable, so a removable SD card cannot be chosen from the UI.
- Context length is applied when a model loads. Changing the context cap or replacing the model requires a reload.
- The low-memory watchdog samples `ActivityManager.getMemoryInfo()` about once per second while generating. This is a safety guard, not a precise memory meter.

## Privacy and licenses

TierRun has no account, ads, analytics or telemetry. Model files and chats stay in app storage. Network access is used for Hugging Face search, file lists and model downloads.

TierRun uses:

- [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT), through [`net.ladenthin:llama-android:6.0.0`](https://github.com/bernardladenthin/java-llama.cpp) (MIT).
- AndroidX, Jetpack Compose, OkHttp and Kotlin coroutines under their own licenses.

Model files are not part of this repository and keep their own licenses. You are responsible for following the license of each model you download and use.
