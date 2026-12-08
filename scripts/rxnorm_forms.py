#!/usr/bin/env python3
"""Build config/common/rxnorm_forms.csv: the RxNorm dose form of every drug the modules can prescribe.

The codes are read from the MedicationOrder states of the module folders (upstream and the country
copies); the form comes from the RxNav REST service (related concepts of type DF, the dose form;
a pack gets its first form, a drug without one gets an empty value). Run it again only when the
modules change:  python3 scripts/rxnorm_forms.py
"""
import csv
import glob
import json
import os
import sys
import time
import urllib.request

RXNAV = "https://rxnav.nlm.nih.gov/REST/rxcui/%s/related.json?tty=DF"
FOLDERS = ["src/main/resources/modules", "config/common/modules", "config/gr/modules",
           "config/al/modules"]
OUT = os.path.join("config", "common", "rxnorm_forms.csv")


def medication_codes():
    codes = {}
    for folder in FOLDERS:
        for path in glob.glob(os.path.join(folder, "**", "*.json"), recursive=True):
            with open(path, encoding="utf-8") as f:
                try:
                    module = json.load(f)
                except ValueError:
                    continue
            for state in (module.get("states") or {}).values():
                if state.get("type") in ("MedicationOrder", "MedicationStart"):
                    for code in state.get("codes", []):
                        if code.get("system") == "RxNorm":
                            codes[code["code"]] = code.get("display", "")
    return codes


def dose_form(code):
    for attempt in range(4):
        try:
            with urllib.request.urlopen(RXNAV % code, timeout=30) as response:
                data = json.load(response)
            for group in data.get("relatedGroup", {}).get("conceptGroup", []) or []:
                for concept in group.get("conceptProperties", []) or []:
                    return concept["name"]
            return ""
        except OSError:
            time.sleep(2 * (attempt + 1))
    raise RuntimeError("RxNav did not answer for " + code)


def main():
    codes = medication_codes()
    with open(OUT, "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f, lineterminator="\n")
        writer.writerow(["CODE", "FORM"])
        for code in sorted(codes, key=int):
            writer.writerow([code, dose_form(code)])
            time.sleep(0.05)
    print("%d codes -> %s" % (len(codes), OUT))
    return 0


if __name__ == "__main__":
    sys.exit(main())
