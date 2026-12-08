#!/usr/bin/env python3
"""
LMU Race Schedule fetcher (reference twin).

RaceControl.gg's current public homepage is a client-rendered SPA. Signed
out, it shows a short public preview: six daily cards and four special-event
cards. Each card is an anchor to /event/daily/<uuid> or
/event/specialevent/<uuid>, and its rendered leaf text runs:

    tier, [DLC warning], series/event, track, layout, duration, countdown

There is no machine-readable timestamp or public API in that preview, so a
start is derived from the relative countdown at fetch time and rounded to
the nearest minute. Far-out specials are therefore approximate until a
later fetch sees them nearer. This fetcher never signs in and never reads
profile, rating, or results data.

Rendering uses Playwright's Chromium when available. The parser itself is
dependency-free and is covered by test_fetch_schedule.py.
"""
import json
import re
import sys
from datetime import datetime, timedelta, timezone
from html.parser import HTMLParser

HOME_URL = "https://racecontrol.gg/"
USER_AGENT = "LMU-Schedule-Widget/2.0 (personal schedule cache; hourly public preview)"

TIER_MAP = {"beginner": "Bronze", "intermediate": "Silver", "advanced": "Gold"}
TIERS = {"BEGINNER", "INTERMEDIATE", "ADVANCED"}
EVENT_HREF_RE = re.compile(r"/event/(daily|special(?:event)?)/[^/?#]+", re.I)
DURATION_RE = re.compile(r"^(?:(\d+)\s*H)?\s*(?:(\d+)\s*M)?$", re.I)
COUNTDOWN_RE = re.compile(
    r"^(?:(\d+)\s*D)?\s*(?:(\d+)\s*H)?\s*(?:(\d+)\s*M)?$", re.I)


def _clean(text):
    return re.sub(r"\s+", " ", text or "").strip()


def _dedupe_repeated(leaves):
    """Collapse responsive variants that repeat the whole leaf sequence."""
    n = len(leaves)
    for period in range(5, n // 2 + 1):
        if n % period:
            continue
        first = leaves[:period]
        if all(leaves[i:i + period] == first
               for i in range(period, n, period)):
            return first
    return leaves


def _parse_duration_min(text):
    m = DURATION_RE.match(_clean(text).upper())
    if not m or (m.group(1) is None and m.group(2) is None):
        return None
    return int(m.group(1) or 0) * 60 + int(m.group(2) or 0)


def _parse_countdown_min(text):
    m = COUNTDOWN_RE.match(_clean(text).upper())
    if not m or all(g is None for g in m.groups()):
        return None
    return (int(m.group(1) or 0) * 24 * 60 +
            int(m.group(2) or 0) * 60 + int(m.group(3) or 0))


def _round_to_minute(dt):
    epoch = dt.timestamp()
    return datetime.fromtimestamp(
        int((epoch + 30) // 60) * 60, tz=timezone.utc)


def _absolute_url(href):
    href = (href or "").strip()
    if href.startswith("/"):
        return "https://racecontrol.gg" + href
    return href


def parse_card(href, leaves, now_utc):
    """Parse one rendered event anchor into a contract race dict."""
    m = EVENT_HREF_RE.search(href or "")
    if not m:
        return None
    kind = m.group(1).lower()
    leaves = [_clean(x) for x in leaves]
    leaves = [x for x in leaves if x]
    leaves = _dedupe_repeated(leaves)
    if len(leaves) < 6:
        return None

    tier_raw = leaves[0].lower()
    if leaves[0].upper() not in TIERS:
        return None
    idx = 1
    dlc_required = False
    # Optional DLC warning sits between tier and series; tolerate the
    # label anywhere in the head of the card as wording may vary.
    while idx < len(leaves) and "DLC" in leaves[idx].upper():
        dlc_required = True
        idx += 1
    rest = leaves[idx:]
    if len(rest) < 5:
        return None
    duration_min = _parse_duration_min(rest[-2])
    countdown_min = _parse_countdown_min(rest[-1])
    if duration_min is None or countdown_min is None:
        return None
    series = rest[0]
    track_parts = []
    for part in rest[1:-2]:
        if "DLC" in part.upper():
            dlc_required = True
        elif part not in track_parts:
            track_parts.append(part)
    start = _round_to_minute(now_utc + timedelta(minutes=countdown_min))
    return {
        "tier": "Special" if kind.startswith("special") else TIER_MAP[tier_raw],
        "tier_raw": tier_raw,
        "series": series,
        "track": " · ".join(track_parts),
        "duration_min": duration_min,
        "starts_utc": [start.strftime("%Y-%m-%dT%H:%M:%SZ")],
        "url": _absolute_url(href),
        "dlc_required": dlc_required,
        "_kind": kind,
    }


def _group(cards):
    """Merge repeated runnings of the same series/event, earliest first."""
    groups = {}
    order = []
    for card in sorted(cards, key=lambda c: c["starts_utc"][0]):
        key = (card["tier"], card["series"].lower(), card["track"].lower(),
               card["duration_min"])
        if key not in groups:
            groups[key] = dict(card)
            order.append(key)
        else:
            g = groups[key]
            for s in card["starts_utc"]:
                if s not in g["starts_utc"]:
                    g["starts_utc"].append(s)
            g["starts_utc"].sort()
            g["dlc_required"] = g["dlc_required"] or card["dlc_required"]
            # url stays with the earliest start (cards are sorted).
    out = [groups[k] for k in order]
    for g in out:
        g.pop("_kind", None)
    out.sort(key=lambda c: c["starts_utc"][0])
    return out


def parse_cards(cards, now_utc):
    """cards: iterable of (href, leaf_text_sequence). Returns (races, specials)."""
    seen_hrefs = set()
    daily, specials = [], []
    for href, leaves in cards:
        url = _absolute_url(href)
        if url in seen_hrefs:
            continue
        seen_hrefs.add(url)
        card = parse_card(href, leaves, now_utc)
        if card is None:
            continue
        (specials if card["_kind"].startswith("special") else daily).append(card)
    return _group(daily), _group(specials)


class _AnchorParser(HTMLParser):
    """Collect event anchors and their leaf-element text, in order."""

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.cards = []
        self._stack = []       # (tag, href_or_None, leaf_texts, child_count)
        self._ignore_depth = 0

    def handle_starttag(self, tag, attrs):
        if tag in ("script", "style", "svg"):
            self._ignore_depth += 1
            return
        if self._ignore_depth:
            return
        href = dict(attrs).get("href") if tag == "a" else None
        if self._stack:
            t, h, leaves, kids = self._stack[-1]
            self._stack[-1] = (t, h, leaves, kids + 1)
        self._stack.append((tag, href, [], 0))

    def handle_startendtag(self, tag, attrs):
        if self._stack and not self._ignore_depth:
            t, h, leaves, kids = self._stack[-1]
            self._stack[-1] = (t, h, leaves, kids + 1)

    def handle_data(self, data):
        if self._ignore_depth or not self._stack:
            return
        text = _clean(data)
        if text:
            self._stack[-1][2].append(text)

    def handle_endtag(self, tag):
        if tag in ("script", "style", "svg"):
            if self._ignore_depth:
                self._ignore_depth -= 1
            return
        if self._ignore_depth:
            return
        # Pop to the matching open tag (tolerates void elements).
        for i in range(len(self._stack) - 1, -1, -1):
            if self._stack[i][0] == tag:
                popped = self._stack[i:]
                del self._stack[i:]
                break
        else:
            return
        for t, href, leaves, kids in popped:
            if t == "a" and href and EVENT_HREF_RE.search(href):
                self.cards.append((href, leaves))
            elif self._stack and leaves:
                # Bubble leaf text up so the anchor sees the sequence.
                self._stack[-1][2].extend(leaves)


def parse_home(html, now_utc):
    parser = _AnchorParser()
    parser.feed(html)
    return parse_cards(parser.cards, now_utc)


def fetch_rendered_home():
    """Render the public homepage with Playwright; clear error if absent."""
    try:
        from playwright.sync_api import sync_playwright
    except ImportError as exc:
        raise RuntimeError(
            "Playwright is not installed; install it (pip install playwright "
            "&& playwright install chromium) to render the RaceControl "
            "public homepage.") from exc
    try:
        with sync_playwright() as pw:
            browser = pw.chromium.launch(headless=True)
            try:
                context = browser.new_context(user_agent=USER_AGENT)
                page = context.new_page()
                page.goto(HOME_URL, wait_until="domcontentloaded",
                          timeout=30_000)
                page.wait_for_selector(
                    'a[href*="/event/daily/"]', timeout=25_000)
                page.wait_for_timeout(750)
                return page.content()
            finally:
                browser.close()
    except RuntimeError:
        raise
    except Exception as exc:
        raise RuntimeError(
            f"Could not render the RaceControl public homepage: {exc}"
        ) from exc


def main():
    now = datetime.now(timezone.utc)
    try:
        html = fetch_rendered_home()
    except RuntimeError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    races, specials = parse_home(html, now)
    if not races:
        print("error: no daily race cards found on the public homepage "
              "(maintenance page or layout change?)", file=sys.stderr)
        return 1
    data = {
        "generated_at_utc": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "source": HOME_URL + " (signed-out public preview cards)",
        "countdown_note": ("Starts are derived from the public cards' "
                           "relative countdowns at fetch time, rounded to "
                           "the minute; far-out specials are approximate."),
        "races": races,
        "specials": specials,
    }
    out = sys.argv[1] if len(sys.argv) > 1 else "schedule.json"
    with open(out, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
    print(f"parsed {len(races)} daily series, {len(specials)} specials -> {out}")
    for r in races + specials:
        print(f"  {r['tier']:<7} {r['series'][:42]:<42} "
              f"{r['track'][:28]:<28} {r['duration_min']}min  "
              f"next {r['starts_utc'][0]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
