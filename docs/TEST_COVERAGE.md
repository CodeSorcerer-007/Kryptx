# Kryptx test coverage

The working tree based on version 2.5.2 (code 32) contains 816 JVM tests across the Android app and four libraries. Counts come from the JUnit XML files for a full `testDebugUnitTest` run. The app count includes shared Compose scenarios, local Robolectric UI/service/activity tests, and onboarding/export checks. Rust, connected Android and screenshot runs are separate.

| Module | JVM tests | Examples |
|---|---:|---|
| `:app` | 305 | View models, Compose UI screens/dialogs, autofill/credential services & activities, backup handling, onboarding |
| `:core:crypto` | 280 | Encryption round trips, TOTP and generators |
| `:core:database` | 71 | Repository behavior, search, indexing, and duress storage isolation |
| `:core:model` | 13 | Vault models and queries |
| `:core:security` | 147 | Session, pending autofill queue and device security logic |
| **Total** | **816** | |

## Instruction coverage

| JaCoCo debug report | Measured | Required |
|---|---:|---|
| App | 71.52% | 70% |
| App and core libraries combined | 66.57% | Informational |

**The app coverage check passes** (`113,943 / 159,325` instructions covered in `:app`; `143,898 / 216,151` combined). Test counts describe the number of cases run. Instruction coverage measures how much compiled code those tests exercise. The app report and threshold use the same class files and execution data. The test agent includes classes loaded through Robolectric’s sandbox so local UI tests count toward coverage. The aggregate report includes execution data from each core library. Both reports use the unchanged 70% threshold and filters in [app/build.gradle.kts](../app/build.gradle.kts).

## Reproduce the results

Use JDK 25 and the Android SDK listed in [BUILD.md](../BUILD.md). From the repository root, run the full suite before comparing counts. A filtered run replaces the XML results in that module.

```sh
./gradlew testDebugUnitTest :app:jacocoTestReport :app:aggregatedCoverageReport
./gradlew :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:jacocoTestCoverageVerification
```

The final command verifies the 70% app instruction coverage gate. Open the HTML reports to inspect uncovered code.

| Report | Local path |
|---|---|
| Module tests | `<module>/build/reports/tests/testDebugUnitTest/index.html` |
| App coverage | `app/build/reports/jacoco/jacocoTestReport/html/index.html` |
| Aggregate coverage | `app/build/reports/jacoco/aggregatedReport/html/index.html` |
| Android lint | `app/build/reports/lint-results-debug.html` |

CI uploads both coverage reports in the `coverage-report` artifact. The count check reads each module’s XML and fails on missing reports, failures, errors, skips or a changed total. Run the same checks with PowerShell 7.

```powershell
./scripts/verify-test-counts.ps1
./scripts/validate-documentation.ps1
```

When the suite changes, check the per-module totals before updating this table, the README badge and the expected counts in both scripts. Keep past release counts in the changelog.

## Other verification

```sh
(cd app/src/main/rust/kryptx_crypto && cargo test --locked)
./gradlew :app:connectedDebugAndroidTest
```

The second command needs a booted emulator or Android device. It exercises Android APIs including SQLCipher migrations, Keystore and the autofill service. Building its APK only checks compilation and packaging. The [device testing guide](../TESTING.md) covers enrollment changes, account selection, interrupted transfers, screen readers and real document providers. Use disposable test credentials and isolated vaults for those checks.
