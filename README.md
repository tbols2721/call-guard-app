# Call Guard

**iPhone companion:** [native iOS source and setup](ios/README.md), for exact incoming call blocking and eligible unknown-sender SMS/MMS Junk filtering. Apple platform limitations differ from Android; no iPhone outgoing blocking or universal iMessage/RCS filtering. Unsigned source only.

## Android

**Source edition · version 0.11.0.** This repository contains app source, local build instructions and synthetic tests. [GitHub Releases](https://github.com/tbols2721/call-guard-app/releases) is the distribution location for signed Android APKs once the protected release workflow publishes them. Earlier release APKs, keys and history are not included. Build a local debug APK with [BUILDING.md](BUILDING.md).

**Prototype limitations:** The recorded checks used host tests and isolated emulators. Carrier delivery, stock Google Messages behavior and the target physical Pixel require separate handset verification. Do not rely on this app as the sole means of blocking calls or messages. Test on a spare phone or disposable emulator first.

Call Guard is a personal phone and messaging blocker for Android 10 and later. The dashboard separates Android role readiness from saved rules. Search your local rules, use **Edit rule** to change a group, or expand **Rule controls** to see the independent controls. Choose ordinary navigation or PIN-protected sessions; sensitive areas retain PIN protection. See [privacy architecture](PRIVACY-ARCHITECTURE.md).

[Build from source](BUILDING.md) · [Verification and two-phone tests](VALIDATION.md)

| Switch | Behavior while the corresponding Android role is active |
| --- | --- |
| Block outbound texts | Refuse an SMS or MMS from Call Guard before submitting it to Android. One blocked recipient stops the entire group send. |
| Block outbound calls | Cancel an ordinary outgoing carrier call to the number. |
| Block inbound calls | Reject an identified incoming carrier call from the number. |
| Block inbound texts | Keep incoming SMS in the PIN-protected Filtered folder and suppress the ordinary notification. For a blocked MMS sender, retain the notice and skip the download. |
| Private conversation | Hide the rule, including its name and all numbers, from the ordinary rule list and checker. For newly exchanged SMS, keep the copy written by Call Guard in its encrypted local history. Suppress its regular incoming notification. The four block switches still apply. The ordinary inbox also hides older app rows for a currently private number. Earlier copies in Android’s shared provider remain there. |

## Keep Google Messages for texting

Choose **Settings → Apps → Default apps → SMS app → Messages** on your Pixel. If Call Guard currently holds the SMS role, **Manage Android setup → Change default SMS app** opens Android's default-app settings. Existing Call Guard history stays available under **Call Guard message history**. Restoring Google Messages requires a selection on the device.

The outgoing and incoming call roles work independently of this choice. Android uses one default app for carrier texts across all numbers. With Google Messages selected, Call Guard cannot stop an outgoing text, hide an incoming one, or route a particular conversation into its private inbox. The rule checker identifies inactive text rules. New rules start with only outbound calls blocked when Call Guard is not the default SMS app.

**If SMS still gets through in Android/Google Messages:** check the home screen. "Carrier texts · Off in Call Guard" means the saved text switches are not enforcing anything in your default messaging app. Tap **Review SMS blocking** (under **Manage Android setup** if another setup action is shown) for the exact setup or permission issue; this does not switch the default app. If you keep Google Messages, use its supported manual incoming sender block below. Call Guard cannot stop outgoing messages sent from Google Messages. To enforce Call Guard's incoming and outgoing carrier SMS/MMS rules, you must explicitly select Call Guard as the Android default SMS app for every number and grant its required permissions. RCS and other chat apps remain outside these rules.

[Android SMS delivery](https://developer.android.com/reference/android/provider/Telephony) · [Google Messages defaults](https://support.google.com/messages/answer/6089066)

## Manually block a sender in Google Messages

1. Keep Google Messages as the default SMS app. On a saved rule, expand **Rule controls**, then tap **Block sender in Google Messages**. For a rule with several numbers, choose **Google Messages sender blocks** and select the individual number.
2. Tap **Open Google Messages**. Call Guard opens that number with an empty message. Use the conversation menu to block the sender, or press and hold an existing conversation in the conversation list and choose **Block**. You can leave spam reporting off. If the number has no existing conversation and Messages offers no block action, leave the status unknown.
3. Return to the same rule, unlock Call Guard, and tap **I blocked this sender** only after completing the block. Call Guard saves your report. Opening Google Messages leaves a pending reminder. Changes made later in Google Messages do not sync back.
4. To unblock, turn off the recorded switch. If the status is unknown and the number was already blocked, choose **Unblock instead**. In Google Messages open **Spam & blocked**, select the sender, and tap **Unblock**. Return and confirm, or choose **Leave status unknown**.

This control has no access to Google Messages' block state and cannot stop someone who holds your phone from sending an outgoing text in Google Messages. If Google Messages uses Android's shared blocked-number list, a system block can also affect incoming calls. Removing a Call Guard rule clears its local reminder or report. To remove the actual block, unblock the sender in Google Messages.

[Google Messages sender controls](https://support.google.com/messages/answer/7029021?co=GENIE.Platform%3DAndroid&hl=en) · [Android blocked-number provider](https://developer.android.com/reference/android/provider/BlockedNumberContract)

## Setup

1. Use a spare phone or secondary test line first. Install your locally built debug APK on the test device, launch Call Guard, and choose ordinary navigation or PIN-protected sessions. Create a 6–12 digit app PIN distinct from your screen lock when enrolling in protected mode or entering a sensitive area. There is no remote PIN reset or cloud backup. Clearing app data or uninstalling removes private history and the PIN.
2. Choose **Add number** and enter a number you control on a second phone. Enter other numbers for the same person one per line. Set the switches and save. Enter the app PIN if prompted. The rule applies to every listed number. A number can belong to one rule.
3. Tap **Set up outbound calls** on the home screen. Select **Call Guard** in Android’s prompt and confirm. Return to the app, enter the app PIN if prompted, and check for **Outbound calls · Active**. A saved switch alone cannot stop Google Phone from calling the number. Open **Manage Android setup** for the other services. Set up **Inbound calls** to select the screening service. Google Phone can still be your dialer. Grant Contacts access if you need Android to pass calls from saved contacts to the screening service.
4. Leave Google Messages selected for normal texting. To intentionally make Call Guard handle all carrier texts, open **Manage Android setup → Text message options → Set up carrier messages**. The Android consent applies to every number. Verify ordinary and blocked SMS and MMS using a second line.
5. Use **Open messages** when Call Guard handles carrier texts. The Ordinary, Private, and Filtered folders contain the messages Call Guard stored. Use **Call Guard message history** to read those folders after switching back to Google Messages. To keep one received filtered SMS in Private, open its details, choose **Keep this SMS in Private history**, and confirm with a fresh PIN. The action does not change blocking rules, send anything, or copy the SMS to Android's shared provider. It does not download or release a filtered MMS notice.

The home screen shows whether Android has granted each role. **Check number without calling** previews ordinary rules. Private and unknown numbers produce the same response. Open **Private rules** to view or edit a private rule. **Lock now** immediately hides protected screens.

## If a saved contact still rings

Check the **Inbound calls** status. **Active for unsaved callers only** means that Android can pass unsaved numbers to Call Guard. Incoming calls from people saved in Contacts can still ring even when their rule has **Block inbound calls** on.

Use **Allow Contacts for inbound calls** on the rule or **Include saved contacts** in Android setup. Grant Contacts access in the Android prompt. If the app settings page opens, use **Permissions → Contacts → Allow**. Return to Call Guard, unlock it, and check for **Inbound calls · Active**. Google Messages can stay the default SMS app. Verify with a saved test number you control, checking the incoming number in Phone's call details. For a matching call delivered for screening, Call Guard asks Android to reject it and suppress the missed-call notification.

[Android call screening](https://developer.android.com/reference/android/telecom/CallScreeningService) · [Call response settings](https://developer.android.com/reference/android/telecom/CallScreeningService.CallResponse.Builder)

## If Android denies the default SMS request

1. Unlock Call Guard and open **Manage Android setup → Text message options → Open App info**. On the Pixel, you can also open **Settings → Apps → Call Guard**.
2. If Android displayed a restricted-settings warning and you trust this installation, tap **⋮ → Allow restricted settings** on the App info page and follow the system prompt.
3. Return to Call Guard, enter your app PIN if prompted, tap **Set up carrier messages → Continue**, and select **Call Guard**. Look for **Carrier texts · Active**. Android applies the default to all carrier SMS and MMS on the phone.

The outgoing call role works independently. For incoming calls from numbers saved in Contacts, use **Include saved contacts**.

[Google’s restricted settings instructions](https://support.google.com/android/answer/12623953?hl=en)

## Delay a change to an outbound block

Choose **None**, **30 minutes** or **24 hours** in the rule editor. With a delay active, turning off a blocked outbound channel, shortening the delay, removing a protected number or deleting the rule starts a countdown when confirmed. The existing outbound blocks stay active during the wait. The rule shows the remaining time and a **Cancel pending change** button. Canceling keeps the current protections. To use the delay, choose it before you need it.

Call Guard checks the timer when it displays rules or handles a call or message. It uses Android uptime. Changing the calendar clock cannot shorten the delay. Turning the device off, or restarting between timer checkpoints, can extend it. After a restart, unlock the device once.

## Optional blocked-attempt log

Open **Attempt log**. Logging starts off. Choose 1, 7 or 30 days to record the time, direction and type of blocked attempts. The log holds up to 200 entries. It stores no numbers, names or message contents. Expired entries are removed when the log is read or written. Android also schedules background cleanup. Turning it off erases its entries immediately. **Clear log** erases entries while keeping your retention setting. Filtered message contents are managed separately in the protected message folder.

## Security settings

- **Ordinary mode** permits routine navigation and rule management while the phone is unlocked, without repeated app PIN prompts. The private rules, sensitive message folders, protection log and Security settings require app PIN authentication. Private sessions expire after inactivity and close when you leave the app. Routine toggles still present confirmation where required. All add/edit saves require a fresh app PIN (or initial enrollment) before duplicate-number checking, regardless of the number entered.
- **Protected mode** requires app PIN entry and preserves the existing repeat-PIN preference and one-minute session timeout. Existing configured PIN installations start in this mode unless the owner explicitly changes it. Changing either mode always requires fresh app PIN authentication and closes the current session. First-time sensitive access in ordinary mode enrolls a PIN if none exists.
- **Allow screenshots for testing** remains off on new installs. Changing this setting requires the app PIN; PIN prompts and locked screens remain protected. An explicitly enabled setting can expose unlocked screens in screenshots or recordings.
- Neither mode replaces the Android screen lock or provides tamper-resistant parental controls. A person with access to an unlocked phone in ordinary mode can change routine rules. Android device credentials and biometrics are not integrated in this candidate.

The 0.11.0 source preserves the existing signing identity; the published APK remains unchanged until the protected release workflow succeeds. See [validation](VALIDATION.md) for the distinction between host checks and installed-device verification.

## Release history

Open **What's new** on the rules dashboard. The history and [repository changelog](CHANGELOG.md) are generated from the same local data used for GitHub release notes. The iPhone companion shows its separate source-only history.

## Updating a locally built installation

Android accepts an in-place update only when the package ID and signing identity are compatible. Version 0.9.0 starts a separate public signing lineage. It cannot update an earlier installation signed with a different certificate. A local debug build is for development and uses a separate preview package and local development key. Do not uninstall an existing app merely to test this source: uninstalling removes its local PIN, rules and message history. Use a separate disposable emulator or spare device instead. For updates to your own local debug builds, keep the same signing key, use a compatible version, unlock the app once and test both allowed and blocked numbers.

## What the phone enforces

Android Telecom supplies eligible carrier calls to our services. Number matching uses the full international E.164 number. The national fallback is US. The outgoing matcher supports common caller-ID prefixes. Emergency calls, some gateway calls, and independent calling apps bypass the call redirection service. Anonymous calls lack the number necessary to match a rule. Unlock once after reboot. The outbound service cancels a supported call if it cannot read its rule list.

Call Guard controls SMS and MMS that it receives and sends as the default texting app. The private inbox stores encrypted content with a device-local Android Keystore AES-GCM key. The app PIN gates its interface and does not derive the storage key. Ordinary SMS also goes into Android's shared SMS provider. Call Guard omits shared-provider writes for private and filtered SMS. Android can independently notify other apps with SMS permission of new messages. Carrier services, other permitted SMS senders, linked devices, keyboards, existing shared copies and other chat services have separate access or storage paths. A private switch cannot retroactively remove copies or guarantee an exclusive carrier-to-app channel. An SMS or MMS with an absent sender identity is held in Private rather than treated as a known allowed number. Short codes and alphanumeric sender IDs do not match the current full-telephone-number rules.

Single-recipient plain text uses SMS, including multipart messages. Groups of up to ten complete numbers and JPEG/PNG attachments use carrier MMS. All MMS stays in Call Guard’s encrypted local history. New ordinary picture and group messages appear in Ordinary. A private participant keeps a group message in Private. A blocked incoming sender goes to Filtered. Call Guard posts an ordinary MMS alert only after it retrieves the message and checks the sender and group. Older MMS already in Private stays there. The app attempts to retrieve eligible incoming MMS on the receiving SIM off roaming. A saved carrier notice supports manual retrieval before it expires. Unknown formats and unsupported attachment types have limited display support. The default SMS SIM is used for outgoing messages. Select a default SMS SIM if you have multiple lines. RCS, Signal, WhatsApp, Google Voice and other independent messaging systems are outside this prototype. Old SMS conversations are not imported. Carrier network configuration can affect MMS retrieval, sending, voicemail and SIM behavior.

The app locks when it loses foreground activity or after one minute of inactivity. The message composer checks the destination again at send time. No exported component accepts an instruction to send a message without user interaction. Someone who can reach Android Settings can change the default apps, force-stop Call Guard, clear its data or uninstall it. A trusted app on a personally managed phone cannot guarantee prevention against someone who controls those settings. For an intentional handoff of your Pixel, Android app pinning with device authentication required to unpin can keep the other person in the one app you hand them.

[Android call redirection](https://developer.android.com/reference/android/telecom/CallRedirectionService) · [Call screening](https://developer.android.com/reference/android/telecom/CallScreeningService) · [Default SMS app](https://developer.android.com/reference/android/provider/Telephony) · [SMS permissions and sending](https://developer.android.com/reference/android/telephony/SmsManager) · [Pixel app pinning](https://support.google.com/android/answer/9455138)


## Device PIN and private inbox access

The Pixel verifies its own lock-screen PIN. The separate Call Guard PIN currently protects the app after you open it. A regular Android app has no supported way to register an alternate PIN on the system keypad to launch an app.

A possible future design would give the owner an optional entry to an app screen while the device remains locked. The app would verify its own PIN before showing the private inbox, clear that view on exit or screen-off, and leave the device lock in place. A test-only launch on an Android 10 emulator opened the existing inbox after the app PIN and verified that Android stayed locked through exit. The consumer entry method and behavior on the target Pixel still need testing. This preview does not ship a lock-screen entry.

The blocker needs to run in the main profile. Android stops apps inside a locked Private Space. Android Settings can identify the app selected to handle calls and messages.

[Android lock-screen authentication](https://source.android.com/docs/security/features/authentication/gatekeeper) · [Activity visibility over the lock screen](https://developer.android.com/reference/android/app/Activity#setShowWhenLocked(boolean)) · [Pixel Private Space](https://support.google.com/pixelphone/answer/15341885)

## Distribution and third-party notices

This source edition does not add an overall project license. Existing third-party notices and their licenses are retained in [`app/src/main/assets/third_party_licenses/`](app/src/main/assets/third_party_licenses/). Publishing source does not itself grant a license to reuse the original project code.
