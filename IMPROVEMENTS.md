# Kryptx maintenance notes

These changes repair existing workflows. [Verification status](STATUS_REPORT.md) separates checks run locally from remaining device tests.

## Backups and recovery

- The document saver reports success only after writing, flushing and closing the selected file. Cancelled and failed saves discard temporary data.
- The importer rejects truncated CSV, invalid UTF-8 and malformed encrypted envelopes. It preserves whitespace in secrets and restores favorite flags from supported exports.
- Emergency PDFs are written directly to the selected destination. The instructions explain what the recovery metadata contains and why the user still needs a backup and passphrase. Each set of cards has its own identifier.

## Autofill and sessions

- Login detection checks both the Android input class and variation. Passwords go to identified password fields.
- An update requires one exact domain and username match. Ambiguous forms cannot silently replace an account.
- Concurrent launches cannot claim the same one-time token. Requests have distinct pending intents and a validated activity can survive configuration changes.
- Closing the encrypted database clears cached vault items, trash and the search key.

## Data integrity and search

- Batch writes abort the transaction if a row fails. Migration tests reopen a version 2 fixture and check the upgraded schema and saved record.
- Replacing an item removes its old prefixes. Deleted items leave the index. In-memory updates edit only the relevant sets of identifiers.
- Database searches compare multi-word match counts as integers. The app rechecks candidate records against the complete search query.

## Interface and verification

- The editor waits for a saved record to load before populating the form. A regression test simulates a record arriving after the first composition.
- Robolectric runs the existing Compose screen scenarios under JDK 25. The JaCoCo agent records classes loaded by its sandbox.
- Disabled buttons no longer have a separate active click handler. The onboarding text scrolls independently of its setup action.
- CI checks the merged manifest and validates XML test results. App coverage and its threshold use the same inputs, and aggregate coverage includes library execution data.

See [test coverage](docs/TEST_COVERAGE.md) for the commands, report locations and procedure for updating counts.
