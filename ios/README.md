# Call Guard for iPhone (source-only MVP)

Native SwiftUI companion for iOS 17+ (source version 0.3.0; not an App Store release). It is separate from the Android application and does not have Android's default SMS/dialer role.

- **Calls:** Apple's Call Directory lets iOS block incoming calls matching a valid, exact international number. Enable the extension yourself in Phone settings. Reload after every edit. This is not an outgoing call blocker.
- **Messages:** Apple's IdentityLookup can classify eligible SMS/MMS from unknown senders as Junk. Select Call Guard yourself under Messages filtering settings. It cannot filter a known contact, iMessage, every RCS message, or outgoing messages. It does not delete messages or replace Messages. The app cannot query whether the message filter is enabled.
- Only exact international syntax (`+`, nonzero first digit, 8–15 ASCII digits) is accepted. No guessing country codes, local formats, wildcard or suffix matches; this checks syntax, not number allocation. Unknown/unparseable sender representations are not filtered. No blanket unknown-sender filtering. A number may be independently selected for calls, messages, or both.
- One validated local rule snapshot in an App Group; writes are atomic and protected until first device unlock. Rules are not a contact list or a message archive. No contact permission, network, analytics, server, message body access, or inbox. Message Filter reads only and never writes. Missing/invalid snapshot gives no new block entries or message filter decision. Failed system reload may leave an earlier Call Directory list; use Settings to disable if necessary. Rule storage errors are visible; do not assume enabled means the latest list was loaded.
- This is not a parental-control or tamper-resistant blocker. It depends on user-enabled iOS settings.

The redesigned native dashboard separates call extension status from saved rules. Search local numbers; add or edit in a sheet, and confirm removal. The app cannot verify Message Filter activation, cannot provide Android-style private SMS history, and cannot promise screenshot prevention. The dashboard update requires hosted Xcode and physical-device verification; no signed iPhone binary is produced here.

Open **What's new** on the dashboard to see the offline version history. This is source history, not an iPhone distribution.

## Build and setup

On a Mac with Xcode 16+ and the iOS simulator SDK, open the checked-in Xcode project:

```sh
cd ios
swift test
open CallGuard.xcodeproj
```

The checked-in project creates one app and embeds both extensions. To regenerate it after adding or moving source files, install [XcodeGen](https://github.com/yonaskolb/XcodeGen) and run `xcodegen generate` from this directory. CI builds the checked-in project. No paid account is needed for the unsigned simulator build:

```sh
xcodebuild -project CallGuard.xcodeproj -scheme CallGuard \
  -configuration Debug -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

On a physical iPhone, register your own base bundle identifier and shared App Group with Apple; edit `Config/Identifiers.xcconfig` locally, select your Apple Development team for all three targets, and verify the same App Group entitlement is provisioned on all three. The checked-in identifiers are placeholders and no team, provisioning profile, signing key, or signed binary is included. Device provisioning and distribution are separate steps. Settings names may vary by iOS version: enable Call Guard under Phone → Call Blocking & Identification and under Messages → Unknown & Spam / Text Message Filtering. Open Call Guard, create a rule, reload call rules. The unsigned simulator does not prove entitlement/device behavior, real calls, carrier filtering or Messages classification. Physical testing must use consenting test participants and synthetic numbers; no real communication is part of CI.

## Sources

- [Apple: Identifying and blocking calls](https://developer.apple.com/documentation/callkit/identifying-and-blocking-calls)
- [Apple: CXCallDirectoryManager](https://developer.apple.com/documentation/callkit/cxcalldirectorymanager)
- [Apple: SMS and MMS Message Filtering](https://developer.apple.com/documentation/identitylookup/sms-and-mms-message-filtering)
- [Apple: Creating a Message Filter App Extension](https://developer.apple.com/documentation/identitylookup/creating-a-message-filter-app-extension)
- [Apple: Configuring app groups](https://developer.apple.com/documentation/xcode/configuring-app-groups)
