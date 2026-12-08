# CLAUDE.md

Fork of [Synthea](https://github.com/synthetichealth/synthea), branch `localize-gr-al`, localized to two municipalities: Filiates (Greece, `gr`) and Finiq (Albania, `al`). Upstream base: commit `5441eef`. `master` tracks upstream. The localization is finished: `LOCALIZATION.md` describes what was changed and why, and `LOCALIZATION_LOG.md` records every change with its measurements.

## Running

Java is not installed on the host and must not be installed. Gradle and Synthea run only in the `jdk` container:

```
HOST_UID=$(id -u) HOST_GID=$(id -g) docker compose up -d jdk   # Docker Desktop must be running
scripts/run_country.sh gr|al [-s seed -cs 5 -r 20261120] [-p n] [--prop=value] [STNAME] [CITY]
docker compose exec jdk ./gradlew test checkstyleMain checkstyleTest
docker compose stop jdk
```

- Always run a country with `scripts/run_country.sh`. It passes both property files (`config/common`, `config/<cc>`) and both module folders. Without them the US defaults come back.
- It also puts `--prop=value` options before `-d`. A property given after `-d` is silently ignored for some settings, such as `lifecycle.*`.
- Output goes to `output/<cc>/`. `output/gr` and `output/al` hold the 100-patient samples (`-s 2026 -cs 5 -r 20261120 -p 100`, then `python3 scripts/postprocess.py --country <cc>`). Write other runs elsewhere with `--exporter.baseDirectory=./output/<name>/` and delete them afterwards.
- To compare runs, fix all three: `-s`, `-cs` and `-r`. Calibration checks keep the dead (`--generate.only_alive_patients=false`) and use 3,000 to 4,000 patients. A 4,000-patient run takes about 12 minutes.

## Layout

- `config/common/`, `config/gr/`, `config/al/`: properties, data files and module copies (`modules/`, loaded with `-d`). Each module copy says in its `remarks` what differs from upstream and why.
- `scripts/`:
  - `run_country.sh`
  - `postprocess.py`: the CSV and text deliverable. FHIR is off and not localized.
  - `covers_schedule.py`: rebuilds `config/<cc>/covers/{sites,schedule}.csv` (needs the Albanian villages first)
  - `albania_villages.py`: splits the five Finiq units into their 58 villages (`config/al/geography`)
  - `rxnorm_forms.py`: rebuilds `config/common/rxnorm_forms.csv` (RxNav; rerun only if the modules change)
  - `death_risks.py`: regenerates `config/<cc>/death_risks.csv`. Rerun it after any change that alters deaths.
  - `validate_geography.py`, `build_report.py`
  - `tests/`
- `LOCALIZATION.docx` is built from `LOCALIZATION.md` with `$HOME/.cache/synthea-report-venv/bin/python scripts/build_report.py` (a venv with python-docx).
- Java: `engine/Generator` simulates each person from birth. The JSON modules in `src/main/resources/modules` run on `engine/` (`State`, `Transition`). The exporters are in `export/`. The localization's Java changes are in:
  - `world/concepts`: `Names`, `BiometricsConfig`;
  - `world/geography/Demographics`: language;
  - `export/ExtraFields` (father's name, dosage and the cover column, behind `exporter.extra_fields`);
  - `modules/Covers`, with small hooks in `Generator`, `HealthRecord` (side list of cover encounters, independent entry ids), `Person` and `DefaultRandomNumberGenerator` (save and restore the random state);
  - `world/geography/Location`: `generate.geography.perturbation`;
  - `modules/`: `LifecycleModule`, `EncounterModule`, `CardiovascularDiseaseModule`, `Immunizations`;
  - `modules/covid/`;
  - `helpers/Telemedicine`.

  Compare with upstream using `git diff 5441eef -- src/main/java`.
- Upstream docs: the [wiki](https://github.com/synthetichealth/synthea/wiki) (localization starts at [Other-Areas](https://github.com/synthetichealth/synthea/wiki/Other-Areas)) and [synthea-international](https://github.com/synthetichealth/synthea-international). Read them before guessing a format, but where they disagree with the code, the code wins.
- `Synthetic Data Generation.md` and `Localizing Synthea to Filiates (GR) and Finiq (AL) ... .md` are the owner's notes. Read them, but do not edit them.

## Covers (application requirement, not part of Synthea)

The owner's application works on a different level from Synthea. Synthea builds the health record of each individual (care, visits, diagnoses, treatment). The application also needs **covers**. In both rural areas the distances between settlements and the nearest health care unit are small, but the travel time is disproportionately large. So teams of 1 to 3 doctors of the hospital (not of the small regional units) travel to settlements that have no unit (twice a month) and examine patients there. For now there are 15 such settlements per country, and the drive between stops takes 0.5 to 1.5 hours. That visit is a cover. It is not known yet whether doctors go to each patient's home or patients gather somewhere (a square, a community hall), so the exam place is the settlement centre.

- A cover has a doctor, a date and time, a settlement with real coordinates, and the patients examined. Patients examined at a cover are the same individuals whose records Synthea simulates, so the covers and the encounters must agree.
- Current state: implemented in the simulation (`modules/Covers.java`, data in `config/<cc>/covers/`, design in `COVERS_SPEC.md`, details in `LOCALIZATION.md` 2.11). Covers are an addition: the residents' normal care is unchanged, and a person's simulated life must stay identical with covers on or off (`CoversTest` guards it). Rebuild the sites and schedule with `scripts/covers_schedule.py gr|al`.
- Whatever the final design, anything that moves where, when or by whom a patient is seen belongs in the simulation (data, module copies or Java), not in post-processing.

## Rules

- Never commit or push. The user commits. When a change is done, say what changed and stop. Commit messages must not contain semicolons.
- Fix anything that changes disease, care or encounters in the simulation (properties, data or module copies). Post-processing is only for representation (columns, labels, identifiers).
- Every change gets:
  - a short entry in `LOCALIZATION_LOG.md`;
  - an update to the matching section of `LOCALIZATION.md`, with its sources (URL, table, date accessed);
  - a docx rebuild.
- `LOCALIZATION.md` must not mention `LOCALIZATION_LOG.md` or `DATA_REVIEW.md`.
- Tests:
  - `python3 -m unittest discover scripts/tests` and `python3 scripts/validate_geography.py`.
  - `test_replacement_modules.py` guards every module copy against upstream, so update it when a copy changes.
  - Java changes need a unit test (fixed seed, unchanged US behaviour) and checkstyle.
- Randomness comes from the `RandomNumberGenerator` passed in, never `Math.random()`.
- Prefer data changes to Java, so the branch merges cleanly with upstream.
- No step numbers in code, config or data comments.
- Be brief.
