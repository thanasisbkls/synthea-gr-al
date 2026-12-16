"""Tests of the table of visits that can take place at a cover (config/<cc>/covers/visits.csv).
Run: python3 -m unittest discover scripts/tests"""
import csv
import os
import sys
import unittest

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
sys.path.insert(0, os.path.join(ROOT, "scripts"))
import covers_visits  # noqa: E402


def read(*path):
    with open(os.path.join(ROOT, *path), newline="", encoding="utf-8") as f:
        return list(csv.DictReader(f))


class CoversVisitsTest(unittest.TestCase):
    def test_the_table_matches_the_modules(self):
        for cc in ("gr", "al"):
            stored = read("config", cc, "covers", "visits.csv")
            built = [{k: str(v) for k, v in row.items()} for row in covers_visits.build(cc)]
            self.assertEqual(built, stored, "rerun scripts/covers_visits.py " + cc)

    def test_every_hospital_procedure_is_a_procedure_of_some_module(self):
        # a mistyped code would hold nothing back at a cover
        used = set()
        for cc in ("gr", "al"):
            for module in covers_visits.load_modules(cc).values():
                for state in module["states"].values():
                    if state["type"] == "Procedure":
                        used.update(str(c.get("code")) for c in state.get("codes", []))
        listed = read("config", "common", "covers", "hospital_procedures.csv")
        self.assertTrue(listed)
        for row in listed:
            self.assertIn(row["CODE"], used, row["DISPLAY"])

    def test_the_verdicts_follow_the_rules(self):
        excluded = covers_visits.hospital_only()
        for cc in ("gr", "al"):
            rows = read("config", cc, "covers", "visits.csv")
            self.assertTrue(any(r["VERDICT"] == "yes" for r in rows))
            for r in rows:
                if r["KIND"] == "wellness":
                    self.assertEqual("Encounter Module", r["MODULE"])
                    continue
                self.assertIn(r["CLASS"], covers_visits.CLASSES)
                self.assertIn(r["CODE"], covers_visits.KINDS)
                if r["VERDICT"] == "yes":
                    self.assertEqual("0", r["TIMED"], r)
                    self.assertNotIn(r["MODULE"], excluded, r)
                    if r["KIND"] == "check":
                        self.assertEqual("0", r["TESTS"], r)
                else:
                    self.assertTrue(r["WHY"], r)

    def test_a_symptom_or_problem_visit_may_have_tests(self):
        rows = read("config", "gr", "covers", "visits.csv")
        self.assertTrue(any(r["VERDICT"] == "yes" and int(r["TESTS"]) > 0 for r in rows))

    def test_every_excluded_module_has_a_reason_and_exists(self):
        excluded = covers_visits.hospital_only()
        names = {"%s Module" % m["name"] for m in covers_visits.load_modules("gr").values()}
        for module, reason in excluded.items():
            self.assertIn(module, names)
            self.assertTrue(reason.strip(), module)


if __name__ == "__main__":
    unittest.main()
