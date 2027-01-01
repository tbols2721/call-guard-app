# Historical Call Guard validation

These are retained historical results from November 25, 2026 and earlier versions. They are not runs of this source edition. Signed APKs, signing identities and release assets are intentionally omitted. Physical-device, Google Messages and carrier verification remain necessary. Version 0.8.0 used package `dev.joseph.callguard`, version code 14; application behavior was unchanged from 0.7.3 and the release changed the toolchain, package, name and signing.

| Check | Result |
| --- | --- |
| Toolchain | Gradle 9.9.2 wrapper and Android Gradle plugin 9.5.3, on Android Studio's bundled JDK 25. |
| Host and framework tests | 48 number-matching and 584 direction/storage assertions passed. All 40 Robolectric tests passed. The 2 optional Android 17 Binder tests passed. |
| Package | `aapt2` reports `dev.joseph.callguard`, version 0.8.0 (14), min SDK 29, target SDK 36, label "Call Guard". No Kotlin runtime is bundled. |
| Signing | APK Signature Scheme v3 with one signer matching the release key. 16 KiB ZIP alignment verified. Release lint reported no errors. |
| Device | Not yet installed on the Pixel. The device checks below for 0.7.3 still apply. |

## Call Guard Preview 0.7.3 validation

Tested November 25, 2026. Version code 13. The physical Pixel and its carrier were unavailable. The test numbers belong to isolated emulator fixtures. Android 17’s native emulator restarted its application runtime during boot under software emulation. Its native Phone and Contacts results remain unverified.

## Dialer regression

On 0.7.2, Android 10's stock Phone app canceled an allowed call after reboot. Android recorded a redirection timeout. Call Guard selected “place unmodified,” and its response reached Telecom too late. On two cold Android processes, initializing number matching took 672 and 682 milliseconds. A warm lookup took 2–3 milliseconds.

Version 0.7.3 reuses previously validated numbers for exact matches. An unrelated ordinary North American number in standard international form can also be allowed without loading phone-number metadata. Other international misses and formatted numbers still undergo full normalization. After updating, unlock the app once and let **Your rules** load. The first read validates settings saved by the previous version. Rule changes update the validation record in the same transaction.

| Check | Result |
| --- | --- |
| First allowed call immediately after update | The signed APK installed in place, the redirection role survived, and the saved rules had not yet been revalidated. The first stock Phone call to the allowed number stayed off the modem. Telecom timed out at 17:03:25.457 and delivered the request at 17:03:26.564, more than one second later. The app could not answer a request it had not yet received. |
| Allowed call after opening the app | We verified the updated validation record, removed the app process, and dialed the same allowed number from stock Phone. Android recorded the app’s explicit allow response and the number reached the modem. |
| Dialer retest from stock Phone | Five of six attempts passed. After opening Call Guard, both warm attempts passed. After reboot and first unlock, cold calls explicitly canceled the protected number and allowed the unrelated number. No protected attempt reached the modem. The first untouched upgrade failure is listed above. |
| SMS and MMS on the final signed APK | Fresh SMS from three simulated senders reached the expected Ordinary, Private and Filtered folders under the SMS role. Only the ordinary SMS reached Android shared storage. All six offline MMS sender/group/alert cases passed on Android. Carrier MMS delivery and the Google Messages app require hardware testing. |
| Host and Android framework | 714 host assertions and all 40 Android 15 framework tests passed. Tests covered the four switches, simple and private groups, developer options, old/corrupt rule storage, international number normalization and the unblock delay across reboots. |
| Android 17 Telecom framework | Both optional Binder tests passed. Five attempts reached the Android 17 outbound service. Each produced exactly one expected allow or cancel response. These host tests use Android's framework and a recording adapter. |
| Build and signature | The app and its instrumentation APK built successfully. Lint found 0 errors and 46 warnings. The certificate matches 0.7.2. Independent compilation reproduced every byte of the application DEX in the signed preview. |


## 0.7.2 verification

Tested November 25, 2026. Version code 12. All test calls and texts used synthetic numbers and isolated test devices. The physical Pixel and its carrier were unavailable.

**Known outgoing-call failure.** After reboot, the stock Phone app on the Android 10 software emulator canceled an allowed call. Telecom sent its request with about 1.68 seconds left on its timer. Call Guard selected “place unmodified,” and Telecom processed the deadline first. A different blocked call also timed out even though Call Guard logged a block. The same emulator recorded explicit, timely app decisions for allowed and blocked calls on other attempts. Verify both outcomes on the physical phone before relying on this preview.

## Findings corrected in this release

- With Call Guard as the default carrier messaging app, ordinary MMS notices and outgoing groups were incorrectly filed in Private. New ordinary MMS now appears in Ordinary. The app checks the final sender and group before it posts the ordinary alert. Private groups stay silent. When the retrieved sender is blocked, the app keeps the filtered notice and discards the attachment. MMS remains in encrypted local storage. Existing private history stays private.
- Soft-keyboard input could time out an unlocked session while the owner was composing. Entering text now restarts the one-minute timer. Inactivity, leaving the app and **Lock now** still lock the interface.
- The device test now requires a fresh attempt for each blocked call. It samples the modem for forbidden outgoing calls, checks unrelated allowed calls, and repeats the protected call after reboot.

## Repeatable results

| Area | Result |
| --- | --- |
| In-place upgrade on Android 10 | Installed 0.7.2 over 0.7.1 and checked the owner PIN, rules and encrypted history after reopening. The APK pulled back from Android matched the release file byte for byte. |
| Outgoing calls on the emulated SIM | The protected number reached the modem before the redirection role was assigned. With the role active, an unrelated number reached the modem and the protected attempt produced a fresh block and stayed off the sampled modem. |
| Incoming saved contact on Android 10 | Android Contacts resolved the test caller, Contacts access was granted, Telecom attributed the rejection to Call Guard and the Android call log recorded a new blocked call (type 6). The saved blocked caller produced no new Phone missed-call notification. An unruled caller rang and produced a fresh missed-call record (type 3) and corresponding Phone notification. |
| SMS and MMS on Android 10 | Three SMS injected through the emulator radio reached Ordinary, Private and Filtered respectively. Only the ordinary message appeared in Android’s shared SMS store. Six offline MMS notice/retrieval cases exercised Android Keystore, SQLite, folder selection and notification behavior. |
| Reboot with delayed rule removal pending | After a full Android reboot and first unlock, the alternate number was still blocked. The protected attempt stayed off the sampled modem, but Telecom reported a timeout for this attempt. A later blocked call from the visible dialer received an explicit app cancellation. Disabling the log erased its contents. |
| PIN, screenshots and controls | The Android 10 compositor captured unlocked content only with the testing switch enabled. It hid the app with the switch disabled and during the PIN prompt. A device test changed one of four switches and verified all four values through the editor. |
| Grouped rule and real compose screen | A blocked recipient prevented outbound submission from the app. A permitted private send created encrypted app history. The alternate number in a group still blocked outbound calls and texts, filtered inbound SMS, and rang for an inbound call with that channel allowed. |
| Number rules and stored decisions | 714 host assertions passed, covering exact number matching, independent channel switches, stored rules and messaging helpers. |
| Android framework and lint | All 37 tests passed on Android 15. One PIN setup wait timed out on the first concurrent run. The full suite and another isolated repeat of that case passed. Android lint reported 0 errors and 45 warnings. |
| Outbound callback | Both Android callback signatures returned exactly one expected decision for blocked, allowed, inbound-only, formatted and post-dial test cases. Corrupt rule storage canceled the eligible call. The Android 15 framework covered both signatures. Two additional tests used the Android 17 framework’s Binder to submit five attempts and checked the app’s reply to each. |
| SMS and MMS | 19 focused framework checks passed with simulated carrier and key services. They covered ordinary/private/filtered storage, group rejection before dispatch, sender changes at retrieval, duplicate multipart status and suppressed private alerts. An independent run on the earlier build reproduced the three ordinary-MMS failures. |
| Google Messages | Four framework tests covered the external handoff for one recipient, an empty draft, owner confirmation and an unavailable or changed default. Google Messages’ own UI and RCS require a phone with Google Messages installed. |
| Signing and build | Verified APK signature v3, ZIP alignment and archive integrity. The signing certificate matches 0.7.1. Recompiling the application independently produced the same DEX bytes as the published APK. |

## Physical Pixel acceptance

1. Use a second line you control. Save that number in Pixel Contacts, create a test rule, enable both call switches, then check **Outbound calls · Active** and **Inbound calls · Active**. If inbound coverage says **unsaved callers only**, tap **Include saved contacts** and allow Contacts. Keep Google Messages selected as default for the companion-mode test.
2. Place a normal carrier call from Google Phone to the test line. Inspect the second phone for a ring, missed call or voicemail notification. Silence on the Pixel alone does not establish a block.
3. Call the Pixel from the saved test line. Check the Pixel for a ring, incoming-call banner, or new missed-call notification. Android may retain a blocked entry in Phone history. Turn off each call switch separately and repeat to establish that each path can connect when allowed.
4. With Google Messages as default, verify that ordinary conversations still work. A reported Google sender block is a manual incoming control. Call Guard’s outbound text rule does not govern sends initiated inside Google Messages. To check Call Guard’s own SMS rules, temporarily make it the default, then test both a blocked and an ordinary recipient in both directions. Use a photo and a group for carrier MMS, and inspect both ends. Restore your preferred default after testing.


## 0.7.1 verification

November 25, 2026. Version code 11.

| Check | Result |
| --- | --- |
| Saved contact, Android 10 emulator | With Contacts permission granted, Android recorded a new blocked call from a saved contact with the matching name and number. Telecom recorded Call Guard’s reject response without the notification flag, and Call Guard logged an inbound block. This older emulator also passed the saved contact to Call Guard when permission was denied. It did not reproduce the reported Pixel ring. Android documents Contacts access as a requirement for screening saved callers. |
| Rule card and checker | All 32 Android 15 framework tests passed. The rule exposes the permission action even with Android setup collapsed. The checker reports partial coverage before permission and active blocking after permission. Denying permission leaves the warning visible. |
| Android screening response | The service returned reject, disallow, and skip-notification flags for a matching incoming call. An unlisted number received none of those flags. The service kept Android call history enabled in both cases. |
| In-place upgrade and package | Installed over 0.7.0 and verified the PIN, two rules, and encrypted message. The APK read from the emulator matched the download. All 714 host assertions passed. APK signature v3, signer continuity, archive integrity and alignment passed. Lint reported 0 errors, 46 warnings. |

The Pixel and live carrier still need a handset test. Grant Contacts access, confirm **Inbound calls · Active**, and call the Pixel from a saved test number with **Block inbound calls** enabled. Check for a ringing screen and a new missed-call alert. A blocked-call entry in Phone history can remain.


## 0.7.0 verification

Version code 10. Tested November 25, 2026.

| Check | Result |
| --- | --- |
| In-place upgrade | Installed the signed APK over 0.6.0 on an Android 10 emulator. The existing PIN, two rules and encrypted message survived. The installed APK matched the download byte for byte. |
| Manual Google Messages flow | All 30 Android 15 framework tests passed. Tests inspected the explicit Google package, recipient, and empty compose intent. Opening Google Messages left the status pending. Only owner confirmation recorded a block or unblock. Cancellation, a missing target, the wrong default app, a private two-number rule, and removal of a number were also covered. |
| Other SMS app on the emulator | With the AOSP messaging app selected, the switch explained the Google Messages requirement. The sender status stayed unknown. The original outbound call block remained on. |
| Build and package | Gradle built the app and instrumentation. All 714 host assertions passed. Android Lint reported 0 errors, 46 warnings. APK v3 verification, signer continuity, ZIP integrity and 16 KiB alignment passed. |

Google Messages itself was unavailable on this emulator. For a Pixel acceptance test, use an existing conversation with a second number you control. Complete the block in Google Messages, return to Call Guard, and confirm the report. Check the conversation in **Spam & blocked** and unblock it there to reverse the test. The switch records what the owner reports. It has no authority over outgoing texts in Google Messages.


## 0.6.0 verification

November 25, 2026. Version code 9.

| Check | Result |
| --- | --- |
| In-place upgrade | Installed the signed 0.6.0 APK over 0.5.0 on Android 10. The fixture PIN, both rules, and encrypted message survived. The installed APK matched the download byte for byte. |
| Android framework tests | All 26 API 35 tests passed. Coverage includes developer settings, screenshots and PIN windows, session navigation, external entry, leaving and returning, the Android default-app shortcut, and inactive text rules in the checker. |
| Session navigation | Unlocked the app, enabled session mode with a fresh PIN, opened message history and private rules in one session, and tapped Lock now. The PIN prompt returned. |
| Separate call and SMS roles | Assigned call redirection to Call Guard and SMS to the AOSP messaging app. An allowed number appeared on the simulated modem. A blocked number produced a blocked event and stayed off the modem. An SMS from the protected number reached the ordinary system inbox. |
| Screenshot control | The compositor concealed the protected screen, captured content after opt-in, and concealed the PIN prompt and the screen after opt-out. |
| Build and signing | Gradle built the app and instrumentation. All 714 host assertions passed. APK v3 verification, signer continuity, ZIP integrity and 16 KiB alignment passed. |

A physical Pixel, Google Messages itself, and live carrier delivery still require handset testing. Use a second phone you control for the checks below.


## 0.5.0 verification

November 25, 2026. Version code 8. The home screen, private rules screen, and Add/Edit rule dialog expose separate switches for outbound texts, outbound calls, inbound calls, and inbound texts.

| Check | Result |
| --- | --- |
| Stored rules | Tested all 16 settings combinations. For each one, changed each switch individually and reloaded the rule. The other three settings, both numbers, privacy setting and unblock delay remained intact. |
| Android 15 framework simulation | All 24 tests passed. Coverage includes four independent rule-card actions, a private multi-number rule, PIN rejection, and a delayed outbound text unblock with the effective settings visible. |
| Android 10 emulator upgrade | Installed the signed APK over 0.4.2. The existing PIN, two rules and encrypted message survived. Allowed outbound texts on the ordinary rule, reopened its editor and verified that outbound calls, inbound calls and inbound texts remained blocked. The installed APK matched the download byte for byte. |
| Simulated carrier calls | After default role assignment, an unlisted outbound number appeared at the simulated modem. The protected number stayed off its outbound call list and produced a blocked-call event, even with outbound texts allowed. An incoming call from the same protected number produced a blocked inbound event. |
| Simulated incoming SMS | Three senders produced one message each in Private, Filtered, and Ordinary. Only Ordinary produced a shared SMS row. The first ordinary-row check also counted a fixture from an earlier run. Repeating with a unique message body verified one shared copy for this run. |
| Build and package | Gradle built the app and instrumentation. All 714 host assertions passed. APK signature v3, signing certificate continuity, ZIP integrity and 16 KiB alignment passed. Android Lint reported 0 errors and 45 warnings. |

Carrier delivery and the Pixel’s default SMS approval still require a two-phone test. Use a recipient you control and the checklist below.


## 0.4.2 verification

November 25, 2026. The signed preview uses version code 7, minimum API 29 and target API 36. This update adds a route from the SMS setup screen to the app’s own Android settings. The owner grants restricted access and selects the default SMS app on the device.

| Check | Result |
| --- | --- |
| Upgrade and App info on Android 10 | Installed the signed 0.4.2 APK over 0.4.1 on a disposable emulator. Verified that the original PIN, two saved rules and encrypted message remained available. Opened App info from the setup screen and verified the Android Settings destination. The installed APK matched the published file byte for byte. |
| Android 15 framework simulation | 22 tests passed. Three new tests cover the per-app settings shortcut for existing installations, an incomplete SMS request across activity recreation, a retry with a successful role grant, and a canceled call role request. |
| Build and package | Gradle built the app and instrumentation. All 168 host assertions passed. APK signature v3, ZIP integrity, 16 KiB alignment and signer continuity were verified. Android Lint reported 0 errors and 45 warnings. |

The first native return-from-Settings check timed out while an Android System UI “Application Not Responding” dialog had focus. The framework tests verified recovery after returning and entering the app PIN.

The Android 10 emulator can test the App info shortcut and upgrade. The Android 17 restricted-settings dialog and carrier delivery still require verification on the Pixel. On a trusted installation, follow the on-device approval steps in the [setup guide](README.md), then check for **Carrier texts · Active** and test with a second phone you control.


## 0.4.1 verification

November 25, 2026. Tested the signed APK as an in-place update on an Android 10 AOSP emulator with a simulated SIM. The app uses version code 6 and the same signing certificate as 0.4.0.

| Check | Result |
| --- | --- |
| Unassigned outgoing call role | With the fixture rule saved, the call intent reached the simulated modem and appeared in its outbound call list. |
| Assigned outgoing call role | Granted Android’s call redirection role and repeated the call to the same fixture. The first run also displayed an Android call-redirection timeout on the software emulator. Repeated the test with the app process running and an empty attempt log. Call Guard recorded the cancellation, the modem reported no call, and Android displayed no timeout dialog. |
| Screenshot switch | Captured the unlocked home screen with Android instrumentation. The default setting concealed the content. After fresh PIN confirmation the system captured the visible app. The next PIN prompt concealed the content again. After switching capture off, the unlocked home screen was protected. |
| Framework and host tests | All 19 API 35 framework tests and 168 host assertions passed. Tests cover canceled confirmation, background locking, editor dialogs, message screens, and changing the outgoing role between unlocks. |
| Build and inspection | Gradle build and instrumentation compilation passed. Android Lint reported 0 errors and 45 warnings. The release APK passed signature v3, ZIP integrity and 16 KiB alignment checks. The installed APK matched the download byte for byte. |


A physical Pixel and live carrier were unavailable. For the handset check, use an ordinary second number you control. Verify **Outbound calls · Active** before testing. Check the second phone for both a ring and a missed-call record. If either appears, the test failed. For screenshot testing, enable **Allow screenshots for testing** with the app PIN, capture an unlocked screen, turn it off, and check the same screen again.

## 0.4.0 verification

November 25, 2026. Package `dev.joseph.callguard.preview`, version code 5, minimum Android API 29, target API 36.

| Check | Result |
| --- | --- |
| Android build and packaging | Built the app and instrumentation with Gradle 8.13 and JDK 21. The downloadable APK was built with Android SDK build tools 36.0.0. It passed APK Signature Scheme v3 verification, 16 KiB ZIP alignment and ZIP integrity checks. The certificate matches the prior preview. |
| Host checks | 48 number-matching, 38 direction/storage and 82 messaging, PIN and MMS assertions passed (168 total). |
| Framework tests | All 17 Robolectric tests passed using API 35. Coverage includes fresh PIN confirmation, interrupted edits, auto-lock, private and unknown number lookup, the advanced group editor, split rules, delay cancellation and expiry, membership changes, a changed boot counter, and log retention, access and erasure. |
| Android Lint | 0 errors and 47 warnings. The warnings cover unused resources (25), localization (18), repeated SDK values (2), a dependency update (1) and typography (1). |
| In-place update on Android 10 | Installed 0.4.0 over the signed 0.3.1 app on a software AOSP emulator. The existing PIN, two rules, Android roles and encrypted message survived. The app opened the prior message with Android Keystore. |
| Private group on the simulated modem | Requested deletion of a two-number private rule with a 30-minute delay. A call to its second number was canceled. SMS from that number arrived in Filtered with no shared-provider URI. An external text composer refused to send to it and produced no outgoing app row or shared SMS row. An incoming call from that same number reached the ringing modem while inbound text filtering was active. |
| Restart and cleanup | Rebooted the Android 10 emulator with the deletion pending. The rule and countdown survived. An outgoing call to the second number was canceled again. Disabling the optional attempt log erased its records. Elapsed expiry was tested with a controlled framework clock. |
| Published APK | Reinstalled the signed release file and repeated the role, pending rule, inbound and outbound call, blocked compose, filtered SMS row and log erasure checks. Pulled the installed APK from Android and compared it byte-for-byte with the release file. |
| Device coverage | No physical Pixel or live carrier was available. Radio checks used an emulated SIM. Live MMS, Wi-Fi calling and dual-SIM behavior remain unverified. Never dial an emergency number as a test. |



Earlier private history is not distributed with this source edition.
## Two-phone acceptance test

Use an ordinary number you control on a second phone and a spare SIM or test handset. Never call emergency services to test. First verify that allowed calls and messages in both directions work without any matching rule. Enable all three Android roles, check the selected default SMS SIM, and use the three folders to confirm routing.

| Case | Expected observation |
| --- | --- |
| App PIN | A wrong app PIN cannot open protected controls. Leave the app or turn the screen off. Returning requires the app PIN. Five failed attempts start a delay. |
| Phone already in someone’s hand with settings displayed | With **Require PIN for each action** on, tapping a switch, deleting a rule, or trying to send shows a fresh PIN prompt. Canceling or entering the wrong PIN produces no change or send. |
| Both outbound switches on, both inbound switches off, private on | A call from the Pixel’s normal dialer does not ring the second phone. An SMS and a group MMS containing the blocked recipient cannot be submitted. The second phone can call back. Its new SMS appears only in Call Guard's Private folder among the app-controlled copies. |
| Both outbound switches off, both inbound switches on | Outgoing calls and owner-confirmed texts reach the second phone. Inbound identified calls do not ring. Incoming SMS appears under Filtered and creates no ordinary notification. |
| All four block switches on | Neither direction rings. A private thread, recent call, external SMS link or attempted quick reply cannot override outbound blocking. |
| All four block switches off, private on | A new direct text in either direction remains in the private history. Check other apps normally used on your device for unexpected copies. Existing shared history remains. |
| Google Messages stays default | Select Messages as the SMS app. Check that texts from ordinary and ruled numbers both reach Google Messages. A call from Google Phone to a controlled number with an outbound block should produce neither a ring nor a missed-call record on the receiving phone. |
| Session PIN | Turn off repeated prompts under Developer settings. Open private rules and message history, leave the app, and return. Returning must prompt for the PIN. Both developer switches still require the PIN. |
| Grouped private rule | Add two numbers to a named private rule. Confirm that the name and both numbers are hidden from ordinary rules and the checker. Open Private rules to view both. When repeated PINs are on, this requires a fresh PIN. |
| Split channels | Allow incoming calls and filter incoming texts on the same rule. Both numbers can call in. SMS from either enters Filtered. Then enable only **Block outbound calls** and confirm that an SMS still arrives. Enable only **Block outbound texts** and confirm that the call connects and an attempted SMS stays on the sending phone. |
| Delayed removal | Choose 30 minutes, save, then request deletion. Try a protected call and text immediately and after a reboot and first unlock. Both stay blocked during the countdown. Cancel once, then repeat and allow a full countdown to elapse. |
| Attempt log | Confirm it starts off. Choose 1 day, make blocked attempts, and open the log with the app PIN. Only time, direction and event type should appear. Turn it off, then back on and confirm the history is empty. |
| Ordinary numbers | Ordinary SMS appears in the ordinary inbox and shared provider. Verify a multipart text and a reply, a received picture, an outgoing small JPEG/PNG and a group MMS. Carrier result is distinct from proof of recipient delivery. |
| Android configuration | Test saved and unsaved contacts, each SIM, Wi-Fi calling, reboot plus first unlock, and returning from the system image picker. Changing roles should remove the corresponding active status. |
| Recovery and boundaries | Handset role changes, app removal, other independently permitted senders and non-carrier messaging are outside the PIN's authority. Check these before deciding how to use the app. |

For an intended handoff, verify Android app pinning separately if you want the phone holder confined to one screen. A physical acceptance test is still required before using Call Guard for personal protection.

## Dashboard source candidate

The dashboard/access-mode candidate preserves the existing PIN lineage, encrypted storage and role checks. A new host policy test covers explicit choice, legacy migration, malformed preferences and protected defaults. The disposable Android emulator workflow additionally checks the dashboard's migration, search, restricted private access, settings and retained rule state, and captures a synthetic screenshot. Until those jobs and the iPhone Xcode checks succeed on the exact candidate, this is not a verified installed build or release.
