# Notes for AI coding sessions on this repo

## Releasing (keeps updates installable)
- Release APKs must be signed with the PlusKey release key (cert SHA-256 `df5deaff…56cd3d`). It is NOT in this repo:
  it lives in the GitHub Actions secrets (`PK_KEYSTORE_B64`, `PK_KEYSTORE_PASSWORD`, `PK_KEY_ALIAS`, `PK_KEY_PASSWORD`)
  and with the owner.
- A fresh machine builds with a different debug key. An APK built that way will NOT install over the released app,
  so never hand one out as an update.
- Every release needs `release-notes/<versionName>.md`: a brief, plain-language summary of what changes (a few
  bullets, one per feature, newest first). The app's update pop-up shows exactly this text so people can decide
  whether they want the update — keep it short and say what each change does for the user.
- Only list changes a user will notice (new features, fixes to things they'd run into). Leave out small cosmetic
  tweaks, layout nudges and behind-the-scenes changes.
- The owner decides when to release. Push changes to `main` freely, but never push a release tag or start the
  Release workflow unless asked. Small changes are meant to pile up and go out together; when a release is asked
  for, write the release notes to cover everything since the previous release.
- To release: bump `pkVersionCode` / `pkVersionName` in `gradle.properties`, commit, push, then push a tag `v<versionName>`.
  `.github/workflows/release.yml` builds, tests, checks the signature and publishes `PlusKey.apk` to the release.
  Download links point at `releases/latest/download/PlusKey.apk`.

## Announcements (news without an update)
- `announcement.md` on `main` is shown once as a pop-up to everyone who has update checks on.
- Line 1 is its number: a number higher than the last one a phone saw is new; 0 shows nothing. Editing the text
  without changing the number does not show it again. Then a `# Title` line, optional `button: Label | page-or-link`
  and `until: YYYY-MM-DD` lines, then the message (**bold**, [links](…), `- ` bullets).
- Like releases, the owner decides when to send one: don't change the number unless asked.
