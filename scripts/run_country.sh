#!/bin/bash
# Runs Synthea for Greece (gr) or Albania (al) with every config and module folder of this fork.
#
#   scripts/run_country.sh gr|al [run_synthea options] <STNAME> [CITY]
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
case "$cc" in gr|al) shift ;; *) echo "usage: $0 gr|al [run_synthea options] STNAME [CITY]" >&2; exit 2 ;; esac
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
cmd=(./run_synthea -c config/common/synthea.properties -c "config/$cc/synthea.properties"
     ${props[@]+"${props[@]}"} -d config/common/modules -d "config/$cc/modules" ${rest[@]+"${rest[@]}"})
if [ -n "${DRY_RUN:-}" ]; then
  echo "${cmd[@]}"
else
  export HOST_UID=$(id -u) HOST_GID=$(id -g)
  exec docker compose exec -T jdk "${cmd[@]}"
fi
