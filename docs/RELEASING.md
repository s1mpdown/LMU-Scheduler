# Releasing

## How updates flow

1. A GitHub Release is published on this repo with an asset named
   `LMU-Scheduler-vX.Y.apk` (a Windows widget `.exe` may share the same
   release later — the Android updater selects by `.apk` extension).
2. The app checks `GET /repos/s1mpdown/LMU-Scheduler/releases/latest`
   anonymously at most once per ~6 hours (this only works while the
   repo is **public**).
3. If the tag is newer than the installed `versionName`, the app offers
   the update; on confirm it downloads the APK and hands it to the
   Android package installer (the user taps Install — an Android rule).

## Signing (read this before building anything)

Every APK must be signed with the **same keystore** that signed v1.0 —
certificate SHA-256
`c44b05a2cbef7aa76c0901ad2686e5859c0eba012daa99bd4dcce81c09b843b8`.
It is the Android debug keystore from the original build machine
(default passwords: store `android`, alias `androiddebugkey`, key
`android`). The build reads it from the environment:

| Env var | Meaning | Default |
| --- | --- | --- |
| `LMU_KEYSTORE_PATH` | keystore file | `~/.android/debug.keystore` |
| `LMU_KEYSTORE_PASSWORD` | store password | `android` |
| `LMU_KEY_ALIAS` | key alias | `androiddebugkey` |
| `LMU_KEY_PASSWORD` | key password | `android` |

## One-time repo setup (owner, via the GitHub web UI)

1. **Class photos**: upload the six `img_*.jpg` files into
   `android/app/src/main/res/drawable-nodpi/` (the API snapshot that
   seeded this repo cannot carry binaries; without them the build
   fails on missing drawables).
2. **Signing secret**: Settings → Secrets and variables → Actions →
   New repository secret, name `KEYSTORE_BASE64`, value = base64 of the
   v1.0 keystore file (the project owner holds it).
3. **Workflow**: create `.github/workflows/release.yml` with the
   contents of `docs/release-workflow.yml` in this repo (workflow
   files can only be added with workflow permission).

## Cutting a release

- Bump `versionCode` (+1) and `versionName` in
  `android/app/build.gradle.kts`, commit, tag `vX.Y`, push the tag.
  The workflow builds, signs, and publishes.
- For v1.0 itself: create the release in the web UI with tag `v1.0`
  and upload the provided `LMU-Scheduler-v1.0.apk`.
