"""Tests of the covers data (config/<cc>/covers) and of the Albanian villages.
Run: python3 -m unittest discover scripts/tests"""
import csv
import datetime
import glob
import os
import unittest
from collections import defaultdict

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")


def read(*path):
    with open(os.path.join(ROOT, *path), newline="", encoding="utf-8") as f:
        return list(csv.DictReader(f))


class CoversDataTest(unittest.TestCase):
    def check(self, cc):
        sites = read("config", cc, "covers", "sites.csv")
        schedule = read("config", cc, "covers", "schedule.csv")
        providers = [r for p in glob.glob(os.path.join(ROOT, "config", cc, "providers", "*.csv"))
                     for r in csv.DictReader(open(p, encoding="utf-8"))]
        demo = {r["NAME"]: r for r in read("config", cc, "geography", "demographics.csv")}
        zips = {r["NAME"]: r for r in read("config", cc, "geography", "zipcodes.csv")}
        return sites, schedule, providers, demo, zips

    def test_sites_are_15_settlements_without_a_unit_served_by_the_hospital(self):
        for cc, count in (("gr", 15), ("al", 15)):
            sites, schedule, providers, demo, zips = self.check(cc)
            self.assertEqual(count, len(sites))
            cities = {p["city"] for p in providers}
            ids = {p["id"] for p in providers if "-H-" in p["id"]}
            for s in sites:
                self.assertIn(s["VILLAGE"], demo)
                self.assertNotIn(s["VILLAGE"], cities)
                self.assertIn(s["FACILITY"], ids)
                self.assertEqual(float(zips[s["VILLAGE"]]["LAT"]), float(s["LAT"]))
                self.assertEqual(float(zips[s["VILLAGE"]]["LON"]), float(s["LON"]))
                self.assertEqual(int(demo[s["VILLAGE"]]["TOT_POP"]), int(s["POPULATION"]))

    def test_every_site_is_visited_twice_a_month_in_the_years_2025_and_2026(self):
        for cc in ("gr", "al"):
            sites, schedule, providers, demo, zips = self.check(cc)
            by_site = defaultdict(list)
            for r in schedule:
                by_site[r["VILLAGE"]].append(datetime.date.fromisoformat(r["DATE"]))
            self.assertEqual({s["VILLAGE"] for s in sites}, set(by_site))
            for village, days in by_site.items():
                self.assertEqual(48, len(days), village)
                self.assertEqual(datetime.date(2025, 1, 1) <= min(days), True)
                self.assertTrue(max(days) <= datetime.date(2026, 12, 31))
                self.assertEqual(1, len({d.weekday() for d in days}), village)
                per_month = defaultdict(list)
                for d in days:
                    per_month[(d.year, d.month)].append((d.day - 1) // 7)
                weeks = {tuple(sorted(w)) for w in per_month.values()}
                self.assertTrue(weeks in ({(0, 2)}, {(1, 3)}), (village, weeks))

    def test_routes_visit_two_or_three_villages_in_a_day_without_overlap(self):
        for cc in ("gr", "al"):
            sites, schedule, providers, demo, zips = self.check(cc)
            by_route = defaultdict(list)
            for r in schedule:
                by_route[(r["DATE"], r["ROUTE"])].append(r)
            for key, rows in by_route.items():
                self.assertLessEqual(len(rows), 3, key)
                rows.sort(key=lambda r: r["START"])
                for a, b in zip(rows, rows[1:]):
                    self.assertLess(a["END"], b["START"])
            self.assertTrue(all(len(rows) >= 2 for rows in by_route.values()))  # several a day

    def test_teams_are_hospital_doctors_and_no_doctor_is_in_two_places_at_once(self):
        for cc in ("gr", "al"):
            sites, schedule, providers, demo, zips = self.check(cc)
            busy = defaultdict(set)
            for r in schedule:
                team = r["TEAM"].split(";")
                self.assertTrue(1 <= len(team) <= 3)
                self.assertEqual(len(team), len(set(team)))
                for member in team:
                    unit, number = member.split("#")
                    self.assertIn("-H-", unit)
                    self.assertTrue(1 <= int(number) <= 6)
                    busy[(r["DATE"], member)].add(r["ROUTE"])
            for key, routes in busy.items():
                self.assertEqual(1, len(routes), key)

    def test_the_drive_between_stops_takes_half_an_hour_to_an_hour_and_a_half(self):
        for cc in ("gr", "al"):
            sites, schedule, providers, demo, zips = self.check(cc)
            by_route = defaultdict(list)
            for r in schedule:
                by_route[(r["DATE"], r["ROUTE"])].append(r)
            for rows in by_route.values():
                rows.sort(key=lambda r: r["START"])
                for a, b in zip(rows, rows[1:]):
                    gap = (datetime.datetime.strptime(b["START"], "%H:%M")
                           - datetime.datetime.strptime(a["END"], "%H:%M")).seconds / 3600
                    self.assertTrue(0.5 <= gap <= 1.5, (a, b))
                first = datetime.datetime.strptime(rows[0]["START"], "%H:%M")
                self.assertGreaterEqual((first - datetime.datetime(1900, 1, 1, 8, 30)).seconds / 3600, 0.5)

    def test_exams_last_two_and_a_half_hours(self):
        sites, schedule, providers, demo, zips = self.check("gr")
        for r in schedule:
            start = datetime.datetime.strptime(r["START"], "%H:%M")
            end = datetime.datetime.strptime(r["END"], "%H:%M")
            self.assertEqual(150, (end - start).seconds // 60)

    def test_albanian_patients_live_in_the_58_villages_of_finiq(self):
        sites, schedule, providers, demo, zips = self.check("al")
        self.assertEqual(58, len(demo))
        self.assertEqual(set(demo), set(zips))
        self.assertEqual(11413, sum(int(r["TOT_POP"]) for r in demo.values()))
        units = {"Dhivër": 12, "Mesopotam": 15, "Livadhja": 15, "Aliko": 10, "Finiq": 6}
        by_zip = defaultdict(int)
        for r in zips.values():
            by_zip[r["ZCTA5"]] += 1
        self.assertEqual(sorted(units.values()), sorted(by_zip.values()))
        for r in zips.values():
            self.assertTrue(39.7 < float(r["LAT"]) < 40.0 and 19.95 < float(r["LON"]) < 20.32, r)


class CoversRulesTest(unittest.TestCase):
    def test_a_cover_diagnoses_22_conditions_that_modules_leave_waiting(self):
        import json
        rows = read("config", "common", "covers", "conditions.csv")
        codes = [r["CODE"] for r in rows]
        self.assertEqual(len(codes), len(set(codes)))
        self.assertEqual({"DIAGNOSE", "REFER"}, {r["ACTION"] for r in rows})
        self.assertEqual(22, sum(1 for r in rows if r["ACTION"] == "DIAGNOSE"))
        waiting = set()
        for root in ("src/main/resources/modules", "config/common/modules", "config/gr/modules",
                     "config/al/modules"):
            for path in glob.glob(os.path.join(ROOT, root, "**", "*.json"), recursive=True):
                try:
                    with open(path, encoding="utf-8") as f:
                        states = json.load(f).get("states", {})
                except ValueError:
                    continue
                for s in states.values():
                    if s.get("type") == "ConditionOnset" and s.get("target_encounter"):
                        waiting.update(c["code"] for c in s.get("codes", [])[:1])
        self.assertFalse(set(codes) - waiting, "not a waiting condition of any module")

    def test_findings_use_vital_signs_that_exist(self):
        with open(os.path.join(ROOT, "src/main/java/org/mitre/synthea/world/concepts/VitalSign.java"),
                  encoding="utf-8") as f:
            source = f.read()
        rows = read("config", "common", "covers", "findings.csv")
        self.assertTrue(rows)
        for r in rows:
            self.assertIn(" " + r["VITAL"] + ",", source.replace(";", ","))
            self.assertIn(r["COMPARE"], (">", ">=", "<", "<="))
            float(r["VALUE"])


if __name__ == "__main__":
    unittest.main()
