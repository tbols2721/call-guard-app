# Signed Android release policy

The first public Android release is planned as v0.9.0 (version code 15) with a
new signing identity. It is not compatible with upgrades from older APKs using
a different signing certificate. Android preview builds use the separate
`dev.joseph.callguard.preview` package. Never uninstall an existing app merely
to test a different signing identity: uninstalling destroys local PIN, rules
and private message history. Use a disposable emulator or spare device.

## Signing identity and permissions

The public certificate SHA-256 digest is pinned in `signing-cert.sha256`.
It is the hash of the DER-encoded certificate, not a secret. Preserve this pin
for all subsequent releases. The previous published APK is also validated for
package, signature, version, checksum, certificate and immutable tag commit before signing a new one.
A certificate rotation is a separate, reviewed operation; a mismatched key is
never silently accepted. See [Android app signing](https://developer.android.com/studio/publish/app-signing)
and [apksigner](https://developer.android.com/tools/apksigner). Android 9 and
newer can use APK Signature Scheme v3 instead of v2; the app targets API 29+
and requires successful full verification with v2 or v3, never v1/JAR alone.
See [APK Signature Scheme v3](https://source.android.com/docs/security/features/apksigning/v3).

Only after the owner authorizes storage and configures the named GitHub
Environment `call-guard-release`, restrict it to deployments from the branch
`main` (not tags or arbitrary branches). Set these environment secrets:

- `CALLGUARD_KEYSTORE_B64`: base64 of the approved PKCS#12 keystore file.
- `CALLGUARD_KEYSTORE_PASSWORD`: password for both the store and key. The
  expected private-key alias is `callguard-release`.

Never commit, print, upload as an artifact, or pass the key/password as a
command-line argument. The workflow decodes it into a temporary mode-restricted
file, verifies the certificate, signs without building untrusted source in the
secret-bearing step, and removes the key on exit. Keep an independently backed
up copy of the keystore and password outside the repository. Without the
configured secrets, the workflow fails closed at the sign stage and creates no
release. Do not weaken the environment deployment restriction to retry a failed
release. See [GitHub environment controls](https://docs.github.com/en/actions/deployment/targeting-different-environments/managing-environments-for-deployment).

## Build and publish

On a main push or authorized main workflow dispatch, the workflow runs the SMS
Android/host regressions, actual quarantine instrumentation on a disposable
AOSP emulator, unsigned iPhone simulator build/extensions, secret and dependency
checks, and builds the unsigned Android release APK. These reusable jobs share
that workflow run's exact source commit; path filters on standalone workflows
do not waive any release gate. Main Gradle consumers run in sequence. Pull
requests run all standalone test and security workflows without path filters,
plus the release workflow's actual APK signing test using a disposable
synthetic key. Gradle repository HTTP 429 failures have a bounded retry (two
backoffs) only during dependency resolution; tests, build assertions and
other errors remain failures. The synthetic key
and signed fixture are removed; only an unsigned candidate from main is staged
for the protected signer. No PR has access to production signing secrets.

Both version name and version code must increase over the previous published
APK. Same-version pushes do not replace assets or publish again. A lower
version, existing conflicting tag, incomplete/ambiguous release, incorrect
signer, package, version or stale main fails closed. The publisher runs only
on the tested current main. It creates a draft with exact source commit and
three assets, redownloads and byte-compares them, rechecks main, then publishes.
No `--clobber`, asset overwrite, tag movement or deletion is performed. Restrict
version tags at the repository level against updates and deletion; permit
creation for the release workflow. An unsuccessful draft is not public and
must be reviewed by the owner before any cleanup or retry. Do not delete a
published release/tag to make a version reusable.

The public release assets are `CallGuard.apk` (Android only),
`CallGuard.apk.sha256`, and `release-metadata.json`. The metadata records the APK
SHA-256, public signing certificate digest, package, version/code and source
commit. Verify the checksum and certificate before installing:

```sh
sha256sum -c CallGuard.apk.sha256
apksigner verify --verbose --print-certs CallGuard.apk
```

Compare the reported signer SHA-256 against `signing-cert.sha256` and the
release metadata. The manifest does not substitute for signature verification.
The iPhone build is unsigned simulator validation only; it is not an install
package or App Store release. Automated and emulator results do not establish
real carrier, SMS-role, or physical handset behavior.

## Release history

Edit `release/history.json` when bumping a platform version. Keep Android Gradle and all three iPhone Info.plist marketing/build versions synchronized with their respective current entries. Run `python3 scripts/release-history.py --write` and commit its generated Java, Swift and CHANGELOG.md files. `--check` fails if any generated file or metadata disagrees; `--android-release-notes VERSION` writes the current Android release body. The protected publisher uses that exact body instead of generated commit summaries. Historical release assets and notes are not modified.
