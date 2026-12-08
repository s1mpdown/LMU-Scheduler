#!/usr/bin/env python3
import unittest
from datetime import datetime, timezone

from fetch_schedule import parse_cards, parse_home

NOW = datetime(2026, 12, 9, 0, 0, 20, tzinfo=timezone.utc)
DAILY = "/event/daily/11111111-1111-4111-8111-111111111111"
SPECIAL = "/event/specialevent/22222222-2222-4222-8222-222222222222"


class ParseCardsTest(unittest.TestCase):
    def test_daily_card(self):
        races, specials = parse_cards(
            [(DAILY, ["BEGINNER", "LMGT3 Fixed", "Bahrain", "WEC",
                      "20M", "12M"])], NOW)
        self.assertEqual(specials, [])
        self.assertEqual(len(races), 1)
        r = races[0]
        self.assertEqual(r["tier"], "Bronze")
        self.assertEqual(r["tier_raw"], "beginner")
        self.assertEqual(r["series"], "LMGT3 Fixed")
        self.assertEqual(r["track"], "Bahrain · WEC")
        self.assertEqual(r["duration_min"], 20)
        # 00:00:20 + 12m, rounded to the minute boundary.
        self.assertEqual(r["starts_utc"], ["2026-12-09T00:12:00Z"])
        self.assertEqual(r["url"], "https://racecontrol.gg" + DAILY)
        self.assertFalse(r["dlc_required"])

    def test_dlc_and_duplicated_responsive_text(self):
        seq = ["ADVANCED", "DLC REQUIRED", "One Stint Sprint", "Daytona",
               "Road Course", "40M", "1H 1M"]
        races, _ = parse_cards([(DAILY, seq + seq)], NOW)
        self.assertEqual(len(races), 1)
        self.assertEqual(races[0]["tier"], "Gold")
        self.assertTrue(races[0]["dlc_required"])
        self.assertEqual(races[0]["starts_utc"], ["2026-12-09T01:01:00Z"])

    def test_special_far_countdown(self):
        _, specials = parse_cards(
            [(SPECIAL, ["INTERMEDIATE", "2.4H Le Mans", "Le Mans",
                        "24H Layout", "2H 24M", "5D 2H"])], NOW)
        self.assertEqual(len(specials), 1)
        s = specials[0]
        self.assertEqual(s["tier"], "Special")
        self.assertEqual(s["tier_raw"], "intermediate")
        self.assertEqual(s["duration_min"], 144)
        self.assertEqual(s["starts_utc"], ["2026-12-14T02:00:00Z"])

    def test_grouping_and_href_dedupe(self):
        a = (DAILY, ["BEGINNER", "LMGT3 Fixed", "Bahrain", "WEC",
                     "20M", "12M"])
        b = ("/event/daily/33333333-3333-4333-8333-333333333333",
             ["BEGINNER", "LMGT3 Fixed", "Bahrain", "WEC", "20M", "42M"])
        races, _ = parse_cards([a, a, b], NOW)
        self.assertEqual(len(races), 1)
        self.assertEqual(races[0]["starts_utc"],
                         ["2026-12-09T00:12:00Z", "2026-12-09T00:42:00Z"])
        self.assertTrue(races[0]["url"].endswith("111111111111"))

    def test_parse_home_html(self):
        html = f"""
        <a href="{DAILY}"><div><span>BEGINNER</span><span>LMGT3 Fixed</span>
        <span>Bahrain</span><span>WEC</span><span>20M</span><span>12M</span>
        </div></a>
        <a href="{SPECIAL}"><span>ADVANCED</span><span>2.4H Watkins Glen</span>
        <span>Watkins Glen</span><span>GP</span><span>1H</span>
        <span>1D 2H</span></a>
        <a href="/schedule"><span>Schedule</span></a>"""
        races, specials = parse_home(html, NOW)
        self.assertEqual(len(races), 1)
        self.assertEqual(len(specials), 1)
        self.assertEqual(specials[0]["starts_utc"],
                         ["2026-12-10T02:00:00Z"])

    def test_maintenance_page_yields_nothing(self):
        races, specials = parse_home(
            "<h1>UNDERGOING MAINTENANCE</h1>", NOW)
        self.assertEqual((races, specials), ([], []))


if __name__ == "__main__":
    unittest.main()
