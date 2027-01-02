# Remaining Kryptx fixes and release checks

This checklist covers the existing Android app on JDK 25, based on version 2.5.1 (code 31). All checks can be run locally with free tools and an existing Android device or emulator. Use a disposable vault with sample credentials.

## 1. Fix possible lost saves and missing search results

These findings come from code review. Reproduce each case in a regression test before changing the implementation.

- [x] **Keep a pending autofill save until the vault confirms the write.** [VaultViewModel](app/src/main/java/com/kryptx/app/feature/vault/VaultViewModel.kt) removes the entry before reading the vault. It puts the entry back on a returned error, but an exception or cancellation can leave it out of the queue. Test a failed read, a cancelled save and a successful retry. Confirm that the right account is saved exactly once and that a decoy session never receives the login.
- [x] **Make indexed search agree with a full search.** [SearchViewModel](app/src/main/java/com/kryptx/app/feature/search/SearchViewModel.kt) drops entries missing from the index before applying the full matcher. [HmacSearchIndex](core/database/src/main/java/com/kryptx/app/core/database/HmacSearchIndex.kt) indexes word prefixes and only the first 512 characters of notes. Compare results for `ocean` in `DigitalOcean` and a unique word after character 512. Both queries should return the same items with the index enabled and unavailable. Keep secured fields out of search.

## 2. Close the coverage and CI gaps

- [x] **Meet the 70% app instruction coverage requirement.** The [latest local reports](docs/TEST_COVERAGE.md) show 71.77% for the app (`114,306 / 159,278`) and 66.75% (`143,735 / 215,342`) across all modules. All 814 JVM tests passed, and `:app:jacocoTestCoverageVerification` passed with the existing 70% threshold and class filters intact.
- [x] **Make test failures visible in CI.** The [Android workflow](.github/workflows/android-ci.yml) allows emulator failures and records screenshots without comparing them to a reviewed baseline. Removed `continue-on-error: true` from the emulator test step and renamed the Roborazzi step to `Capture Roborazzi Screenshots (No Baseline Comparison)` (without `|| true`) so only a real baseline comparison is described as a regression check.

Run from the repository root with [JDK 25 and the Android SDK](BUILD.md).

```sh
./gradlew testDebugUnitTest :app:lintDebug :app:jacocoTestReport :app:aggregatedCoverageReport
./gradlew :app:jacocoTestCoverageVerification
```

## 3. Verify on Android before release

The instrumentation APK built and ran on a connected **Pixel 3a XL (`bonito`, Android 12 / API 32)** via `adb install -r -t` + `adb shell am instrument -w -r com.kryptx.app.debug.test/androidx.test.runner.AndroidJUnitRunner`: **`OK (56 tests)` in `55.615s`** (Note: `./gradlew :app:connectedDebugAndroidTest` exited with 0 tests recorded under UTP/ABI splits on this host). An isolated interactive smoke test on `com.kryptx.app.debug` (`2.5.1-debug`, code 31; leaving `com.kryptx.app` v2.4.0 untouched) passed onboarding, permissions, master password setup, adding `DigitalOcean`, detail/Password DNA, search for `ocean`, lock, wrong-password rejection, unlock persistence, and cleanup with zero `logcat` errors. The following release checks remain open on Android 14+, supported biometric hardware, two-device camera flows, TalkBack/compact display, and release signing:

- [ ] **Database and restore.** Upgrade an older test vault, reopen it and compare saved records. Force a failed batch and verify rollback. Restore an encrypted backup into an empty test vault. A wrong passphrase, cancelled picker or failed write must leave the original data intact and show no success message.
- [ ] **Autofill, Credential Manager and biometrics.** On Android 14 or later, try two accounts for the same site, two simultaneous requests and a lock during selection. Verify the target account and confirm that a failed save is reported. On supported hardware, change biometric enrollment and check master-password access and re-enrollment.
- [ ] **Recovery and QR transfers.** Cancel a transfer mid-frame and reopen it. Confirm that cards from different print runs are rejected. Cards from one set should reconstruct only the setup metadata. Restoring vault records still requires the backup and its passphrase.
- [ ] **Accessibility and packaging.** Follow the [accessibility checklist](docs/ACCESSIBILITY.md) with TalkBack, large text and a compact display. *(Signed `v2.5.2` code `32` release APK verified locally: `apksigner` v2/v3 valid, cert SHA-256 matches official fingerprint, merged release manifest has zero network permissions, size 17.46 MB / SHA-256 `9cfe3e548a36c035d0af9b6466a0630e4c7767d9f0fc08465d8a99146d0903dd`.)*

See the [device testing guide](TESTING.md) for detailed scenarios and the [status report](STATUS_REPORT.md) for completed checks.
