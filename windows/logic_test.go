package main

import (
	"os"
	"strings"
	"testing"
	"time"
)

func TestJavaHashCode(t *testing.T) {
	// "hello".hashCode() in Java is famously 99162322.
	if got := javaHashCode("hello"); got != 99162322 {
		t.Fatalf("javaHashCode(hello) = %d, want 99162322", got)
	}
	if got := javaHashCode(""); got != 0 {
		t.Fatalf("javaHashCode(empty) = %d, want 0", got)
	}
}

func TestEnterableGrace(t *testing.T) {
	base := time.Date(2026, 12, 3, 12, 0, 0, 0, time.UTC).UnixMilli()
	r := Race{Series: "X", StartsMs: []int64{base, base + 3600_000}}
	// 4 s after the start: still enterable (inside the 5 s grace).
	if h, ok := r.EnterableStart(base + 4000); !ok || h != base {
		t.Fatalf("at +4s: got %d,%v want %d,true", h, ok, base)
	}
	// Exactly at +5 s: the window has closed, roll to the next round.
	if h, ok := r.EnterableStart(base + 5000); !ok || h != base+3600_000 {
		t.Fatalf("at +5s: got %d,%v want %d,true", h, ok, base+3600_000)
	}
	// Strictly-future NextStart (the widget/pinned rule) differs:
	if h, ok := r.NextStart(base); !ok || h != base+3600_000 {
		t.Fatalf("NextStart(at start): got %d,%v", h, ok)
	}
	if got := r.EnterableStarts(base + 6000); len(got) != 1 {
		t.Fatalf("EnterableStarts at +6s: %v", got)
	}
}

func TestParseScheduleBundled(t *testing.T) {
	main, err := os.ReadFile("assets/schedule.json")
	if err != nil {
		t.Fatal(err)
	}
	seed, err := os.ReadFile("assets/specials_seed.json")
	if err != nil {
		t.Fatal(err)
	}
	s, err := ParseSchedule(main, seed)
	if err != nil {
		t.Fatal(err)
	}
	if len(s.Races) == 0 {
		t.Fatal("no races parsed from bundled schedule")
	}
	if s.GeneratedAtMs == 0 {
		t.Fatal("generated_at_utc not parsed")
	}
	if len(s.Specials) != 1 || s.Specials[0].Series != "6 Hours of Silverstone" {
		t.Fatalf("specials = %+v", s.Specials)
	}
	if len(s.Specials[0].StartsMs) != 15 {
		t.Fatalf("special starts = %d, want 15", len(s.Specials[0].StartsMs))
	}
	// Starts must be ascending after parse.
	for _, r := range s.Races {
		for i := 1; i < len(r.StartsMs); i++ {
			if r.StartsMs[i] < r.StartsMs[i-1] {
				t.Fatalf("starts not ascending for %s", r.Series)
			}
		}
	}
}

func TestPhotoLaw(t *testing.T) {
	// THE regression case: a McLaren-titled series must wear the
	// McLaren (never the Toyota Hypercar v1.0 showed).
	if p := pickPhoto("Logitech McLaren G Challenge Winter - Q4", "Bronze", ""); p.file != "gt3_mclaren" {
		t.Fatalf("McLaren title -> %s, want gt3_mclaren", p.file)
	}
	// A named marque we have is always the photo.
	if p := pickPhoto("Toyota Gazoo Racing Cup", "Gold", ""); p.file != "hyp_toyota" {
		t.Fatalf("Toyota title -> %s, want hyp_toyota", p.file)
	}
	// Class pools.
	if p := pickPhoto("LMGT3 Fixed", "Bronze", ""); p.class != classLMGT3 {
		t.Fatalf("LMGT3 Fixed -> class %s", p.class)
	}
	if p := pickPhoto("LMP3 Fixed", "Bronze", ""); p.class != classLMP3 {
		t.Fatalf("LMP3 Fixed -> class %s", p.class)
	}
	if p := pickPhoto("ELMS Sprint Trophy", "Silver", ""); p.class != classLMP2 && p.class != classLMP3 && p.class != classLMGT3 {
		t.Fatalf("ELMS -> class %s", p.class)
	}
	if p := pickPhoto("6 Hours of Silverstone", "Special", ""); p.class != classHypercar && p.class != classLMGT3 {
		t.Fatalf("Special -> class %s", p.class)
	}
	// Neighbour avoidance: passing the previous pick returns another.
	first := pickPhoto("LMGT3 Fixed", "Bronze", "")
	second := pickPhoto("LMGT3 Fixed", "Bronze", first.file)
	if second.file == first.file {
		t.Fatalf("avoid failed: both %s", first.file)
	}
	// Every pool file exists in the embedded assets.
	for _, p := range photoPool {
		if _, err := photosFS.Open("assets/photos/" + p.file + ".jpg"); err != nil {
			t.Fatalf("pool photo missing: %s", p.file)
		}
	}
	if _, err := photosFS.Open("assets/photos/" + gridPhoto.file + ".jpg"); err != nil {
		t.Fatal("grid photo missing")
	}
}

func TestVersionCompareAndAssetName(t *testing.T) {
	cases := []struct {
		remote, local string
		want          bool
	}{
		{"1.1", "1.0", true},
		{"1.0", "1.0", false},
		{"1.0.1", "1.0", true},
		{"0.9", "1.0", false},
		{"2.0", "1.9", true},
		{"1.10", "1.9", true},
	}
	for _, c := range cases {
		if got := isNewerVersion(c.remote, c.local); got != c.want {
			t.Fatalf("isNewerVersion(%s,%s) = %v, want %v", c.remote, c.local, got, c.want)
		}
	}
	if m := winAssetRe.FindStringSubmatch("LMU-Scheduler-Windows-v1.2.exe"); m == nil || m[1] != "1" || m[2] != "2" {
		t.Fatalf("asset regex failed on valid name: %v", m)
	}
	if winAssetRe.MatchString("LMU-Scheduler-v1.3.apk") {
		t.Fatal("asset regex must not match the Android APK")
	}
	if winAssetRe.MatchString("LMU-Scheduler-Windows-v1.2.apk") {
		t.Fatal("asset regex must not match an .apk")
	}
}

func TestParseBadgesAndDuration(t *testing.T) {
	now := time.Date(2026, 12, 2, 20, 0, 0, 0, time.UTC)
	card := `<li class="scheduled-race-card">
		<span class="tier-badge">beginner</span>
		<h4>LMGT3 Fixed</h4>
		<i class="fa-route"></i></span><hr class="hr"><span>Fuji Wec 2023</span>
		<i class="fa-timer"></i></span><hr class="hr"><span>1 hour 13 minutes</span>
		<span>2 Dec at 8:10pm</span><span>2 Dec at 9:10pm</span><span>2 Dec at 12:05am</span>
	</li>`
	starts := parseBadges(card, now)
	want := []string{"2026-12-02T20:10:00Z", "2026-12-02T21:10:00Z", "2026-12-03T00:05:00Z"}
	if len(starts) != len(want) {
		t.Fatalf("starts = %v", starts)
	}
	for i := range want {
		if starts[i] != want[i] {
			t.Fatalf("starts[%d] = %s, want %s", i, starts[i], want[i])
		}
	}
	if d := parseDurationMin(card); d != 73 {
		t.Fatalf("duration = %d, want 73", d)
	}
	out := parseHome(card)
	if !strings.Contains(out, `"series":"LMGT3 Fixed"`) ||
		!strings.Contains(out, `"tier":"Bronze"`) ||
		!strings.Contains(out, `"track":"Fuji Wec 2023"`) {
		t.Fatalf("parseHome output off: %s", out)
	}
}

func TestUntilPrecise(t *testing.T) {
	base := int64(1_000_000_000)
	cases := []struct {
		aheadMs int64
		want    string
	}{
		{42_000, "in 42s"},
		{200_000, "in 3m 20s"},
		{3_909_000, "in 1h 05m 09s"},
		{183_840_000, "in 2d 3h 04m"},
		{-5_000, "in 0s"},
	}
	for _, c := range cases {
		if got := untilPrecise(base+c.aheadMs, base); got != c.want {
			t.Fatalf("untilPrecise(+%d) = %q, want %q", c.aheadMs, got, c.want)
		}
	}
}

func TestNextSlateAndBoundary(t *testing.T) {
	// 2026-12-03 08:44 JST == 2026-12-02 23:44 UTC: the next slate
	// drops at 2026-12-03 00:00 UTC == 09:00 JST.
	jst := time.FixedZone("JST", 9*3600)
	now := time.Date(2026, 12, 3, 8, 44, 0, 0, jst)
	wantSlate := time.Date(2026, 12, 3, 0, 0, 0, 0, time.UTC).UnixMilli()
	if got := nextSlateMs(now.UnixMilli()); got != wantSlate {
		t.Fatalf("nextSlateMs = %d, want %d", got, wantSlate)
	}
	// Boundary refresh fires at 00:05 UTC: 21 minutes after 23:44 UTC.
	if d := nextBoundaryDelay(now); d != 21*time.Minute {
		t.Fatalf("nextBoundaryDelay = %v, want 21m", d)
	}
	// Just after a boundary (00:06 UTC), the next one is ~24 h away.
	after := time.Date(2026, 12, 3, 0, 6, 0, 0, time.UTC)
	if d := nextBoundaryDelay(after); d != 23*time.Hour+59*time.Minute {
		t.Fatalf("nextBoundaryDelay(after) = %v, want 23h59m", d)
	}
	// The empty-state text carries the local slate time.
	old := time.Local
	time.Local = jst
	defer func() { time.Local = old }()
	if txt := noMoreStartsText(now.UnixMilli()); !strings.Contains(txt, "new slate at 09:00") {
		t.Fatalf("noMoreStartsText = %q, want it to name 09:00", txt)
	}
}
