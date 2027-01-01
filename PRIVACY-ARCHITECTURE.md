# Privacy and access architecture

Call Guard is a local phone-rule tool, not an operating-system privacy layer. The dashboard reports saved rules and Android role/permission readiness separately; readiness is not proof that a carrier delivered or blocked a communication.

## Design principles and sources

- [GrapheneOS network permission](https://grapheneos.org/features#network-permission-toggle) and [contact scopes](https://grapheneos.org/features#contact-scopes), including [contact-scope usage](https://grapheneos.org/usage#contact-scopes), demonstrate OS-enforced least privilege and user-selected data exposure. Call Guard does not implement these OS features. It requests no Internet permission; existing optional Contacts access is for Android to deliver saved-contact calls for screening. Denied access reduces coverage.
- [GrapheneOS Dialer source](https://github.com/GrapheneOS/platform_packages_apps_Dialer) illustrates a privileged system application. Its privilege boundary is different from a third-party blocker. This application does not reuse that implementation or assume privileged in-call APIs.
- [Android call screening](https://developer.android.com/reference/android/telecom/CallScreeningService), [call redirection](https://developer.android.com/reference/android/telecom/CallRedirectionService), and [SMS provider](https://developer.android.com/reference/android/provider/Telephony) describe the separate roles and default SMS boundary. Google Messages cannot be intercepted when it holds the default role. Manual sender-block reports are user reports, not verified external state.
- [Android KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager) reports device lock state. This does not give a third-party app independent access to the device credential.
- [Android Keystore](https://developer.android.com/privacy-and-security/keystore) supports device-local encryption. Private message storage and its existing key/delay/recovery design remain unchanged. The separate app PIN gates access; it is not the encryption key.
- [Apple CallKit](https://developer.apple.com/documentation/callkit/identifying-and-blocking-calls) and [IdentityLookup](https://developer.apple.com/documentation/identitylookup/sms-and-mms-message-filtering) constrain iOS to independently enabled incoming call and eligible message filters. The application cannot verify the message-filter setting, intercept all messages, provide outgoing blocking, or reproduce Android's inbox.

## Access decisions

Existing PIN holders retain protected mode. New installations choose a mode. Ordinary mode never displays routine content on a locked phone; private folders/rules, logs and security settings require app PIN access. All add/edit saves uniformly require a fresh PIN or initial enrollment before a global rule-membership check; this avoids exposing private-number membership through unauthenticated duplicate failures. Actual communication enforcement can still reveal outcomes. A fresh PIN and explicit confirmation are required for mode changes. Ordinary navigation does not silently disable a previous PIN. Sensitive drafts are discarded on leaving the app. Protected mode keeps the existing session and repeat-PIN behavior. Recovery of a quarantined SMS continues to require fresh authentication. There is no remote reset, new network service, biometric integration, or device-credential enrollment in this candidate.

Rules remain local; searches are ephemeral. No new contact permission, analytics, account, cloud synchronization, or STIR/SHAKEN authenticity claim is made. Phone number matching does not prove the caller's identity. The native iPhone dashboard uses its existing validated local App Group rules and separate extensions; it does not gain Android capabilities.

## Verification boundaries

Host policy tests use synthetic inputs. Android role and access transitions require the disposable emulator workflow, and real carrier behavior needs a separate consenting handset test. The iPhone source requires hosted Xcode validation. Neither source inspection nor an emulator certifies secure device operation.
