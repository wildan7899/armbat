# AGENTS.md — Armbat Fork Development Guide

## Overview
Armbat runs unmodified 32-bit ARM (`armeabi-v7a` / `armeabi`) Android games on ARM64-only Android 12+ (`arm64-v8a`, API 31+) devices without root, repackaging, or a virtualized OS.

- **Upstream License:** Apache-2.0 (`LICENSE`, `NOTICE`). Preserve upstream architecture and licensing.
- **Primary Target:** POCO X6 Pro, Android 14, ARM64-only (`arm64-v8a`).
- **Priorities:** Compatibility, stability, low RAM usage, performance.

## Architecture
- **`app/`** — Kotlin/Jetpack Compose UI and container host (`dev.armbat`). Hosts guest Java code on platform ART via `GuestLauncher` / `GuestClassLoader`, manages EGL surface, `MotionEvent` pass-through, permissions, storage (`/sdcard/armbat/`), and `Silence` per-app bypasses.
- **`platform/`** — Custom `android.app.NativeActivity` compiled against `android.jar` and dexed separately (`guestplatform.dex`) so the guest classloader defines it under the platform name.
- **`runtime/`** — C++20 native container (`armbat_core`, `armbat_jni`, `guestsdk`):
  - `src/cpu/` — `GuestArena` (flat 4 GiB `PROT_NONE` reservation, lazy page commit, fastmem without pointer translation) and `A32Machine` (Dynarmic A32→ARM64 JIT wrapper, `kProcessorLimit = 256` exclusive monitor).
  - `src/bionic/` & `sysroot/` — Official Android 7.0 `armeabi-v7a` bionic userland (`linker`, `libc.so`, `libm.so`, `libdl.so`, `libstdc++.so`, `libc++.so`, `libcutils.so`, `libz.so`).
  - `src/kernel/` — Linux ARM EABI `SVC #0` syscall dispatch (`r7`), guest memory/mprotect/signals, module tracking, read window.
  - `src/loader/` — ELF32 loader (`DT_NEEDED`, `dlopen`/`dlsym`, ARM relocations, `DT_INIT_ARRAY`), APK native library extraction.
  - `src/hle/` — High-level emulation trampolines only where host platform cannot be reused: EGL/GLES2+, OpenSLES, `ANativeWindow`, `AAssetManager`, `liblog`, input, sensors, PVRTC, image enhancement/SMAA.
  - `src/jni/` — JNI bridge between host ART and guest A32 code.
  - `src/debug/` & `src/runtime/` — Crash handler, symbolizer, fault reports, Tracy profiler (`ARMBAT_TRACY`, enabled in Debug builds).
- **`tests/`** — Cross-compiled `arm64-v8a` device test binaries (`armbat-selftest`, `armbat-apk`, `read_window_test`, `native_lookup_test`, `gles_precision_test`).
- **`third_party/`** — Git submodules: `dynarmic` (pinned fork), `boost` (`Vita3K/ext-boost`), `tracy`.

## Toolchain & Environment (Verified)
- **JDK:** Temurin JDK 21 (`C:\Tools\Java\jdk-21.0.13.1+2`)
- **Android SDK:** `C:\Users\ACER\AppData\Local\Android\Sdk` (configured in `local.properties`)
- **NDK:** `29.0.13113456` (pinned in `app/build.gradle.kts`)
- **CMake:** `3.31.6` + Ninja (`<SDK>/cmake/3.31.6/bin/ninja.exe`)
- **Build Tools:** `36.0.0`, `compileSdk = 36`, `minSdk = 31`, `targetSdk = 36`
- **Guest Sysroot:** `runtime/sysroot/armeabi-v7a/` (pre-populated; script: `runtime/sysroot/tools/fetch-sysroot.ps1`)

## Build Commands

### Android APK (Gradle)
```powershell
# Debug APK (applicationIdSuffix ".debug", installs alongside release)
.\gradlew.bat :app:assembleDebug

# Release APK (unsigned unless ANDROID_KEYSTORE env vars are set)
.\gradlew.bat :app:assembleRelease

# Optional flags:
# -ParmbatDebuggable=true   (keep debuggable=true on debug build; off by default to avoid anti-tamper triggers)
# -ParmbatWerror=true       (treat warnings in armbat targets as errors)
```

### Native CLI & Device Tests (CMake Preset)
```powershell
$env:ANDROID_NDK_ROOT = "$env:ANDROID_HOME\ndk\29.0.13113456"
$env:ARMBAT_NINJA = "$env:ANDROID_HOME\cmake\3.31.6\bin\ninja.exe"
$cmake = "$env:ANDROID_HOME\cmake\3.31.6\bin\cmake.exe"

& $cmake --preset arm64
& $cmake --build --preset arm64
```
Outputs land in `build/arm64/tests/`.

## Testing Procedures
1. **Host JVM Unit Tests:**
   ```powershell
   .\gradlew.bat :app:testDebugUnitTest
   ```
2. **Device Native Self-Tests (via `adb` on ARM64 Android device):**
   Push binaries from `build/arm64/tests/` to `/data/local/tmp/` and execute via `adb shell`:
   - `armbat-selftest` — core runtime, CPU, loader, and syscall self-tests
   - `read_window_test`, `native_lookup_test`, `gles_precision_test` — focused subsystem tests
   - `armbat-apk <path-to.apk>` — headless ELF32/APK mapping verification
3. **Real-Device Smoke Testing (POCO X6 Pro, Android 14):**
   - Regression baseline: Winning Eleven 2012 (ARM32) must launch and run cleanly.
   - Collect `/sdcard/armbat/logs/` and `adb logcat` for any crash or ANR.

## Development Rules
- **Do not break upstream architecture or licensing.** Keep changes modular and minimal.
- **No `-O0` for native Debug builds:** `CMakeLists.txt` intentionally uses `-O2 -g` in Debug so the JIT and loader do not hang.
- **Debug APK `isDebuggable` is `false` by default** to avoid anti-tamper/anti-cheat triggers; only pass `-ParmbatDebuggable=true` when debugging the container itself.
- **Reuse installed SDK/NDK/CMake/sysroot.** Do not re-download dependencies unless versions change.
- **Investigate failures from logs and traces** (fault reports, `adb logcat`, ANR traces) rather than adding per-package hacks.
- **Never commit or push** without explicit instruction.
