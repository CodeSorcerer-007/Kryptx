# Building Kryptx — Reproducible Build Guide

This document specifies the exact instructions, toolchain requirements, and cross-compilation pipeline to build Kryptx from source reproducibly.

---

## 🛠️ Prerequisites

### 1. Java Development Kit (JDK)
- **Required:** OpenJDK 25 LTS. CI uses Eclipse Temurin 25.
- Set `JAVA_HOME` to your JDK 25 installation. In Android Studio, select the same JDK under **Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK**.
- From the repository root, check that both the Gradle launcher and daemon use JDK 25.
  ```bash
  export JAVA_HOME="/path/to/jdk-25"
  export PATH="$JAVA_HOME/bin:$PATH"
  ./gradlew --version
  ```

### 2. Android SDK & NDK
- **Android SDK Platform:** API level 36
- **Build Tools:** 36.0.0
- **Android NDK:** r26c (26.2.11394342) or higher
- Set environment variables:
  ```bash
  export ANDROID_HOME="/path/to/android/sdk"
  export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/26.2.11394342"
  ```

### 3. Rust Toolchain (for Native Crypto Engine)
The native cryptographic core (`kryptx_crypto`) is written in Rust and compiled into JNI shared libraries (`.so`) for all target ABIs.

- Install Rust (stable):
  ```bash
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
  rustup default stable
  ```
- Install Android cross-compilation targets:
  ```bash
  rustup target add aarch64-linux-android      # 64-bit ARM (ARMv8-A)
  rustup target add armv7-linux-androideabi     # 32-bit ARM (ARMv7-A)
  rustup target add x86_64-linux-android       # 64-bit x86_64 (Emulators/Chromebooks)
  rustup target add i686-linux-android         # 32-bit x86
  ```
- Install `cargo-ndk`:
  ```bash
  cargo install cargo-ndk
  ```

---

## 🦀 Building the Native Rust Engine (`kryptx_crypto`)

The native crate resides at `app/src/main/rust/kryptx_crypto`.

### Automated Single-Command Build via Gradle
You do **not** need to manually run `cargo-ndk`. Gradle automates the entire lifecycle:
```bash
./gradlew :app:buildRustEngine :app:verifyRustEngine16Kb
```
- **Auto-Bootstrapping**: If `cargo-ndk` is missing, Gradle automatically installs it via `cargo install cargo-ndk`.
- **Target Installation**: Missing rustup targets (`aarch64-linux-android`, `armv7-linux-androideabi`, `i686-linux-android`, `x86_64-linux-android`) are automatically installed.
- **16 KB Page-Size Enforcement**: Compiles with `-C link-arg=-Wl,-z,max-page-size=16384` for Android 15/16 compliance.
- **Pre-compiled Fallback**: On environments without a local Rust toolchain, verified 16 KB ELF binaries in `app/src/main/jniLibs` are verified by `:app:verifyRustEngine16Kb` during pre-build.

### Running Rust Tests & Clippy Directly
```bash
cd app/src/main/rust/kryptx_crypto
cargo test --verbose
cargo clippy -- -D warnings
```

---

## 🤖 Building the Android App & Multi-Module Architecture

Kryptx uses an air-gapped multi-module architecture:
- `:core:model`: Immutable domain models, vault payloads, activity events (zero dependencies).
- `:core:crypto`: Sovereign cryptography (Argon2id, AES-256-GCM, XChaCha20-Poly1305, PQC, UniFFI).
- `:core:database`: SQLCipher v4 encrypted persistence, HMAC search index, schema migrations.
- `:core:security`: Biometric auth (StrongBox TEE), clipboard sanitization, crash defense.
- `:app`: Material 3 Compose UI, navigation, viewmodels, design system.

### Running Unit Tests Across All Modules
```bash
# Windows
.\gradlew.bat testDebugUnitTest

# Linux / macOS
./gradlew testDebugUnitTest
```

### Running Automated Roborazzi Screenshot Regression (Headless CI)
```bash
# Record baseline screenshots
./gradlew :app:recordRoborazziDebug

# Verify screenshots against baseline
./gradlew :app:verifyRoborazziDebug
```

### Compiling Debug APK
```bash
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-universal-debug.apk
```

### Compiling Release APK & Bundle
```bash
./gradlew assembleRelease bundleRelease copyReleaseApk copyReleaseBundle
# Output: apk/Kryptx-v32-release.apk, apk/Kryptx-v32-release.aab
# Direct build outputs:
#   app/build/outputs/apk/release/*.apk
#   app/build/outputs/bundle/release/*.aab
```

---

## Verification

CI checks the source and merged debug manifests for Internet, network state and Wi-Fi state permissions. The merged file includes declarations from dependencies.

```bash
./gradlew :app:processDebugMainManifest
manifest=app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml
test -s "$manifest" && ! grep -E 'android[.]permission[.](INTERNET|ACCESS_NETWORK_STATE|ACCESS_WIFI_STATE)' "$manifest"
```

JaCoCo checks **70% instruction coverage for the app module**. The aggregate report includes all four core modules and is informational. The [current results](docs/TEST_COVERAGE.md) report `:app` at 71.52% (passing the 70% gate) and 66.57% combined across modules.

```bash
./gradlew testDebugUnitTest :app:jacocoTestReport :app:aggregatedCoverageReport
./gradlew :app:jacocoTestCoverageVerification
```
