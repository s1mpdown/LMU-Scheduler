#!/usr/bin/env python3
"""
LMU Race Schedule fetcher.

Reads RaceControl.gg's public homepage, whose "Upcoming Daily Races" section
server-renders one card per series with: tier badge (beginner / intermediate /
advanced), series name, duration, track, and a marquee of upcoming start-time
badges like "2 Dec at 5:50pm".

Timezone note: the site renders badge times in UTC (verified empirically:
the first badge on each card lands minutes after fetch time when read as UTC;
Europe/London equals UTC in winter, so the two are indistinguishable and both
read correctly as UTC in December).

Output: clean JSON with start times as UTC ISO timestamps.
Tier mapping: beginner -> Bronze, intermediate -> Silver, advanced -> Gold.

Special Events: Studio 397's official special events (e.g. 6 Hours of
Silverstone) are NOT listed anywhere parseable on the public site (checked
homepage, /events index, /events keyword search on 2026-12-02) - they are
published in-game only. The output therefore carries "specials": [] plus a
note; the Android app merges an optional hand-seeded specials file on top.
"""
import json
import re
import sys
import urllib.request
from datetime import datetime, timedelta, timezone

HOME_URL = "https://racecontrol.gg/"
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/126.0 Safari/537.36")

TIER_MAP = {"beginner": "Bronze", "intermediate": "Silver", "advanced": "Gold"}
MONTHS = {m: i + 1 for i, m in enumerate(
    ["Jan", "Feb", "Mar", "Apr", "May", "Jun",
     "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"])}

BADGE_RE = re.compile(
    r'(\d{1,2})\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\s+at\s+'
    r'(\d{1,2}):(\d{2})\s*(am|pm)', re.I)


def fetch(url: str) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=40) as r:
        return r.read().decode("utf-8", errors="replace")


def parse_duration_min(card_html: str):
    # Anchor to the Duration row (fa-timer icon), same pattern as Track:
    # the card contains other digits (image filenames, badge times).
    m = re.search(r'fa-timer.*?</span>\s*<hr[^>]*>\s*<span[^>]*>\s*([^<]+)',
                  card_html, re.S)
    text = m.group(1) if m else card_html
    hm = re.search(r'(\d+)\s*h(?:ours?)?\s*(?:(\d+)\s*m(?:inutes?)?)?', text, re.I)
    if hm:
        return int(hm.group(1)) * 60 + int(hm.group(2) or 0)
    mm = re.search(r'(\d+)\s*minutes?', text, re.I)
    return int(mm.group(1)) if mm else None


def parse_badges(card_html: str, now_utc: datetime):
    """Turn the marquee badges into ordered UTC datetimes.

    Badges are listed in start order. Dates roll forward: whenever a badge's
    datetime would be earlier than the previous badge's, advance the day.
    The first badge is anchored to the labelled day/month in the current
    year, rolled a year forward if it lands far in the past.
    """
    out = []
    prev = None
    for m in BADGE_RE.finditer(card_html):
        day, mon, hh, mm, ap = (int(m.group(1)), MONTHS[m.group(2).title()],
                                int(m.group(3)), int(m.group(4)),
                                m.group(5).lower())
        if ap == "pm" and hh != 12:
            hh += 12
        if ap == "am" and hh == 12:
            hh = 0
        dt = datetime(now_utc.year, mon, day, hh, mm, tzinfo=timezone.utc)
        if prev is None:
            # Anchor: if the labelled slot is >12h in the past, it belongs
            # to the next day/year cycle, not a stale slot.
            while dt < now_utc - timedelta(hours=12):
                dt += timedelta(days=1)
        else:
            while dt <= prev:
                dt += timedelta(days=1)
        out.append(dt)
        prev = dt
    return out


def parse_home(html: str, now_utc: datetime):
    cards = re.findall(r'scheduled-race-card.*?</li>', html, re.S)
    races = []
    for c in cards:
        tier_m = re.search(r'tier-badge.*?>\s*(beginner|intermediate|advanced)',
                           c, re.S | re.I)
        name_m = re.search(r'<h4[^>]*>([^<]+)</h4>', c)
        if not tier_m or not name_m:
            continue
        # Track is the value span after the "Track" label row.
        track_m = re.search(r'fa-route.*?</span>\s*<hr[^>]*>\s*<span[^>]*>\s*([^<]+)',
                            c, re.S)
        starts = parse_badges(c, now_utc)
        races.append({
            "tier": TIER_MAP[tier_m.group(1).lower()],
            "tier_raw": tier_m.group(1).lower(),
            "series": name_m.group(1).strip(),
            "track": track_m.group(1).strip() if track_m else "",
            "duration_min": parse_duration_min(c),
            "starts_utc": [d.strftime("%Y-%m-%dT%H:%M:%SZ") for d in starts],
        })
    return races


def main():
    now = datetime.now(timezone.utc)
    html = fetch(HOME_URL)
    races = parse_home(html, now)
    data = {
        "generated_at_utc": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "source": HOME_URL + " (Upcoming Daily Races section)",
        "timezone_note": "Badge times on racecontrol.gg read as UTC.",
        "specials": [],
        "specials_note": ("Official LMU Special Events are not listed on the "
                          "public RaceControl site (in-game only) as of "
                          "2026-12-02; see specials_seed.json for hand-seeded "
                          "entries."),
        "races": races,
    }
    out = sys.argv[1] if len(sys.argv) > 1 else "schedule.json"
    with open(out, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
    total_slots = sum(len(r["starts_utc"]) for r in races)
    print(f"parsed {len(races)} series, {total_slots} upcoming slots -> {out}")
    for r in races:
        first = r["starts_utc"][0] if r["starts_utc"] else "-"
        print(f"  {r['tier']:<6} {r['series'][:42]:<42} {r['track'][:28]:<28} "
              f"{r['duration_min']}min  next {first}")


if __name__ == "__main__":
    main()
