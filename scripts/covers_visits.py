#!/usr/bin/env python3
"""Build config/<cc>/covers/visits.csv: which visit steps of the modules can take place at a cover.

A cover has doctors with minimal equipment, so a visit can take place there only if it is a
primary-care visit and nothing in it needs more than that. The table has one line per candidate
visit step: a step of a module (not a wellness step) that starts an ambulatory or outpatient
encounter of a primary-care kind: a symptom visit, a problem visit, or a regular check (a
follow-up or a check-up). For each step the script counts what can happen inside the visit
(from the step to the end of the encounter, submodules included): laboratory or imaging states
and the procedures of config/common/covers/hospital_procedures.csv (TESTS), procedures that take time (TIMED) and delays (DELAYS). The VERDICT is yes unless:

- a procedure that takes time is inside (surgery, dialysis and the like, and results that would
  land in a later step),
- the module is in config/common/covers/hospital_only.csv (visits that always take place at the
  hospital, with the reason),
- or the visit is a regular check (not a symptom or a problem visit) with a laboratory or imaging
  state inside. A symptom or problem visit may have tests: the module waits there and the person
  is referred.

The modules are the ones a run loads: src/main/resources/modules, then config/common/modules,
then config/<cc>/modules, a later file replacing an earlier one of the same path.
Usage: python3 scripts/covers_visits.py gr|al
"""
import csv
import json
import os
import sys

ROOT = os.path.join(os.path.dirname(__file__), "..")
CLASSES = ("ambulatory", "outpatient")
KINDS = {
    "185345009": "symptom",
    "185347001": "problem",
    "390906007": "check",
    "185349003": "check",
}
COLUMNS = ["MODULE", "STATE", "CLASS", "CODE", "DESCRIPTION", "KIND", "TESTS", "TIMED", "DELAYS",
           "VERDICT", "WHY"]
EQUIPMENT = ("laboratory", "imaging")


def load_modules(cc, root=ROOT):
    """The modules of a run, by path relative to the module folder."""
    modules = {}
    for folder in ("src/main/resources/modules", "config/common/modules",
                   "config/%s/modules" % cc):
        base = os.path.join(root, folder)
        for path, _, files in os.walk(base):
            for name in files:
                if name.endswith(".json"):
                    key = os.path.relpath(os.path.join(path, name), base)[:-5]
                    with open(os.path.join(path, name), encoding="utf-8") as f:
                        modules[key] = json.load(f)
    return modules


def targets(state):
    found = []
    if "direct_transition" in state:
        found.append(state["direct_transition"])
    for key in ("distributed_transition", "conditional_transition", "lookup_table_transition"):
        for option in state.get(key, []):
            found.append(option["transition"])
    for option in state.get("complex_transition", []):
        if "transition" in option:
            found.append(option["transition"])
        for part in option.get("distributions", []):
            found.append(part["transition"])
    return found


def hospital_procedures(root=ROOT):
    with open(os.path.join(root, "config", "common", "covers", "hospital_procedures.csv"),
              newline="", encoding="utf-8") as f:
        return {r["CODE"] for r in csv.DictReader(f)}


HOSPITAL_PROCEDURES = hospital_procedures()


def needs_equipment(state):
    kind = state["type"]
    if kind == "ImagingStudy":
        return True
    if kind == "Procedure":
        return any(str(c.get("code")) in HOSPITAL_PROCEDURES for c in state.get("codes", []))
    if kind == "DiagnosticReport":
        return any(o.get("category") in EQUIPMENT for o in state.get("observations", []))
    return kind in ("Observation", "MultiObservation") and state.get("category") in EQUIPMENT


def inside(modules, key, start, called):
    """What is inside the encounter that starts at a state, up to its end."""
    states = modules[key]["states"]
    seen = set()
    stack = [start]
    count = {"tests": 0, "timed": 0, "delays": 0}
    while stack:
        name = stack.pop()
        if name in seen or name not in states:
            continue
        seen.add(name)
        state = states[name]
        kind = state["type"]
        if kind == "EncounterEnd" or (kind == "Encounter" and name != start):
            continue
        stack.extend(targets(state))
        if needs_equipment(state):
            count["tests"] += 1
        if kind == "Delay":
            count["delays"] += 1
        if kind == "Procedure" and ("duration" in state or "distribution" in state):
            count["timed"] += 1
        if kind == "CallSubmodule" and state["submodule"] in modules \
                and state["submodule"] not in called:
            called.add(state["submodule"])
            part = inside(modules, state["submodule"], "Initial", called)
            for k in count:
                count[k] += part[k]
    return count


def hospital_only(root=ROOT):
    with open(os.path.join(root, "config", "common", "covers", "hospital_only.csv"),
              newline="", encoding="utf-8") as f:
        return {r["MODULE"]: r["REASON"] for r in csv.DictReader(f)}


def build(cc, root=ROOT):
    modules = load_modules(cc, root)
    excluded = hospital_only(root)
    rows = []
    for key in sorted(modules):
        module = modules[key]
        name = "%s Module" % module["name"]
        for state_name, state in sorted(module["states"].items()):
            if state["type"] != "Encounter" or state.get("wellness"):
                continue
            klass = state.get("encounter_class", "")
            code = state.get("codes", [{}])[0]
            if klass not in CLASSES or code.get("code") not in KINDS:
                continue
            kind = KINDS[code["code"]]
            found = inside(modules, key, state_name, set())
            why = "yes"
            if found["timed"]:
                why = "a procedure that takes time is inside"
            elif name in excluded:
                why = "hospital only: " + excluded[name]
            elif kind == "check" and found["tests"]:
                why = "a regular check with a laboratory or imaging step"
            rows.append({
                "MODULE": name, "STATE": state_name, "CLASS": klass, "CODE": code["code"],
                "DESCRIPTION": code.get("display", ""), "KIND": kind, "TESTS": found["tests"],
                "TIMED": found["timed"], "DELAYS": found["delays"],
                "VERDICT": "yes" if why == "yes" else "no",
                "WHY": "" if why == "yes" else why})
    # the routine wellness visit is scheduled by the Java encounter module, not by a module file.
    # It is a yes: the check-up takes place at the cover and the tests it needs become referrals
    rows.insert(0, {
        "MODULE": "Encounter Module", "STATE": "Encounter Module Scheduled Wellness",
        "CLASS": "wellness", "CODE": "", "DESCRIPTION": "Routine wellness visit",
        "KIND": "wellness", "TESTS": 0, "TIMED": 0, "DELAYS": 0, "VERDICT": "yes", "WHY": ""})
    return rows


def write(cc, root=ROOT):
    path = os.path.join(root, "config", cc, "covers", "visits.csv")
    rows = build(cc, root)
    with open(path, "w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, COLUMNS, lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    return path, rows


if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in ("gr", "al"):
        sys.exit(__doc__)
    out, table = write(sys.argv[1])
    yes = [r for r in table if r["VERDICT"] == "yes"]
    print("wrote %s: %d visit steps, %d can take place at a cover" % (out, len(table), len(yes)))
