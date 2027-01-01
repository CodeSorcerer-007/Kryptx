# Kryptx verification status

Kryptx 2.5.1 (code 31) uses JDK 25. This report describes local checks on the working tree. It does not certify a published release.

| Check | Result |
|---|---|
| JVM suite | Passed across all five modules. See [counts and reports](docs/TEST_COVERAGE.md). |
| Rust library | Four tests passed with the locked dependencies. |
| Android lint | No issues found on the debug variant. |
| Debug packages | Built the universal APK, four ABI-specific APKs and the instrumentation APK. |
| Network permissions | The debug package omits Internet, network state and Wi-Fi state permissions. |
| App coverage | **Below the 70% instruction threshold.** The verification task fails. |
| Connected Android tests | The software emulator lost its package service before installation. Device execution remains unverified. |

## Remaining release checks

See [remaining fixes](REMAINING_FIXES.md) for the prioritized checklist and steps to reproduce open issues.

- Exercise upgrade, restore, cancellation and rollback on an isolated device with sample data.
- Check biometric enrollment changes, hardware-backed key availability and autofill with multiple accounts in real apps and browsers.
- Test compact layouts, font scaling, contrast and TalkBack against the [accessibility checklist](docs/ACCESSIBILITY.md).
- Verify release signing and the distribution package separately from debug builds.

Local tests cannot establish complete security, independent audit results or accessibility conformance. See [BUILD.md](BUILD.md), [TESTING.md](TESTING.md) and the [threat model](docs/THREAT_MODEL.md).
