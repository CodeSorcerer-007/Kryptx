<div align="center">

<img src="Logo.png" alt="Kryptx Logo" width="160" />

# Kryptx
### Simple. Human. Sovereign.
**An offline password manager for Android**

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.kryptx.app"><img src="https://img.shields.io/badge/Google_Play-Get_It_On-00E676?style=for-the-badge&logo=google-play&logoColor=white" alt="Get it on Google Play" /></a>
  <a href="https://github.com/CodeSorcerer-007/Kryptx/releases"><img src="https://img.shields.io/badge/GitHub-Download_APK-238636?style=for-the-badge&logo=github&logoColor=white" alt="Download APK" /></a>
  <a href="https://github.com/CodeSorcerer-007/Kryptx/actions/workflows/android-ci.yml"><img src="https://github.com/CodeSorcerer-007/Kryptx/actions/workflows/android-ci.yml/badge.svg" alt="CI Status" /></a>
  <br>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-16%20(API%2036)-00E676?style=for-the-badge&logo=android&logoColor=white" alt="Android 16" /></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.3.20-7C4DFF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" /></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-FF4081?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" /></a>
  <br>
  <a href="https://github.com/CodeSorcerer-007/Kryptx"><img src="https://img.shields.io/badge/Cryptography-ML--KEM--768%20%7C%20AES--256--GCM%20%7C%20Argon2id-00D4FF?style=for-the-badge&logo=shield&logoColor=white" alt="Post-Quantum Ready" /></a>
  <a href="https://github.com/CodeSorcerer-007/Kryptx"><img src="https://img.shields.io/badge/Network-No%20Internet%20permission-10B981?style=for-the-badge" alt="Zero Network" /></a>
  <a href="https://github.com/CodeSorcerer-007/Kryptx/releases"><img src="https://img.shields.io/badge/Version-2.5.2%20(Code%2032)-FFB300?style=for-the-badge" alt="Version 2.5.2 (Code 32)" /></a>
  <a href="https://github.com/CodeSorcerer-007/Kryptx"><img src="https://img.shields.io/badge/Tests-816%20JVM-00E676?style=for-the-badge&logo=android&logoColor=white" alt="816 JVM tests" /></a>
  <a href="https://github.com/CodeSorcerer-007/Kryptx"><img src="https://img.shields.io/badge/Coverage-71.77%25%20app-00D4FF?style=for-the-badge&logo=shield&logoColor=white" alt="71.77% app instruction coverage" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue?style=for-the-badge" alt="License" /></a>
</p>

Kryptx stores logins, passkeys, cards, notes and one-time codes on your device. You can use the vault without creating a cloud account. You control where exported files go and how to protect them.

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.kryptx.app">
    <img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="70" />
  </a>
</p>

<a href="brag-output/kryptx-showcase.gif">
  <img src="brag-output/kryptx-showcase.gif" alt="Kryptx App UI Showcase" width="100%" style="border-radius: 12px; box-shadow: 0 8px 30px rgba(0, 230, 118, 0.3);" />
</a>

<p align="center"><em>⚡ <b>Application UI Showcase:</b> Instant Biometric & Master PIN Vault Unlock, Category-Filtered Dashboard, Real-Time Password DNA & TOTP Authenticator, High-Entropy Generator, and Offline Security Audit</em></p>

</div>

---

## Before you store real passwords

1. Choose a master password you can keep safe. Biometrics are optional and can stop working after changes to your device or enrolled fingerprints.
2. Save an encrypted `.kryptx` backup in a location you control. Keep its passphrase separately. Test importing a backup with sample data before relying on it.
3. Treat CSV files as plaintext. A document provider you choose in Android’s file picker may sync exported files. A recovery PDF or a set of printed shares contains vault metadata and cannot replace your backup or reset a forgotten password.

## Security and privacy

| Area | How Kryptx handles it |
|---|---|
| Network access | The app omits the Android Internet permission. Breach checks run locally. Browsers, keyboards and document providers have their own permissions. |
| Storage | SQLCipher protects the database. Vault records and attachments are encrypted locally. |
| Unlock | The master password is used to derive a key to unwrap the vault key. Biometric unlock uses Android Keystore where supported. StrongBox availability varies by device. |
| Autofill | Kryptx checks domain boundaries before suggesting credentials. Check the destination and selected account before filling. |
| Session privacy | The app requests secure windows, locks the vault on inactivity and clears sensitive buffers where possible. A compromised device can still expose an unlocked vault. |
| Emergency wipe | Removing keys and files cannot guarantee physical erasure from flash storage or remove previously exported copies. |

See the [threat model](docs/THREAT_MODEL.md), [privacy policy](PRIVACY_POLICY.md) and [test results](docs/TEST_COVERAGE.md) for scope and limitations. The app module meets its 70% instruction coverage target at 71.77%.

## Implementation

The app uses Kotlin and Jetpack Compose with Material 3. Four core modules handle data models, cryptography, storage and security. The native Rust engine supports arm64-v8a, armeabi-v7a, x86 and x86_64. The [architecture guide](ARCHITECTURE.md) describes the boundaries between modules.

```mermaid
graph TD
    A[Master password] -->|Key derivation| B[Wrapping key]
    B -->|Unwrap| C[Vault key in memory]
    D[Biometric authentication] --> E[Android Keystore]
    E -->|Unwrap when enabled| C
    C --> F[Encrypted vault records]
    C --> G[Encrypted attachments]
```

---

## ✨ Features That Make Life Simpler

### 🔑 1. Everyday Vault Items
Organize your life into clean, dedicated categories:
*   **Logins & Web Accounts**: URL, username/email, password, TOTP secret, and password history.
*   **Credit & Debit Cards**: Cardholder name, number (Luhn verified), expiry, CVV, and PIN.
*   **Secure Notes**: Confidential thoughts, contracts, and sensitive documentation.
*   **Wi-Fi Networks**: SSID, security type (WPA2/WPA3), password, and offline QR sharing.
*   **API Keys & Passkeys**: Sovereign developer keys and FIDO2 credentials.
*   **Encrypted Attachments**: Photos, PDFs, ID cards, and key files encrypted directly with AES-256-GCM.

### ⚡ 2. Autofill

Enable Kryptx in Android settings to fill credentials in supported apps and browsers. When the vault is locked, authenticate before filling. Saving a password updates an existing login only when a single account matches the username and domain.

### ⏱️ 3. One-time passwords and clipboard

Scan a TOTP QR code with the camera or select an image. Kryptx can copy codes and passwords, mark sensitive clipboard content on supported Android versions and schedule clipboard clearing. Other apps may read copied content before it expires.

### 🛡️ 4. Password health

Review weak or reused passwords and check passwords against the bundled offline filter. A local filter has limited coverage and can return false positives.

### 🚨 5. Emergency protection

A duress PIN can open a separate decoy vault. The optional emergency wipe removes local data. Review these settings carefully and keep a verified backup.

### 📦 6. Backups and transfers

Use the encrypted backup for restores and the HTML companion for offline viewing. Kryptx also supports signed archives, animated QR transfers and imports from supported CSV and JSON formats. Check the result after an import because third-party formats may omit fields.

---

## 📲 Installation & Downloads

[Google Play](https://play.google.com/store/apps/details?id=com.kryptx.app) · [GitHub Releases](https://github.com/CodeSorcerer-007/Kryptx/releases)

---

## 🛠️ Building & Running Locally

### Prerequisites
* **Android Studio**: Use a version that supports Android Gradle Plugin 9.0.1 and JDK 25.
* **Java Development Kit (JDK)**: OpenJDK 25 LTS for all Gradle modules. See the [JDK setup instructions](BUILD.md).
* **Android SDK**: Platform 36 (Android 16), Build-Tools 36.0.0
* **Gradle**: 9.1.0 (managed via `./gradlew`)

### Run Tests & Verification
```bash
# Run JVM tests across all modules
./gradlew testDebugUnitTest

# Run Android Lint static security analysis
./gradlew :app:lintDebug
```

### Build Debug APK
```bash
./gradlew assembleDebug
```
* **Output Path**: `app/build/outputs/apk/debug/app-universal-debug.apk`

### Build Production Android App Bundle (.aab) & Release APK
Configure release signing before running these commands.
```bash
./gradlew bundleRelease copyReleaseBundle
./gradlew assembleRelease copyReleaseApk
```
* **Output Bundle**: `app/build/outputs/bundle/release/app-release.aab` (mirrored to `apk/Kryptx-v32-release.aab`)
* **Output APK**: `app/build/outputs/apk/release/*universal*.apk` (mirrored to `apk/Kryptx-v32-release.apk`)
* **ProGuard/R8 Mapping**: `app/build/outputs/mapping/release/mapping.txt`

---

## Release checks

The minimum Android version is 8.0 (API 26) and the target is Android 16 (API 36). Review [build checks](BUILD.md), [coverage results](docs/TEST_COVERAGE.md) and [device testing](TESTING.md) before a release.

---

## 📚 Architecture & Engineering Documentation

- **[ARCHITECTURE.md](ARCHITECTURE.md)**: End-to-end system architecture, Mermaid diagrams, delegate hierarchy, and cryptographic boundary definitions.
- **[BUILD.md](BUILD.md)**: Step-by-step reproducible build guide, NDK targets, Rust JNI cross-compilation pipeline, and verification gates.
- **[ADR-007: Crash Defense & Anti-Forensics](docs/adr/007-crash-defense-architecture.md)**: Graceful process recovery pattern, sealed exception classification, and volatile memory wipe strategy.
- **[ADR-008: Incremental Multi-Module Architecture](docs/adr/008-incremental-multi-module-architecture.md)**: Package boundary encapsulation and monolithic-to-modular migration thresholds.
- **[ADR-009: Biometric ECDH Key Agreement](docs/adr/009-biometric-ecdh-migration.md)**: StrongBox P-256 ECDH forward key agreement and migration strategy from RSA-2048.
- **[ADR-010: Flash Storage Overwrite Boundaries](docs/adr/010-flash-storage-overwrite-boundaries.md)**: Physical wear leveling limitations and dual-layer defense (AES/SQLCipher + volatile RAM zeroization).
- **[Architecture Decision Records (ADRs)](docs/adr/README.md)**: Complete index of 10 architectural decisions with status, scope, and trade-off matrices.
- **[Accessibility & WCAG 2.1 Guide](docs/ACCESSIBILITY.md)**: TalkBack, contrast and touch target checks.
- **[Cryptographic Whitepaper](docs/CRYPTOGRAPHIC_WHITEPAPER.md)**: Mathematical foundations, key encapsulation mechanisms, and entropy harvesting models.
- **[Threat Model](docs/THREAT_MODEL.md)**: Formal adversarial model, threat vectors, and mitigation matrices.
- **[Multi-Module Architecture Guide](core/README.md)**: Module graph, Rust UniFFI pipeline sequence, and boundary isolation rules.
- **[Design System Catalog](app/src/main/java/com/kryptx/app/core/designsystem/README.md)**: Token specifications, typography, full-palette Material 3 color animations, and the interactive Compose component catalog (`KryptxComponentCatalog`).

---

## 🔒 Verifying Release Builds & SLSA Provenance

When a release provides a checksum and provenance file, download both with the APK and adjust the filenames for the version you downloaded.

```bash
# 1. Verify SHA-256 Checksum
sha256sum -c apk/Kryptx-v32-release.apk.sha256

# 2. Verify SLSA Build Provenance using slsa-verifier
# (The .intoto.jsonl provenance attestation is downloaded alongside the APK from GitHub Releases)
slsa-verifier verify-artifact apk/Kryptx-v32-release.apk \
  --provenance-path Kryptx-v32-release.apk.intoto.jsonl \
  --source-uri github.com/CodeSorcerer-007/Kryptx
```

---

## 📄 Open Source License

```text
Copyright 2026 Kryptx Contributors

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```
