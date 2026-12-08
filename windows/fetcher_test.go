package main

import (
	"strings"
	"testing"
	"time"
)

var fetcherNow = time.Date(2026, 12, 9, 0, 0, 20, 0, time.UTC)

func TestParseDailyCard(t *testing.T) {
	races, specials := parseCards([]renderedCard{
		{"/event/daily/11111111-1111-4111-8111-111111111111",
			[]string{"BEGINNER", "LMGT3 Fixed", "Bahrain", "WEC", "20M", "12M"}},
	}, fetcherNow)
	if len(specials) != 0 || len(races) != 1 {
		t.Fatalf("races=%v specials=%v", races, specials)
	}
	r := races[0]
	if r.Tier != "Bronze" || r.TierRaw != "beginner" || r.Series != "LMGT3 Fixed" ||
		r.Track != "Bahrain · WEC" || r.DurationMin != 20 || r.DLCRequired {
		t.Fatalf("daily card parsed wrong: %+v", r)
	}
	// 00:00:20 + 12m, rounded to the minute boundary.
	if len(r.StartsUTC) != 1 || r.StartsUTC[0] != "2026-12-09T00:12:00Z" {
		t.Fatalf("starts = %v", r.StartsUTC)
	}
	if r.URL != "https://racecontrol.gg/event/daily/11111111-1111-4111-8111-111111111111" {
		t.Fatalf("url = %q", r.URL)
	}
}

func TestParseDLCAndDuplicatedResponsiveText(t *testing.T) {
	seq := []string{"ADVANCED", "DLC REQUIRED", "One Stint Sprint",
		"Daytona", "Road Course", "40M", "1H 1M"}
	leaves := append(append([]string{}, seq...), seq...)
	races, _ := parseCards([]renderedCard{
		{"/event/daily/22222222-2222-4222-8222-222222222222", leaves},
	}, fetcherNow)
	if len(races) != 1 {
		t.Fatalf("races = %+v", races)
	}
	if races[0].Tier != "Gold" || !races[0].DLCRequired ||
		races[0].StartsUTC[0] != "2026-12-09T01:01:00Z" {
		t.Fatalf("dlc card parsed wrong: %+v", races[0])
	}
}

func TestParseSpecialFarCountdown(t *testing.T) {
	_, specials := parseCards([]renderedCard{
		{"/event/specialevent/33333333-3333-4333-8333-333333333333",
			[]string{"INTERMEDIATE", "2.4H Le Mans", "Le Mans",
				"24H Layout", "2H 24M", "5D 2H"}},
	}, fetcherNow)
	if len(specials) != 1 {
		t.Fatalf("specials = %+v", specials)
	}
	s := specials[0]
	if s.Tier != tierSpecial || s.TierRaw != "intermediate" ||
		s.DurationMin != 144 || s.StartsUTC[0] != "2026-12-14T02:00:00Z" {
		t.Fatalf("special parsed wrong: %+v", s)
	}
}

func TestParseGroupingAndHrefDedupe(t *testing.T) {
	a := renderedCard{"/event/daily/11111111-1111-4111-8111-111111111111",
		[]string{"BEGINNER", "LMGT3 Fixed", "Bahrain", "WEC", "20M", "12M"}}
	b := renderedCard{"/event/daily/44444444-4444-4444-8444-444444444444",
		[]string{"BEGINNER", "LMGT3 Fixed", "Bahrain", "WEC", "20M", "42M"}}
	races, _ := parseCards([]renderedCard{a, a, b}, fetcherNow)
	if len(races) != 1 || len(races[0].StartsUTC) != 2 {
		t.Fatalf("grouping wrong: %+v", races)
	}
	if !strings.HasSuffix(races[0].URL, "111111111111") {
		t.Fatalf("url should stay with earliest start: %q", races[0].URL)
	}
}

func TestParseHomeDOMAndMaintenance(t *testing.T) {
	dom := `<html><body>
	<a href="/event/daily/11111111-1111-4111-8111-111111111111"><div>
	<span>BEGINNER</span><span>LMGT3 Fixed</span><span>Bahrain</span>
	<span>WEC</span><span>20M</span><span>12M</span></div></a>
	<a href="/event/specialevent/33333333-3333-4333-8333-333333333333">
	<span>ADVANCED</span><span>2.4H Watkins Glen</span>
	<span>Watkins Glen</span><span>GP</span><span>1H</span><span>1D 2H</span></a>
	<a href="/schedule"><span>Schedule</span></a></body></html>`
	out, err := parseHome(dom, fetcherNow)
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{`"tier":"Bronze"`, `"tier":"Special"`,
		`"url":"https://racecontrol.gg/event/daily/`, `"dlc_required":false`} {
		if !strings.Contains(out, want) {
			t.Fatalf("output missing %s: %s", want, out)
		}
	}
	if _, err := parseHome("<h1>UNDERGOING MAINTENANCE</h1>", fetcherNow); err == nil {
		t.Fatal("maintenance page must fail cleanly")
	}
}

func TestMergeSpecialsPreservesSeed(t *testing.T) {
	seeded := []Race{{
		Series: "6 Hours of Silverstone", Track: "Silverstone (WEC)",
		Tier: tierSpecial, DurationMin: 360,
		StartsMs:        []int64{1_000_000, 2_000_000},
		FeaturedStartMs: 2_000_000,
	}}
	fetched := []Race{
		{ // same event, rounded duplicate of a seeded start + a new one
			Series: "6 Hours of Silverstone", Tier: tierSpecial,
			DurationMin: 360, StartsMs: []int64{2_060_000, 3_000_000},
			URL: "https://racecontrol.gg/event/specialevent/x",
		},
		{Series: "2.4H Le Mans", Tier: tierSpecial, DurationMin: 144,
			StartsMs: []int64{4_000_000}},
	}
	out := mergeSpecials(fetched, seeded)
	if len(out) != 2 {
		t.Fatalf("merged = %+v", out)
	}
	s := out[0]
	if s.FeaturedStartMs != 2_000_000 {
		t.Fatalf("featured start moved: %d", s.FeaturedStartMs)
	}
	if len(s.StartsMs) != 3 || s.StartsMs[2] != 3_000_000 {
		t.Fatalf("starts = %v", s.StartsMs)
	}
	if s.URL == "" {
		t.Fatal("seed should adopt fetched url")
	}
}
