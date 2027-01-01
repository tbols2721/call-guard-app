# Pipeline runbook

**Repository:** call-guard-app  
**Scope:** Default branch `main`. Source verified at `c6804d9cc6d462932c640ecd0ae2cbf87d05e7d8` on 2027-01-01. The workflow files linked below are executable authority; this document does not change triggers or authorize releases, signing, installation, or use of real device data.

## Architecture and privacy boundary

The Android app provides local call/SMS rule evaluation, protection state and private filtered-message history/recovery; the native iOS companion contains a Swift core, Call Directory extension and Message Filter extension. See [README.md](README.md), [AGENTS.md](AGENTS.md), [app/build.gradle](app/build.gradle), and [ios/Package.swift](ios/Package.swift). Platform permission boundaries are essential: Android SMS interception depends on the default SMS role; iOS extensions have OS-controlled limits. CI cannot establish real carrier delivery, interception while another app owns the default role, physical device behavior or App Store acceptance. Do not test with real call history, contact list, SMS payload or user device.

## Workflow inventory

| Workflow | Events | Jobs / scope |
|---|---|---|
| [SMS regression checks](.github/workflows/sms-regression.yml) | PR to main, manual dispatch, reusable call | android, Ubuntu 24.04, 25 min |
| [Filtered SMS recovery checks](.github/workflows/quarantine-regression.yml) | PR to main, reusable call | build (20 min) → device (20 min), Ubuntu 24.04 |
| [iOS companion](.github/workflows/ios-companion.yml) | PR main, main push for ios/workflow paths, reusable call | ios, macOS 15, 25 min |
| [Security checks](.github/workflows/security.yml) | PR/main push, dispatch, reusable call | source (10 min) → dependencies (20 min), Ubuntu 24.04 |
| [Android signed release](.github/workflows/release.yml) | PR/main push, dispatch | on PR unsigned signer/metadata checks only; on qualifying main runs reusable gates → unsigned → gate → sign → publish |

Effective default rules require PR, resolved threads and strict `source`, `dependencies`, `android`, `build`, `device`, `ios`, `unsigned`. Standalone regression workflows run independently on PR; the release workflow runs only its unsigned PR job and skips the reusable release gates. On main the release workflow's reusable gates run against its exact source; the iOS standalone main push is path-filtered, but the release gate invokes iOS independently. Main release consumers are sequenced to reduce dependency repository bursts. Do not infer a skipped PR signing job is a missing check.

## Android and iOS build/test

Use Java 25 for the Android build and CI wrapper script; Android SDK 36 / build tools 36.0.0 from official SDK manager. The SMS workflow compiles instrumentation and runs framework/unit and host suites:
```sh
./scripts/ci-gradle.sh --no-daemon --console=plain :app:testDebugUnitTest :app:compileDebugAndroidTestJavaWithJavac
./scripts/fetch-dependency.sh
./scripts/test-number-rules.sh
./scripts/test-directions.sh
./scripts/test-protection.sh
```
It requires actual XML test reports and fails errors/failures. The quarantine build separately assembles debug and AndroidTest APKs, saves them for three days, and downloads them into a new disposable emulator job (Java 21, Android 15 API 35/default x86_64). That job installs both, uses the emulator's SMS role, exercises actual encrypted history and PIN-gated recovery, and requires the phase PASS marker and success instrumentation result. The same disposable emulator then exercises dashboard mode migration, sensitive access, collapsed setup, a visible 48dp Add number action on the default emulator viewport, collapsed rule controls and local search with synthetic rules. The dashboard screenshot artifact uses only synthetic data and expires after three days. Do not repeat those role changes on an owner's phone.

The iOS companion runs `swift test` in ios and builds the unsigned Debug simulator app via Xcode, then validates app executable, bundle IDs, shared application group and both embedded extension identifiers/extension points and executables. It does not create a signed IPA, request Apple credentials, or exercise physical iPhone behavior.

## Security and unsigned release checks

External Actions are pinned to full SHAs, checkout credential persistence is disabled, and ordinary workflows use contents read. Gitleaks 8.30.1 is downloaded over HTTPS and verified against the fixed archive checksum before scanning the Git snapshot with full redaction and inline allow suppression disabled. Gradle wrapper JAR validation checks trusted wrapper bytes. After source success, Java 25 resolves production and test Maven coordinates via `.github/ci/maven-inventory.gradle`, exercises gate unit tests, and calls `.github/ci/check-advisories.py` using the scoped built-in workflow token. No full CodeQL workflow is present here; secret and advisory checks are not full static security validation.

The unsigned job compiles `:app:assembleRelease`, reads version metadata via `.github/ci/release_policy.py build-info`, runs gate tests, checks zip alignment and verifies unsigned package identity/version/code. A disposable fixture certificate signs a local test APK to check accepted signing state and reject wrong signer, version, version code or signed/unsigned state. No release credentials, production signing or public release on PR. The exact unsigned candidate is uploaded on main runs only for three days, keyed by run attempt. The fixture password/identity never leaves the temporary disposable test files.

## Release ordering and publication

The signed release workflow serializes per ref. Main push or manual main dispatch only may reach gate/sign/publish. All four called regression gates (SMS, quarantine, iOS, security) and unsigned must succeed. Gate checks exact current main, reads paginated release metadata, applies `.github/ci/release_policy.py plan` to require a fresh version and unclaimed tag. If main changed it skips; if tag exists or lookup fails it refuses. Unchanged published version is not an authorization for a new release. Normal documentation-only PR and merge without a version bump must not create a new distribution.

The `sign` job is isolated in environment `call-guard-release`; it retrieves the exact run's unsigned artifact, checks package identity and expected version, validates predecessor APK, checksum, metadata and predecessor commit when applicable. It compares signing certificate hash against the tracked public fingerprint `release/signing-cert.sha256`, signs with v2/v3 APK schemes as specified, verifies the signed candidate and creates a manifest/checksum. Signed artifact retained three days. This signing lineage is distinct from a prior app installed with another certificate; in-place cross-certificate upgrade is not supported. Do not uninstall an existing app as a test.

Only `publish` has contents write permission. It rechecks current main, unchanged release plan, absent tag and APK checksum, creates a new draft release with three files:

- `CallGuard.apk` (signed Android distribution).
- `CallGuard.apk.sha256` (integrity sidecar).
- `release-metadata.json` (version, source and signer metadata).

It verifies exact draft asset names and target commit, downloads and byte-compares all three uploaded files, checks main again, then publishes the draft as latest. No tag reuse, clobber or partial-publication workaround. It does not publish to an app store, sign the iPhone app or distribute a signed iOS installer. Release source compatibility, installed data preservation and physical device testing are separate from synthetic CI.

## Secrets and scoped access

The only explicit secrets referenced by signing are names:
- `CALLGUARD_KEYSTORE_B64`: production PKCS#12 keystore encoded for environment storage.
- `CALLGUARD_KEYSTORE_PASSWORD`: keystore/key password.

Restrict access to the release environment. The workflow rejects missing credentials, sets restrictive temporary-file permissions, verifies the pinned public certificate, removes the key on exit and unsets secret environment variables after use. Do not expose or rotate the production key casually. Keep credentials out of Git and artifacts. The built-in `github.token` is used for repository release metadata and scoped advisory queries; do not replace with broad personal access. No real SMS, contact records, PINs or histories in CI logs. Review security findings in a private authorized channel using synthetic reproduction.

## Operational verification and recovery

- Create an isolated branch and inspect the exact diff. Review current workflows, pins, version source, package identity and permissions; test with synthetic fixtures only. Update this runbook when a workflow or required context changes.
- Confirm all required PR checks completed successfully on the exact candidate SHA. Resolve findings instead of disabling gates or suppressing results. Merge normally through branch protection; verify exact new main SHA, post-main checks and whether release jobs correctly skipped or completed. Never dispatch a release to validate a docs-only change.
- Treat a failed or superseded publication as a stopped pipeline, not a partial success. Inspect a draft without exposing keys or data; do not delete existing signed apps, move tags, overwrite previously published assets or reuse a failed number without reviewing release policy. If a regression requires a new release, preserve predecessor signer and data compatibility, use a new monotonic version where required, and verify upgrade/rollback implications. A Git revert does not revert an installed app or its data.
- On a credible secret exposure, restrict access and coordinate revocation/rotation with the owner. Android signing-lineage recovery is particularly sensitive: do not replace a signing key merely to get a build passing. Do not print values, commit signing files or use personal traces in diagnostics.

Primary GitHub references: [Actions workflow syntax](https://docs.github.com/en/actions/writing-workflows/workflow-syntax-for-github-actions), [security hardening](https://docs.github.com/en/actions/security-for-github-actions/security-guides/security-hardening-for-github-actions), [rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/about-rulesets). Android signing: [Android app signing](https://developer.android.com/studio/publish/app-signing). Repository-specific claims are sourced from the workflow and operational documentation linked above.
