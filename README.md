# LMU Scheduler

A personal Android app + home-screen widget for **Le Mans Ultimate** race schedules.

- **Tier pages** — Bronze / Silver / Gold / Special Events, swipeable, with a bundled photo per car class (Wikimedia Commons, credited in `android/app/src/main/assets/IMAGE_CREDITS.txt`).
- **4×2 home-screen widget** — big local clock, next race, and a timer that counts down to the start, then flips to elapsed + remaining. Schedule-based only, no telemetry.
- **Header badges** — driver name + DR/SR badges that the user sets himself in the app (stored on-device only).
- **Past Results** — a race-history log in the style of the in-game history screen, with a detail card per race. **100% manual entries**, stored on-device.
- **In-app updates** — the app checks this repo's latest GitHub Release (anonymously) and offers the `LMU-Scheduler-v*.apk` asset for install. Future Windows widget builds will ship as `.exe` assets on the same releases; the Android updater selects its asset by extension and ignores the rest.

## Design rules (non-negotiable)

1. **The schedule fetcher is the app's only contact with RaceControl**, and it reads *public schedule pages only*. It lives in exactly one file (`android/app/src/main/java/dev/jett/lmuschedule/data/SiteFetcher.kt`, reference implementation in `fetcher/`) behind a stable internal JSON contract — when the RaceControl.gg portal is replaced, only the fetcher gets rewritten.
2. **The app never fetches driver-profile, rating, or results data in any form** — no login, no token, no profile scraping. Badges are self-set; results are typed in by hand; the profile tile deep-links to the official site in the browser.
3. **The fetcher sips, never gulps**: cached data, a refresh every ~6 hours plus manual refresh, an honest User-Agent, no per-minute polling. The daily lineup only changes at the Tuesday ~12:00 UTC reset.
4. **Signing continuity**: every release APK is signed with the *same* keystore that signed v1.0 (SHA-256 `c44b05a2cbef7aa76c0901ad2686e5859c0eba012daa99bd4dcce81c09b843b8`). Android refuses updates signed with a different key. CI receives that keystore via the `KEYSTORE_BASE64` repo secret; see `docs/RELEASING.md`.

## Layout

```
fetcher/    standalone Python reference fetcher (proves the parse)
data/       a live schedule sample captured by the fetcher
assets-img/ photo credits for the bundled class images
android/    the app (Kotlin, minSdk 26, targetSdk 34)
docs/       release process + the GitHub Actions workflow to install
```

## Building

JDK 17 + Android SDK 34 + Gradle 8.7:

```bash
cd android
gradle :app:assembleRelease   # signing via LMU_KEYSTORE_PATH env (see docs/RELEASING.md)
```

Note: the six class photos (`android/app/src/main/res/drawable-nodpi/img_*.jpg`) are binary assets and are added to the repo directly on GitHub (the API snapshot used to seed this repo is text-only).
