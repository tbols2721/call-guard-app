# Build Call Guard

This project contains a native Android app written in Java. It has one runtime
dependency, Google's libphonenumber 8.13.55. All number checks run on the phone.

## Tool versions

| Tool | Version |
| --- | --- |
| Android SDK platform | Android 16, API 36 |
| Android SDK build tools | 36.0.0 |
| Minimum supported Android API | 29 (Android 10) |
| Target Android API | 36 |
| Java source and bytecode level | 11 |
| Java runtime for building | JDK 17 or newer; tested with Android Studio's bundled JDK 25 and OpenJDK 21 |
| Android Gradle plugin | 9.5.3 |
| Gradle (wrapper) | 9.9.2 |
| Robolectric (tests) | 4.18.1 |
| libphonenumber | 8.13.55 |

The choice of API 36 does not claim that the prototype has been tested on a
Pixel 11. Device and carrier checks remain necessary.

## Set up a Linux machine

With Android Studio installed, run the setup script from the repository root:

```bash
scripts/setup-dev-machine.sh --update-bashrc
```

It uses Android Studio's bundled JDK (or installs OpenJDK 21 with apt when Studio
is absent), writes `local.properties`, verifies the Gradle wrapper against
Gradle's published checksum, and runs the build and test suites. It does not generate or read a release signing key. The script is safe to rerun. Omit `--update-bashrc` if you do not want the optional shell configuration.

## Android Studio or Gradle

Open this directory as the project in Android Studio. The default bundled JDK
works. From a terminal, use the committed Gradle wrapper:

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The wrapper pins Gradle 9.9.2 by SHA-256. Android SDK platform 36 is downloaded
automatically on the first build if the SDK license has been accepted in Android
Studio.

The APK will be in `app/build/outputs/apk/debug/`. This build type uses Android's
local debug signing configuration, while keeping the app's debugger access
disabled. It is a personal test build, not a Google Play release.

## Host test suites

Three small suites run the app's own classes on the host JVM, without an emulator.
They need Bash, Python 3, curl and the JDK and SDK from the setup script:

```bash
. ~/.config/call-guard-public/env.sh
./scripts/fetch-dependency.sh
./scripts/test-number-rules.sh
./scripts/test-directions.sh
./scripts/test-protection.sh
```

`fetch-dependency.sh` downloads libphonenumber from Maven Central and verifies
its pinned SHA-256 hash. `test-number-rules.sh` compiles and runs the actual
number-matching code. `test-directions.sh` covers the per-direction switches and
rule storage. `test-protection.sh` asks Gradle to compile the app, then checks the
real PIN verifier with in-memory preferences, message policy, and the bundled MMS
encoder and decoder against those compiled classes.

The direction tests use a checksum-pinned Android-compatible JSON library on the host JVM. That library is a test-only dependency. Both services use Android’s own JSON classes on the phone. The protection suite uses a checksum-pinned Android framework JAR from Robolectric. Neither test JAR ships in the APK. Set ANDROID_FRAMEWORK_TEST_JAR and ANDROID_JSON_TEST_JAR to use existing copies. The AOSP MMS source and license notice are included in this repository.

To use an existing copy of libphonenumber, set `LIBPHONENUMBER_JAR` to its
absolute path. The dependency version must match the version in `app/build.gradle`.

`scripts/setup-dev-machine.sh` runs all three suites and the Robolectric tests.

## Local builds and signing

`./gradlew :app:assembleRelease` builds an unsigned release variant. Gradle never reads production signing credentials. The protected GitHub release workflow signs the exact unsigned APK from its tested main commit. It publishes `CallGuard.apk`, `CallGuard.apk.sha256` and `release-metadata.json` only after all SMS, quarantine emulator, iPhone unsigned build, security, APK version and signer gates pass. See [release/README.md](release/README.md) for the release policy, signing environment and recovery procedure.

The Gradle debug variant uses application ID `dev.joseph.callguard.preview` and Android's local development signing configuration. It is for development and instrumentation tests only. Public version 0.9.0 starts a new signing identity. It cannot upgrade an old APK signed by a different identity. Do not uninstall the old application to test a new one; uninstalling destroys local data.

## Installation

Use a disposable emulator or a spare test device you control, not an existing personal installation. Build a local debug APK, then use Android's normal APK installation flow or a computer authorized for USB debugging:

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

Open Call Guard and enroll an app PIN. Use its Android setup buttons for call redirection, call screening and default SMS handling. Installing the APK alone does not activate blocking. Google Phone can
remain the default dialer.

Build checks establish that the code compiles, the package is intact, and its
signature is valid. They do not establish that calls are blocked on a particular
phone or carrier. Follow the on-device checks in `README.md`.

## Dependency and license

The APK contains libphonenumber's binary number metadata and its Apache-2.0
license. The license source is
`app/src/main/assets/third_party_licenses/libphonenumber-LICENSE.txt`. The vendored AOSP MMS source retains its copyright and Apache-2.0 headers and the associated third-party notice. This source snapshot does not add an overall license for the project.

Primary references:

- [Android SDK tools](https://developer.android.com/tools)
- [Android Gradle plugin and Gradle compatibility](https://developer.android.com/build/releases/about-agp)
- [Gradle 9.9.2 release notes](https://docs.gradle.org/9.9.2/release-notes.html)
- [Official libphonenumber repository](https://github.com/google/libphonenumber)
- [Pinned dependency POM](https://repo.maven.apache.org/maven2/com/googlecode/libphonenumber/libphonenumber/8.13.55/libphonenumber-8.13.55.pom)
- [Pinned dependency license](https://github.com/google/libphonenumber/blob/v8.13.55/LICENSE)

Pinned libphonenumber JAR SHA-256:

```text
1f740e5fa4a3a53bb05270630cfb6c1a62804ae534146b82de84988ecb2fbe5f
```

## Reproduce the Android tests

The Robolectric tests exercise the actual app screens on a simulated API 35 framework. Run `./gradlew :app:testDebugUnitTest` for the PIN, rule editor, message composer and folder navigation tests.

The device checks use Android instrumentation on a disposable AOSP phone emulator with a working simulated SIM (tested with API 29). Use a new emulator without a device screen-lock credential for the automated reboot check. The script tests debug builds (`dev.joseph.callguard.preview`). All three APKs must be signed with the same local development key. The upgrade test requires a compatible, independently available earlier source version; historical release APKs and tags are intentionally not part of this fresh source edition. Build the current app and instrumentation APK with `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`. Without a compatible earlier build, do not claim the upgrade path was verified. The test APK is a development fixture and stays off personal devices.

```bash
ANDROID_SERIAL=emulator-5554 ./scripts/test-emulator.sh old-preview.apk new-preview.apk instrumentation.apk
```

The script installs the earlier preview, enrolls a synthetic PIN, saves two fictional numbers and an encrypted message, and updates the installation in place. It then assigns the Android roles, injects synthetic SMS and calls, and checks message routing, shared storage and the private-send screen. The four-control check opens the saved rule, allows outbound texts, and verifies the other three channels remain blocked in the editor. The script also tests a private two-number rule through a simulated incoming SMS, an external compose request, and calls in each direction. The script reboots the emulator while a rule deletion is pending and checks protection again. All phone numbers are emulator fixtures. Carrier delivery and real handsets require the separate checks in [VALIDATION.md](VALIDATION.md).

To test the manual sender switch when Google Messages is unavailable, keep the stock AOSP messaging app as the SMS default and run `adb shell am instrument -w -e phase manual-sender-other-default dev.joseph.callguard.preview.test/dev.joseph.callguard.DeviceChecks` after the upgrade. The Android framework tests cover the Google-targeted handoff and explicit owner confirmation. Verify the Google Messages menus and actual sender block on a phone with that app installed.

Before assigning the SMS role on the disposable emulator, run `adb shell am instrument -w -e phase developer-session dev.joseph.callguard.preview.test/dev.joseph.callguard.DeviceChecks` to test one PIN per session. This test starts with default developer settings and enables session mode. Use a separate fixture for tests that expect a PIN for each action.

A separate instrumentation phase explores the proposed lock-screen inbox. On the disposable emulator used for the fixture, configure an Android device PIN, lock the device, and wake the screen without unlocking it. Run the command below. The test adds `setShowWhenLocked(true)` to the activity for that test run, launches the existing inbox through instrumentation, enters the fixture app PIN, and asks Android whether it stayed locked before, during and after the app session. It does not install a user-facing lock-screen shortcut.

```bash
adb shell am instrument -w -e phase lockscreen-probe dev.joseph.callguard.preview.test/dev.joseph.callguard.DeviceChecks
```

### Test the Android 17 outgoing call callback

From the repository root, run the following command. The first run downloads Robolectric 4.18.1 and its Android 17 framework from Maven Central.

```bash
./gradlew -I tests/api37/android17.gradle :app:testDebugUnitTest --tests dev.joseph.callguard.Android17BinderTest
```

The test sends five synthetic call requests through the Android 17 framework on the host and checks each reply. It covers blocked, unlisted and inbound-only destinations, post-dial digits, a caller-ID prefix and unreadable rules. A two-phone test on the same carrier is still needed to verify that a blocked call never reaches the receiving handset.

## Security checks

On pull requests and pushes to `main`, **Security checks** scans the exact tracked tree with checksum-pinned [Gitleaks](https://github.com/gitleaks/gitleaks/releases/tag/v8.30.1). Its output is redacted. This is a snapshot check, not a scan of deleted Git history. The job also verifies the Gradle wrapper JAR. The distribution ZIP has a separate SHA-256 in `gradle/wrapper/gradle-wrapper.properties`.

A read-only job resolves Android release, unit-test, and instrumentation-test runtime graphs. It checks exact Maven coordinates, including transitives, against [GitHub’s advisory database](https://docs.github.com/en/rest/security-advisories/global-advisories). Unresolved modules, failed API calls, known malware, and active reviewed high/critical advisories fail the check. No source or application data is sent in advisory queries. Build plugins, toolchains and the OS are outside the runtime graph. The current Swift package declares no external packages. Dependabot proposes Gradle and Actions updates weekly; these changes do not merge automatically. The security jobs do not access release secrets or sign artifacts.
