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

// nextSlateMs: epoch ms of the next UTC midnight. racecontrol.gg's
// homepage only ever lists the remainder of the CURRENT UTC day, so
// that midnight is when the new day's slate is published — the moment
// a dried-up schedule refills.
func nextSlateMs(nowMs int64) int64 {
	t := time.UnixMilli(nowMs).UTC()
	mid := time.Date(t.Year(), t.Month(), t.Day(), 0, 0, 0, 0, time.UTC)
	return mid.Add(24 * time.Hour).UnixMilli()
}

// nextSlateLocalTime: "09:00" — the next slate drop in local time.
func nextSlateLocalTime(nowMs int64) string {
	return time.UnixMilli(nextSlateMs(nowMs)).Local().Format("15:04")
}

// noMoreStartsText: the honest empty state (Android v1.4 wording) for
// a series whose published starts have all run out.
func noMoreStartsText(nowMs int64) string {
	return "No more starts in today's published schedule · new slate at " +
		nextSlateLocalTime(nowMs)
}

// nextBoundaryDelay: time until the next 00:05 UTC refresh boundary.
// The new day's slate is live from 00:00 UTC; the five minutes of
// slack keep the boundary fetch from racing the publish.
func nextBoundaryDelay(now time.Time) time.Duration {
	u := now.UTC()
	cand := time.Date(u.Year(), u.Month(), u.Day(), 0, 5, 0, 0, time.UTC)
	if !cand.After(u) {
		cand = cand.Add(24 * time.Hour)
	}
	return cand.Sub(u)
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
