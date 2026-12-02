package main

// ============================================================
//  ISOLATED SITE MODULE — every racecontrol.gg-specific
//  assumption in the app lives in this one file. It is a Go
//  port of the Android app's data/SiteFetcher.kt (whose twin
//  is fetcher/fetch_schedule.py).
//
//  Studio 397 announced a new RaceControl portal replacing
//  this site during December 2026. When it lands, THIS file
//  gets rewritten; the JSON contract it emits (see model.go)
//  and everything downstream of it stay untouched.
//
//  Fetch posture (deliberate): Studio 397 is rate-limiting
//  and IP-banning abusive third-party traffic. This fetcher
//  sips: it is called at most a few times per day (6 h
//  background cadence + refresh-on-open when stale + manual
//  refresh), identifies itself honestly, and never polls.
//  It only ever reads the PUBLIC schedule pages — no login,
//  no token, no profile/rating data of any kind.
// ============================================================

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const homeURL = "https://racecontrol.gg/"
const fetchUserAgent = "LMU-Scheduler-Windows/1.0 (personal schedule cache; a few fetches/day)"

var tierMap = map[string]string{
	"beginner":     "Bronze",
	"intermediate": "Silver",
	"advanced":     "Gold",
}

var (
	cardRe       = regexp.MustCompile(`(?s)scheduled-race-card.*?</li>`)
	tierRe       = regexp.MustCompile(`(?is)tier-badge.*?>\s*(beginner|intermediate|advanced)`)
	nameRe       = regexp.MustCompile(`<h4[^>]*>([^<]+)</h4>`)
	trackRe      = regexp.MustCompile(`(?s)fa-route.*?</span>\s*<hr[^>]*>\s*<span[^>]*>\s*([^<]+)`)
	durationRowRe = regexp.MustCompile(`(?s)fa-timer.*?</span>\s*<hr[^>]*>\s*<span[^>]*>\s*([^<]+)`)
	hoursRe      = regexp.MustCompile(`(\d+)\s*h(?:ours?)?\s*(?:(\d+)\s*m(?:inutes?)?)?`)
	minutesRe    = regexp.MustCompile(`(\d+)\s*minutes?`)
	badgeRe      = regexp.MustCompile(`(?i)(\d{1,2})\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\s+at\s+(\d{1,2}):(\d{2})\s*(am|pm)`)
)

var monthNames = []string{"Jan", "Feb", "Mar", "Apr", "May", "Jun",
	"Jul", "Aug", "Sep", "Oct", "Nov", "Dec"}

func monthIndex(name string) int {
	n := strings.ToUpper(name[:1]) + strings.ToLower(name[1:])
	for i, m := range monthNames {
		if m == n {
			return i + 1
		}
	}
	return 1
}

// fetchScheduleJSON fetches the homepage and returns the schedule in
// the stable JSON contract.
func fetchScheduleJSON() (string, error) {
	client := &http.Client{Timeout: 40 * time.Second}
	req, err := http.NewRequest("GET", homeURL, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", fetchUserAgent)
	resp, err := client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return "", fmt.Errorf("racecontrol.gg returned HTTP %d", resp.StatusCode)
	}
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return "", err
	}
	return parseHome(string(body)), nil
}

type fetchRace struct {
	Tier       string   `json:"tier"`
	TierRaw    string   `json:"tier_raw"`
	Series     string   `json:"series"`
	Track      string   `json:"track"`
	DurationMin int     `json:"duration_min"`
	StartsUTC  []string `json:"starts_utc"`
}

type fetchOutput struct {
	GeneratedAtUTC string      `json:"generated_at_utc"`
	Source         string      `json:"source"`
	Races          []fetchRace `json:"races"`
	Specials       []fetchRace `json:"specials"`
}

func parseHome(html string) string {
	now := time.Now().UTC()
	races := []fetchRace{}
	for _, card := range cardRe.FindAllString(html, -1) {
		tierM := tierRe.FindStringSubmatch(card)
		if tierM == nil {
			continue
		}
		nameM := nameRe.FindStringSubmatch(card)
		if nameM == nil {
			continue
		}
		tierRaw := strings.ToLower(tierM[1])
		track := ""
		if trackM := trackRe.FindStringSubmatch(card); trackM != nil {
			track = strings.TrimSpace(trackM[1])
		}
		races = append(races, fetchRace{
			Tier:        tierMap[tierRaw],
			TierRaw:     tierRaw,
			Series:      strings.TrimSpace(nameM[1]),
			Track:       track,
			DurationMin: parseDurationMin(card),
			StartsUTC:   parseBadges(card, now),
		})
	}
	out := fetchOutput{
		GeneratedAtUTC: now.Format("2006-01-02T15:04:05Z"),
		Source:         homeURL + " (Upcoming Daily Races section)",
		Races:          races,
		Specials:       []fetchRace{},
	}
	b, _ := json.Marshal(out)
	return string(b)
}

func parseDurationMin(card string) int {
	text := card
	if m := durationRowRe.FindStringSubmatch(card); m != nil {
		text = m[1]
	}
	if m := hoursRe.FindStringSubmatch(text); m != nil {
		h, _ := strconv.Atoi(m[1])
		mins, _ := strconv.Atoi(m[2]) // "" -> 0
		return h*60 + mins
	}
	if m := minutesRe.FindStringSubmatch(text); m != nil {
		v, _ := strconv.Atoi(m[1])
		return v
	}
	return 0
}

// Badge times on the site read as UTC (verified empirically against the
// live site 2026-12-02: the first badge on each card lands minutes after
// fetch time when read as UTC). Badges are listed in start order; dates
// roll forward whenever a badge would precede the previous one.
func parseBadges(card string, nowUTC time.Time) []string {
	out := []string{}
	var prev *time.Time
	for _, m := range badgeRe.FindAllStringSubmatch(card, -1) {
		day, _ := strconv.Atoi(m[1])
		month := monthIndex(m[2])
		hh, _ := strconv.Atoi(m[3])
		mm, _ := strconv.Atoi(m[4])
		pm := strings.EqualFold(m[5], "pm")
		if pm && hh != 12 {
			hh += 12
		}
		if !pm && hh == 12 {
			hh = 0
		}
		dt := time.Date(nowUTC.Year(), time.Month(month), day, hh, mm, 0, 0, time.UTC)
		if prev == nil {
			anchor := nowUTC.Add(-12 * time.Hour)
			for dt.Before(anchor) {
				dt = dt.AddDate(0, 0, 1)
			}
		} else {
			for !dt.After(*prev) {
				dt = dt.AddDate(0, 0, 1)
			}
		}
		out = append(out, dt.Format("2006-01-02T15:04:05Z"))
		d := dt
		prev = &d
	}
	return out
}
