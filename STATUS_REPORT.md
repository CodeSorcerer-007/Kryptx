# Kryptx verification status

Kryptx 2.5.2 (code 32) uses JDK 25. This report describes local checks on the working tree and connected Pixel 3a XL (Android 12, API 32). It does not certify items requiring Android 14+, biometric re-enrollment, two-device camera flows, or manual accessibility audits.

| Check | Result |
|---|---|
| JVM suite | 814 passed across all five modules (0 failures/errors/skips). See [counts and reports](docs/TEST_COVERAGE.md). |
| Android lint | Passed on the debug variant. |
| Debug & release packages | Built universal/ABI debug APKs, instrumentation APK, and signed release APK (`v2.5.2`, code 32, 17.46 MB, `apksigner` v2/v3 verified matching official SHA-256 cert fingerprint, SHA-256 `9cfe3e548a36c035d0af9b6466a0630e4c7767d9f0fc08465d8a99146d0903dd`). |
| Network permissions | Source manifest and merged `v2.5.2` release APK omit Internet, network state, and Wi-Fi state permissions. |
| App coverage | **71.77%** (`114,306 / 159,278` instructions) — passes the 70% threshold (`66.75%` combined). |
| Connected Android tests | `56/56` passed on Pixel 3a XL (`bonito`, Android 12 / API 32) via `adb shell am instrument` (`55.615s`). Interactive smoke test passed with zero `logcat` errors. |

## Remaining release checks

See [remaining fixes](REMAINING_FIXES.md) for the prioritized checklist and steps to reproduce open issues.

- Exercise upgrade, restore, cancellation and rollback on an isolated device with sample data.
- Check biometric enrollment changes, hardware-backed key availability and autofill with multiple accounts in real apps and browsers.
- Test compact layouts, font scaling, contrast and TalkBack against the [accessibility checklist](docs/ACCESSIBILITY.md).
- Verify release signing and the distribution package separately from debug builds.

Local tests cannot establish complete security, independent audit results or accessibility conformance. See [BUILD.md](BUILD.md), [TESTING.md](TESTING.md) and the [threat model](docs/THREAT_MODEL.md).
