package main

// Display-time formatting — a port of the Android app's util/TimeFmt.kt.
// All display times are device-local (Ari's PC lives in JST).

import (
	"fmt"
	"time"
)

// dayTime: "Thu 3 Dec · 04:15" (Android pattern "EEE d MMM · HH:mm").
func dayTime(ms int64) string {
	return time.UnixMilli(ms).Local().Format("Mon 2 Jan · 15:04")
}

// day: "Thu 3 Dec".
func dayFmt(ms int64) string {
	return time.UnixMilli(ms).Local().Format("Mon 2 Jan")
}

// clockHM: "4:16" — the pinned card's clock, mirroring the phone widget
// (12-hour, no AM/PM marker).
func clockHM(t time.Time) string {
	return t.Format("3:04")
}

// durationText: "20 min" / "1 h" / "1 h 13 min" / "2 h 24 min".
func durationText(minutes int) string {
	if minutes < 60 {
		return fmt.Sprintf("%d min", minutes)
	}
	h, m := minutes/60, minutes%60
	if m == 0 {
		return fmt.Sprintf("%d h", h)
	}
	return fmt.Sprintf("%d h %d min", h, m)
}

// noMoreStartsText: the honest empty state for a series whose public
// preview starts have all run out. The signed-out homepage only ever
// shows the next few races, so there is no slate-drop time to name —
// the next hourly refresh refills it.
func noMoreStartsText(nowMs int64) string {
	return "No more starts in the public preview · refreshes hourly"
}

// untilPrecise: seconds-precision countdown — Ari's rule: "in 3m 20s",
// never a rounded "in 3 min". Formats: "in 42s" / "in 3m 20s" /
// "in 1h 04m 09s" / "in 2d 3h 04m" (seconds dropped past a day).
func untilPrecise(targetMs, nowMs int64) string {
	diff := targetMs - nowMs
	if diff < 0 {
		diff = 0
	}
	totalSec := diff / 1000
	d := totalSec / 86400
	h := (totalSec % 86400) / 3600
	m := (totalSec % 3600) / 60
	s := totalSec % 60
	switch {
	case d > 0:
		return fmt.Sprintf("in %dd %dh %02dm", d, h, m)
	case h > 0:
		return fmt.Sprintf("in %dh %02dm %02ds", h, m, s)
	case m > 0:
		return fmt.Sprintf("in %dm %02ds", m, s)
	default:
		return fmt.Sprintf("in %ds", s)
	}
}
