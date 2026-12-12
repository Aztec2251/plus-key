# Notes for AI coding sessions on this repo

## Releasing (keeps updates installable)
- Release APKs must be signed with the PlusKey release key (cert SHA-256 `df5deaff…56cd3d`). It is NOT in this repo:
  it lives in the GitHub Actions secrets (`PK_KEYSTORE_B64`, `PK_KEYSTORE_PASSWORD`, `PK_KEY_ALIAS`, `PK_KEY_PASSWORD`)
  and with the owner.
- A fresh machine builds with a different debug key. An APK built that way will NOT install over the released app,
  so never hand one out as an update.
- To release: bump `pkVersionCode` / `pkVersionName` in `gradle.properties`, commit, push, then push a tag `v<versionName>`.
  `.github/workflows/release.yml` builds, tests, checks the signature and publishes `PlusKey.apk` to the release.
  Download links point at `releases/latest/download/PlusKey.apk`.
