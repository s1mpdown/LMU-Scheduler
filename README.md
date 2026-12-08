# LMU Race Schedule — Android app + home-screen widget

Phone-first LMU race schedule: swipeable tier pages (Bronze / Silver /
Gold / Special Events), a Past Results page (manual entries only), and a
4×2 home-screen widget (local time, next race, countdown → stopwatch).
Dark theme, rainbow gradient accent, class photos bundled from Wikimedia
Commons (see `android/app/src/main/assets/IMAGE_CREDITS.txt`).

## Design rules (settled — do not relitigate)

- **The schedule fetcher is the app's ONLY contact with RaceControl**,
  and it reads the signed-out public homepage preview only (next few
  races; the full schedule is login-gated and there is no public API).
  The fetcher is one isolated file (`data/SiteFetcher.kt`, twins
  `fetcher/fetch_schedule.py` and `windows/fetcher.go`) behind a stable
  internal JSON contract. The portal is a client-rendered SPA, so each
  client renders the homepage (hidden WebView / Edge headless /
  Playwright) and parses the event-card anchors; starts are derived
  from the cards' relative countdowns, rounded to the minute.
- **The app NEVER fetches driver-profile / rating / results data** in
  any form (no login, no token, no scraping). Header DR/SR badges are
  self-set by the user (ProfileStore, SharedPreferences, unset on fresh
  install); the profile tile deep-links to racecontrol.gg in the
  browser. Past Results are typed in by hand, photos from the user's
  own gallery.
- **Fetcher sips, never gulps**: WorkManager periodic refresh every
  1 h (matching the preview's ~1 h daily horizon) + refresh-on-open
  when stale >15 min + manual refresh. Honest User-Agent. No
  per-minute polling, ever.
- **The widget stays minimal**: clock, next race, countdown/stopwatch.
  No badges, no results on the widget.

## Layout

```
fetcher/fetch_schedule.py     standalone proof/reference fetcher
data/schedule.json            live sample captured 2026-12-02 17:48 UTC
assets-img/                   source photos + credits.json
android/                      the app (Kotlin, minSdk 26, target 34)
```

## Build (this VM)

Toolchain lives in `~/workspace/tools/` (Temurin JDK 17, Gradle 8.7,
manually assembled Android SDK 34, and a Java truststore that adds the
sandbox egress proxy CA). The VM's supervisor kills the Gradle daemon's
socket IPC and Java needs IPv4 + the custom truststore to traverse the
proxy, so the build runs in-process:

```bash
cd android
export JAVA_HOME=~/workspace/tools/jdk17
export GRADLE_USER_HOME=/home/hatch/.gradle   # holds the proxy systemProps
export GRADLE_OPTS="-Xmx1400m -Dfile.encoding=UTF-8 -Djava.net.preferIPv4Stack=true -Djavax.net.ssl.trustStore=/home/hatch/workspace/tools/java-trust/cacerts -Djavax.net.ssl.trustStorePassword=changeit"
~/workspace/tools/gradle-8.7/bin/gradle :app:assembleDebug --no-daemon
# APK: app/build/outputs/apk/debug/app-debug.apk (debug-signed, sideloadable)
```
