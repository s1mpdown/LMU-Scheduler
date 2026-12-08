# LMU Scheduler — Windows

The Windows companion to the Android app: a tray-resident schedule
panel plus an optional desktop-pinned card, in the same skin. One
repo, two clients — the Android app owns the release *tag* track;
this client owns the `LMU-Scheduler-Windows-v<version>.exe` *asset*
track on the same releases (see `docs/RELEASING.md`).

## Form factor (RTSS manners)

- Lives in the system tray; autostarts hidden (per-user Run key,
  re-asserted on every launch, no admin, no installer).
- Tray left-click (or the menu's **Open**) shows the compact
  400×720 panel. It is a **normal z-order window** — no
  `WS_EX_TOPMOST`, no overlay behaviour, no hooks. Close or
  minimise tucks it back into the tray; **Quit** (tray menu) exits.
- **Pin to desktop** (tray menu) renders the looping
  Bronze→Silver→Gold card onto the wallpaper layer (plus a
  SPECIAL slide while a Special Event can be tracked — the
  Silverstone 6H shows the animated tracker there): the window is
  reparented into Explorer's `WorkerW` behind the desktop icons, so
  it sits at the very bottom of the z-order and can never appear
  above an app. Click advances the loop; drag moves it (position
  persists). An Explorer-restart watchdog recreates it.
- Single portable `.exe`, no runtime dependencies.

## Data & privacy posture

Same rules as the Android app:

- Schedule data comes only from RaceControl's signed-out **public
  homepage preview** (next few races; full schedule is login-gated,
  no public API), fetched politely (~1 h background cadence matching
  the preview's ~1 h daily horizon, on open when stale >15 min,
  manual refresh). The portal is a client-rendered SPA, so the
  fetcher renders it with installed Microsoft Edge headless
  (`--dump-dom`, throwaway profile) and parses the event-card
  anchors; starts derive from the cards' relative countdowns.
  Fetched specials merge with the hand-seeded file
  (`assets/specials_seed.json`), preserving its featured start.
- The app **never** fetches driver-profile or rating data — no
  login, no token, no scraping. The header badges (default
  “Azuhdi Ari”, DR S1 / SR G3) are self-set via EDIT and stored
  locally in `%AppData%\LMU Scheduler\profile.json`.
- Cards follow Android v1.3: headline = nearest **enterable** start
  (a start is dead 5 s after it begins), per-second countdowns, no
  elapsed/time-left anywhere. Photos follow the title-first law
  (a title naming a marque shows that marque's car).

## Updates

The **UPDATE** button (and the tray's “Check for updates”) scans
this repo's recent releases for the newest asset matching
`LMU-Scheduler-Windows-v<version>.exe`, parses the version from the
filename (never the tag), and always answers. On confirm it
downloads the new exe, renames the running one to `*.exe.old`,
moves the new build into place, and launches it; the new instance
deletes the `.old` file and re-registers autostart to its own path.

## Building

Requires Go (developed against Go 1.23) — cross-compiles from any
OS, no CGo:

```sh
cd windows
# one-time: regenerate the icon/version/manifest resource
go-winres simply --arch amd64 --out rsrc --icon assets/icon.png \
  --manifest gui --product-version 1.5.0.0 --file-version 1.5.0.0 \
  --product-name "LMU Scheduler" \
  --file-description "LMU Race Schedule - Windows tray companion" \
  --original-filename "LMU-Scheduler-Windows-v1.5.exe"

GOOS=windows GOARCH=amd64 CGO_ENABLED=0 \
  go build -ldflags "-H windowsgui -s -w" \
  -o LMU-Scheduler-Windows-v1.5.exe .
```

The pure data layer (schedule model, fetcher, photo law, updater
logic) is platform-free and unit-tested: `go test ./...` on any OS.
The UI files carry the `windows` build tag.

Stack: Go + [lxn/walk](https://github.com/lxn/walk) (native Win32 —
chosen because its windows are ordinary windows by construction and
it cross-compiles from Linux with no toolchain beyond Go itself).
