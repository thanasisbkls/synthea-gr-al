#!/usr/bin/env python3
"""Build LOCALIZATION.docx: LOCALIZATION.md word for word, plus the files, settings and code each
section refers to, read from the repository at build time.

Needs python-docx, which is not part of the project; install it in a virtual environment outside
the repository and run from the repository root:

  python3 -m venv /tmp/docx-venv && /tmp/docx-venv/bin/pip install python-docx
  /tmp/docx-venv/bin/python scripts/build_report.py [LOCALIZATION.docx]

Rebuild after any change to LOCALIZATION.md or to a file it quotes. It stops if a section that
should receive excerpts is not found (a heading was renamed), if a Java class or a property changed
since upstream is missing from the appendix tables, or if any text of LOCALIZATION.md is missing.
"""
import datetime
import json
import re
import subprocess
import sys

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_BREAK
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

OUT = sys.argv[1] if len(sys.argv) > 1 else "LOCALIZATION.docx"
BODY_FONT, CODE_FONT = "Calibri", "Consolas"
ACCENT = RGBColor(0x1F, 0x3A, 0x5F)
GREY = RGBColor(0x55, 0x55, 0x55)
TEXT_WIDTH_CM = 17.0

# ---------------------------------------------------------------- repository excerpts


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def lines_with(path, *keys):
    """Lines of a properties-like file that start with one of the keys."""
    return [l for l in read(path).splitlines() if any(l.startswith(k) for k in keys)]


def head(path, n, max_fields=None):
    out = []
    for l in read(path).splitlines()[:n]:
        if max_fields:
            cells = l.split(",")
            l = ",".join(cells[:max_fields]) + (",…" if len(cells) > max_fields else "")
        out.append(l)
    return out


def fields(path, first, last, rows=2):
    out = []
    for l in read(path).splitlines()[:rows]:
        cells = l.split(",")
        out.append(",".join(cells[first:last]))
    return out


def java_block(path, signature, comment=True):
    """A Java method or field block starting at the line matching `signature` (its Javadoc too)."""
    src = read(path).splitlines()
    start = next(i for i, l in enumerate(src) if re.search(signature, l))
    if comment:
        j = start - 1
        while j >= 0 and src[j].strip().startswith(("*", "/**", "*/", "@")):
            j -= 1
        start = j + 1
    depth, out, opened = 0, [], False
    for l in src[start:]:
        out.append(l)
        depth += l.count("{") - l.count("}")
        opened = opened or "{" in l
        if (opened and depth <= 0) or (not opened and l.rstrip().endswith(";")):
            break
    indent = min(len(l) - len(l.lstrip()) for l in out if l.strip())
    return [l[indent:] for l in out]


def json_state(path, state, max_lines=None):
    s = json.load(open(path, encoding="utf-8"))["states"][state]
    out = json.dumps({state: s}, ensure_ascii=False, indent=2).splitlines()
    if max_lines and len(out) > max_lines:
        out = out[:max_lines] + ["  …"]
    return out


def json_pick(path, keys=None, extract=None):
    d = json.load(open(path, encoding="utf-8"))
    if extract:
        d = extract(d)
    elif keys:
        d = {k: d[k] for k in keys}
    return json.dumps(d, ensure_ascii=False, indent=2).splitlines()


def text_block(path, start_pat, end_pat=None, max_lines=40):
    src = read(path).splitlines()
    i = next(i for i, l in enumerate(src) if re.search(start_pat, l))
    out = []
    for l in src[i:]:
        if out and end_pat and re.search(end_pat, l):
            break
        out.append(l)
        if len(out) >= max_lines:
            break
    return out


def names_excerpt():
    src = read("src/main/resources/names.yml").splitlines()
    out = []
    for block in ("greek:", "albanian:"):
        i = src.index(block)
        out.append(block)
        for l in src[i + 1:]:
            if l and not l.startswith(" "):
                break
            if re.match(r"^  \S", l):
                out.append(l if len(l) < 100 else l[:97] + "…")
        out.append("")
    i = src.index("street:")
    for l in src[i:]:
        if l and not l.startswith(" ") and l != "street:":
            break
        if any(w in l for w in ("street:", "greek", "albanian", "Οδός", "Διαμέρισμα", "Rruga", "Apartamenti")):
            out.append(l)
    return out


def encounter_defaults():
    src = read("src/main/java/org/mitre/synthea/modules/EncounterModule.java")
    consts = dict(re.findall(r"static final int (\w+) = (\d+);", src))
    out = []
    for key, val in re.findall(r'setting\(\s*"([^"]+)",\s*(\w+)\)', src):
        out.append(f"generate.encounters.{key} = {consts.get(val, val)}")
    if not out:
        sys.exit("no encounter settings found in EncounterModule")
    return out


def module_diff_recipe(name):
    return [f"diff <(python3 -m json.tool src/main/resources/modules/{name}) \\",
            f"     <(python3 -m json.tool config/common/modules/{name})"]


# blocks: (caption, lines). Inserted at the end of the section whose heading starts with the key.
P_GR, P_AL, P_C = "config/gr/synthea.properties", "config/al/synthea.properties", "config/common/synthea.properties"
LC = "src/main/java/org/mitre/synthea/modules/LifecycleModule.java"
TM = "src/main/java/org/mitre/synthea/helpers/Telemedicine.java"
TR = "src/main/java/org/mitre/synthea/engine/Transition.java"
INSERTS = {
    "1. Running": [
        ("compose.yaml: the jdk container every ./gradlew and ./run_synthea command runs in (Java is not installed on the host)",
         read("compose.yaml").splitlines()),
        ("Start, use and stop it (zsh does not export UID, so pass the host user)",
         ["HOST_UID=$(id -u) HOST_GID=$(id -g) docker compose up -d jdk",
          "docker compose exec jdk ./gradlew test",
          "HOST_UID=$(id -u) HOST_GID=$(id -g) docker compose down     # add -v to drop the Gradle cache"]),
        ("scripts/run_country.sh: how the command is built (property options before the first -d)",
         text_block("scripts/run_country.sh", r"^props=\(\)", r"^if \[", 20)),
        ("Run inside the container by hand (equivalent)",
         ["docker compose up -d jdk",
          "docker compose exec jdk ./run_synthea \\",
          "  -c config/common/synthea.properties -c config/gr/synthea.properties \\",
          "  -d config/common/modules -d config/gr/modules -s 1 -p 100 Ήπειρος"]),
    ],
    "2.1": [
        ("config/gr/synthea.properties (the same keys in config/al)",
         lines_with(P_GR, "generate.geography.country_code", "generate.demographics.default_file",
                    "generate.geography.zipcodes", "generate.geography.timezones")),
        ("config/gr/geography/demographics.csv, first 10 columns", head("config/gr/geography/demographics.csv", 3, 10)),
        ("config/al/geography/demographics.csv, first 10 columns", head("config/al/geography/demographics.csv", 3, 10)),
        ("config/gr/geography/zipcodes.csv", head("config/gr/geography/zipcodes.csv", 3)),
        ("config/al/geography/zipcodes.csv", head("config/al/geography/zipcodes.csv", 6)),
        ("config/gr/geography/timezones.csv and config/al/geography/timezones.csv",
         head("config/gr/geography/timezones.csv", 2) + head("config/al/geography/timezones.csv", 2)[1:]),
    ],
    "2.2": [
        ("config/gr/geography/demographics.csv, sex, race, age groups 1 to 18, income bands and education (header and first row)",
         [l for s in [fields("config/gr/geography/demographics.csv", a, b) for a, b in ((7, 15), (15, 24), (24, 33), (33, 43), (43, 47))] for l in s + [""]]),
        ("Income thresholds (EUR), config/gr and config/al",
         lines_with(P_GR, "generate.demographics.socioeconomic.income") + lines_with(P_AL, "generate.demographics.socioeconomic.income")),
        ("Validation (output of this build)", ["python3 scripts/validate_geography.py"] + [
            "# " + l for l in subprocess.run([sys.executable, "scripts/validate_geography.py"], capture_output=True,
                                             text=True).stdout.splitlines()]),
    ],
    "2.3": [
        ("config/gr/synthea.properties (the same keys in config/al)",
         lines_with(P_GR, "generate.providers.")),
        ("config/common/synthea.properties", lines_with(P_C, "generate.providers.")),
        ("config/gr/providers/hospitals.csv", head("config/gr/providers/hospitals.csv", 2)),
        ("config/gr/providers/primary_care_facilities.csv (first rows of 8)", head("config/gr/providers/primary_care_facilities.csv", 3)),
        ("config/al/providers/hospitals.csv", head("config/al/providers/hospitals.csv", 2)),
        ("config/al/providers/urgent_care_facilities.csv (header only)", head("config/al/providers/urgent_care_facilities.csv", 1)),
    ],
    "2.4": [
        ("config/common/synthea.properties", lines_with(P_C, "generate.payers.")),
        ("config/common/payers/insurance_companies.csv (header only)", head("config/common/payers/insurance_companies.csv", 1, 8)),
        ("config/common/synthea.properties", lines_with(P_C, "generate.telemedicine.")),
        ("src/main/java/org/mitre/synthea/helpers/Telemedicine.java", java_block(TM, r"public static boolean isEnabled")),
        ("src/main/java/org/mitre/synthea/helpers/Telemedicine.java", java_block(TM, r"public static boolean shouldEncounterBeVirtual")),
        ("config/common/modules/congestive_heart_failure.json, the daily state (no telemedicine encounter)",
         json_state("config/common/modules/congestive_heart_failure.json", "Maintaining CHF with Telemedicine")),
        ("src/main/java/org/mitre/synthea/helpers/Telemedicine.java", java_block(TM, r"public static EncounterType allowedType")),
        ("Other Java: engine/Transition.java, TypeOfCareTransition.follow uses the pre-2020 choice when telemedicine is off; "
         "engine/State.java, Encounter.process passes the type through allowedType. "
         "Tests: TelemedicineTest, TransitionTest, test_replacement_modules.py, test_postprocess.py.", None),
    ],
    "2.5": [
        ("config/gr/synthea.properties", lines_with(P_GR, "generate.geography.sdoh")),
        ("config/gr/geography/sdoh.csv", head("config/gr/geography/sdoh.csv", 2)),
        ("config/al/geography/sdoh.csv", head("config/al/geography/sdoh.csv", 2)),
    ],
    "2.6": [
        ("Language, config/gr and config/al; names, config/common",
         lines_with(P_GR, "generate.geography.language") + lines_with(P_AL, "generate.geography.language")
         + lines_with(P_C, "generate.append_numbers", "generate.middle_names")),
        ("src/main/resources/names.yml, structure of the new blocks (lists shortened)", names_excerpt()),
        ("src/main/java/org/mitre/synthea/world/geography/Demographics.java",
         java_block("src/main/java/org/mitre/synthea/world/geography/Demographics.java", r"public static String configuredLanguage")),
        ("src/main/java/org/mitre/synthea/world/concepts/Names.java: the Greek female surname",
         java_block("src/main/java/org/mitre/synthea/world/concepts/Names.java", r"public static String surnameForGender")
         + [""] + java_block("src/main/java/org/mitre/synthea/world/concepts/Names.java", r"private static String greekFemaleSurname")),
        ("Other Java touched: LifecycleModule.birth (surname by gender, local birthplace, Greek women keep their surname), "
         "Provider.generateClinician (clinician surname by gender); src/main/resources/language_lookup.json (albanian: sq). "
         "Tests: NamesTest, DemographicsTest", None),
    ],
    "2.7": [
        ("config/gr/synthea.properties (config/al: its own file)", lines_with(P_GR, "generate.immunization")),
        ("src/main/java/org/mitre/synthea/modules/Immunizations.java",
         java_block("src/main/java/org/mitre/synthea/modules/Immunizations.java", r"private static Map loadImmunizationSchedule")[:12] + ["  …"]),
        ("config/gr/immunization_schedule.json, one entry", json_pick("config/gr/immunization_schedule.json", ["men_c"])),
    ],
    "2.8": [
        ("config/gr/synthea.properties (config/al: its own file)", lines_with(P_GR, "generate.covid")),
        ("config/al/covid_vaccination.json, main keys",
         json_pick("config/al/covid_vaccination.json", ["dose_rates_file", "eligibility", "first_shots_until", "uptake_by_age"])),
        ("config/al/covid_vaccination.json, one vaccine and the first two mix periods",
         json_pick("config/al/covid_vaccination.json", extract=lambda d: {"vaccines": [d["vaccines"][3]], "vaccine_mix": d["vaccine_mix"][:2]})),
        ("config/gr/covid_dose_rates.csv (first doses per day by age band)", head("config/gr/covid_dose_rates.csv", 3)),
        ("Java: new class modules/covid/C19VaccinationConfig.java (reads the file); C19ImmunizationModule, C19Vaccine "
         "(new vaccines ASTRAZENECA, SPUTNIK_V, CORONAVAC), C19VaccineAgeDistributions changed. Test: C19VaccinationConfigTest", None),
    ],
    "2.9": [
        ("Properties read by EncounterModule and their defaults, read from the code (only symptom_total_after_visit is set, in config/common, see 2.12)",
         encounter_defaults()),
    ],
    "2.10": [
        ("config/common/synthea.properties",
         lines_with(P_C, "generate.only_alive_patients", "exporter.")),
        ("config/gr/synthea.properties", lines_with(P_GR, "exporter.baseDirectory")),
    ],
    "3.1": [
        ("config/common/modules/encounter/sdoh_hrsn.json: an empty replacement (remarks shortened)",
         json_pick("config/common/modules/encounter/sdoh_hrsn.json",
                   extract=lambda d: {**d, "remarks": [d["remarks"][0][:90] + "…"] if d.get("remarks") else []})),
        ("config/common/modules/dental_and_oral_examination.json: the clearing module (states only)",
         json_pick("config/common/modules/dental_and_oral_examination.json", extract=lambda d: {"states": d["states"]})),
        ("Trace a replacement module against upstream (any copy; for a country copy use config/<cc>/modules)",
         module_diff_recipe("copd.json")),
        ("Guard tests", ["python3 -m unittest scripts.tests.test_replacement_modules"]),
    ],
    "3.2": [
        ("config/gr and config/al synthea.properties",
         lines_with(P_GR, "generate.demographics.socioeconomic.score") + lines_with(P_AL, "generate.demographics.socioeconomic.score")),
        ("Derivation", ["python3 scripts/ses_thresholds.py gr", "python3 scripts/ses_thresholds.py al"]),
    ],
    "3.3": [
        ("config/gr/synthea.properties (config/al: its own file)", lines_with(P_GR, "lifecycle.death")),
        ("config/gr/death_risks.csv", read("config/gr/death_risks.csv").splitlines()),
        ("src/main/java/org/mitre/synthea/modules/LifecycleModule.java", java_block(LC, r"protected static double likelihoodOfDeath")),
        ("Rederiving the files (measurement run without natural deaths, dead kept; the property options must come before -d, which the wrapper does)",
         ["scripts/run_country.sh gr -s 404 -cs 5 -r 20261120 -p 3000 \\",
          "  --exporter.baseDirectory=./output/death_gr/ \\",
          "  --lifecycle.death_by_natural_causes=false --generate.only_alive_patients=false Ήπειρος",
          "python3 scripts/death_risks.py --country gr --input output/death_gr \\",
          "  --output config/gr/death_risks.csv    # without --output it only prints"]),
        ("config/common/modules/congestive_heart_failure.json, one changed state (see the table above for the others)",
         json_state("config/common/modules/congestive_heart_failure.json", "Check Outcome", 30)),
    ],
    "3.4": [
        ("config/common/synthea.properties", lines_with(P_C, "lifecycle.cardiovascular")),
        ("src/main/java/org/mitre/synthea/modules/CardiovascularDiseaseModule.java",
         java_block("src/main/java/org/mitre/synthea/modules/CardiovascularDiseaseModule.java", r"static void storeMonthlyRisks")),
        ("Smoking, config/gr and config/al", lines_with(P_GR, "lifecycle.smoking", "lifecycle.quit") + lines_with(P_AL, "lifecycle.smoking", "lifecycle.quit")),
        ("src/main/java/org/mitre/synthea/modules/LifecycleModule.java", java_block(LC, r"static double smokerProbability")),
        ("config/al/modules/hypertension.json, changed states",
         json_state("config/al/modules/hypertension.json", "White Male") + json_state("config/al/modules/hypertension.json", "White Female")),
        ("Per-country module folders", ["config/gr/modules/colorectal_cancer.json",
                                         "config/al/modules/colorectal_cancer.json",
                                         "config/al/modules/breast_cancer.json",
                                         "config/al/modules/hypertension.json",
                                         "config/al/modules/metabolic_syndrome_disease.json",
                                         "config/gr/modules/lung_cancer/lung_cancer_probabilities.json",
                                         "config/gr/modules/trigger_bone_marrow_transplant.json",
                                         "config/gr/modules/acute_myeloid_leukemia.json",
                                         "config/al/modules/lung_cancer/lung_cancer_probabilities.json",
                                         "config/al/modules/trigger_bone_marrow_transplant.json",
                                         "config/al/modules/acute_myeloid_leukemia.json"]),
    ],
    "3.5": [
        ("config/common/synthea.properties", lines_with(P_C, "generate.biometrics")),
        ("config/common/biometrics.yml", read("config/common/biometrics.yml").splitlines()),
        ("src/main/java/org/mitre/synthea/modules/LifecycleModule.java", java_block(LC, r"static double adultWeightGain")),
        ("Other Java: world/concepts/BiometricsConfig.java (override file). Tests: BiometricsConfigTest, LifecycleModuleTest, "
         "scripts/tests/test_biometrics_override.py", None),
    ],
    "3.6": [
        ("config/common/modules/female_reproduction.json, the changed state (shortened)",
         json_state("config/common/modules/female_reproduction.json", "Contraceptive_Incidence", 28)),
    ],
    "4.": [
        ("Usage", ["python3 scripts/postprocess.py --country gr          # all default steps",
                   "python3 scripts/postprocess.py --country al --steps costs,race",
                   "# input output/<cc>/{csv,text}; output output/<cc>/postprocessed/{csv,text}"]),
        ("scripts/postprocess.py, steps and the columns of the costs step",
         text_block("scripts/postprocess.py", r"^STEPS = ", r"^# race:", 20)),
    ],
    "5.": [
        ("Commands", ["python3 -m unittest discover scripts/tests       # script tests",
                      "python3 scripts/validate_geography.py",
                      "docker compose exec jdk ./gradlew test checkstyleMain checkstyleTest",
                      "docker compose exec jdk ./gradlew test --tests org.mitre.synthea.world.concepts.NamesTest"]),
    ],
}

# ---------------------------------------------------------------- appendix tables

APPENDIX_PROPS = [
    ["Property", "Default (unset)", "Set in", "Read by"],
    ["generate.geography.language", "empty: US rule", "gr, al", "Demographics"],
    ["generate.immunization.schedule.default_file", "immunization_schedule.json", "gr, al", "Immunizations"],
    ["generate.covid.vaccination.default_file", "empty: US rollout", "gr, al", "C19VaccinationConfig"],
    ["generate.encounters.symptom_threshold.*, .wellness.*", "US values", "not set", "EncounterModule"],
    ["lifecycle.death_risk_file", "empty: US risks", "gr, al", "LifecycleModule"],
    ["lifecycle.smoking.start_probability.male / .female", "empty: US trend", "gr, al", "LifecycleModule"],
    ["lifecycle.cardiovascular.mi_risk_factor / ihd_risk_factor", "1", "common", "CardiovascularDiseaseModule"],
    ["generate.biometrics.override_file", "empty", "common", "BiometricsConfig"],
    ["lifecycle.adult_weight_gain_mode (in biometrics.yml)", "yearly", "common biometrics.yml", "LifecycleModule"],
    ["generate.telemedicine.enabled", "true", "common", "Telemedicine, Transition"],
    ["generate.covers.wellness_defer_days", "0: no deferral", "common (14)", "Covers"],
    ["generate.geography.perturbation", "0.05 (degrees)", "common (0.003)", "Location"],
    ["generate.geography.oversample_file, generate.geography.oversample_column, generate.geography.oversample_factor", "empty: no oversampling", "covers_sample.properties (gr, al; passed with -c)", "Location"],
    ["generate.covers.schedule_file", "empty: covers off", "gr, al", "Covers"],
    ["generate.covers.sites_file", "none", "gr, al", "Covers"],
    ["generate.covers.country", "(empty)", "gr, al", "Covers"],
    ["generate.covers.timezone", "UTC", "gr, al", "Covers"],
    ["generate.covers.visits_file", "empty: no visit moves", "gr, al", "Covers"],
    ["generate.covers.wellness_min_age", "65", "common", "Covers"],
    ["generate.covers.skip_submodules", "empty", "common", "Covers"],
    ["generate.covers.hospital_procedures_file", "empty: none held", "common", "Covers, State"],
    ["generate.encounters.symptom_visit_min_days", "0 (no limit)", "common (0, not used)", "EncounterModule"],
    ["generate.encounters.symptom_total_after_visit", "0", "common (1)", "EncounterModule"],
    ["exporter.csv.include_quality_of_life_observations", "true", "common (false)", "CSVExporter (upstream property)"],
    ["generate.working_hours.enabled", "false", "common (true)", "WorkingHours"],
    ["generate.working_hours.open_hour, .close_hour", "8, 17", "common", "WorkingHours"],
    ["generate.working_hours.timezone", "UTC", "gr, al", "WorkingHours"],
    ["generate.biometrics.min_pulse_pressure", "0 (no limit)", "common (30)", "BloodPressureValueGenerator"],
]

APPENDIX_FILES = [
    ["Topic", "Data and configuration", "Java and scripts", "Tests"],
    ["Settlements, population", "config/<cc>/geography/*.csv", "scripts/validate_geography.py", "validator"],
    ["Providers, payers", "config/<cc>/providers/, config/common/payers/, providers/empty.csv", "none", "validator"],
    ["Telemedicine", "config/common/synthea.properties, config/common/modules/congestive_heart_failure.json", "Telemedicine, Transition",
     "TelemedicineTest, TransitionTest, test_replacement_modules.py"],
    ["Names, streets, language", "names.yml, language_lookup.json", "Names, Demographics, LifecycleModule, Provider", "NamesTest, DemographicsTest"],
    ["Immunization schedule", "config/<cc>/immunization_schedule.json", "Immunizations", "ImmunizationScheduleFilesTest"],
    ["COVID vaccination", "config/<cc>/covid_vaccination.json, covid_dose_rates.csv", "C19VaccinationConfig, C19ImmunizationModule, C19Vaccine, C19VaccineAgeDistributions", "C19VaccinationConfigTest (test resources covid/test_vaccination.json, test_dose_rates.csv)"],
    ["Encounter patterns", "symptom_total_after_visit only", "EncounterModule", "EncounterSettingsTest"],
    ["Visit times, blood pressure, oxygen saturation", "config/common/synthea.properties, config/common/biometrics.yml",
     "WorkingHours, BloodPressureValueGenerator, EncounterModule", "WorkingHoursTest, VitalsValueGeneratorTest, EncounterSettingsTest, test_biometrics_override.py"],
    ["US modules, calibration copies", "config/common/modules/, config/<cc>/modules/", "none", "test_replacement_modules.py"],
    ["Socioeconomic category", "config/<cc>/synthea.properties", "scripts/ses_thresholds.py", "none"],
    ["Deaths", "config/<cc>/death_risks.csv", "LifecycleModule, scripts/death_risks.py", "LifecycleModuleTest, test_death_risks.py"],
    ["Heart disease, smoking", "config/common and config/<cc>/synthea.properties", "CardiovascularDiseaseModule, LifecycleModule", "CardiovascularDiseaseModuleTest, LifecycleModuleTest"],
    ["Weight and BMI", "config/common/biometrics.yml", "BiometricsConfig, LifecycleModule", "BiometricsConfigTest, test_biometrics_override.py"],
    ["Covers", "config/<cc>/covers/*.csv, config/common/covers/*.csv, config/<cc>/geography/*.csv (villages)",
     "Covers, scripts/covers_schedule.py, scripts/albania_villages.py", "CoversTest, test_covers_data.py"],
    ["Extra export fields", "config/common/rxnorm_forms.csv", "ExtraFields, scripts/rxnorm_forms.py", "ExtraFieldsTest"],
    ["Post-processing", "none", "scripts/postprocess.py", "test_postprocess.py"],
    ["Running", "compose.yaml, config/common/synthea.properties", "scripts/run_country.sh", "test_run_country.py"],
    ["This report", "LOCALIZATION.md", "scripts/build_report.py", "built-in checks"],
]

JAVA_CHANGES = [
    ["Class", "Methods", "Change"],
    ["world/geography/Demographics", "configuredLanguage (new), languageFromRaceAndEthnicity",
     "the language comes from generate.geography.language when set, instead of race and ethnicity"],
    ["world/concepts/Names", "nameBlock (new), fakeFirstName, fakeLastName, fakeLastName(gender, …) (new), surnameForGender (new), keepsSurnameAtMarriage (new), "
     "greekFemaleSurname (new), moveStressForGenitive (new), fakeAddress",
     "name blocks greek and albanian; Greek female surnames; street names, types and order in the local language"],
    ["modules/LifecycleModule", "birth", "surname by gender, father's name keeps the male form, address in the local language"],
    ["modules/LifecycleModule", "age (marriage)", "Greek and Albanian women keep their surname at marriage"],
    ["modules/LifecycleModule", "adultWeightGain (new), the weight update in age",
     "one weight-gain rate per person when lifecycle.adult_weight_gain_mode is person"],
    ["modules/LifecycleModule", "DeathRisks (new class), loadDeathRisks (new), likelihoodOfDeath, usYearlyRisk (the upstream table)",
     "yearly death risk by age band from lifecycle.death_risk_file"],
    ["modules/LifecycleModule", "startSmoking, smokerProbability (new), optionalDouble (new)",
     "smoking start chance by sex from lifecycle.smoking.start_probability.*"],
    ["world/agents/Provider", "generateClinician", "clinician surname by gender, father's name and home address"],
    ["world/agents/Clinician", "NAME_FATHER", "father's name of the doctor"],
    ["modules/Immunizations", "loadImmunizationSchedule", "schedule file from generate.immunization.schedule.default_file, a path or a resource"],
    ["modules/covid/C19VaccinationConfig (new)", "get, load, validate, eligible, firstPossibleShotTime, lateAdoptionStartTime, selectVaccine",
     "reads and checks the country COVID file"],
    ["modules/covid/C19ImmunizationModule", "eligibleForShot, decideOnShot, process",
     "eligibility, vaccine choice, first-shot and late-adoption dates from the country file"],
    ["modules/covid/C19Vaccine", "EUASet, initialize", "ASTRAZENECA, SPUTNIK_V, CORONAVAC; vaccines defined by the country file"],
    ["modules/covid/C19VaccineAgeDistributions", "AgeRange, loadRawDistribution, populateDistributions",
     "age bands such as 40-49 and 75+, dose rates from the country file, no duplicate entries when built twice"],
    ["modules/CardiovascularDiseaseModule", "storeMonthlyRisks (new), calculateCardioRisk, calculateAscvdRisk",
     "heart attack and IHD risk times lifecycle.cardiovascular.mi_risk_factor and ihd_risk_factor"],
    ["modules/EncounterModule", "setting (new), process, recommendedTimeBetweenWellnessVisits, symptomVisitAllowed (new)",
     "symptom thresholds, wellness intervals and the shortest time between symptom-driven visits from generate.encounters.* (defaults unchanged)"],
    ["modules/WorkingHours (new)", "apply, move",
     "wellness, ambulatory and outpatient visits outside the working days and hours move forward inside their step (generate.working_hours.*, off by default)"],
    ["modules/BloodPressureValueGenerator", "getValue",
     "the diastolic pressure stays generate.biometrics.min_pulse_pressure under the systolic one (0 by default)"],
    ["world/concepts/BiometricsConfig", "loadOverride (new), lookup (new), get",
     "values from generate.biometrics.override_file before the built-in biometrics.yml"],
    ["helpers/Telemedicine", "isEnabled (new), shouldEncounterBeVirtual",
     "no virtual encounters when generate.telemedicine.enabled is false"],
    ["engine/Transition", "TypeOfCareTransition.follow",
     "the pre-telemedicine choice (ambulatory or emergency) when telemedicine is off"],
    ["helpers/Telemedicine", "allowedType (new)", "a virtual encounter becomes ambulatory when telemedicine is off"],
    ["engine/State", "Encounter.process", "the encounter type passes through Telemedicine.allowedType"],
    ["modules/Covers (new)", "begin, plan, planned, plannedDoctor, started, end, holdsTest, inExam, skipsSubmodule, referralDue, referralProvider, referralSeen, referred, referralText, note, countExamined",
     "community covers: the module visits that move to a cover, the equipment rule and the referral visit, description"],
    ["engine/State", "run, needsEquipment (new), isQuestionnaireReport (new), testCode (new), isSkippedSubmodule (new), Encounter.process", "a visit that a module plans can move to a cover; a laboratory, report or imaging state at a cover makes the module wait for the hospital visit and records the referral; questionnaires and screening submodules are skipped at a cover"],
    ["modules/EncounterModule", "process, createEncounter, endEncounterModuleEncounters", "the hospital visit that follows a referral from a cover (held under its own name), and the doctor and unit of a visit that moves to a cover"],
    ["engine/Generator", "updatePerson", "calls Covers.begin (the window of the step) before and Covers.end after the modules of each step, and sorts the encounters of an attendee"],
    ["world/concepts/HealthRecord", "Encounter.coverId, coverNote, sortEncounters, currentEncounter, lastWellnessEncounter",
     "cover fields; a finished cover exam does not take entries that no encounter claims, and does not count as the last wellness visit"],
    ["world/geography/Location", "assignPoint", "jitter range from generate.geography.perturbation"],
    ["world/geography/Location", "constructor", "draws the settlements of generate.geography.oversample_file more often"],
    ["export/CSVConstants", "COVER_KEY, COVER_HEADER_LINE", "covers.csv"],
    ["export/CSVExporter", "exportCovers, exportEncounter, export", "covers.csv (with the COUNTRY and REMARKS columns), the COVER, COVER_NOTE, FURTHER_EVALUATION and FURTHER_EVALUATION_NOTE columns, the counts per cover"],
    ["export/CSVFileManager", "header and writer for the extra columns", "extra columns behind exporter.extra_fields"],
    ["export/Exporter", "export", "writes covers.csv after the payers"],
    ["export/ExtraFields (new)", "csvHeader, fatherFirstName, country, dosage, discharge, enabled", "father's name (patients and doctors), country of the doctors, dosage, discharge and the cover columns"],
    ["export/TextExporter", "export, encounterReport, medication", "father's name, dosage and the cover description in the text files"],
]

# ---------------------------------------------------------------- consistency checks


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout


def check_java_and_properties():
    """Every Java class changed since upstream is in JAVA_CHANGES, and every new property in APPENDIX_PROPS."""
    changed = [f for f in git("diff", "--name-only", "5441eef", "--", "src/main/java").split()]
    listed = {row[0].split(" ")[0] for row in JAVA_CHANGES[1:]}
    missing = [f for f in changed if f.split("org/mitre/synthea/")[1][:-5] not in listed]
    diff = git("diff", "5441eef", "--", "src/main/java")
    keys = set(re.findall(r'^\+.*"((?:generate|lifecycle)\.[a-z_.0-9]+[a-z_0-9])"', diff, re.M))
    keys -= {"generate.lookup_tables"}  # upstream property, only moved
    props = " ".join(r[0] for r in APPENDIX_PROPS)
    missing += [k for k in keys if k.split(".")[-1] not in props and k not in props]
    if missing:
        sys.exit(f"not in the appendix tables: {missing}")


def check_verbatim(path):
    """Every piece of text of LOCALIZATION.md is in the document, word for word."""
    body = Document(path).element.body
    text = " ".join("".join(t.text or "" for t in p.iter(qn("w:t"))) for p in body.iter(qn("w:p")))
    text = re.sub(r"\s+", " ", text)
    missing = []
    for line in read("LOCALIZATION.md").splitlines():
        s = line.strip()
        if not s or s.startswith("```") or (s.startswith("|") and set(s) <= set("|- :")):
            continue
        s = re.sub(r"^#+\s*|^- ", "", s)
        for cell in (s.strip("|").split("|") if s.startswith("|") else [s]):
            plain = re.sub(r"\[([^\]]+)\]\(\S+?\)", r"\1", cell).replace("**", "").replace("`", "")
            plain = re.sub(r"\s+", " ", plain).strip()
            if plain and plain not in text:
                missing.append(plain[:80])
    if missing:
        sys.exit(f"text of LOCALIZATION.md missing from the document: {missing}")
    if re.search(r"LOCALIZATION_LOG|DATA_REVIEW", text):
        sys.exit("the document mentions LOCALIZATION_LOG.md or DATA_REVIEW.md")


# ---------------------------------------------------------------- document helpers

doc = Document()
sec = doc.sections[0]
sec.page_width, sec.page_height = Cm(21.0), Cm(29.7)
for side in ("left_margin", "right_margin"):
    setattr(sec, side, Cm(2.0))
sec.top_margin, sec.bottom_margin = Cm(2.0), Cm(2.0)

styles = doc.styles
normal = styles["Normal"]
normal.font.name, normal.font.size = BODY_FONT, Pt(10.5)
normal.element.rPr.rFonts.set(qn("w:eastAsia"), BODY_FONT)
normal.paragraph_format.space_after = Pt(4)
normal.paragraph_format.line_spacing = 1.1
for name, size, before, after in (("Title", 24, 0, 6), ("Heading 1", 15, 16, 6), ("Heading 2", 12.5, 12, 4), ("Heading 3", 11, 8, 3)):
    st = styles[name]
    st.font.name, st.font.size, st.font.bold = BODY_FONT, Pt(size), True
    st.font.color.rgb = ACCENT
    st.font.italic = False
    rpr = st.element.get_or_add_rPr()
    rfonts = rpr.find(qn("w:rFonts"))
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts"); rpr.append(rfonts)
    for att in ("w:ascii", "w:hAnsi", "w:eastAsia", "w:cs"):
        rfonts.set(qn(att), BODY_FONT)
    for att in ("w:asciiTheme", "w:hAnsiTheme", "w:eastAsiaTheme", "w:cstheme"):
        if rfonts.get(qn(att)) is not None:
            del rfonts.attrib[qn(att)]
    st.paragraph_format.space_before, st.paragraph_format.space_after = Pt(before), Pt(after)
    st.paragraph_format.keep_with_next = True
    if name == "Title":
        pbdr = st.element.get_or_add_pPr().find(qn("w:pBdr"))
        if pbdr is not None:
            st.element.pPr.remove(pbdr)


def shade(el, fill):
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear"); shd.set(qn("w:color"), "auto"); shd.set(qn("w:fill"), fill)
    el.append(shd)


def add_hyperlink(par, url, text, bold=False, code=False):
    r_id = par.part.relate_to(url, "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink", is_external=True)
    link = OxmlElement("w:hyperlink"); link.set(qn("r:id"), r_id)
    run = OxmlElement("w:r"); rpr = OxmlElement("w:rPr")
    color = OxmlElement("w:color"); color.set(qn("w:val"), "1F5FA8"); rpr.append(color)
    if bold:
        rpr.append(OxmlElement("w:b"))
    if code:
        f = OxmlElement("w:rFonts")
        for att in ("w:ascii", "w:hAnsi", "w:cs"):
            f.set(qn(att), CODE_FONT)
        rpr.insert(0, f)
        sz = OxmlElement("w:sz"); sz.set(qn("w:val"), "18"); rpr.append(sz)
    run.append(rpr)
    t = OxmlElement("w:t"); t.text = text; t.set(qn("xml:space"), "preserve"); run.append(t)
    link.append(run); par._p.append(link)


INLINE = re.compile(r"\*\*(.+?)\*\*|`([^`]+)`|\[([^\]]+)\]\((\S+?)\)(?=[\s,;.:)]|$)")


def add_inline(par, text, bold=False, size=None):
    pos = 0
    for m in INLINE.finditer(text):
        if m.start() > pos:
            r = par.add_run(text[pos:m.start()]); r.bold = bold or None
            if size: r.font.size = size
        if m.group(1) is not None:
            add_inline(par, m.group(1), True, size)
        elif m.group(2) is not None:
            r = par.add_run(m.group(2)); r.font.name = CODE_FONT; r.bold = bold or None
            r.font.size = Pt(9) if not size else Pt(size.pt - 1)
            r._element.rPr.rFonts.set(qn("w:hAnsi"), CODE_FONT)
        else:
            label = m.group(3)
            code = label.startswith("`") and label.endswith("`")
            add_hyperlink(par, m.group(4), label.replace("`", ""), bold, code)
        pos = m.end()
    if pos < len(text):
        r = par.add_run(text[pos:]); r.bold = bold or None
        if size: r.font.size = size


def bullet(text, level=1):
    p = doc.add_paragraph(style="List Bullet" if level == 1 else "List Bullet 2")
    p.paragraph_format.space_after = Pt(2)
    add_inline(p, text)


def paragraph(text):
    add_inline(doc.add_paragraph(), text)


def code_block(caption, lines):
    if caption:
        c = doc.add_paragraph()
        c.paragraph_format.space_before, c.paragraph_format.space_after = Pt(6), Pt(1)
        c.paragraph_format.keep_with_next = True
        r = c.add_run(caption); r.font.size = Pt(8.5); r.italic = True; r.font.color.rgb = GREY
    if lines is None:
        return
    # the report does not refer to the working notes (log, data review)
    lines = [re.sub(r"\s*\(see (LOCALIZATION_LOG|DATA_REVIEW)\.md\)", "", l) for l in lines]
    for i, line in enumerate(lines):
        p = doc.add_paragraph()
        pf = p.paragraph_format
        pf.space_before = pf.space_after = Pt(0)
        pf.line_spacing = 1.0
        pf.left_indent = Cm(0.2)
        pf.keep_together = True
        if i < len(lines) - 1 and len(lines) <= 25:
            pf.keep_with_next = True
        ppr = p._p.get_or_add_pPr()
        bdr = OxmlElement("w:pBdr")
        left = OxmlElement("w:left")
        for k, v in (("w:val", "single"), ("w:sz", "12"), ("w:space", "6"), ("w:color", "9FB3C8")):
            left.set(qn(k), v)
        bdr.append(left); ppr.append(bdr)
        shade(ppr, "F3F5F7")
        r = p.add_run(line if line else " ")
        r.font.name, r.font.size = CODE_FONT, Pt(8)
        r._element.rPr.rFonts.set(qn("w:hAnsi"), CODE_FONT)
        r._element.rPr.rFonts.set(qn("w:eastAsia"), CODE_FONT)
    doc.add_paragraph().paragraph_format.space_after = Pt(0)


def table(rows, widths=None, font=9):
    ncol = len(rows[0])
    if widths is None:
        lens = [max(len(re.sub(r"\]\(\S+?\)", "]", r[i])) for r in rows) for i in range(ncol)]
        lens = [min(max(l, 8), 80) for l in lens]
        widths = [TEXT_WIDTH_CM * l / sum(lens) for l in lens]
    t = doc.add_table(rows=len(rows), cols=ncol)
    t.style = "Table Grid"
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    t.autofit = False
    tblpr = t._tbl.tblPr
    lay = OxmlElement("w:tblLayout"); lay.set(qn("w:type"), "fixed"); tblpr.append(lay)
    borders = tblpr.find(qn("w:tblBorders"))
    for ri, row in enumerate(rows):
        for ci, val in enumerate(row):
            cell = t.cell(ri, ci)
            cell.width = Cm(widths[ci])
            p = cell.paragraphs[0]
            p.paragraph_format.space_after = Pt(1)
            p.paragraph_format.line_spacing = 1.0
            add_inline(p, val.strip(), bold=(ri == 0), size=Pt(font))
            if ri == 0:
                shade(cell._tc.get_or_add_tcPr(), "E4EAF1")
    for ci, w in enumerate(widths):
        t.columns[ci].width = Cm(w)
    # header row repeats on each page
    trpr = t.rows[0]._tr.get_or_add_trPr()
    th = OxmlElement("w:tblHeader"); th.set(qn("w:val"), "true"); trpr.append(th)
    doc.add_paragraph().paragraph_format.space_after = Pt(0)


def toc():
    p = doc.add_paragraph()
    r = p.add_run()
    for kind, text in (("begin", None), ("instr", 'TOC \\o "1-2" \\h \\z \\u'), ("separate", None),
                       ("text", "Right-click here and choose Update Field (or press F9), then save, to build the table of contents."), ("end", None)):
        if kind == "instr":
            el = OxmlElement("w:instrText"); el.set(qn("xml:space"), "preserve"); el.text = text; r._r.append(el)
        elif kind == "text":
            r2 = p.add_run(text); r2.italic = True; r2.font.color.rgb = GREY
            r = p.add_run()
        else:
            el = OxmlElement("w:fldChar"); el.set(qn("w:fldCharType"), kind); r._r.append(el)


def page_number_footer():
    p = sec.footer.paragraphs[0]
    p.alignment = 2
    r = p.add_run()
    for kind in ("begin", "instr", "end"):
        if kind == "instr":
            el = OxmlElement("w:instrText"); el.set(qn("xml:space"), "preserve"); el.text = "PAGE"
        else:
            el = OxmlElement("w:fldChar"); el.set(qn("w:fldCharType"), kind)
        r._r.append(el)
    r.font.size = Pt(8.5); r.font.color.rgb = GREY


# ---------------------------------------------------------------- build

md = read("LOCALIZATION.md").splitlines()
check_java_and_properties()
commit = git("rev-parse", "--short", "HEAD").strip()
if git("status", "--porcelain", "--untracked-files=no").strip():
    commit += " with uncommitted changes"
today = datetime.date.today()

page_number_footer()
title = md[0][2:].strip()
for _ in range(6):
    doc.add_paragraph()
doc.add_paragraph(title, style="Title")
sub = doc.add_paragraph()
r = sub.add_run("Technical report and manual of the localization"); r.font.size = Pt(13); r.font.color.rgb = GREY
meta = doc.add_paragraph()
meta.paragraph_format.space_before = Pt(18)
r = meta.add_run(f"Branch localize-gr-al, commit {commit}  ·  upstream Synthea 5441eef  ·  {today.day} {today:%B %Y}")
r.font.size = Pt(9.5); r.font.color.rgb = GREY
note = doc.add_paragraph()
note.paragraph_format.space_before = Pt(18)
r = note.add_run("The text is that of LOCALIZATION.md. After each section, set in grey boxes, are the files, settings and code "
                 "it refers to, read from the repository at this commit, so every change can be traced to its input data, "
                 "its configuration and its code.")
r.font.size = Pt(9.5); r.italic = True
doc.add_paragraph().add_run().add_break(WD_BREAK.PAGE)
h = doc.add_paragraph("Contents", style="Heading 1")
toc()
doc.add_paragraph().add_run().add_break(WD_BREAK.PAGE)

current = None
pending = []


def flush_inserts():
    global current
    if current is None:
        return
    for key, blocks in INSERTS.items():
        if current.startswith(key) and (len(current) == len(key) or not current[len(key)].isdigit()):
            sub = doc.add_paragraph("Files, settings and code", style="Heading 3")
            for cap, lines in blocks:
                code_block(cap, lines)
            used.add(key)
    current = None


used = set()
doc.add_paragraph("Overview", style="Heading 1")
i = 1
while i < len(md):
    line = md[i]
    if line.startswith("## ") or line.startswith("### "):
        flush_inserts()
        level = 1 if line.startswith("## ") else 2
        text = line.lstrip("#").strip()
        hp = doc.add_paragraph(style=f"Heading {level}")
        add_inline(hp, text, size=Pt(15 if level == 1 else 12.5))
        text = text.replace("`", "")
        current = text
        # a level-1 section with sub-sections: its own inserts come after its intro, so remember it only
        i += 1
        continue
    if line.startswith("```"):
        block = []
        i += 1
        while not md[i].startswith("```"):
            block.append(md[i]); i += 1
        code_block(None, block)
        i += 1
        continue
    if line.startswith("|"):
        rows = []
        while i < len(md) and md[i].startswith("|"):
            cells = [c for c in md[i].strip().strip("|").split("|")]
            if not re.match(r"^\s*:?-+:?\s*$", cells[0]):
                rows.append(cells)
            i += 1
        table(rows)
        continue
    if line.startswith("- "):
        bullet(line[2:])
    elif line.startswith("  - "):
        bullet(line[4:], level=2)
    elif re.match(r"^\*\*[^*]+\*\*$", line.strip()):
        doc.add_paragraph(line.strip().strip("*"), style="Heading 3")
    elif line.strip():
        paragraph(line)
    i += 1
flush_inserts()

doc.add_paragraph("Appendix A. Properties added by the fork", style="Heading 1")
paragraph("Each new property keeps the upstream behaviour when it is left unset.")
table(APPENDIX_PROPS, [6.2, 3.6, 2.8, 4.4])
doc.add_paragraph("Appendix B. Where each change lives", style="Heading 1")
table(APPENDIX_FILES, [3.3, 5.2, 4.8, 3.7])
doc.add_paragraph("Appendix C. Java changes by method", style="Heading 1")
paragraph("Every class changed since upstream, under `src/main/java/org/mitre/synthea/`. Each change keeps the upstream "
          "behaviour when its property is unset. Full diff: `git diff 5441eef HEAD -- src/main/java`.")
table(JAVA_CHANGES, [4.4, 6.0, 6.6])
paragraph("Every change since upstream: `git diff --stat 5441eef HEAD`.")

missing = set(INSERTS) - used
if missing:
    sys.exit(f"inserts not placed: {missing}")
doc.save(OUT)
check_verbatim(OUT)
print("written", OUT)
