# Localization of Synthea to Filiates (Greece) and Finiq (Albania)

This fork of [Synthea](https://github.com/synthetichealth/synthea) (branch `localize-gr-al`, upstream commit `5441eef`, 20 Nov 2026) generates synthetic patient records for two areas: the municipality of Filiates, Epirus, Greece (6,328 people, 68 settlements) and the municipality of Finiq, Vlorë, Albania (11,413 people, 5 administrative units). The deliverable is the CSV and text export. FHIR export is off and not localized.

Per-step measurements are in `LOCALIZATION_LOG.md`; the benchmark review of the first simulated data is in `DATA_REVIEW.md`. This file says what was done, how and why, with the sources next to each topic.

**Rules followed**
- A change that alters disease, care or encounters is made in the simulation, not in the exported files. Only representation (columns, labels, identifiers) is changed in post-processing.
- Data and configuration first. Java only where no property existed, and always with the upstream behaviour as the default (a new property left unset changes nothing; one exception is a fix of duplicate COVID age-distribution entries when that module is created twice).
- Where the upstream modules carry United States content, a copy is placed in a local module folder and loaded with `-d`; a copy with the same path and name replaces the built-in module. Each copy states its reason in its `remarks`, and a test compares it with the upstream module.
- Every number a module is fitted to has a benchmark (Eurostat, WHO, GLOBOCAN, INSTAT, ELSTAT, World Bank, ERA-EDTA, ESC registries, the AAN guideline). Where none exists the value is marked as an assumption.

## 1. Running

```
docker compose up -d jdk
scripts/run_country.sh gr -s 1 -cs 5 -r 20261120 -p 100 Ήπειρος
scripts/run_country.sh al -s 1 -cs 5 -r 20261120 -p 100 Vlorë
python3 scripts/postprocess.py --country gr      # cleaned copy in output/gr/postprocessed/
```

`scripts/run_country.sh gr|al` runs inside the `jdk` container: `./run_synthea -c config/common/synthea.properties -c config/<cc>/synthea.properties [your -c files and --key=value options] -d config/common/modules -d config/<cc>/modules [other options]`. Passing the state name alone covers every settlement. Output goes to `output/<cc>/{csv,text,metadata}`.

- **Property order matters.** Loading the module folders (`-d`) initialises `LifecycleModule`, which reads some properties once. A property that `LifecycleModule` or `BiometricsConfig` reads when the modules load (for example `lifecycle.death_by_natural_causes` or `generate.biometrics.override_file`) is silently ignored if it comes after the first `-d` (this happened in a death-risk rerun). The wrapper puts them before `-d`.
- **Reproducibility.** Fix `-s` (seed), `-cs` (clinician seed) and `-r` (reference time); without the last two, totals differ by about 1% between runs.
- **Both module folders are needed.** `config/<cc>/modules` holds the per-country copies (diabetes, hypertension and breast cancer for Albania, colorectal cancer for both). Without them a run silently uses the upstream values.

| Folder | Content |
|---|---|
| `config/common/` | `synthea.properties` (both countries), `biometrics.yml`, header-only `payers/` and `providers/empty.csv`, `modules/` (copies used by both countries) |
| `config/gr/`, `config/al/` | `synthea.properties`, `geography/` (demographics, zipcodes, timezones, sdoh), `providers/`, `immunization_schedule.json`, `covid_vaccination.json`, `covid_dose_rates.csv`, `death_risks.csv`, `modules/` |
| `scripts/` | `run_country.sh`, `postprocess.py`, `validate_geography.py`, `death_risks.py`, `ses_thresholds.py`, `tests/` |

## 2. Input data

### 2.1 Settlements, coordinates, postal codes, time zone
- **What:** one row per settlement in `config/<cc>/geography/demographics.csv` and `zipcodes.csv`, one row per state in `timezones.csv`. Greece: 68 settlements (`STNAME` `Ήπειρος`, county `Θεσπρωτία`), population 6,328. Albania: the 5 administrative units of Finiq (`Vlorë`, county `Finiq`), population 11,413 (INSTAT publishes no villages, so each unit is one row at its seat).
- **How:** the Greek settlement list and populations are ELSTAT 2021. The municipality's 72 settlements sum to 6,347; four were dropped (three with population 0, one with 19 residents and no coordinates). Coordinates come from GeoNames; two Greek settlements borrow the coordinates of their community seat. Postal code 46300 for all Greek rows; Albanian units use 9716, 9717, 9712, 9721 and 9710. Time zones: Greece EET, Albania CET.
- **Why:** the plan was to simulate the whole municipalities with real settlement populations.
- **Sources:** GeoNames [Dimos Filiates](https://www.geonames.org/8133728/dimos-filiates.html) and [Bashkia Finiq](https://www.geonames.org/10944423/bashkia-finiq.html); ELSTAT 2021 census, permanent population by settlement (file `MON_PLI_DHM_OIKISN_2021.xlsx` from [statistics.gr](https://www.statistics.gr/el/2021-census-res-pop-results); results booklet [PDF](https://elstat-outsourcers.statistics.gr/Census2022_GR.pdf)); INSTAT [Census 2023 Vlorë](https://www.instat.gov.al/media/14325/cens-2023-vlora.pdf) Tab 3.1; postal codes [ELTA](https://postalcodes.elta.gr/) (not queryable; directory sites agree) and [GeoNames 9716](https://www.geonames.org/postal-codes/2952997/AL-9716-finiq.html); time zones [Greece](https://www.timeanddate.com/time/zone/greece), [Albania](https://www.timeanddate.com/time/zone/albania).
- **Limits:** the postal code of Dhivër (9712) was supplied by the user (GeoNames lists 9712 as another place); two Greek settlements are both named Παλαιοχώριον and Synthea merges same-named cities.

### 2.2 Population distributions (sex, age, education, income)
- **What:** the same distribution on every row of a country (municipality or national values). Race stays a placeholder (`WHITE` = 1). `scripts/validate_geography.py` checks that every group sums to 1, every settlement has a postal-code row, timezone rows exist and the provider files match.
- **How:** sex and age from ELSTAT Γ01 (Greece, 5-year bands; the 75+ group split using the 80+ figure of Β01, and 80+ split into 80-84 and 85+ with Finiq's ratio, an assumption) and INSTAT Tab 2.1 (Albania, all 18 bands). Education (15 and over) from ELSTAT Β02 and INSTAT Tab 2.10, mapped to the four Synthea groups by level: `LESS_THAN_HS` 65.4% (GR) and 58.5% (AL), `HS_DEGREE` 22.1% and 29.6%, `SOME_COLLEGE` 3.3% and 7.5%, `BS_DEGREE` 9.2% and 4.4%. Income bands from Eurostat `ilc_di01` (2025, national, per equivalised adult) through a piecewise-linear distribution of the decile cut-offs (Greek top tail assumed up to 100,000; Albanian top tail up to 19,108, chosen to match the Eurostat mean). The poverty threshold is 60% of the national median (GR 7,020 of 11,700; AL 3,471 of 5,785) and the high threshold the top-decile cut-off (GR 20,796; AL 11,702), set in each `synthea.properties`.
- **Why:** these files drive who the patients are (age, sex, education, income).
- **Sources:** ELSTAT 2021 census tables Γ01 ([publication SAM03](https://www.statistics.gr/el/statistics/-/publication/SAM03/-)) and Β02; INSTAT [Census 2023](https://www.instat.gov.al/en/themes/censuses/census-of-population-and-housing/#tab2) and the Vlorë volume above; Eurostat [ilc_di01](https://ec.europa.eu/eurostat/databrowser/view/ilc_di01/default/table?lang=en).
- **Limits:** the Finiq age mix is very old (about 37% aged 65 and over, 3.6% under 15). It was checked against the census (Tab 2.5 gives 5,204 women aged 15 and over of 5,410, so about 206 girls under 15) and is correct. There is no regional income distribution; Epirus income (about 7% below Greece per inhabitant) was not applied.

### 2.3 Providers
- **What:** public providers only, in `config/<cc>/providers/`. Greece: one hospital (Γενικό Νοσοκομείο – Κέντρο Υγείας Φιλιατών), 8 primary-care sites (the health centre and 7 regional surgeries), one urgent-care unit (its ΤΕΠ). Albania: one hospital (Sarandë), 5 health centres (Finiq, Mesopotam, Aliko, Dhivër, Livadhja), a header-only urgent-care file, so urgent care falls back to the hospital. `dialysis.csv` exists in both countries but has no effect: Synthea never loads dialysis providers.
- **How:** Synthea's nearest-provider rule is kept; `generate.providers.maximum_search_distance = 1` (degrees, about 100 km, not km). Veterans, IHS, home health, hospice and nursing files are empty or header-only.
- **Why:** each simulated area has its own public providers and no private ones.
- **Sources** (provider names and coordinates come from the spec's tables; these sources were spot-checks that confirmed them, and the coordinates are not independent of the settlement seats): hospital page [gnfiliaton.gov.gr](https://www.gnfiliaton.gov.gr/) and its regional surgeries ([page](https://www.gnfiliaton.gov.gr/%CF%80%CE%B5%CF%81%CE%B9%CF%86%CE%B5%CF%81%CE%B5%CE%B9%CE%B1%CE%BA%CE%AC-%CE%B9%CE%B1%CF%84%CF%81%CE%B5%CE%AF%CE%B1/)); Sarandë hospital (confirmed in OpenStreetMap; the [procurement notice](https://openprocurement.al/health/shpallje/173460120233030n.pdf) cited in the spec returned HTTP 403 and was not read); Albanian health centres from the FSDKSH 2026 list of contracted health centres (fsdksh.gov.al) and the [OSHKSH notice](https://oshksh.gov.al/njoftim-per-punesim-647/); coordinates GeoNames/OpenStreetMap village centres.
- **Limits:** coordinates of the surgeries and health centres are village centres, not buildings; addresses, phones and bed counts are blank; the Igoumenitsa ΤΕΠ of the original plan was removed as unrealistic.

### 2.4 Payers and telemedicine
- **What:** header-only files in `config/common/payers/`, so every patient is uninsured (Synthea's built-in `NO_INSURANCE`). `telemedicine_config.json` is left as it is.
- **Why:** no payer data was available. Telemedicine cannot be overridden from a config; emptying `NO_INSURANCE` from its high-emergency list changed emergency encounters by only about -2% to -6% (within noise), and virtual encounters are 0.11% of all, so they are relabelled `ambulatory` in post-processing.

### 2.5 Social determinants (SDoH)
- **What:** `config/<cc>/geography/sdoh.csv` has one row per country with all five probabilities 0. The PRAPARE questionnaire and the SDoH findings are removed at the source by an empty replacement of `encounter/sdoh_hrsn` (section 3.1).
- **Why:** with no row for the region, Synthea fell back to 0.5 for each flag (for example 64% "Yes" for lack of transport). They are US survey constructs.

### 2.6 Names, streets and language (Java)
- **What:** `names.yml` gained `greek` (Greek script) and `albanian` (Latin) blocks of male and female given names and surnames, and street words. `Names.java` builds names and addresses by language: Greek `Οδός <surname in the genitive> 245 [Διαμέρισμα 7]`, Albanian `Rruga <surname> 245 [Apartamenti 7]`. `language_lookup.json` gained `albanian` (`sq`). Greek female surnames are derived by rule from the male form (-ος to -ου and so on; the rule matches all 12 male/female pairs Wiktionary lists); Greek women keep their surname at marriage; clinician names also follow the gender rule (`Provider.java`). New property `generate.geography.language` (`greek` or `albanian`, set in the country files) replaces the US race-and-ethnicity language rule; a person speaking the configured language is born in a local settlement. `generate.append_numbers_to_person_names = false` and `generate.middle_names = 0`.
- **How/why:** Synthea only special-cased `spanish`; name data was taken from Wiktionary categories through the MediaWiki API (accessed 2026-11-25), foreign-origin Greek given names left out; no names from memory. Greek: 224 male and 131 female given names, 64 surnames. Albanian: 1,098 male, 453 female, 705 surnames.
- **Tests:** `NamesTest`, `DemographicsTest` (same seed gives the same names, US behaviour unchanged).
- **Sources:** Wiktionary categories [Greek names](https://en.wiktionary.org/wiki/Category:Greek_names) and [Albanian names](https://en.wiktionary.org/wiki/Category:Albanian_names); street words [οδός](https://en.wiktionary.org/wiki/οδός) and [rrugë](https://en.wiktionary.org/wiki/rrug%C3%AB). The ELSTAT names poster and Behind the Name were not used.
- **Limits:** low surname variety and no frequency weights; the Albanian lists mix Muslim and Christian names uniformly; address formats were not checked against a postal source; street names are surnames, not real streets. A native speaker should review the lists.

### 2.7 Immunization schedule
- **What:** property `generate.immunization.schedule.default_file` (Java; default unchanged) points to `config/<cc>/immunization_schedule.json`: Greece 20 entries from the ECDC scheduler (general recommendations only, including RSV for 75 and over from 2025), Albania 12 entries from the national calendar (ISHP, October 2022 version, an image). CVX codes checked against the CDC list. Each entry's `first_available` year and `remark` give its source. Dose details for Greek hepatitis A and zoster and for Albanian IPV and bOPV come from WHO's 2025 schedule data (ECDC shows one hepatitis A window; WHO's second dose is used).
- **Sources:** [ECDC Vaccine Scheduler, Greece](https://vaccine-schedule.ecdc.europa.eu/Scheduler/ByCountry?SelectedCountryId=82&IncludeChildAgeGroup=true&IncludeChildAgeGroup=false&IncludeAdultAgeGroup=true&IncludeAdultAgeGroup=false) (Excel export, accessed 2026-11-25); [ISHP national calendar](https://www.ishp.gov.al/departamenti-i-kontrollit-te-semundjeve-infektive/programi-kombetar-i-vaksinimit/) and the [calendar image](https://www.ishp.gov.al/wp-content/uploads/2022/11/Tetor-2022-Kalendari-i-ri-i-vaksinimit_page-0001-2.jpg); [CDC CVX list](https://www2a.cdc.gov/vaccines/iis/iisstandards/downloads/cvx.txt); introduction years from the WHO immunization data portal ([introduction](https://srhdpeuwpubsa-geecgzbpd5h0fueu.z01.azurefd.net/whdh/WIISE/export/vaccine-introduction-data.xlsx), [schedule](https://srhdpeuwpubsa-geecgzbpd5h0fueu.z01.azurefd.net/whdh/WIISE/export/vaccine-schedule-data.xlsx)); Greek RSV from the National Vaccination Committee rationale of September 2024 (Ministry of Health); further Greek and Albanian sources for single years are listed in `Synthetic Data Generation.md` section 9.
- **Tests:** `ImmunizationScheduleFilesTest`.
- **Limits:** a schedule entry cannot end (no `last_available`), so the older product is missing before an introduction year; Greek MenB 2024 is inferred; the Greek rotavirus entry keeps only the two doses both products share; risk-group vaccines, sex-specific HPV, the infant RSV antibody and MMRV are not modelled; vaccines given by US disease modules follow US timing.

### 2.8 COVID-19 vaccination (Java and data)
- **What:** property `generate.covid.vaccination.default_file` (Java, default empty keeps the US rollout) points to `config/<cc>/covid_vaccination.json` and `covid_dose_rates.csv`: dose rates by age band, eligibility ages and dates, uptake by age, vaccine mix by period and dose intervals. Primary series only, no boosters; no new first doses after the data ends (GR 2023-10-01, AL 2023-09-10).
- **Greece:** ECDC vaccine tracker (reporting country EL); eligible 18+ from 2020-12-23, 15+ from 2021-05-24, 12+ from 2021-07-26; Pfizer, Moderna, AstraZeneca, Janssen by month.
- **Albania:** timing from Our World in Data (national first doses per day) spread over age bands with Greece's age order (assumption); uptake by age from a seroprevalence study scaled to 59.9% (a Ministry of Health figure quoted by Wikipedia, not read at the source); eligible 18+ from 2021-01-11 (18 is assumed, no starting age was found) and 16+ from 2021-11-01; Pfizer, AstraZeneca, Sputnik V and CoronaVac weighted by doses arrived.
- **Dose intervals (both countries):** AstraZeneca 56 days (start of WHO's 8 to 12 weeks) verified; Pfizer 21 days from a search result (the WHO document was not read); Moderna 28 days (Greece only) from the US module; CoronaVac 14 and Sputnik V 21 days (Albania) are assumptions.
- **Sources:** ECDC [vaccine tracker data](https://opendata.ecdc.europa.eu/covid19/vaccine_tracker/csv/data.csv); WHO [COVID vaccination data](https://srhdpeuwpubsa.blob.core.windows.net/whdh/COVID/vaccination-data.csv); [Our World in Data vaccinations](https://raw.githubusercontent.com/owid/covid-19-data/master/public/data/vaccinations/vaccinations.csv); Albania rollout [sq.wikipedia](https://sq.wikipedia.org/wiki/Vaksinimi_kund%C3%ABr_COVID-19_n%C3%AB_Shqip%C3%ABri), [en.wikipedia](https://en.wikipedia.org/wiki/COVID-19_vaccination_in_Albania), [RFE/RL](https://www.evropaelire.org/a/shqiperi-vaksinimi-covid-19-/31041855.html), [exit.al](https://exit.al/en/2021/10/22/albania-announces-covd-19-vaccines-for-children-and-boosters-for-over-60s); uptake [seroprevalence study](https://pmc.ncbi.nlm.nih.gov/articles/PMC10746500/) (excerpt read only); dose intervals [WHO AstraZeneca](https://www.who.int/news-room/feature-stories/detail/the-oxford-astrazeneca-covid-19-vaccine-what-you-need-to-know).
- **Tests:** `C19VaccinationConfigTest`. **Limits:** Albania's age pattern is borrowed from Greece; priority groups are not modelled; COVID infection modules are unchanged (US data).

### 2.9 Encounter patterns (Java, defaults unchanged)
- **What:** `EncounterModule` now reads the wellness-visit intervals and the three symptom thresholds from properties (`generate.encounters.wellness.interval_months.*`, `.interval_years.*`, `.chronic_medication_max_interval_years`, `generate.encounters.symptom_threshold.{pcp,urgent_care,emergency}`). The defaults are the original US values, and **no value is set in the country files**: there is no Greek or Albanian target for encounter rates. With the properties unset, a seeded 300-patient Greek run matched the original row for row (encounter stop times excluded); `EncounterSettingsTest` checks the defaults and the configured values.
- **Why a setting and not a filter:** vaccines, procedures and observations hang off encounters, so deleting encounters afterwards would orphan them.

### 2.10 Export settings (`config/common/synthea.properties`)
Each country file sets `generate.geography.country_code` (`GR`, `AL`) and `exporter.baseDirectory = ./output/<cc>/`. Only living patients (`generate.only_alive_patients = true`); CSV and text on, FHIR off; `exporter.years_of_history = 0` (whole history, otherwise vaccinations older than 10 years drop); claims and expense files excluded (`exporter.csv.excluded_files`), because the amounts are invented US prices and costs do not affect the simulation (the cost step of the plan was dropped).

## 3. Simulation: removing US content and calibrating

Method: seeded runs (`-s`, `-cs`, `-r` fixed), compared with a benchmark, adjusted by a replacement module or a property, rechecked on another seed. Prevalences are compared age-standardised where the benchmark is. Sampling noise is about 1 to 2 percentage points at these sample sizes (1,000 to 3,000 patients).

### 3.1 US-only modules removed
Decided with the user: empty or reduce them rather than rescale their US rates.

| Module (in `config/common/modules/`) | Upstream behaviour | Replacement |
|---|---|---|
| `encounter/sdoh_hrsn` | PRAPARE questionnaire rows and SDoH findings | empty |
| `encounter/hark_screening` | 38% of patients labelled abuse victims | empty |
| `homelessness` | 16.7% homeless at some point (US HUD figures) | empty |
| `veteran` | sets the `veteran` attribute (US wars); eight `veteran_*` modules and four general modules branch on it | empty, so nobody is a veteran |
| `med_rec` | US Meaningful Use reporting: "Medication review due" in 100% of patients | empty |
| `encounter/substance_use_screening` | AUDIT-C, DAST-10, CRAFFT at US rates (drug misuse 23%) | empty |
| `encounter/anxiety_screening` | GAD-7 at US prevalence (severe anxiety 33%) | empty |
| `opioid_addiction`, `prescribing_opioids_for_chronic_pain_and_treatment_of_oud` | US opioid addiction, chronic pain prescribing (40.8% ever had an opioid, 5.5% dependent) | reduced copies: no chronic opioid pathway, no misuse, addiction or overdose; acute and palliative prescribing kept. The addiction copy only ends other modules' opioid prescriptions and clears `opioid_prescription`, without the upstream 1990 to 2014 date guard, so repeat acute prescriptions after 2014 are possible |
| `dental_and_oral_examination`, `wellness_encounters` | dental referral at every wellness visit (caries 91%, gingivitis 93%) | the dental module only clears `dental_referral`; the wellness copy skips the referral |

- **The dental module must not be empty:** kidney and bone-marrow transplant, aortic valve (referral and preoperative) and broken-jaw modules set `dental_referral` and wait until it is cleared (`scripts/tests/test_replacement_modules.py` fails if another module starts waiting for it).
- **Veteran side effect:** the veteran modules were the only source of prostate cancer (it exists only as a veteran model), current smokers and depression. Smoking and depression were added back (3.4); prostate cancer stays missing.
- **Remaining by decision:** the "Medication reconciliation" procedure (from the anemia and heart failure modules) is routine care, not a US reporting target.
- **Opioid benchmarks** (no numeric target): Greece drug dependence 37 of 140,914 deaths, accidental poisoning 270 (Eurostat hlth_cd_aro 2022); [EUDA European Drug Report 2025](https://euda.europa.eu/publications/european-drug-report/2025/annex-tables_en) (0.8 to 1.1 high-risk opioid users per 1,000 aged 15 to 64, from a search summary); [EAPC Atlas, Albania](https://www.unav.edu/documents/30448903/167090281/Albania.pdf) (421 S-DDD per million per day, from a search summary).

### 3.2 Socioeconomic category
- **What:** `generate.demographics.socioeconomic.score.middle` and `.high` in the country files (GR 0.106 and 0.439; AL 0.107 and 0.440), derived by `scripts/ses_thresholds.py`.
- **Why:** with the Greek and Albanian education data, about 26% of people scored Low (US 4%), which gave 25% dependent drug abuse against 5% in a US run. The thresholds give each country the US category shares (Low 4.0%, Middle 63.7%, High 32.3%), so the modules that read the category (COPD, dementia) keep their average US risk. Kept by the assistant under the user's instruction to calibrate the open items (not confirmed by the user separately); reverting means deleting two lines per country.

### 3.3 Deaths
- **What:** natural deaths are on with `lifecycle.death_risk_file` (Java; `config/<cc>/death_risks.csv`, deaths per 100,000 by age band). Each value is a top-up: the WHO 2023 age-specific death rate minus the rate the modules already cause, never below zero. `scripts/death_risks.py` derives them from a run with natural deaths off and the dead included (3,000 living patients per country, `-s 404`); rerun it after any module change that alters deaths (last done before the fertility change; the pregnancy and reproduction modules have no death state, so the files were not rerun after it). Top-ups for 65-69, 70-74, 75-79, 80-84 and 85+: Greece 421, 933, 1,537, 2,561, 13,605; Albania 637, 1,551, 2,507, 5,987, 12,667; infants get the WHO rate (modules kill none).
- **Check** (same configuration, natural deaths on, ratio to WHO): Greece 0.89 to 1.25 from age 55; 40 to 54 are 1.59, 1.14, 1.13. Albania 0.83 to 1.13 from 45 (40 to 44: 1.41). Child and young-adult bands rest on few deaths and are noise.
- **Source:** [WHO GHO LIFE_0000000029](https://ghoapi.azureedge.net/api/LIFE_0000000029) (age-specific death rate, both sexes, 2023) and LIFE_0000000035 (life expectancy GR 81.93, AL 79.25).
- **Module fixes behind it** (modules killed too many people before 65):

| Module | Problem | Change | Result |
|---|---|---|---|
| `epilepsy` | sudden death 10% per treatment pass; about a third of treated patients died, 66% of child deaths | death chance per pass from published rates (children 0.22, adults 1.2 per 1,000 patient-years) | no sudden cardiac death |
| `injuries` | US gunshot incidence 0.000318 a year, 29.8% fatal | gunshot share 0 (other injuries unchanged) | no gunshot wounds |
| `copd` | flat smoker onset from 18; about 160 deaths at 40 to 84 against about 7 expected | below 40 the non-smoker chance; from 40 the upstream chance times 0.15; hospice check times 0.12 | COPD deaths 10 against 6 expected; adult COPD 2.2% (EHIS 1.9%) |
| `lung_cancer` | onset age uniform 45 to 65 | onset age drawn in proportion to Greek lung cancer deaths by band; 80% continue | lung deaths 22 against 28 expected |
| `chronic_kidney_disease` | stage 4 to end-stage 1% a month | 0.003 a month | end-stage 301 per million adults a year (target about 300) |
| `dialysis` | sessions every 3 days from CKD stage 4; tripled encounters after the kidney change | starts at stage 5 | encounters per patient 188 and 237 to 150 |
| `congestive_heart_failure` | 18% died in hospital and 61% in a year after a first admission | in-hospital death chance at each 12-hour check 0.008 (was 0.03), 0.015 from the fourth admission (was 0.8); post-discharge deaths 3% at 28 days, 10% at a year | 4.3% in hospital and 24.6% at a year (registry 5.1% and 23.6%) |

- **Sources:** [Eurostat hlth_cd_aro](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_cd_aro?geo=EL&sex=T&unit=NR&resid=TOT_IN&time=2022) (Greek causes of death by age, 2022; the same Greek shares applied to Albania, no Albanian statistics found); epilepsy: [Harden et al., Neurology 2017](https://discovery.ucl.ac.uk/id/eprint/1555449/1/Cross_Neurology-2017-Harden-1674-80.pdf) (from the search summary); kidney: [ERA-EDTA Registry 2016](https://pmc.ncbi.nlm.nih.gov/articles/PMC6768305/) (251 per million, Greece); heart failure: ESC Heart Failure Long-Term Registry (Crespo-Leiro 2016) and ESC HF III (Lund 2026), both from search summaries.
- **Limits:** heart failure remains the largest cause of death at 40 to 64; Greek deaths at 40 to 54 stay 1.1 to 1.6 times WHO; the files cannot lower module deaths.

### 3.4 Disease prevalence

| Topic | Change | Benchmark and result |
|---|---|---|
| Heart attack and ischemic heart disease | Java: `lifecycle.cardiovascular.mi_risk_factor` 0.27 and `ihd_risk_factor` 0.045 (common file; both countries) scale the monthly risks of the US risk equation | Greece, Eurostat EHIS 2019 3.0% and 2.9%: result 3.1% and 2.8% when fitted (was 8.3% and 33.5%); after smoking was added Greece 2.7% and 2.7%, Albania 2.4% and 3.9% |
| Smoking | Java: `lifecycle.smoking.start_probability.{male,female}`; GR 0.64 and 0.53, quit 0.0003; AL 0.53 and 0.11, quit 0.0001 | WHO 2024: GR men 34.1%, women 26.2% scaled to Eurostat daily 25.6% (men 28.9%, women 22.2%): result 29.3% and 23.1%; AL men 36.7%, women 6.1%: result 36.6% and 6.2% |
| Type 2 diabetes | Greece: upstream eventual share 0.25; Albania: `config/al/modules/metabolic_syndrome_disease.json` 0.385 (White branch, which every patient takes) | WHO age-standardised GR 7.2%, AL 10.8%: result 7.5% and 11.3% |
| Hypertension | Greece: upstream; Albania: `config/al/modules/hypertension.json`, White base probabilities men 0.76 (was 0.51), women 0.59 (was 0.397) | WHO age 30 to 79 GR 31.3%, AL 41.8%: result 31.9% and 42.1% |
| Osteoarthritis | `osteoarthritis.json`: chance 0.077 men, 0.083 women (was 0.21 and 0.2267) | Eurostat arthrosis 5.4% (GR): result 6.0% GR, 4.6% AL; no Albanian figure |
| Depression | `veteran_mdd.json`: non-veterans get depression, lifetime chance women 0.09, men 0.045, first episode at a uniform age 18 to 78; rest of the module upstream | EHIS chronic depression 3.8% (GR; also used for AL): 0.10/0.05 gave 4.4% and 4.3%; the final values are interpolated (about 3.8%), not rerun |
| Colorectal cancer | `config/gr/modules` and `config/al/modules/colorectal_cancer.json`: share entering routine colonoscopy screening 0.25 (GR) and 0.155 (AL), upstream 0.7 | GLOBOCAN 2024 standardised to the settlement age mix: ratio to target 3.1 and 4.0 before, 1.05 and 0.85 after |
| Breast cancer | `config/al/modules/breast_cancer.json`: White chance of the pre-cancer state 0.078 (was 0.13); Greece upstream | ratio 1.5 before, 0.86 after (Greece 1.15) |

- **Why:** the US risk equation overstated heart attack (about 3 times) and ischemic heart disease (about 11 times) and the US osteoarthritis share about 2 times; the upstream diabetes and hypertension shares fit Greece (age-standardised) but are too low for Albania, which needs per-country module folders; smokers vanished with the veteran modules.
- **Cancer method:** the simulated age-specific rates (5-year bands) are weighted to the settlement age mix and compared with the GLOBOCAN national crude rate per 100,000 (Greece breast 87, colorectum 71, lung 84; Albania 45, 38, 52). The Albanian target is converted to the Greek age mix with the ratio of total age-standardised to crude incidence (0.58 against 0.43), which assumes every site has the all-cancer age shape, so it is approximate. Lung was about right (ratio 1.0 and 1.1) and was not changed here.
- **Sources:** [Eurostat EHIS 2019](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_ehis_cd1e?geo=EL&lang=EN) (hlth_ehis_cd1e, hlth_ehis_sk1e, hlth_ehis_mh1e; self-reported, flagged low reliability, Albania not covered); WHO GHO [smoking M_Est_smk_curr_std](https://ghoapi.azureedge.net/api/M_Est_smk_curr_std?$filter=SpatialDim%20eq%20%27ALB%27), [diabetes NCD_DIABETES_PREVALENCE_AGESTD](https://ghoapi.azureedge.net/api/NCD_DIABETES_PREVALENCE_AGESTD), NCD_HYP_PREVALENCE_A; GLOBOCAN 2024 fact sheets ([Greece](https://gco.iarc.who.int/media/globocan/factsheets/populations/300-greece-fact-sheet.pdf), [Albania](https://gco.iarc.who.int/media/globocan/factsheets/populations/8-albania-fact-sheet.pdf): new cases 63,549 and 9,176; population 10,047,819 and 2,791,771).
- **Limits:** leukaemia is 1.7 times (GR) and about 3 times (AL) too high; bladder, stomach, uterus and kidney cancer do not exist in Synthea, and prostate cancer exists only as a veteran model (so it is absent here); the Albanian smoking quit rate is a fitting choice; gallstones, anemia and self-harm were not benchmarked; Albania's BMI 25+ is below the target (3.5).

### 3.5 Weight and BMI
- **What:** Java: `generate.biometrics.override_file` (`BiometricsConfig`) lets `config/common/biometrics.yml` replace keys of upstream `biometrics.yml`; `lifecycle.adult_weight_gain_mode: person` draws one yearly gain per person (uniform 0 to 1.0 kg, until age 49) instead of redrawing it every year, which made everyone converge to a similar BMI. Weight loss 0.3 to 0.6 kg a year from age 70 (upstream 60), and `start_prob: 0.0`.
- **Why:** upstream weight management starts for 49.3% of adults with BMI 30 or more (a CDC figure) and holds them near BMI 30, capping obesity at about 12%. No Greek or Albanian figure was found, so the chance is set to 0 as a fitting choice.
- **Result** (adults, age-standardised, BMI 25+ / 30+): Greece 63.7% / 25.8% (WHO 61.2 / 27.4); Albania 56.5% / 22.1% (WHO 62.2 / 24.1); underweight 1.8% and 1.5% (WHO 2.0 and 1.7). Height, adult BMI at 18 to 29, children's BMI and birth weight were checked against NCD-RisC and WHO and left unchanged (Albanian men are about 3 cm too tall).
- **Sources:** [WHO GHO](https://ghoapi.azureedge.net/api/) NCD_BMI_25A, NCD_BMI_30A, NCD_BMI_18A, NCD_BMI_PLUS1C/2C, LBW_PREVALENCE; [NCD-RisC height](https://ncdrisc.org/downloads/height/NCD_RisC_eLife_2016_height_age18_countries.csv); [CDC MMWR 2018](https://www.cdc.gov/mmwr/volumes/67/wr/mm6741a10.htm) (the upstream 49.3%, not opened).
- **Limits:** the same values for both countries; Albanian BMI 25+ is low because the BMI at 20 comes from US CDC tables; the age-standardisation weights are in `Synthetic Data Generation.md`.

### 3.6 Reproduction
- **What:** `config/common/modules/female_reproduction.json`: every monthly pregnancy chance (by contraceptive type) times 0.27. The outcome shares in `pregnancy.json` are upstream (in the baseline run about 20% of pregnancies ended in a termination and 16% in a miscarriage).
- **Why:** the full-size acceptance run showed about 5 pregnancies per woman. In a Greek run (`-s 4040`, living women 50 and over) they had 6.9 pregnancies and about 4.7 births each (births derived: pregnancies minus terminations, miscarriages and ectopic pregnancies), against a total fertility rate of 1.26 in Greece and about 1.35 in Albania (2023).
- **Result** (Greece, `-s 4041`; no Albanian run was made): 2.95 pregnancies, 0.55 terminations, 0.47 miscarriages and about 1.9 births per woman who has completed her reproductive years.
- **Assumption:** the factor was chosen for these cohorts (women born before 1977), whose completed fertility the author recalls as about 1.9 to 2.0; this figure was **not verified** against Eurostat cohort data. One chance applies to all ages, so the period rate of the youngest women is expected to stay near 1.9 instead of 1.26 (not measured).
- **Sources:** World Bank via FRED ([Greece](https://fred.stlouisfed.org/series/SPDYNTFRTINGRC), [Albania](https://fred.stlouisfed.org/series/SPDYNTFRTINALB)); INSTAT 1.21 for 2022 as reported by Euronews Albania.

## 4. Post-processing (`scripts/postprocess.py`)
Reads `output/<cc>/{csv,text}` and writes `output/<cc>/postprocessed/`; never changes the input. Each step is named (`--steps`).

| Step | What it does |
|---|---|
| `costs` | drops the cost columns (invented US prices); keeps `INCOME` |
| `race` | drops `RACE`, `ETHNICITY` and the matching text lines (placeholders: every patient is `white`, `nonhispanic`) |
| `prefix` | blanks `PREFIX` |
| `virtual` | relabels `virtual` encounters `ambulatory` |
| `national_id` | replaces `SSN` by `NATIONAL_ID` (AMKA in Greece, Albanian NID), and drops the US-format `DRIVERS` and `PASSPORT` columns |
| `phone` | adds `PHONE` (mobile, `+30 69X ...` and `+355 6X ...`) |
| `blood_type` | adds `BLOOD_TYPE` from each country's frequencies |
| `sdoh` | not a default; drops PRAPARE rows from a run made without the replacement module |

Values are drawn from a generator seeded on country, patient id and purpose, so a rerun gives the same values. The Albanian check letter is synthetic (the real algorithm is not public), so those IDs are not valid NIDs.

- **Sources:** AMKA, [python-stdnum `gr/amka.py`](https://raw.githubusercontent.com/arthurdejong/python-stdnum/master/stdnum/gr/amka.py) (11 digits, DDMMYY, serial, gender digit, Luhn); Albanian NID, [python-stdnum `al/nipt.py`](https://raw.githubusercontent.com/arthurdejong/python-stdnum/master/stdnum/al/nipt.py), the [OECD TIN profile](https://www.oecd.org/tax/automatic-exchange/crs-implementation-and-assistance/tax-identification-numbers/Albania-TIN.pdf) (search text only) and a [secondary data file](https://github.com/SixArm/data-for-business/blob/main/national-person-identifiers.tsv); blood types [Wikipedia](https://en.wikipedia.org/wiki/Blood_type_distribution_by_country) (Greece O+ 37.8, A+ 32.2, B+ 11.0, AB+ 4.0, O- 6.6, A- 5.7, B- 2.0, AB- 0.7; Albania 34.1, 31.2, 14.5, 5.2, 6.0, 5.5, 2.6, 0.9; the table is marked disputed); phones [Greece](https://en.wikipedia.org/wiki/Telephone_numbers_in_Greece), [Albania](https://en.wikipedia.org/wiki/Telephone_numbers_in_Albania).
- **Decided not to do:** ICD-10 and ATC code mapping (dropped on request: records keep Synthea's codes and English descriptions; an ATC map is feasible from RxNorm, but there is no free official SNOMED to ICD-10 map); lab unit conversion (no source shows Greek or Albanian labs report SI units, so mg/dL and percent stay, consistent with the exported LOINC codes). The FHIR output was left unlocalized.

## 5. Validation
- **Tests:** 72 script tests (`python3 -m unittest discover scripts/tests`: post-processing, replacement modules against upstream, death-risk script, biometrics override, run wrapper); `scripts/validate_geography.py`; Java unit tests for names, demographics, immunization files, COVID configuration, encounter settings, biometrics, lifecycle (deaths, smoking, weight gain) and cardiovascular factors; `./gradlew test checkstyleMain checkstyleTest` built successfully at the acceptance run (Java has changed since only by a restored Javadoc, after which `checkstyleMain` was rerun; checkstyle reports three warnings, all upstream: `App.java` line length and two in `CCDAExporterTest.java`).
- **Acceptance run** (configuration before the fertility change, `-s 2026 -cs 5 -r 20261120`, living patients): Greece 6,328 patients and Albania 11,413, then post-processing. Greek names in Greek script and Albanian names in Latin; no US place strings; one payer (`NO_INSURANCE`); no dental, social-risk, homelessness or veteran findings; encounters per patient 152 (GR) and 161 (AL), measured before pregnancies were cut by more than half; vaccines follow each country's schedule. The run found the US-format driver's licence and passport columns (now dropped), the reproduction rate (3.6) and a suspicious Albanian age mix (checked, correct: 2.2), and confirmed the known US care patterns and cancer gaps.

## 6. Corrections made along the way
- **Dental module emptied by mistake.** Emptying it left `dental_referral` set forever, so kidney and bone-marrow transplants, aortic valve surgery and jaw treatment never finished (kidney transplants 0 against 184 in a 4,000-patient run). Fixed by a clearing module; a test now guards the set of modules that wait for it.
- **Lung cancer "too low".** A crude comparison suggested lung cancer was 0.4 times its target; weighting to the settlement age mix showed it was about right.
- **Mean age at death.** The first comparison of deaths by mean age was biased low and was withdrawn; deaths are compared by age-specific rates.
- **Ignored property.** Two death-risk reruns gave unchanged numbers because the natural-deaths flag came after `-d`; the wrapper now fixes the order.
- **Heart failure.** In the kidney piece it was checked and left unchanged because no 5-year target existed; it was recalibrated later to the registry's in-hospital and 1-year figures.
- **Weight.** A Java option for a skewed weight gain was tried and dropped; the causes were the US weight management program and weight loss starting at 60.
- **Diabetes.** A common copy fitted to the crude EHIS figure (0.175) gave age-standardised 5.2% (Greece) and 4.5% (Albania), below WHO's 7.2% and 10.8%; it was removed (Greece upstream, Albania its own copy).
- **Depression.** First left missing by decision, then added back at the user's request.
- **Checkstyle.** An earlier edit displaced the Javadoc of `C19Vaccine.selectShot`; it was restored.
- **Lab units.** The plan assumed Greek and Albanian labs use SI units; no source supported it.
- **Provider and spec details.** The Igoumenitsa ΤΕΠ was removed; the spec's education tables (Α03, Tab 1.15) were replaced by the ones actually used (Β02, Tab 2.10); the provider search distance is in degrees, not km; `DRIVERS` and `PASSPORT` were first kept and then dropped.

## 7. Known limitations
- Care patterns and drug choices follow US guidelines (hypertension, diabetes and insulin lead the prescriptions); encounter rates were never compared with Greek or Albanian utilisation.
- Cancer: leukaemia too high; bladder, stomach, uterus and kidney cancer are not modelled, and prostate cancer exists upstream only as a veteran model (absent here).
- Greek deaths at 40 to 54 are 1.1 to 1.6 times WHO (mainly heart failure); the death-risk files only add deaths.
- Fertility is fitted to older cohorts; the period rate of young women is expected to stay near 1.9 against 1.26 (not measured); the cohort figure is unverified.
- Depression has no remission model of its own (the upstream veteran model); prostate cancer is missing.
- The same values are used for both countries for the heart disease factors, osteoarthritis and depression (no Albanian figure was found), and for the death-related module fixes (COPD, lung cancer, kidney disease, heart failure, epilepsy, gunshots), fitted to Greek cause-of-death and registry figures and applied to Albania unchanged, and for weight and fertility (Albanian figures exist: weight leaves Albanian BMI 25+ below target, and the fertility factor was not checked on an Albanian run).
- Race and ethnicity are placeholders; `INCOME` and the income thresholds use national Eurostat distributions.
- Vaccines: no end date for a schedule entry; risk-group vaccines and priority groups are not modelled.
- Names: low surname variety, mixed Albanian religious names, street names are surnames.
- The Vlorë dialysis unit cannot be modelled (Synthea never loads dialysis providers); telemedicine is left as is and relabelled in post-processing; costs and FHIR are out of scope.
- Several benchmarks are weak: the Eurostat EHIS figures are self-reported and flagged "low reliability", and several registry and guideline figures were read only from search summaries (marked in the sources above).
