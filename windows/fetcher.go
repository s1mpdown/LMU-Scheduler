package main

// ============================================================
//  ISOLATED SITE MODULE — every racecontrol.gg-specific
//  assumption in the app lives in this one file. It is a Go
//  port of the Android app's data/SiteFetcher.kt (whose twin
//  is fetcher/fetch_schedule.py).
//
//  The current RaceControl portal (verified signed-out
//  2026-12-09) is a client-rendered SPA. Its public homepage
//  preview shows six daily cards and four special-event
//  cards; each card anchors to /event/daily/<uuid> or
//  /event/specialevent/<uuid> and its rendered leaf text runs
//  tier, [DLC warning], series/event, track, layout,
//  duration, relative countdown. No machine-readable
//  timestamp or public API is exposed, so starts are derived
//  from the countdown at fetch time, rounded to the minute;
//  far-out specials are approximate until seen nearer.
//
//  Rendering: the installed Microsoft Edge in headless
//  --dump-dom mode with a throwaway profile. Signed-out
//  public homepage only — no login, no token, no cookies
//  carried over, no profile/rating data of any kind.
//
//  Fetch posture (deliberate): polite cadence (~1 h
//  background, refresh-on-open when stale >15 min, manual
//  refresh) matching the ~1 h public daily horizon. The
//  fetcher identifies itself honestly and never polls.
// ============================================================

import (
	"context"
	"encoding/json"
	"fmt"
	"html"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

const homeURL = "https://racecontrol.gg/"
const fetchUserAgent = "LMU-Scheduler-Windows/1.5 (personal schedule cache; hourly public preview)"

var tierMap = map[string]string{
	"beginner":     "Bronze",
	"intermediate": "Silver",
	"advanced":     "Gold",
}

var (
	anchorRe    = regexp.MustCompile(`(?is)<a\b[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>`)
	eventHrefRe = regexp.MustCompile(`(?i)/event/(daily|special(?:event)?)/[^/?#]+`)
	tagRe       = regexp.MustCompile(`(?s)<[^>]+>`)
	durationRe  = regexp.MustCompile(`(?i)^(?:(\d+)\s*H)?\s*(?:(\d+)\s*M)?$`)
	countdownRe = regexp.MustCompile(`(?i)^(?:(\d+)\s*D)?\s*(?:(\d+)\s*H)?\s*(?:(\d+)\s*M)?$`)
	spaceRe     = regexp.MustCompile(`\s+`)
)

// fetchScheduleJSON renders the public homepage and returns the
// schedule in the stable JSON contract.
func fetchScheduleJSON() (string, error) {
	dom, err := renderHomeDOM()
	if err != nil {
		return "", err
	}
	return parseHome(dom, time.Now().UTC())
}

// renderHomeDOM runs installed Edge headless with a temp profile and
// returns the rendered DOM. Clean error when Edge is unavailable.
func renderHomeDOM() (string, error) {
	edge, err := findEdge()
	if err != nil {
		return "", err
	}
	profileDir, err := os.MkdirTemp("", "lmu-scheduler-edge-*")
	if err != nil {
		return "", fmt.Errorf("could not create a temporary browser profile: %w", err)
	}
	defer os.RemoveAll(profileDir)

	ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, edge,
		"--headless",
		"--disable-gpu",
		"--no-first-run",
		"--no-default-browser-check",
		"--user-data-dir="+profileDir,
		"--user-agent="+fetchUserAgent,
		"--virtual-time-budget=20000",
		"--dump-dom",
		homeURL,
	)
	hideWindow(cmd)
	out, err := cmd.Output()
	if ctx.Err() == context.DeadlineExceeded {
		return "", fmt.Errorf("rendering the RaceControl public homepage timed out")
	}
	if err != nil {
		return "", fmt.Errorf("Microsoft Edge could not render the RaceControl public homepage: %w", err)
	}
	if len(out) == 0 {
		return "", fmt.Errorf("Microsoft Edge returned an empty page for the RaceControl public homepage")
	}
	return string(out), nil
}

func findEdge() (string, error) {
	candidates := []string{}
	for _, env := range []string{"ProgramFiles(x86)", "ProgramFiles", "LocalAppData"} {
		if base := os.Getenv(env); base != "" {
			candidates = append(candidates,
				filepath.Join(base, "Microsoft", "Edge", "Application", "msedge.exe"))
		}
	}
	for _, c := range candidates {
		if st, err := os.Stat(c); err == nil && !st.IsDir() {
			return c, nil
		}
	}
	for _, name := range []string{"msedge.exe", "msedge"} {
		if p, err := exec.LookPath(name); err == nil {
			return p, nil
		}
	}
	return "", fmt.Errorf("Microsoft Edge was not found; it is needed to render the RaceControl public homepage")
}

// ---- contract output --------------------------------------------------------

type fetchRace struct {
	Tier        string   `json:"tier"`
	TierRaw     string   `json:"tier_raw"`
	Series      string   `json:"series"`
	Track       string   `json:"track"`
	DurationMin int      `json:"duration_min"`
	StartsUTC   []string `json:"starts_utc"`
	URL         string   `json:"url"`
	DLCRequired bool     `json:"dlc_required"`
	kind        string   // daily | specialevent (not serialised)
}

type fetchOutput struct {
	GeneratedAtUTC string      `json:"generated_at_utc"`
	Source         string      `json:"source"`
	CountdownNote  string      `json:"countdown_note"`
	Races          []fetchRace `json:"races"`
	Specials       []fetchRace `json:"specials"`
}

// parseHome extracts the rendered event anchors from dumped DOM HTML.
func parseHome(dom string, now time.Time) (string, error) {
	cards := []renderedCard{}
	for _, m := range anchorRe.FindAllStringSubmatch(dom, -1) {
		href := html.UnescapeString(m[1])
		if !eventHrefRe.MatchString(href) {
			continue
		}
		cards = append(cards, renderedCard{href, leafTexts(m[2])})
	}
	races, specials := parseCards(cards, now)
	if len(races) == 0 {
		return "", fmt.Errorf("no daily race cards found on the RaceControl public homepage (maintenance page or layout change?)")
	}
	out := fetchOutput{
		GeneratedAtUTC: now.UTC().Format("2006-01-02T15:04:05Z"),
		Source:         homeURL + " (signed-out public preview cards)",
		CountdownNote: "Starts are derived from the public cards' relative " +
			"countdowns at fetch time, rounded to the minute; far-out " +
			"specials are approximate.",
		Races:    races,
		Specials: specials,
	}
	b, err := json.Marshal(out)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

// leafTexts turns anchor inner HTML into its leaf text sequence:
// tags become separators, entities are decoded, blanks dropped.
func leafTexts(inner string) []string {
	text := tagRe.ReplaceAllString(inner, "\n")
	out := []string{}
	for _, part := range strings.Split(text, "\n") {
		part = cleanText(html.UnescapeString(part))
		if part != "" {
			out = append(out, part)
		}
	}
	return out
}

func cleanText(s string) string {
	return strings.TrimSpace(spaceRe.ReplaceAllString(s, " "))
}

// dedupeRepeated collapses responsive variants that repeat the whole
// leaf sequence inside one anchor.
func dedupeRepeated(leaves []string) []string {
	n := len(leaves)
	for period := 5; period <= n/2; period++ {
		if n%period != 0 {
			continue
		}
		same := true
		for i := period; i < n && same; i++ {
			if leaves[i] != leaves[i%period] {
				same = false
			}
		}
		if same {
			return leaves[:period]
		}
	}
	return leaves
}

func parseDurationMin(text string) (int, bool) {
	m := durationRe.FindStringSubmatch(cleanText(text))
	if m == nil || (m[1] == "" && m[2] == "") {
		return 0, false
	}
	h, _ := strconv.Atoi(m[1])
	mins, _ := strconv.Atoi(m[2])
	return h*60 + mins, true
}

func parseCountdownMin(text string) (int, bool) {
	m := countdownRe.FindStringSubmatch(cleanText(text))
	if m == nil || (m[1] == "" && m[2] == "" && m[3] == "") {
		return 0, false
	}
	d, _ := strconv.Atoi(m[1])
	h, _ := strconv.Atoi(m[2])
	mins, _ := strconv.Atoi(m[3])
	return d*24*60 + h*60 + mins, true
}

func absoluteURL(href string) string {
	href = strings.TrimSpace(href)
	if strings.HasPrefix(href, "/") {
		return "https://racecontrol.gg" + href
	}
	return href
}

// parseCard parses one rendered event anchor. ok=false when the leaf
// sequence does not match the verified card shape.
func parseCard(href string, leaves []string, now time.Time) (fetchRace, bool) {
	m := eventHrefRe.FindStringSubmatch(href)
	if m == nil {
		return fetchRace{}, false
	}
	kind := strings.ToLower(m[1])
	cleaned := []string{}
	for _, l := range leaves {
		if c := cleanText(l); c != "" {
			cleaned = append(cleaned, c)
		}
	}
	leaves = dedupeRepeated(cleaned)
	if len(leaves) < 6 {
		return fetchRace{}, false
	}
	tierRaw := strings.ToLower(leaves[0])
	if _, ok := tierMap[tierRaw]; !ok {
		return fetchRace{}, false
	}
	idx := 1
	dlc := false
	for idx < len(leaves) && strings.Contains(strings.ToUpper(leaves[idx]), "DLC") {
		dlc = true
		idx++
	}
	rest := leaves[idx:]
	if len(rest) < 5 {
		return fetchRace{}, false
	}
	durationMin, ok := parseDurationMin(rest[len(rest)-2])
	if !ok {
		return fetchRace{}, false
	}
	countdownMin, ok := parseCountdownMin(rest[len(rest)-1])
	if !ok {
		return fetchRace{}, false
	}
	trackParts := []string{}
	for _, part := range rest[1 : len(rest)-2] {
		if strings.Contains(strings.ToUpper(part), "DLC") {
			dlc = true
			continue
		}
		seen := false
		for _, p := range trackParts {
			if p == part {
				seen = true
			}
		}
		if !seen {
			trackParts = append(trackParts, part)
		}
	}
	start := now.Add(time.Duration(countdownMin) * time.Minute).UTC()
	start = start.Add(30 * time.Second).Truncate(time.Minute)
	tier := tierMap[tierRaw]
	if strings.HasPrefix(kind, "special") {
		tier = tierSpecial
	}
	return fetchRace{
		Tier:        tier,
		TierRaw:     tierRaw,
		Series:      rest[0],
		Track:       strings.Join(trackParts, " · "),
		DurationMin: durationMin,
		StartsUTC:   []string{start.Format("2006-01-02T15:04:05Z")},
		URL:         absoluteURL(href),
		DLCRequired: dlc,
		kind:        kind,
	}, true
}

// groupCards merges repeated runnings of the same series/event,
// earliest start first; the URL stays with the earliest start.
func groupCards(cards []fetchRace) []fetchRace {
	sort.SliceStable(cards, func(i, j int) bool {
		return cards[i].StartsUTC[0] < cards[j].StartsUTC[0]
	})
	groups := map[string]int{}
	out := []fetchRace{}
	for _, c := range cards {
		key := c.Tier + "|" + strings.ToLower(c.Series) + "|" +
			strings.ToLower(c.Track) + "|" + strconv.Itoa(c.DurationMin)
		if gi, ok := groups[key]; ok {
			g := &out[gi]
			for _, s := range c.StartsUTC {
				found := false
				for _, existing := range g.StartsUTC {
					if existing == s {
						found = true
					}
				}
				if !found {
					g.StartsUTC = append(g.StartsUTC, s)
				}
			}
			sort.Strings(g.StartsUTC)
			g.DLCRequired = g.DLCRequired || c.DLCRequired
		} else {
			groups[key] = len(out)
			out = append(out, c)
		}
	}
	sort.SliceStable(out, func(i, j int) bool {
		return out[i].StartsUTC[0] < out[j].StartsUTC[0]
	})
	if out == nil {
		out = []fetchRace{}
	}
	return out
}

type renderedCard struct {
	href   string
	leaves []string
}

func parseCards(cards []renderedCard, now time.Time) (races, specials []fetchRace) {
	seen := map[string]bool{}
	daily := []fetchRace{}
	special := []fetchRace{}
	for _, c := range cards {
		url := absoluteURL(c.href)
		if seen[url] {
			continue
		}
		seen[url] = true
		card, ok := parseCard(c.href, c.leaves, now)
		if !ok {
			continue
		}
		if strings.HasPrefix(card.kind, "special") {
			special = append(special, card)
		} else {
			daily = append(daily, card)
		}
	}
	return groupCards(daily), groupCards(special)
}
