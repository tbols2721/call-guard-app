# Call Guard changelog

Generated from `release/history.json`. Android and iPhone use separate versions. The newest entries describe the source candidate; availability depends on release gates.

## Android

Version 0.11.0 (build 17)
- Open What's new from the rules dashboard to read the current version and earlier release notes offline.
- The same release notes appear on GitHub. This update changes no call or SMS blocking, access mode, PIN, rule storage, or message history behavior.

Version 0.10.0 (build 16)
- Redesigned rules dashboard shows protection status, searchable rules and expandable controls.
- Choose ordinary navigation or protected sessions. Existing PIN protection is preserved; private and filtered history, recovery, security settings, and rule editor saves retain app PIN checks.

Version 0.9.0 (build 15)
- First public signed Android lineage, with a protected release pipeline and a pinned signing certificate.
- Includes explicit default SMS role limits and individual filtered SMS recovery into Private history.

Android release APKs use the public signing lineage. Only update an existing installation with a compatible certificate. Do not uninstall to test an update; uninstalling removes local data. Carrier SMS protection requires Call Guard to be the selected default SMS app.

## iPhone (source only)

Version 0.3.0 (build 3)
- Open What's new from the rules dashboard for offline source-version history.

Version 0.2.0 (build 2)
- Redesigned native dashboard separates saved rules, call status and unknown message-filter activation status.
- Search exact local numbers, add or edit rules in a sheet and confirm rule removal.

Version 0.1.0 (build 1)
- Initial native iPhone source with exact incoming Call Directory blocks and eligible unknown-sender SMS/MMS classification.

iPhone source history only. No signed iPhone package or App Store release is included. iOS can block exact incoming calls and classify eligible unknown-sender SMS/MMS; outgoing calls or texts, known-contact messages, iMessage and universal RCS filtering are not supported.
