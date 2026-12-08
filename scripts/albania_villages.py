#!/usr/bin/env python3
"""Split the five administrative units of Bashkia Finiq into their villages.

Reads the unit rows of config/al/geography/{demographics,zipcodes}.csv (one per unit, at its seat)
and writes one row per village: the unit's population split equally between its villages (the
remainder goes to the seat), the unit's distributions and postal code, and the village's
GeoNames coordinates. INSTAT publishes no village populations in the tables used, so the equal
split is an assumption.

Village lists: English Wikipedia, articles Dhivër, Mesopotam, Livadhe, Aliko and Finiq (the
administrative units of the former communes). Coordinates: GeoNames country dump AL.zip.
Usage: python3 scripts/albania_villages.py [GeoNames AL.txt] [units demographics] [units zipcodes]
The two unit files default to the files in config/al/geography; give the copies of the unit
rows if the files already hold villages.
"""
import csv
import sys

# unit -> villages as written on Wikipedia; the value after "=" is the GeoNames name when it differs
UNITS = {
    "Dhivër": ["Dhivër", "Rumanxë", "Memoraq", "Navaricë", "Dermish=Dërmish", "Leshnicë e Sipërme=Leshnica e Sipërme",
               "Leshnicë e Poshtme=Leshnica e Poshtme", "Janicat", "Llupsat", "Cerkovicë", "Shëndre", "Maliçan"],
    "Mesopotam": ["Mesopotam", "Ardhasovë", "Bistricë", "Brajlat=Brailat", "Dhrovjan=Dhrovian", "Fitore",
                  "Kardhikaq", "Kostar", "Kranë=Krane", "Krongj", "Livinë", "Muzinë", "Pecë", "Sirakat",
                  "Velahovë"],
    "Livadhja": ["Livadhja", "Kulluricë", "Llazat", "Kalcat", "Kodër", "Lefter Talo", "Vagalat", "Gravë",
                 "Qesarat", "Komat", "Karroq", "Grazhdan", "Zminec", "Sopik", "Pandalejmon=Pandelejmon"],
    "Aliko": ["Aliko", "Çaush", "Dritas", "Halo", "Jermë", "Neohor", "Pllakë", "Rahullë", "Tremul",
              "Vurgu i Ri"],
    "Finiq": ["Finiq", "Buronjë", "Çlirim", "Vrion", "Karahaxhë=Karahaxh", "Bregas"],
}
FINIQ_GEONAMES_ID = "10944423"


def read(path):
    with open(path, newline="", encoding="utf-8") as f:
        return list(csv.DictReader(f)), next(csv.reader(open(path, encoding="utf-8")))


def main(argv):
    geonames = argv[1]
    demo_path = argv[2] if len(argv) > 2 else "config/al/geography/demographics.csv"
    zip_path = argv[3] if len(argv) > 3 else "config/al/geography/zipcodes.csv"
    units, demo_header = read(demo_path)
    zips, zip_header = read(zip_path)
    unit_demo = {r["NAME"]: r for r in units}
    unit_zip = {r["NAME"]: r for r in zips}
    places, nearby = {}, {}
    with open(geonames, newline="", encoding="utf-8") as f:
        for r in csv.reader(f, delimiter="\t", quotechar=None):
            if not r[7].startswith("PPL"):
                continue
            if r[11] == FINIQ_GEONAMES_ID:
                places.setdefault(r[1], (r[4], r[5]))
            elif 39.70 <= float(r[4]) <= 40.0 and 19.95 <= float(r[5]) <= 20.32:
                nearby.setdefault(r[1], (r[4], r[5]))  # GeoNames files Buronjë under Delvinë
    for name, point in nearby.items():
        places.setdefault(name, point)
    new_demo, new_zip, missing = [], [], []
    for unit, villages in UNITS.items():
        base = unit_demo[unit]
        total = int(base["TOT_POP"])
        share = total // len(villages)
        for k, entry in enumerate(villages):
            name, _, geo = entry.partition("=")
            geo = geo or name
            if geo not in places:
                missing.append(entry)
                continue
            row = dict(base)
            population = share + (total - share * len(villages) if k == 0 else 0)
            row.update({"ID": "%s%02d" % (base["ID"], k + 1), "NAME": name,
                        "POPESTIMATE2015": population, "TOT_POP": population})
            new_demo.append(row)
            z = dict(unit_zip[unit])
            z.update({"NAME": name, "LAT": places[geo][0], "LON": places[geo][1]})
            new_zip.append(z)
    if missing:
        sys.exit("no GeoNames place for: " + ", ".join(missing))
    for path, header, rows in (("config/al/geography/demographics.csv", demo_header, new_demo),
                               ("config/al/geography/zipcodes.csv", zip_header, new_zip)):
        with open(path, "w", newline="", encoding="utf-8") as f:
            w = csv.DictWriter(f, fieldnames=header, lineterminator="\n")
            w.writeheader()
            w.writerows(rows)
    print("%d villages, population %d" % (len(new_demo), sum(int(r["TOT_POP"]) for r in new_demo)))


if __name__ == "__main__":
    main(sys.argv)
