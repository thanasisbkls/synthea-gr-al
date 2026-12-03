#!/bin/bash
# Runs Synthea for Greece (gr) or Albania (al) with every config and module folder of this fork.
#
#   scripts/run_country.sh gr|al [run_synthea options] [STNAME] [CITY]
#
# The state may be left out (each country has one). State and city names are matched against the
# country's demographics.csv ignoring case and accents, so Vlore, vlore and Dhiver work for Vlorë and
# Dhivër; the exact names are passed on to Synthea.
#
# It runs inside the jdk container (docker compose up -d jdk first) and builds
#   ./run_synthea -c config/common/synthea.properties -c config/<cc>/synthea.properties
#       <property options> -d config/common/modules -d config/<cc>/modules <the other options>
# Property options (-c FILE and --key=value) are placed BEFORE the first -d: loading the module
# folders initialises LifecycleModule, which reads some properties once, so a property given later
# (for example --lifecycle.death_by_natural_causes=false) is silently ignored. Set DRY_RUN=1 to
# print the command instead of running it.
set -euo pipefail
cc=${1:-}
case "$cc" in gr|al) shift ;; *) echo "usage: $0 gr|al [run_synthea options] [STNAME] [CITY]" >&2; exit 2 ;; esac
cd "$(dirname "$0")/.."
props=()
rest=()
while [ $# -gt 0 ]; do
  case "$1" in
    -c) props+=("$1" "$2"); shift 2 ;;
    --*=*) props+=("$1"); shift ;;
    *) rest+=("$1"); shift ;;
  esac
done
# Exact state and city names, and the state when it is missing (python3 on the host).
names=()
while IFS= read -r line; do names+=("$line"); done < <(python3 - "$cc" ${rest[@]+"${rest[@]}"} <<'EOF'
import csv, sys, unicodedata

def fold(s):
    return "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn").casefold()

cc, args = sys.argv[1], sys.argv[2:]
with open(f"config/{cc}/geography/demographics.csv", encoding="utf-8") as f:
    rows = list(csv.DictReader(f))
states = {fold(r["STNAME"]): r["STNAME"] for r in rows}
cities = {fold(r["NAME"]): r["NAME"] for r in rows}
default_state = rows[0]["STNAME"]
out, has_state = [], False
for i, a in enumerate(args):
    value = i > 0 and args[i - 1].startswith("-")  # the value of an option such as -s 1
    if not value and fold(a) in states:
        out.append(states[fold(a)]); has_state = True
    elif not value and fold(a) in cities:
        if not has_state:
            out.append(default_state); has_state = True
        out.append(cities[fold(a)])
    else:
        out.append(a)
if not has_state:
    out.append(default_state)
print("\n".join(out))
EOF
)
rest=(${names[@]+"${names[@]}"})
cmd=(./run_synthea -c config/common/synthea.properties -c "config/$cc/synthea.properties"
     ${props[@]+"${props[@]}"} -d config/common/modules -d "config/$cc/modules" ${rest[@]+"${rest[@]}"})
if [ -n "${DRY_RUN:-}" ]; then
  echo "${cmd[@]}"
else
  export HOST_UID=$(id -u) HOST_GID=$(id -g)
  exec docker compose exec -T jdk "${cmd[@]}"
fi
