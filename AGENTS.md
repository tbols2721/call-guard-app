# Agent guide

Read README.md, BUILDING.md, VALIDATION.md and ios/README.md before changes.

- Android source is in app/; native iPhone source and extensions live in ios/. Keep the Android Gradle wrapper, application IDs, and iOS bundle/extension identifiers stable.
- Android carrier SMS blocking requires the exclusive default SMS role; never claim to block Google Messages, RCS or other apps when Call Guard does not hold that role. Preserve private and filtered history, PIN-gated recovery and explicit user choices. Do not bypass role or permission checks with accessibility, root, or notification interception.
- Use the committed wrapper: `./gradlew --no-daemon :app:testDebugUnitTest :app:assembleDebug`. For recovery changes also compile and run Android instrumentation in a disposable emulator per VALIDATION.md. From ios/ run `swift test` and the documented unsigned Xcode app/extension build on macOS. Separate emulator checks from physical carrier/device validation.
- The signed Android release workflow verifies exact-main reusable gates and the pinned public certificate fingerprint in `release/signing-cert.sha256`. Keep signing material in the approved restricted environment or authorized local key storage only. Never replace an existing release asset/tag, change the signing certificate pin, or call a preview APK a signed release without explicit authorization. Follow `release/README.md`.
- Keep security and regression workflows enabled. Never commit SMS content, real phone numbers, logs with personal data, signing keys, local.properties, or build output. Use synthetic numbers and test keys. Do not install, change default apps, sign, or release without authorization.

- Preserve the existing PIN-protected mode on upgrade. Ordinary navigation requires an explicit owner choice and an unlocked device; sensitive areas and mode changes retain app PIN authentication. Do not implement OS-level privileges or imply GrapheneOS features are available to a stock Android app.
- Require fresh app PIN approval uniformly for all Standard-mode rule editor saves before querying global duplicate membership. Do not vary this gate by the entered number.
