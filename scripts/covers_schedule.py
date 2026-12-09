#!/usr/bin/env python3
"""Build config/<cc>/covers/{sites,schedule}.csv: where and when doctors hold covers.

A cover is a community exam: a team of 1 to 3 doctors of the hospital travels to a settlement
that has no health care unit of its own. Sites are the SITE_COUNT most populous settlements of
config/<cc>/geography/demographics.csv whose name is not the city of any facility in
config/<cc>/providers. They are grouped into routes of 2 to 3 neighbouring settlements that are
visited on the same day, one after the other: the hospital, then each site (EXAM_HOURS of exam
each), with a drive between them of distance / DRIVE_KMH hours, kept between TRAVEL_MIN and
TRAVEL_MAX hours (mountain roads) and rounded to a quarter of an hour. A route is held twice a
month, in the 1st and 3rd or the 2nd and 4th week, on a weekday fixed per route. The team of a
route is HOSPITAL#n entries, doctors n of the hospital (team sizes rotate 1, 2, 3, 2), and no
doctor is in two places at once.
Usage: python3 scripts/covers_schedule.py gr|al
"""
import csv
import datetime
import glob
import math
import sys

START_DATE = datetime.date(2025, 1, 1)
END_DATE = datetime.date(2026, 12, 31)
DAY_START = datetime.time(8, 30)
EXAM_HOURS = 2.5
TRAVEL_MIN = 0.5
TRAVEL_MAX = 1.5
DRIVE_KMH = 25.0
SITE_COUNT = 15
DOCTORS = 6
ROUTE_MAX = 3
TEAM_SIZES = [1, 2, 3, 2]
WEEK_PAIRS = [(0, 2), (1, 3)]
COUNTRY = {
    "gr": {"municipality": "Δήμος Φιλιατών", "place": "Κέντρο οικισμού "},
    "al": {"municipality": "Bashkia Finiq", "place": "Qendra e fshatit "},
}


def read(path):
    with open(path, newline="", encoding="utf-8") as f:
        return list(csv.DictReader(f))


def distance(a, b):
    """Kilometres between two (lat, lon) points (haversine)."""
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 12742 * math.asin(math.sqrt(h))


def travel_hours(km):
    hours = min(TRAVEL_MAX, max(TRAVEL_MIN, km / DRIVE_KMH))
    return math.ceil(hours * 4 - 1e-9) / 4


def nth_weekday(year, month, weekday, n):
    first = datetime.date(year, month, 1)
    day = first + datetime.timedelta(days=(weekday - first.weekday()) % 7 + 7 * n)
    return day if day.month == month else None


def build(country):
    population = {r["NAME"]: int(r["TOT_POP"]) for r in read("config/%s/geography/demographics.csv" % country)}
    where = {r["NAME"]: (float(r["LAT"]), float(r["LON"])) for r in read("config/%s/geography/zipcodes.csv" % country)}
    county = read("config/%s/geography/demographics.csv" % country)[0]["CTYNAME"]
    cities, units = set(), []
    for path in sorted(glob.glob("config/%s/providers/*.csv" % country)):
        for r in read(path):
            cities.add(r["city"])
            if "hospitals" in path:
                units.append((r["id"], (float(r["LAT"]), float(r["LON"]))))
    candidates = sorted((n for n in population if n not in cities), key=lambda n: (-population[n], n))
    sites = sorted(candidates[:SITE_COUNT])
    served = {u[0]: [] for u in units}
    for name in sites:
        unit = min(units, key=lambda u: (distance(where[name], u[1]), u[0]))
        served[unit[0]].append(name)
    # routes: start at the site farthest from the unit, then the nearest unvisited neighbour
    routes = []
    for unit_id, names in sorted(served.items()):
        point = dict(units)[unit_id]
        left = sorted(names, key=lambda n: (-distance(where[n], point), n))
        while left:
            route = [left.pop(0)]
            while len(route) < ROUTE_MAX and left:
                nxt = min(left, key=lambda n: (distance(where[n], where[route[-1]]), n))
                route.append(nxt)
                left.remove(nxt)
            routes.append((unit_id, route))
    # one slot (weekday and week pair) per route; every unit of the team must be free in it
    busy, schedule = set(), []
    next_doctor = {u[0]: 0 for u in units}  # the doctors take turns, so that all of them go out
    unit_point = dict(units)
    for i, (unit_id, route) in enumerate(routes):
        size = TEAM_SIZES[i % len(TEAM_SIZES)]
        for slot in sorted(((w, p) for p in range(len(WEEK_PAIRS)) for w in range(5)),
                           key=lambda s: ((s[0] - i) % 5, s[1])):
            free = [d for d in range(1, DOCTORS + 1) if (unit_id, d, slot) not in busy]
            if len(free) < size:
                continue
            free.sort(key=lambda d: (d - 1 - next_doctor[unit_id]) % DOCTORS)
            next_doctor[unit_id] = (next_doctor[unit_id] + size) % DOCTORS
            team = ["%s#%d" % (unit_id, d) for d in free[:size]]
            for d in free[:size]:
                busy.add((unit_id, d, slot))
            schedule.append((i + 1, route, slot, team, unit_id))
            break
        else:
            raise SystemExit("no free slot for the route of " + unit_id)
    site_rows = [[n, county, COUNTRY[country]["municipality"], COUNTRY[country]["place"] + n,
                  where[n][0], where[n][1], population[n],
                  next(u for u, names in served.items() if n in names)] for n in sites]
    rows = []
    for number, route, (weekday, pair), team, origin in schedule:
        for month in range(START_DATE.year * 12 + START_DATE.month - 1, END_DATE.year * 12 + END_DATE.month):
            for week in WEEK_PAIRS[pair]:
                day = nth_weekday(month // 12, month % 12 + 1, weekday, week)
                if day is None or not START_DATE <= day <= END_DATE:
                    continue
                start = datetime.datetime.combine(day, DAY_START)
                here = unit_point[origin]
                for site in route:
                    start += datetime.timedelta(hours=travel_hours(distance(here, where[site])))
                    here = where[site]
                    end = start + datetime.timedelta(hours=EXAM_HOURS)
                    rows.append([day.isoformat(), start.strftime("%H:%M"), end.strftime("%H:%M"), site,
                                 "R%02d" % number, ";".join(team)])
                    start = end
    rows.sort(key=lambda r: (r[0], r[1], r[3]))
    return site_rows, rows


def main(argv):
    country = argv[1]
    sites, rows = build(country)
    with open("config/%s/covers/sites.csv" % country, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["VILLAGE", "AREA", "MUNICIPALITY", "EXAMLOCATION", "LAT", "LON", "POPULATION", "FACILITY"])
        w.writerows(sites)
    with open("config/%s/covers/schedule.csv" % country, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["DATE", "START", "END", "VILLAGE", "ROUTE", "TEAM"])
        w.writerows(rows)
    print("%s: %d sites, %d routes, %d covers" % (country, len(sites), len({r[4] for r in rows}), len(rows)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
