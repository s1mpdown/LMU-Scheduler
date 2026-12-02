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

1. **Binary assets** (below): upload them into their paths in this
   repo (the API snapshot that seeds/updates this repo cannot carry
   binaries; without them the build fails on missing drawables).
2. **Signing secret**: Settings → Secrets and variables → Actions →
   New repository secret, name `KEYSTORE_BASE64`, value = base64 of
   the v1.0 keystore file (the project owner holds it).
3. **Workflow**: create `.github/workflows/release.yml` with the
   contents of `docs/release-workflow.yml` in this repo (workflow
   files can only be added with workflow permission).

## Binary assets (upload via the GitHub web UI)

Text source in this repo is complete; the following binaries exist in
the local project and in the shipped APKs but cannot travel through
the API snapshot. Canonical local copies live in the project tree
(photos also in `assets-img/`).

- **Class photos** — `android/app/src/main/res/drawable-nodpi/`:
  28 full card images `img_*.jpg` (1280px, one per car in the pool),
  their 28 widget thumbnails `wimg_*.jpg` (~336px), and — since
  v1.2 — 28 widget background images `wbg_*.jpg` (800px, for the
  widget's full-bleed photo background). v1.1 expanded
  the pool from 6 photos to 28 for title-first marque matching;
  credits for every photo are in `assets-img/credits.json` and
  `android/app/src/main/assets/IMAGE_CREDITS.txt`.
- **Launcher icon** (v1.1, Ari's channel "A-suit" logo):
  `android/app/src/main/res/drawable-nodpi/ic_launcher_fg.png` and
  `android/app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png`
  + `ic_launcher_round.png`. NOTE: locally, the old flag-vector
  `drawable/ic_launcher_fg.xml` was DELETED and replaced by the PNG.
  In this repo the XML is still present — upload the PNG first, then
  delete the XML, or the repo build keeps the old flag icon (harmless
  divergence, but not the shipped icon).

## Cutting a release

- Bump `versionCode` (+1) and `versionName` in
  `android/app/build.gradle.kts`, commit, tag `vX.Y`, push the tag.
  The workflow builds, signs, and publishes.
- For v1.0 itself: create the release in the web UI with tag `v1.0`
  and upload the provided `LMU-Scheduler-v1.0.apk`.
- v1.1 (versionCode 2) was built locally and delivered as
  `LMU-Scheduler-v1.1.apk`; publish it the same way with tag `v1.1`
  for the in-app updater to pick it up.
- v1.2 (versionCode 3) was built locally and delivered as
  `LMU-Scheduler-v1.2.apk`. Changes: the home-screen widget was
  redesigned — the race photo is now the full-bleed background under a
  gradient scrim, the widget loops Bronze → Silver → Gold (next race
  per tier, ~9 s per slide while the screen is on, 60 s while off,
  driven by a self-rescheduling alarm in the widget provider), and it
  only ever counts DOWN to the next future start in each tier (no
  live/stopwatch state on the widget; the in-app cards keep theirs).
  The app gained a manual UPDATE button next to REFRESH (immediate
  check that always answers: prompt / "You're on the latest version" /
  "Couldn't check for updates"), and the header EDIT target is now a
  proper 48dp button — only the profile name still deep-links to
  RaceControl in the browser. Publish with tag `v1.2`.
- v1.3 (versionCode 4) was built locally and delivered as
  `LMU-Scheduler-v1.3.apk`. Changes: the in-app tier pages roll
  forward like the widget. A series card's headline is its nearest
  ENTERABLE start — a session stays headline until 5 s after its
  start (`Race.ENTERABLE_GRACE_MS`), then the card flips to the next
  round, the page re-sorts by that start, and the UPCOMING list
  begins there too. The LIVE NOW elapsed/remaining headline is gone
  entirely — no in-session line anywhere, in any styling. The
  per-second ticker drives the flip live (reload within ~1 s of the
  cutoff). Also in v1.3: the widget gained tap-to-advance — tapping
  the card moves the loop to the next tier slide immediately and
  re-arms the ~9 s auto-advance from that tap (the clock strip keeps
  the open-the-app tap; the card is advance-only). No new binary
  assets. Publish with tag `v1.3`.
