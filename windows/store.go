package main

// Local persistence. Everything lives under the per-user config dir
// (%AppData%\LMU Scheduler) so the portable .exe can sit anywhere:
//
//   schedule_cache.json — last successful fetch (contract JSON)
//   profile.json        — self-set display name + DR/SR badges
//   settings.json       — pinned-mode state/position, update-check stamp
//
// HARD RULE (settled design): the app never fetches driver-profile or
// rating data from RaceControl in any form — no login, no token, no
// profile scraping. The badges below are typed in by the user, stored
// locally, and used for local display only.

import (
	_ "embed"
	"encoding/json"
	"os"
	"path/filepath"
)

//go:embed assets/schedule.json
var bundledScheduleJSON []byte

//go:embed assets/specials_seed.json
var specialsSeedJSON []byte

func dataDir() string {
	base, err := os.UserConfigDir()
	if err != nil {
		base = "."
	}
	dir := filepath.Join(base, "LMU Scheduler")
	_ = os.MkdirAll(dir, 0o755)
	return dir
}

func dataPath(name string) string { return filepath.Join(dataDir(), name) }

// ---- schedule ---------------------------------------------------------------

// loadSchedule: last successful fetch cached on disk wins; the bundled
// snapshot is the first-run fallback. Fetched specials merge with the
// hand-seeded file (seed featured start preserved), exactly like the
// Android repository.
func loadSchedule() *Schedule {
	main := bundledScheduleJSON
	if b, err := os.ReadFile(dataPath("schedule_cache.json")); err == nil && len(b) > 0 {
		main = b
	}
	s, err := ParseSchedule(main, specialsSeedJSON)
	if err != nil {
		s, _ = ParseSchedule(bundledScheduleJSON, specialsSeedJSON)
	}
	return s
}

func saveFetchedSchedule(jsonText string) {
	_ = os.WriteFile(dataPath("schedule_cache.json"), []byte(jsonText), 0o644)
}

// ---- profile ----------------------------------------------------------------

type Profile struct {
	Name   string `json:"name"`
	DRTier string `json:"dr_tier"` // "", B, S, G, P
	DRNum  string `json:"dr_num"`  // "", 1, 2, 3
	SRTier string `json:"sr_tier"`
	SRNum  string `json:"sr_num"`
}

// Defaults per Ari's current ratings (he can change them in EDIT).
func defaultProfile() Profile {
	return Profile{Name: "Azuhdi Ari", DRTier: "S", DRNum: "1", SRTier: "G", SRNum: "3"}
}

func (p Profile) DRDisplay() string { return badge("DR", p.DRTier, p.DRNum) }
func (p Profile) SRDisplay() string { return badge("SR", p.SRTier, p.SRNum) }

func badge(label, tier, num string) string {
	if tier == "" {
		return label + " —"
	}
	return label + " " + tier + num
}

func loadProfile() Profile {
	p := defaultProfile()
	if b, err := os.ReadFile(dataPath("profile.json")); err == nil {
		var stored Profile
		if json.Unmarshal(b, &stored) == nil {
			// A stored profile replaces defaults wholesale, except an
			// empty name falls back to the default name.
			p = stored
			if p.Name == "" {
				p.Name = defaultProfile().Name
			}
		}
	}
	return p
}

func saveProfile(p Profile) {
	b, _ := json.Marshal(p)
	_ = os.WriteFile(dataPath("profile.json"), b, 0o644)
}

// ---- settings ---------------------------------------------------------------

type Settings struct {
	Pinned            bool  `json:"pinned"`
	PinnedX           int   `json:"pinned_x"` // virtual-screen coords
	PinnedY           int   `json:"pinned_y"`
	HasPinnedPos      bool  `json:"has_pinned_pos"`
	LastUpdateCheckMs int64 `json:"last_update_check_ms"`
}

func loadSettings() Settings {
	var s Settings
	if b, err := os.ReadFile(dataPath("settings.json")); err == nil {
		_ = json.Unmarshal(b, &s)
	}
	return s
}

func saveSettings(s Settings) {
	b, _ := json.Marshal(s)
	_ = os.WriteFile(dataPath("settings.json"), b, 0o644)
}
