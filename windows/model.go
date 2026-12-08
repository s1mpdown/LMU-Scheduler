package main

// The stable internal schedule contract — a direct port of the Android
// app's model/ScheduleData.kt. Everything upstream (fetcher/fetch_schedule.py,
// the in-app SiteFetcher port in fetcher.go) produces JSON in exactly this
// shape; everything downstream (panel, pinned card) consumes only this model.
//
// JSON shape:
// {
//   "generated_at_utc": "2026-12-02T17:48:11Z",
//   "races":   [ {tier, series, track, duration_min, starts_utc[],
//                  url, dlc_required}, ... ],
//   "specials":[ ...same race objects... ]
//
// url / dlc_required are additive (v2.0 public-preview cards); older
// JSON without them parses with empty/false values.
// }

import (
	"encoding/json"
	"sort"
	"strings"
	"time"
	"unicode/utf16"
)

// enterableGraceMs: a session stays the headline until 5 s after it
// begins; once it is 5 s in, registration has closed and the card rolls
// forward to the next round. Ari's rule (Android v1.3).
const enterableGraceMs = 5000

const tierSpecial = "Special"

var tiers = []string{"Bronze", "Silver", "Gold", tierSpecial}

type Race struct {
	Series      string
	Track       string
	Tier        string // Bronze | Silver | Gold | Special
	DurationMin int
	StartsMs    []int64 // UTC epoch millis, ascending
	// FeaturedStartMs is the one start that matters for a
	// hand-seeded Special (the running the user is actually entered
	// in), from the seed's optional featured_start_utc; 0 when the
	// event names none. The Special tracker (tracker.go) anchors
	// to it.
	FeaturedStartMs int64
	// URL is the official RaceControl event page (public-preview
	// cards carry one); empty for hand-seeded/bundled entries.
	URL string
	// DLCRequired mirrors the card's DLC warning label.
	DLCRequired bool
}

func (r *Race) endOf(startMs int64) int64 { return startMs + int64(r.DurationMin)*60_000 }

// NextStart: first start strictly in the future.
func (r *Race) NextStart(nowMs int64) (int64, bool) {
	for _, s := range r.StartsMs {
		if s > nowMs {
			return s, true
		}
	}
	return 0, false
}

// LiveStart: the start of the race running right now, if any.
func (r *Race) LiveStart(nowMs int64) (int64, bool) {
	for _, s := range r.StartsMs {
		if nowMs >= s && nowMs < r.endOf(s) {
			return s, true
		}
	}
	return 0, false
}

// LastStart: the most recent start of all.
func (r *Race) LastStart() (int64, bool) {
	if len(r.StartsMs) == 0 {
		return 0, false
	}
	return r.StartsMs[len(r.StartsMs)-1], true
}

// EnterableStart: the headline start — the first start whose entry
// window is still open (now < start + 5 s grace).
func (r *Race) EnterableStart(nowMs int64) (int64, bool) {
	for _, s := range r.StartsMs {
		if nowMs < s+enterableGraceMs {
			return s, true
		}
	}
	return 0, false
}

// EnterableStarts: all starts whose entry window is still open, ascending.
func (r *Race) EnterableStarts(nowMs int64) []int64 {
	out := []int64{}
	for _, s := range r.StartsMs {
		if nowMs < s+enterableGraceMs {
			out = append(out, s)
		}
	}
	return out
}

type Schedule struct {
	GeneratedAtMs int64
	Races         []Race
	Specials      []Race
}

func (s *Schedule) RacesForTier(tier string) []Race {
	if tier == tierSpecial {
		return s.Specials
	}
	out := []Race{}
	for _, r := range s.Races {
		if r.Tier == tier {
			out = append(out, r)
		}
	}
	return out
}

// ---- JSON parsing -----------------------------------------------------------

type raceJSON struct {
	Tier             string   `json:"tier"`
	Series           string   `json:"series"`
	Track            string   `json:"track"`
	DurationMin      int      `json:"duration_min"`
	StartsUTC        []string `json:"starts_utc"`
	FeaturedStartUTC string   `json:"featured_start_utc"`
	URL              string   `json:"url"`
	DLCRequired      bool     `json:"dlc_required"`
}

type scheduleJSON struct {
	GeneratedAtUTC string     `json:"generated_at_utc"`
	Races          []raceJSON `json:"races"`
	Specials       []raceJSON `json:"specials"`
}

func parseRace(o raceJSON) Race {
	starts := make([]int64, 0, len(o.StartsUTC))
	for _, s := range o.StartsUTC {
		if t, err := time.Parse(time.RFC3339Nano, s); err == nil {
			starts = append(starts, t.UnixMilli())
		}
	}
	sort.Slice(starts, func(i, j int) bool { return starts[i] < starts[j] })
	var featured int64
	if o.FeaturedStartUTC != "" {
		if t, err := time.Parse(time.RFC3339Nano, o.FeaturedStartUTC); err == nil {
			featured = t.UnixMilli()
		}
	}
	return Race{
		Series:          o.Series,
		Track:           o.Track,
		Tier:            o.Tier,
		DurationMin:     o.DurationMin,
		StartsMs:        starts,
		FeaturedStartMs: featured,
		URL:             o.URL,
		DLCRequired:     o.DLCRequired,
	}
}

func parseRaceArray(list []raceJSON) []Race {
	out := make([]Race, 0, len(list))
	for _, o := range list {
		out = append(out, parseRace(o))
	}
	return out
}

// ParseSchedule parses the main schedule JSON. Fetched specials (the
// public homepage preview now lists them) are merged with the
// hand-seeded seed: a fetched card matching a seeded event folds its
// starts into the seed entry, whose featured_start_utc (the tracker
// anchor) always wins; unmatched fetched specials are appended.
func ParseSchedule(mainJSON []byte, specialsSeedJSON []byte) (*Schedule, error) {
	var root scheduleJSON
	if err := json.Unmarshal(mainJSON, &root); err != nil {
		return nil, err
	}
	var generatedMs int64
	if t, err := time.Parse(time.RFC3339Nano, root.GeneratedAtUTC); err == nil {
		generatedMs = t.UnixMilli()
	}
	specials := parseRaceArray(root.Specials)
	if specialsSeedJSON != nil {
		var seed scheduleJSON
		if err := json.Unmarshal(specialsSeedJSON, &seed); err == nil {
			specials = mergeSpecials(specials, parseRaceArray(seed.Specials))
		}
	}
	return &Schedule{
		GeneratedAtMs: generatedMs,
		Races:         parseRaceArray(root.Races),
		Specials:      specials,
	}, nil
}

// mergeSpecials folds fetched specials into the seeded list. A match
// is the same event URL, or the same series name (case-insensitive).
// Seeded starts are exact and win: a fetched start within two minutes
// of a seeded start is the same running seen through a rounded
// countdown, so it is dropped rather than duplicated.
func mergeSpecials(fetched, seeded []Race) []Race {
	out := make([]Race, len(seeded))
	copy(out, seeded)
	for _, f := range fetched {
		matched := -1
		for i, s := range out {
			if (f.URL != "" && f.URL == s.URL) ||
				strings.EqualFold(f.Series, s.Series) {
				matched = i
				break
			}
		}
		if matched < 0 {
			out = append(out, f)
			continue
		}
		s := &out[matched]
		for _, start := range f.StartsMs {
			dupe := false
			for _, existing := range s.StartsMs {
				if diff := start - existing; diff >= -120_000 && diff <= 120_000 {
					dupe = true
					break
				}
			}
			if !dupe {
				s.StartsMs = append(s.StartsMs, start)
			}
		}
		sort.Slice(s.StartsMs, func(i, j int) bool { return s.StartsMs[i] < s.StartsMs[j] })
		if s.URL == "" {
			s.URL = f.URL
		}
		s.DLCRequired = s.DLCRequired || f.DLCRequired
		if s.DurationMin == 0 {
			s.DurationMin = f.DurationMin
		}
		if s.Track == "" {
			s.Track = f.Track
		}
		// FeaturedStartMs deliberately untouched: the seed's tracker
		// anchor is the running the user is entered in.
	}
	return out
}

// javaHashCode reproduces Kotlin/Java String.hashCode() exactly (the
// Android photo rotation hashes series titles with it; matching it keeps
// the two apps picking the same photo for the same series).
func javaHashCode(s string) int32 {
	var h int32
	for _, u := range utf16.Encode([]rune(s)) {
		h = 31*h + int32(u)
	}
	return h
}

func floorMod(x int32, y int) int {
	m := int(x) % y
	if m < 0 {
		m += y
	}
	return m
}
