# Kryptx Privacy Policy

**Effective date:** October 5, 2026  
**Last updated:** October 5, 2026

---

## Summary

Kryptx stores credentials locally on your Android device.

- **We collect nothing.** No account is required. No telemetry or analytics exist. You can choose to share credentials through autofill, the clipboard, optical transfer or a file export.
- **We cannot access your vault.** Your data is encrypted with keys derived from your master password, which never leaves your device.
- **Zero network access.** The application does not declare or use the `android.permission.INTERNET` permission.
- **We do not use analytics, crash reporting, or advertising SDKs.**

---

## 1. Information We Collect

**None.** The developers receive no vault contents, usage analytics or telemetry from the app.

Vault records are stored locally in an encrypted SQLCipher database. Attachments are encrypted separately. A file you export is stored at the destination you select.

---

## 2. Zero-Network Architecture

The Android manifest omits `android.permission.INTERNET`.

* **No Server Connections:** Kryptx does not connect to a server. Other apps you choose, including browsers and document providers, may have network access.
* **Offline Breach Checking:** Password breach assessment is performed 100% locally on-device using a pre-compiled Bloom filter and offline entropy scoring.
* **No Telemetry or Analytics:** No crash reports, tracking IDs, or diagnostic packets are generated or sent. In-memory crash diagnostics in `CrashDefense` are sanitized and never persisted to disk or transmitted over the wire.

---

## 3. Permissions Used

The manifest declares these permissions or restricts access to services using them.

| Permission | Purpose |
|---|---|
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | Optional biometric authentication on compatible devices. |
| `VIBRATE` | Haptic feedback. |
| `READ_EXTERNAL_STORAGE` | Reading selected files on Android 12L and earlier. |
| `POST_NOTIFICATIONS` | Local clipboard notifications on Android 13 and later. |
| `BIND_CREDENTIAL_PROVIDER_SERVICE` | Restricts binding to the Android Credential Manager service. |
| `CAMERA` | Real-time optical QR code scanning for TOTP two-factor setup. Decoded in volatile RAM only; no photos or video are saved to disk. |
| `BIND_AUTOFILL_SERVICE` | Enables system-level credential autofill directly into apps and browsers when authenticated. |
| `BIND_QUICK_SETTINGS_TILE` | Provides the optional Quick Settings tile to instantly lock the vault from the notification shade. |

---

## 4. Local Encrypted Backup & Transfers

You choose when to export or transfer data. A document provider may sync the files you save through it.
* **`.kryptx` Encrypted Archives:** Protected with Argon2id and AES-256-GCM.
* **Self-Contained HTML Companion:** Decrypted locally in a compatible browser using WebCrypto.
* **CSV exports contain plaintext credentials.** Anyone with access to the file may read them.
* **Recovery PDFs and cards** contain vault setup metadata. Store them securely.
* **Animated QR transfers** show encrypted backup data on screen for another device to scan. Kryptx operates without a relay server.

---

## 5. Android Backup

`android:allowBackup="false"` is set in the app manifest. This prevents the encrypted vault database from being included in Android's ADB backup or Google Cloud Backup, even if your device is backed up to Google.

---

## 6. Data Security & Cryptographic Hygiene

- The app encrypts vault records before saving them. A key derived from the master password protects the vault key.
- Kryptx clears sensitive buffers after use where possible. The Android runtime and other apps may retain copies of data such as clipboard text.
- Screenshot protection uses Android’s `FLAG_SECURE` when enabled.
- Biometric key protection uses Android Keystore. Hardware support varies by device.

---

## 7. Children's Privacy

Kryptx does not knowingly collect any data from any users, including children under 13.

---

## 8. Changes to This Policy

If this policy changes materially, the updated policy will be published in the app repository and the effective date above will be updated. Because we collect no data, no retroactive action on previously collected data is possible.

---

## 9. Contact

For questions about this privacy policy, open an issue at:  
https://github.com/CodeSorcerer-007/Kryptx/issues

---

## Play Store Data Safety Declaration

**Google Play Store Listing:** [https://play.google.com/store/apps/details?id=com.kryptx.app](https://play.google.com/store/apps/details?id=com.kryptx.app)  
**Application ID:** `com.kryptx.app`

For the Google Play Data Safety declaration:

| Question | Answer |
|---|---|
| Does the app collect or share user data? | The developer collects no user data. Users control exports and autofill. |
| Is the data encrypted in transit? | The app does not make network transfers. Optical transfers use encrypted backups. |
| Can users request data deletion? | **Yes** — Settings → Reset Vault (immediately deletes database and zeroes cryptographic keys) |
| Does the app follow Google's Families Policy? | Not applicable (no child-directed content) |
