# Remaining Kryptx fixes and release checks

This checklist covers the existing Android app on JDK 25, based on version 2.5.1 (code 31). All checks can be run locally with free tools and an existing Android device or emulator. Use a disposable vault with sample credentials.

## 1. Fix possible lost saves and missing search results

These findings come from code review. Reproduce each case in a regression test before changing the implementation.

- [ ] **Keep a pending autofill save until the vault confirms the write.** [VaultViewModel](app/src/main/java/com/kryptx/app/feature/vault/VaultViewModel.kt) removes the entry before reading the vault. It puts the entry back on a returned error, but an exception or cancellation can leave it out of the queue. Test a failed read, a cancelled save and a successful retry. Confirm that the right account is saved exactly once and that a decoy session never receives the login.
- [ ] **Make indexed search agree with a full search.** [SearchViewModel](app/src/main/java/com/kryptx/app/feature/search/SearchViewModel.kt) drops entries missing from the index before applying the full matcher. [HmacSearchIndex](core/database/src/main/java/com/kryptx/app/core/database/HmacSearchIndex.kt) indexes word prefixes and only the first 512 characters of notes. Compare results for `ocean` in `DigitalOcean` and a unique word after character 512. Both queries should return the same items with the index enabled and unavailable. Keep secured fields out of search.

## 2. Close the coverage and CI gaps

- [ ] **Meet the 70% app instruction coverage requirement.** The [latest local reports](docs/TEST_COVERAGE.md) show 24.86% for the app and 31.53% across all modules. All 756 JVM tests passed, but the app coverage task failed. Start with vault details and settings dialogs, which recorded no covered instructions. Then test credential saves, locking during autofill, and interrupted imports. Keep the existing threshold and class filters intact.
- [ ] **Make test failures visible in CI.** The [Android workflow](.github/workflows/android-ci.yml) allows emulator failures and records screenshots without comparing them to a reviewed baseline. Run connected checks locally while the coverage job blocks the emulator job. Verify that a failing device test is reported as a failure and that only a real screenshot comparison is described as a regression check.

Run from the repository root with [JDK 25 and the Android SDK](BUILD.md).

```sh
./gradlew testDebugUnitTest :app:lintDebug :app:jacocoTestReport :app:aggregatedCoverageReport
./gradlew :app:jacocoTestCoverageVerification
```

## 3. Verify on Android before release

The instrumentation APK built successfully. The software emulator lost its package service during installation, so the following checks remain open. Run `./gradlew :app:connectedDebugAndroidTest` on a booted device and record the device model, Android version and results.

- [ ] **Database and restore.** Upgrade an older test vault, reopen it and compare saved records. Force a failed batch and verify rollback. Restore an encrypted backup into an empty test vault. A wrong passphrase, cancelled picker or failed write must leave the original data intact and show no success message.
- [ ] **Autofill, Credential Manager and biometrics.** On Android 14 or later, try two accounts for the same site, two simultaneous requests and a lock during selection. Verify the target account and confirm that a failed save is reported. On supported hardware, change biometric enrollment and check master-password access and re-enrollment.
- [ ] **Recovery and QR transfers.** Cancel a transfer mid-frame and reopen it. Confirm that cards from different print runs are rejected. Cards from one set should reconstruct only the setup metadata. Restoring vault records still requires the backup and its passphrase.
- [ ] **Accessibility and packaging.** Follow the [accessibility checklist](docs/ACCESSIBILITY.md) with TalkBack, large text and a compact display. Check the release package's signature and merged permissions separately. Local signature and permission checks covered the five debug APKs.

See the [device testing guide](TESTING.md) for detailed scenarios and the [status report](STATUS_REPORT.md) for completed checks.
