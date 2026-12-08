# Localization of Synthea to Filiates (Greece) and Finiq (Albania)

This fork of [Synthea](https://github.com/synthetichealth/synthea) (branch `localize-gr-al`, upstream commit `5441eef`, 20 Nov 2026) generates synthetic patient records for two areas: the municipality of Filiates, Epirus, Greece (6,328 people, 68 settlements) and the municipality of Finiq, Vlorë, Albania (11,413 people, 5 administrative units). The deliverable is the CSV and text export. FHIR export is off and not localized.

This file says what was done, how and why, with the sources next to each topic.

**Rules followed**
- A change that alters disease, care or encounters is made in the simulation, not in the exported files. Only representation (columns, labels, identifiers) is changed in post-processing.
- Data and configuration first. Java only where no property existed, and always with the upstream behaviour as the default (a new property left unset changes nothing; one exception is a fix of duplicate COVID age-distribution entries when that module is created twice).
- Where the upstream modules carry United States content, a copy is placed in a local module folder and loaded with `-d`; a copy with the same path and name replaces the built-in module. Each copy states its reason in its `remarks`, and a test compares it with the upstream module.
- Every number a module is fitted to has a benchmark (Eurostat, WHO, GLOBOCAN, INSTAT, ELSTAT, World Bank, ERA-EDTA, ESC registries, the AAN guideline). Where none exists the value is marked as an assumption.

**Synthea documentation used** (accessed 2026-11-25): the [Synthea wiki](https://github.com/synthetichealth/synthea/wiki), starting from [Other-Areas](https://github.com/synthetichealth/synthea/wiki/Other-Areas) (Demographics-for-Other-Areas, Zip-or-Postal-Codes, Provider-Data, Name-Data, Payer-Data, Plans-and-Eligibility, Claims-Payers-and-Insurance, Cost-Data, Common-Configuration, Recreating-a-Dataset, Other-Areas---Canada) and [synthea-international](https://github.com/synthetichealth/synthea-international) (folders `gb`, `jp`, `example`). Where the wiki and the code disagree the code was followed (for example the provider loader, the payer selection default and `maximum_search_distance`).

**Organizations cited**
- **Eurostat:** the statistical office of the European Union (income distributions, the EHIS health survey, causes of death).
- **WHO:** the World Health Organization; its Global Health Observatory (GHO) gives death rates, life expectancy and modelled estimates of smoking, diabetes, hypertension and BMI.
- **GLOBOCAN:** the cancer incidence estimates of IARC, the WHO's International Agency for Research on Cancer.
- **INSTAT:** the Institute of Statistics of Albania (census 2023).
- **ELSTAT:** the Hellenic Statistical Authority, Greece's national statistics office (census 2021).
- **World Bank:** publishes development indicators for every country (fertility rates, read through FRED, the Federal Reserve Bank of St. Louis data service).
- **ERA-EDTA:** the European Renal Association (renamed ERA in 2021); its registry records dialysis and kidney transplant patients in Europe.
- **ESC registries:** patient registries of the European Society of Cardiology (heart failure outcomes).
- **The AAN guideline:** the practice guideline of the American Academy of Neurology and the American Epilepsy Society on sudden death in epilepsy (Harden et al., 2017).

## 1. Running

```
docker compose up -d jdk
scripts/run_country.sh gr -s 1 -cs 5 -r 20261120 -p 100 Ήπειρος
scripts/run_country.sh al -s 1 -cs 5 -r 20261120 -p 100 Vlorë
python3 scripts/postprocess.py --country gr      # cleaned copy in output/gr/postprocessed/
```

`scripts/run_country.sh gr|al` runs inside the `jdk` container: `./run_synthea -c config/common/synthea.properties -c config/<cc>/synthea.properties [your -c files and --key=value options] -d config/common/modules -d config/<cc>/modules [other options]`. Passing the state name alone covers every settlement; the state may also be left out (each country has one). State and city names are matched ignoring case and accents, so `Vlore` and `Dhiver` work for `Vlorë` and `Dhivër`. Output goes to `output/<cc>/{csv,text,metadata}`.

- **Property order matters.** Loading the module folders (`-d`) initialises `LifecycleModule`, which reads some properties once. A property that `LifecycleModule` or `BiometricsConfig` reads when the modules load (for example `lifecycle.death_by_natural_causes` or `generate.biometrics.override_file`) is silently ignored if it comes after the first `-d` (this happened in a death-risk rerun). The wrapper puts them before `-d`.
- **Reproducibility.** Fix `-s` (seed), `-cs` (clinician seed) and `-r` (reference time); without the last two, totals differ by about 1% between runs. Synthea [pull request 1796](https://github.com/synthetichealth/synthea/pull/1796) (open) describes another cause, the JVM time zone, which does not apply to runs in the same container.
- **Both module folders are needed.** `config/<cc>/modules` holds the per-country copies (diabetes, hypertension and breast cancer for Albania, colorectal cancer, the lung cancer risks and leukaemia for both). Without them a run silently uses the upstream values.

| Folder | Content |
|---|---|
| `config/common/` | `synthea.properties` (both countries), `biometrics.yml`, header-only `payers/` and `providers/empty.csv`, `modules/` (copies used by both countries) |
| `config/gr/`, `config/al/` | `synthea.properties`, `geography/` (demographics, zipcodes, timezones, sdoh), `providers/`, `immunization_schedule.json`, `covid_vaccination.json`, `covid_dose_rates.csv`, `death_risks.csv`, `modules/` |
| `scripts/` | `run_country.sh`, `postprocess.py`, `validate_geography.py`, `death_risks.py`, `ses_thresholds.py`, `build_report.py` (this document as a Word report), `tests/` |

## 2. Input data

### 2.1 Settlements, coordinates, postal codes, time zone
- **What:** one row per settlement in `config/<cc>/geography/demographics.csv` and `zipcodes.csv`, one row per state in `timezones.csv`. Greece: 68 settlements (`STNAME` `Ήπειρος`, county `Θεσπρωτία`), population 6,328. Albania: the 58 villages of the 5 administrative units of Finiq (`Vlorë`, county `Finiq`), population 11,413 (INSTAT publishes no village populations in the tables used, so each unit's population is split equally between its villages and the remainder goes to the seat; an assumption).
- **How:** the Greek settlement list and populations are ELSTAT 2021. The municipality's 72 settlements sum to 6,347; four were dropped (three with population 0, one with 19 residents and no coordinates). Coordinates come from GeoNames; two Greek settlements borrow the coordinates of their community seat. Postal code 46300 for all Greek rows; Albanian villages use the code of their unit: 9716, 9717, 9712, 9721 and 9710. The Albanian village rows come from `scripts/albania_villages.py`: the village lists per unit are those of the English Wikipedia articles on the former communes (Dhivër 12 villages, Mesopotam 15, Livadhja 15, Aliko 10, Finiq 6) and the coordinates are GeoNames (Buronjë is filed under Delvinë there and was taken from the municipality's bounding box). People are placed within `generate.geography.perturbation` = 0.003 degrees (about 300 m) of their settlement, replacing the upstream 0.05 degrees (about 5 km), which would put villagers in another village or in the sea. Time zones: Greece EET, Albania CET.
- **Why:** the plan was to simulate the whole municipalities with real settlement populations.
- **Sources:** Wikipedia [Dhivër](https://en.wikipedia.org/wiki/Dhiv%C3%ABr), [Mesopotam](https://en.wikipedia.org/wiki/Mesopotam), [Livadhe](https://en.wikipedia.org/wiki/Livadhe), [Aliko](https://en.wikipedia.org/wiki/Aliko) and [Finiq](https://en.wikipedia.org/wiki/Finiq) (village lists, accessed 2026-12-08); GeoNames country dump [AL.zip](https://download.geonames.org/export/dump/AL.zip) (accessed 2026-12-08); GeoNames [Dimos Filiates](https://www.geonames.org/8133728/dimos-filiates.html) and [Bashkia Finiq](https://www.geonames.org/10944423/bashkia-finiq.html); ELSTAT 2021 census, permanent population by settlement (file `MON_PLI_DHM_OIKISN_2021.xlsx` from [statistics.gr](https://www.statistics.gr/el/2021-census-res-pop-results); results booklet [PDF](https://elstat-outsourcers.statistics.gr/Census2022_GR.pdf)); INSTAT [Census 2023 Vlorë](https://www.instat.gov.al/media/14325/cens-2023-vlora.pdf) Tab 3.1; every coordinate re-checked against the GeoNames country dumps for GR and AL ([download.geonames.org/export/dump](https://download.geonames.org/export/dump/)); postal codes [ELTA](https://postalcodes.elta.gr/) and [GeoNames 9716](https://www.geonames.org/postal-codes/2952997/AL-9716-finiq.html); time zones [Greece](https://www.timeanddate.com/time/zone/greece), [Albania](https://www.timeanddate.com/time/zone/albania).
- **Limits:** Albanian village populations are equal shares of the unit, so a unit's villages all have the same size; the Wikipedia list of Livadhja is partial (the 15 villages named there), and the municipal seat Dërmish is in the Dhivër unit; the postal code of Dhivër (9712) was supplied by the user (GeoNames lists 9712 as another place); two Greek settlements are both named Παλαιοχώριον and Synthea merges same-named cities.

### 2.2 Population distributions (sex, age, education, income)
- **What:** the same distribution on every row of a country (municipality or national values). Race stays a placeholder (`WHITE` = 1). `scripts/validate_geography.py` checks that every group sums to 1, every settlement has a postal-code row, timezone rows exist and the provider files match.
- **Age and sex:** Synthea needs the share of people in 18 age groups (0-4, 5-9, …, 80-84, 85 and over), for men and women. Albania: INSTAT Tab 2.1 has exactly these groups. Greece: ELSTAT Γ01 stops at "75 and over", so 75-79 is that group minus the 80 and over of table Β01, and 80 and over is split into 80-84 and 85+ with Finiq's ratio (no Greek table splits it; an assumption).
- **Education:** each census education level (ELSTAT Β02, INSTAT Tab 2.10, people aged 15 and over) is assigned to one of Synthea's four US groups by its ISCED level (the international scale of education levels):
  - less than high school (`LESS_THAN_HS`): no schooling, primary, lower secondary, lower technical or vocational (Greece: Δημοτικό, ανεπαρκής, επαγγελματικών/τριτάξιο γυμνασίου; Albania: also never attended). 65.4% (GR) and 58.5% (AL).
  - high school (`HS_DEGREE`): upper secondary. 22.1% and 29.6%.
  - some college (`SOME_COLLEGE`): post-secondary non-tertiary and short-cycle tertiary (Greece: ΙΕΚ only, because ELSTAT's ΑΕΙ+ category merges higher vocational schools with universities; Albania: both). 3.3% and 7.5%.
  - university degree (`BS_DEGREE`): bachelor and above (Greece: all of ΑΕΙ+). 9.2% and 4.4%.
  - The base is everyone aged 15 and over, while the US tables cover adults, so `LESS_THAN_HS` is somewhat overstated (15 to 17 year olds still at school are counted in it).
- **Income:** Synthea needs the share of people in fixed income bands (under 10,000, 10,000-15,000, … , 200,000 and over). Eurostat `ilc_di01` (2025, national; no regional figures exist) gives the decile cut-offs instead: the income below which the poorest 10%, 20%, … 90% fall. Incomes are per equivalised adult: household income divided by a weighted head count (first adult 1, each other person aged 14 or over 0.5, each child 0.3). Between two cut-offs people are assumed to be spread evenly (a piecewise-linear distribution), and the bands are read off at their edges. The richest 10% have no upper cut-off, so a top income was chosen. Greece: Eurostat also gives the cut-off of the richest 1% (P99, 49,279), so only that 1% is spread between 49,279 and an assumed 100,000; the resulting average, 13,799, is within 3% of Eurostat's 13,389. Albania has no P99, so its top income, 19,108, was solved so that the average matches Eurostat's 6,731.
- **Income thresholds:** the income part of Synthea's socioeconomic score compares each income with two thresholds, set in each `synthea.properties`. Poverty: 60% of the national median, the EU at-risk-of-poverty line (GR 7,020 of 11,700; AL 3,471 of 5,785). High: the income only the richest 10% exceed (GR 20,796; AL 11,702).
- **Why:** these files drive who the patients are (age, sex, education, income).
- **Sources:** ELSTAT 2021 census tables Γ01 (sex and age), Β01 (80 and over) and Β02 (education) ([publication SAM03](https://www.statistics.gr/el/statistics/-/publication/SAM03/-)); INSTAT [Census 2023](https://www.instat.gov.al/en/themes/censuses/census-of-population-and-housing/#tab2) and the Vlorë volume above, Tab 2.1 (sex and age), Tab 2.5 (women 15 and over, age check) and Tab 2.10 (education); Eurostat [ilc_di01](https://ec.europa.eu/eurostat/databrowser/view/ilc_di01/default/table?lang=en) (income deciles, 2025).
- **Limits:** the Finiq age mix is very old (about 37% aged 65 and over, 3.6% under 15). It was checked against the census (Tab 2.5 gives 5,204 women aged 15 and over of 5,410, so about 206 girls under 15) and is correct. There is no regional income distribution; Epirus income (about 7% below Greece per inhabitant, Eurostat [nama_10r_2hhinc](https://ec.europa.eu/eurostat/databrowser/view/nama_10r_2hhinc/default/table?lang=en)) was not applied.

### 2.3 Providers
- **What:** public providers only, in `config/<cc>/providers/`. Greece: one hospital (Γενικό Νοσοκομείο – Κέντρο Υγείας Φιλιατών), 8 primary-care sites (the health centre and 7 regional surgeries), one urgent-care unit (its ΤΕΠ). Albania: one hospital (Sarandë), 5 health centres (Finiq, Mesopotam, Aliko, Dhivër, Livadhja), a header-only urgent-care file, so urgent care falls back to the hospital. Synthea never loads dialysis providers, so no dialysis units are listed. Each hospital has 6 general practitioners (`hasSpecialties` and `GENERAL PRACTICE` columns of `hospitals.csv`), so that covers (2.11) can send teams of up to three doctors; the figure is an assumption, not published.
- **How:** Synthea's nearest-provider rule is kept; `generate.providers.maximum_search_distance = 1` (degrees, about 100 km, not km). Veterans, IHS, home health, hospice and nursing files are empty or header-only.
- **Why:** each simulated area has its own public providers and no private ones.
- **Sources:** the provider names and coordinates were taken from the spec's tables. The sources below only confirm that each facility exists.
  - Filiates hospital and its 7 regional surgeries (Greece): the hospital's website, [gnfiliaton.gov.gr](https://www.gnfiliaton.gov.gr/) and its [regional surgeries page](https://www.gnfiliaton.gov.gr/%CF%80%CE%B5%CF%81%CE%B9%CF%86%CE%B5%CF%81%CE%B5%CE%B9%CE%B1%CE%BA%CE%AC-%CE%B9%CE%B1%CF%84%CF%81%CE%B5%CE%AF%CE%B1/).
  - Sarandë hospital (Albania): OpenStreetMap. The [procurement notice](https://openprocurement.al/health/shpallje/173460120233030n.pdf) cited in the spec could not be opened (HTTP 403).
  - The 5 Albanian health centres: the 2026 list of contracted health centres of FSDKSH, the Compulsory Health Insurance Fund (fsdksh.gov.al; all five, Aliko included); the 2023 nurse-vacancy list of DROSHKSH Vlorë, the regional health services directorate ([PDF](https://infermierepershqiperine.al/wp-content/uploads/2023/10/vend-vakant-tshm-vlore.pdf); Finiq, Mesopotam, Dhivër, Livadhja); a job notice of OSHKSH, the national health services operator ([notice](https://oshksh.gov.al/njoftim-per-punesim-647/)).
  - Coordinates: the village centre from GeoNames or OpenStreetMap, the same point as the settlement itself, not the building.
- **Limits:** coordinates of the surgeries and health centres are village centres, not buildings; addresses, phones and bed counts are blank.

### 2.4 Payers and telemedicine
- **Payers:** a payer is whoever pays for a patient's care. Synthea models US insurers (Medicare, Medicaid, private plans) from data files. No data was available to model the Greek and Albanian public insurers (EOPYY, FSDKSH) in that form, so the payer files in `config/common/payers/` are header-only: column names and no rows. With no insurers, Synthea gives every patient its built-in fallback, `NO_INSURANCE`. This label does not stop anyone from getting care, and costs are not localized.
- **Telemedicine:** switched off with `generate.telemedicine.enabled = false` (Java, `config/common`). Patient video visits are not a regular service in the two areas. Synthea creates telemedicine in four ways, and each is now closed at the source:
  - a rule in the Java code turns visits that modules mark as possibly remote into video visits (`virtual`): 0.4% from 2016 and 15% from April 2020. With the property off, no visit becomes virtual.
  - the urinary tract infection module chooses between an emergency, an ambulatory and a video pathway, with shares from `telemedicine_config.json` that depend on the payer. With the property off it chooses as before 2020: for `NO_INSURANCE`, the payer of every patient here, 65% ambulatory and 35% emergency (from 2020 it was 66%, 25% and 9% video; over whole lifetimes, most of them before 2020, the emergency share of infection visits went from 35.6% to 36.5% in Greece and 35.5% to 36.0% in Albania; the US uninsured shares are kept, see section 7).
  - the heart failure module books a "Telemedicine consultation" on 60% of days to record a home blood pressure check (US home telemonitoring). The module copy (section 3.3) never takes that step. The 1% daily chance of a flare is unchanged.
  - encounters that a module always makes virtual (a telephone follow-up for urine test results) are recorded as ambulatory.
- **Before:** the 100-patient samples had 36 (GR) and 38 (AL) virtual encounters, and 101 and 167 encounters described as telemedicine, video or telephone consultations. Post-processing only relabelled the class, so those descriptions stayed. After (the same samples regenerated, `-s 2026 -cs 5 -r 20261120 -p 100`): no virtual encounter and no telemedicine, video or telephone text in any CSV. A larger before-and-after comparison (3,000 living patients plus the dead per country, `-s 404 -cs 5 -r 20261120`) changed only what was expected: virtual encounters 0.34 (GR) and 0.35 (AL) per patient to 0, the daily heart failure encounters (5.7 and 5.9 per patient) and their blood pressure readings gone, so ambulatory visits fell 7% and 8%. Deaths by age, condition prevalence, medications and all other record types showed no change beyond chance. The post-processing step that relabelled them was removed; `postprocess.py` warns if a run has virtual encounters (a run made without the country files).

### 2.5 Social determinants (SDoH)
- **What:** `config/<cc>/geography/sdoh.csv` has one row per country with all five probabilities 0. The PRAPARE questionnaire and the SDoH findings are removed at the source by an empty replacement of `encounter/sdoh_hrsn` (section 3.1).
- **Why:** with no row for the region, Synthea fell back to 0.5 for each flag (for example 64% "Yes" for lack of transport). They are US survey constructs.

### 2.6 Names, streets and language (Java)
- **What:** `names.yml` gained `greek` (Greek script) and `albanian` (Latin) blocks of male and female given names and surnames, and street words. `Names.java` builds names and addresses by language: Greek `Οδός <surname in the genitive> 245 [Διαμέρισμα 7]`, Albanian `Rruga <surname> 245 [Apartamenti 7]`. `language_lookup.json` gained `albanian` (`sq`). Greek female surnames are derived by rule from the male form (-ος to -ου and so on; the rule matches all 12 male/female pairs Wiktionary lists); Greek and Albanian women keep their surname at marriage (Synthea gives a US woman a new random surname at 28 and records her maiden name); clinician names also follow the gender rule (`Provider.java`). New property `generate.geography.language` (`greek` or `albanian`, set in the country files) replaces the US race-and-ethnicity language rule; a person speaking the configured language is born in a local settlement. `generate.append_numbers_to_person_names = false` and `generate.middle_names = 0`.
- **How/why:** Synthea normally has names in two languages only, English and Spanish. Patients who speak Spanish get Spanish names, and everyone else gets English names. Without a change, a patient in Greece or Albania would get an English name such as "John Smith". We added a list of Greek names and a list of Albanian names, so each patient now gets a name in their own language. Name data was taken from Wiktionary categories through the MediaWiki API (accessed 2026-11-25), foreign-origin Greek given names left out; no names from memory. Greek: 224 male and 131 female given names, 64 surnames. Albanian: 1,098 male, 453 female, 705 surnames.
- **Tests:** `NamesTest`, `DemographicsTest` (same seed gives the same names, US behaviour unchanged).
- **Sources:** Wiktionary categories [Greek names](https://en.wiktionary.org/wiki/Category:Greek_names) and [Albanian names](https://en.wiktionary.org/wiki/Category:Albanian_names); street words [οδός](https://en.wiktionary.org/wiki/οδός) and [rrugë](https://en.wiktionary.org/wiki/rrug%C3%AB).
- **Limits:** low surname variety and no frequency weights; the Albanian lists mix Muslim and Christian names uniformly; address formats were not checked against a postal source; street names are surnames, not real streets. A native speaker should review the lists.

### 2.7 Immunization schedule
- **What:** each country has its own list of routine vaccines, in `config/<cc>/immunization_schedule.json`. A new setting, `generate.immunization.schedule.default_file`, tells Synthea which list to use (Java; if it is not set, Synthea uses its US list as before).
  - Greece has 20 vaccines, taken from the ECDC vaccine scheduler, a European website that lists each country's vaccines and ages. Only vaccines recommended for everyone were taken, not those for risk groups. The newest is RSV, given once at 75 from 2025.
  - Albania has 12 vaccines, taken from the national vaccination calendar of ISHP, the Albanian Institute of Public Health (an image, October 2022 version).
  - The sources name the vaccines in their own terms. Synthea needs a code from the US CDC's vaccine code list (CVX), so each vaccine was matched to the closest CVX code and checked against that list. Where no current code fits, an older code that CVX no longer uses was taken (for example DTP 01 and MenC 103).
  - Each vaccine also has a start year (`first_available`): people who were children before that year don't get it. Its note (`remark`) names the source of its ages and start year.
  - For four vaccines the main source didn't give every dose, so the doses come from the WHO's 2025 vaccine schedule data: Greek hepatitis A and shingles (zoster), and Albanian polio, both injected (IPV) and oral (bOPV). For hepatitis A, ECDC gives only an age range, so the WHO's second dose was added.
- **Sources:**
  - The vaccine lists: [ECDC Vaccine Scheduler, Greece](https://vaccine-schedule.ecdc.europa.eu/Scheduler/ByCountry?SelectedCountryId=82&IncludeChildAgeGroup=true&IncludeChildAgeGroup=false&IncludeAdultAgeGroup=true&IncludeAdultAgeGroup=false), with the data taken from the page's [Excel export](https://vaccine-schedule.ecdc.europa.eu/Scheduler/ByCountryExport?selectedCountryId=82&includeChildAgeGroup=True&includeAdultAgeGroup=True&selectedVersionId=1244) (accessed 2026-11-25); the [ISHP national calendar](https://www.ishp.gov.al/departamenti-i-kontrollit-te-semundjeve-infektive/programi-kombetar-i-vaksinimit/) and its [calendar image](https://www.ishp.gov.al/wp-content/uploads/2022/11/Tetor-2022-Kalendari-i-ri-i-vaksinimit_page-0001-2.jpg); the [CDC vaccine code list (CVX)](https://www2a.cdc.gov/vaccines/iis/iisstandards/downloads/cvx.txt).
  - Start years for most vaccines: the WHO immunization data portal ([introduction years](https://srhdpeuwpubsa-geecgzbpd5h0fueu.z01.azurefd.net/whdh/WIISE/export/vaccine-introduction-data.xlsx), [schedules](https://srhdpeuwpubsa-geecgzbpd5h0fueu.z01.azurefd.net/whdh/WIISE/export/vaccine-schedule-data.xlsx), linked from the portal's [vaccine introduction page](https://immunizationdata.who.int/global?topic=Vaccine-introduction)).
  - Albanian start years not in the WHO data: BCG, DTP, DT, Td and oral polio started with the Albanian programme in 1960 ([Epidemiology, Biostatistics and Public Health article](https://riviste.unimi.it/index.php/ebph/article/download/17298/15240)).
  - Greece, PCV20 (pneumococcal) for people 65 and over from February 2023: [Frontiers in Public Health 2023](https://pmc.ncbi.nlm.nih.gov/articles/PMC10570410).
  - Greece, shingles from 2023 and infant meningitis B (MenB) from 2024: the Ministry of Health's decisions of July 2023 and 7 August 2024, on its [children](https://www.moh.gov.gr/articles/health/dieythynsh-dhmosias-ygieinhs/emboliasmoi/ethniko-programma-emboliasmwn-epe-paidiwn-kai-efhbwn) and [adults](https://www.moh.gov.gr/articles/health/dieythynsh-dhmosias-ygieinhs/emboliasmoi/ethniko-programma-emboliasmwn-epe-enhlikwn) pages. MenB was still only for high-risk children in 2024 ([ISPOR Europe 2024 abstract](https://www.ispor.org/heor-resources/presentations-database/presentation/euro2024-4015/145563)).
  - Greece, both rotavirus vaccines are in the programme: [Eurosurveillance 2022](https://www.eurosurveillance.org/content/10.2807/1560-7917.ES.2022.27.47.2101133) (search excerpt only).
  - Greece, the shingles vaccine was approved in the EU on 21 March 2018: [EMA](https://www.ema.europa.eu/en/medicines/human/EPAR/shingrix).
  - Greece, RSV: the National Vaccination Committee's decision of September 2024 ([Ministry of Health PDF](https://www.moh.gov.gr/articles/health/dieythynsh-dhmosias-ygieinhs/emboliasmoi/ethniko-programma-emboliasmwn-epe-enhlikwn/13217-skeptiko-ths-ethnikhs-epitrophs-emboliasmwn-sxetika-me-thn-entaksh-toy-embolioy-gia-ton-anapneystiko-sygkytiako-io-rsv-sto-ethniko-programma-emboliasmwn-enhlikwn-septembrhs-2024?dl=1)).
- **Tests:** `ImmunizationScheduleFilesTest`.
- **Limits:**
  - A vaccine in the list can have a start year but no end year. When a newer vaccine replaced an older one, the older one can't be listed for the years before the change, so people who were children then miss it.
  - The Greek MenB start year (2024) is a guess from the sources above.
  - Greece uses two rotavirus vaccines, one with 2 doses and one with 3. The list gives only the 2 doses they share, at 2 and 4 months.
  - Not included: vaccines only for risk groups, HPV schedules that differ for boys and girls, the RSV antibody for babies, and the combined measles, mumps, rubella and chickenpox vaccine (MMRV).
  - Vaccines given inside Synthea's disease modules, such as for a specific illness, still follow US timing.

### 2.8 COVID-19 vaccination (Java and data)
- **What:** Synthea gives COVID-19 vaccines in a module of their own, not from the vaccine list of 2.7, and it followed the US rollout. A new setting, `generate.covid.vaccination.default_file` (Java; if it is not set, Synthea keeps the US rollout), points to each country's files, `config/<cc>/covid_vaccination.json` and `covid_dose_rates.csv`. They say:
  - who could get vaccinated, and from when (by age);
  - on which days people of each age group got their first dose (the timing);
  - what share of each age group was ever vaccinated (the uptake);
  - which vaccines were used in each period, and how many days apart the two doses were.
- **Only the first course:** patients get the first course only, one or two doses depending on the vaccine, and no boosters. Synthea's COVID module cannot give a third dose. Nobody starts a vaccination after the data ends (Greece 1 October 2023, Albania 10 September 2023).
- **Greece:** everything comes from the ECDC vaccine tracker, which reports doses by week, age group and vaccine (reporting country EL). Adults 18 and over could get vaccinated from 23 December 2020, 15 and over from 24 May 2021, 12 and over from 26 July 2021. Vaccines: Pfizer, Moderna, AstraZeneca and Janssen, in each month's shares.
- **Albania:** no figures by age were found, so the Greek pattern is borrowed (an assumption):
  - Timing: the number of first doses given in Albania each day (Our World in Data), shared out over the age groups in the same order as in Greece.
  - Uptake by age: the age differences of a blood-test study of Albanians (the seroprevalence study), scaled so that 59.9% of people are vaccinated overall. The 59.9% is a Ministry of Health figure quoted by Wikipedia, not read at the source.
  - Who could get vaccinated: adults 18 and over from 11 January 2021 (no starting age was found, so 18 is an assumption), 16 and over from 1 November 2021.
  - Vaccines: Pfizer, AstraZeneca, Sputnik V and CoronaVac, each from its first-use date. No official count by vaccine was found, so the shares are those of the vaccinated adults in a 2023 study in Tirana and Berat (an assumption for the whole country): Pfizer 84, CoronaVac 16, AstraZeneca 2 and Sputnik V 1 of 103. A study of Albanian health workers in 2021 also found Pfizer dominant (86%). The shares were first set by the doses delivered (with 1,000,000 CoronaVac doses, the size of the contract, not doses known to be used), which made CoronaVac 60% of new vaccinations from 28 March 2021.
- **Days between the two doses (both countries):**
  - AstraZeneca 56 days (the start of WHO's 8 to 12 weeks), checked at the source;
  - Pfizer 21 days, from a search result (the WHO document was not read);
  - Moderna 28 days (Greece only), taken from Synthea's US module;
  - CoronaVac 14 and Sputnik V 21 days (Albania), assumptions.
- **Sources:**
  - Greece: ECDC [vaccine tracker data](https://opendata.ecdc.europa.eu/covid19/vaccine_tracker/csv/data.csv); the date of the first vaccination from WHO [COVID vaccination data](https://srhdpeuwpubsa.blob.core.windows.net/whdh/COVID/vaccination-data.csv).
  - Albania, daily doses: [Our World in Data vaccinations](https://raw.githubusercontent.com/owid/covid-19-data/master/public/data/vaccinations/vaccinations.csv).
  - Albania, rollout dates and vaccines: [sq.wikipedia](https://sq.wikipedia.org/wiki/Vaksinimi_kund%C3%ABr_COVID-19_n%C3%AB_Shqip%C3%ABri), [en.wikipedia](https://en.wikipedia.org/wiki/COVID-19_vaccination_in_Albania), [RFE/RL](https://www.evropaelire.org/a/shqiperi-vaksinimi-covid-19-/31041855.html), [exit.al](https://exit.al/en/2021/10/22/albania-announces-covd-19-vaccines-for-children-and-boosters-for-over-60s); priority groups (not modelled): [abcnews.al](https://abcnews.al/silvia-bino-vaksinimi-ne-shqiperi-ne-periudhen-janar-mars-2021/).
  - Albania, the 59.9%: the Ministry of Health figure ([shendetesia.gov.al](https://shendetesia.gov.al/vaksinimi-anticovid-2839483-vaksinime/)) as quoted by Wikipedia, not read at the source.
  - Albania, uptake by age: [seroprevalence study](https://pmc.ncbi.nlm.nih.gov/articles/PMC10746500/) (excerpt read only).
  - Albania, vaccine shares: Sulcebe et al., Infectious Diseases & Immunity 2024 ([doi:10.1097/ID9.0000000000000148](https://doi.org/10.1097/ID9.0000000000000148), full text read through Europe PMC, [PMC13277579](https://pmc.ncbi.nlm.nih.gov/articles/PMC13277579/)); health workers: IJID Regions 2023 ([PMC10106115](https://pmc.ncbi.nlm.nih.gov/articles/PMC10106115/), full text read through Europe PMC). Total vaccinated: WHO [COVID-19 vaccine uptake 2021-2023](https://srhdpeuwpubsa.blob.core.windows.net/whdh/COVID/COV_VAC_UPTAKE_2021_2023.csv) (reported by Albania); vaccines used: WHO [product list](https://srhdpeuwpubsa.blob.core.windows.net/whdh/COVID/COV_VAC_PROD.csv).
  - Days between doses: [WHO AstraZeneca](https://www.who.int/news-room/feature-stories/detail/the-oxford-astrazeneca-covid-19-vaccine-what-you-need-to-know).
- **Tests:** `C19VaccinationConfigTest`.
- **Limits:**
  - Albania's timing by age is borrowed from Greece: no official Albanian first doses by age were found (WHO/Europe's vaccine monitor shows them only in an interactive page that could not be read, and the Ministry of Health site blocks automated access).
  - Albania's overall level: the 59.9% divides 1,299,743 vaccinated people by 2,170,000, a population whose source was not recorded. WHO's official figure is 1,349,255 people with at least one dose (September 2023), 47% of its own population estimate of about 2.8 million; the 2023 census counts 2.4 million residents. The real share of adults is probably above 59.9%.
  - Albania's vaccine shares come from one study of 103 vaccinated adults in two cities. Covishield (an AstraZeneca vaccine made in India, in WHO's list for Albania) is not listed separately.
  - Vaccination is by age only: early priority for health workers, care homes and people at risk is not modelled.
  - No boosters.
  - The COVID infection modules (who gets ill, how badly) are unchanged and use US data.

### 2.9 Encounter patterns (Java, defaults unchanged)
- **What:** Synthea decides how often patients see a doctor with US rules, fixed in its Java code (`EncounterModule`):
  - Check-ups (wellness visits): how often a patient has a routine check-up at each age. For example, babies every 1 to 3 months, adults 20 to 39 every 3 years, adults 50 and over every year, and people on long-term medication at least every year.
  - Symptom thresholds: how bad a patient's symptoms must get before they go to their family doctor, to urgent care or to the emergency department.
- **How:** these rules can now be changed with settings (`generate.encounters.wellness.interval_months.*`, `.interval_years.*`, `.chronic_medication_max_interval_years` and `generate.encounters.symptom_threshold.{pcp,urgent_care,emergency}`). If a setting is not given, Synthea keeps its US value.
- **Not used:** no figures were found for how often people in Greece or Albania see a doctor, so **the country files set none of these settings** and the US rules still apply (see section 7). The settings are ready if such figures are found.
- **Checks:** with no setting given, a 300-patient Greek run gave exactly the same records as before the change (apart from visit end times). `EncounterSettingsTest` checks the US values and changed values.
- **Why settings and not deleting visits afterwards:** almost everything in a record happens at a visit. Every vaccine, test result, procedure, prescription and diagnosis carries the ID of its visit. Deleting visits from the exported files would leave those rows pointing to visits that no longer exist, or would remove them too, although the simulation had already acted on them (a diagnosis found at a deleted check-up would still lead to treatment). Changing the rules in the simulation keeps each record consistent.

### 2.10 Export settings (`config/common/synthea.properties`)
Each country file sets `generate.geography.country_code` (`GR`, `AL`) and `exporter.baseDirectory = ./output/<cc>/`. Only living patients (`generate.only_alive_patients = true`); CSV and text on, FHIR off; `exporter.years_of_history = 0` (whole history, otherwise vaccinations older than 10 years drop); claims and expense files excluded (`exporter.csv.excluded_files`), because the amounts are invented US prices and costs do not affect the simulation (the cost step of the plan was dropped).

### 2.11 Covers (Java and data)
A cover is a community exam: a team of doctors of the hospital travels to a settlement that has no unit, twice a month, and examines the residents who come. Covers do not exist in Synthea and are an addition to the simulation: the application needs them next to the individual health records, and the residents keep their normal care at the facilities. The model is in `COVERS_SPEC.md`.

- **Sites and schedule** (`scripts/covers_schedule.py`, `config/<cc>/covers/sites.csv` and `schedule.csv`): to start with, each country has 15 sites: the 15 most populous settlements that have no health care unit of their own (the other settlements have no covers yet; their residents use the facilities as before). A site has real coordinates (the settlement centre; no building address exists in the data). The sites are grouped into routes of 2 to 3 neighbouring settlements visited on the same day, one after the other: the doctors leave the hospital at 08:30, drive to the first site, hold a 2.5 hour exam, drive on to the next, and so on. A drive takes distance / 25 km/h hours, kept between 0.5 and 1.5 hours (mountain roads, an assumption) and rounded up to a quarter of an hour. A route is held twice a month, in the 1st and 3rd or the 2nd and 4th week, on a weekday fixed per route (5 routes per country). The team of a route is 1 to 3 doctors of the hospital (sizes 1, 2, 3, 2 in turn): Filiates hospital in Greece, Sarandë hospital in Albania. Smaller units do not send teams. The hospitals now have 6 general practitioners each (`GENERAL PRACTICE` column of `hospitals.csv`, an assumption; the figure is not published) and no doctor is in two places at once. The period is 1 January 2025 to 31 December 2026 (720 covers per country). Public holidays are not excluded. Times are local (`generate.covers.timezone`).
- **Attendance** (`generate.covers.*`): a resident aged 5 and over attends a cover with probability 0.06, 2.5 times that from age 65. The rate of a village is lowered so that at most 8 people are expected at one cover (a cover sees up to a dozen people, not hundreds), using the village population and an assumed share of 25% aged 65 and over.
- **Java** (`modules/Covers.java`, hooked into `Generator.updatePerson`; off unless `generate.covers.schedule_file` is set): at each step of a living person, for the covers of their settlement that start within the step, the person attends or not, drawn from a random generator that belongs to the person and the cover. An attendee gets an ambulatory encounter (SNOMED CT 185349003, Encounter for check up) in a 15-minute slot of the exam, with one doctor of the team (doctors are named `HOSPITAL#n` in the schedule, n from 1), and seven vital signs (systolic and diastolic blood pressure, heart rate, respiratory rate, height, weight, BMI) read from the person's state in that step. No labs, diagnoses or prescriptions yet. The encounter is kept in a side list of the health record and merged into the record in time order when the simulation of the person is over (`HealthRecord.mergeCoverEncounters`), because every record entry that a module adds outside an encounter goes to the latest encounter, which would otherwise be the cover. The state of the person's random generator is saved and restored around the visit (`Person.saveRandomState`), and the entries of a cover take their identifiers from the cover's generator (`HealthRecord.setIndependentIds`), so the person's simulated life does not change.
- **Output:** `encounters.csv` gets a `COVER` column (empty for ordinary encounters) and `covers.csv` has one row per cover: `Id`, `VISITNUMBER` (the visit to that settlement, from 1), `DATE` (local), `START` and `STOP` (UTC), `VILLAGE`, `AREA` (county), `MUNICIPALITY`, `EXAMLOCATION`, `LAT`, `LON`, `ORGANIZATION` (the hospital that sends the team), `DOCTORS` (clinician ids separated by `;`), `ROUTE` (the settlements of one route share a team and a day), `EXAMINED` (patients who attended) and `EVALUATION` (attendees with a later encounter that is not a wellness visit and not a cover within 30 days). Covers where nobody came stay in the file. The counts are made when a patient is exported, so patients who are not exported (the dead, with the default settings) are not counted. These columns are written when `exporter.extra_fields` is true and covers are on.
- **Check that the simulation did not change** (`-s 2026 -cs 5 -r 20261120 -p 100`, Greece, covers off against on): after taking out the cover encounters and their observations, every row of every CSV is identical except one encounter row, the known stop-time variation between two identical runs (cost and utilization columns, which the added encounters change on purpose, were left out of the comparison). The first version of the module drew a random identifier for every new entry from the person's generator and changed 97 of the 100 people; the unit test `CoversTest` now compares the whole encounter list (times, types, codes, number of conditions, observations, medications and procedures, identifiers) with and without covers.
- **Limits:** the residents' routine care is not moved to covers, so a resident may have a check-up at the facility and at a cover in the same month. Attendance is a fixed probability, not related to health. The exam place is the settlement centre (home visits or a meeting place are not distinguished). Doctors: 6 per hospital (assumed). Albanian village populations are an equal split (2.1). Only 15 sites per country, and the hospital is the only origin of teams. Hospitalizations, recommendations, further evaluation, diagnoses and prescriptions at covers are not modelled yet. Sources: no external data; the schedule, team sizes, attendance and times are design choices of this project.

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
| `opioid_addiction`, `prescribing_opioids_for_chronic_pain_and_treatment_of_oud` | the US opioid crisis: about 28% of adults get chronic pain and many get opioids for it long term; after any opioid prescription some patients go on to misuse, addiction and overdose (40.8% ever had an opioid, 5.5% became dependent) | shortened copies. Chronic pain keeps its visits, questionnaires, therapy and non-opioid painkillers, but every step that gave an opioid gives the non-opioid drug instead. No misuse, addiction or overdose. Opioids given by other modules are unchanged: for injuries, operations (joint replacement, gallbladder, anaesthesia), heart attacks, fibromyalgia and depression with chronic pain. The addiction copy keeps one job: about 4 weeks after such a prescription it ends it and clears the mark `opioid_prescription`, without which no new opioid can be prescribed. The original did this only from 1990 to 2014, so after 2014 a patient could get only one opioid in a lifetime; the copy does it at any date, so a patient can get painkillers again for a later injury or operation |
| `dental_and_oral_examination`, `wellness_encounters` | every routine check-up refers the patient to a dentist, which starts a full US dental pathway (exams, cleanings, fluoride, fillings): 91% of patients had tooth decay (caries), 93% gum inflammation (gingivitis). The public providers here give no dental care | the check-up copy ends without the dental referral. The dental copy writes nothing to the record and only clears the mark `dental_referral`, straight away. It cannot be empty: some modules (below) set this mark before a treatment and wait until it is cleared. Nobody gets dentures either: that module starts only when the original dental module has recorded missing teeth |

- **The dental module must not be empty:** kidney and bone-marrow transplant, aortic valve (referral and preoperative) and broken-jaw modules set `dental_referral` and wait until it is cleared (`scripts/tests/test_replacement_modules.py` fails if another module starts waiting for it).
- **Veteran side effect:** the veteran modules were the only source of prostate cancer (it exists only as a veteran model), current smokers and depression. Smoking and depression were added back (3.4); prostate cancer stays missing.
- **Kept on purpose:** the "Medication reconciliation" procedure still appears at anemia treatment and heart failure stays. It is routine care everywhere; only the US module that recorded it for a reporting programme was removed.
- **Opioid benchmarks** (no numeric target): Greece drug dependence 37 of 140,914 deaths, accidental poisoning 270 (Eurostat hlth_cd_aro 2022); [EUDA European Drug Report 2025](https://euda.europa.eu/publications/european-drug-report/2025/annex-tables_en) (0.8 to 1.1 high-risk opioid users per 1,000 aged 15 to 64, from a search summary); [EAPC Atlas, Albania](https://www.unav.edu/documents/30448903/167090281/Albania.pdf) (421 S-DDD per million per day, from a search summary).

### 3.2 Socioeconomic category
- **What:** Synthea gives each person a score from 0 to 1: 70% from education, 20% from income and 10% from a random occupation level. Two cut-offs turn the score into a category, Low, Middle or High. Some disease modules set their risk by category: in this configuration COPD and dementia, where Low means a higher risk.
- **Problem:** the US cut-offs (0.25 and 0.66) make about 4% of US people Low. Many more people in Greece and Albania are in Synthea's lowest education group (65% and 58%, section 2.2, mostly older people who left school early), so with the US cut-offs about 26% came out Low and the modules gave them far more disease than their US authors intended.
- **Change:** new cut-offs in the country files (`generate.demographics.socioeconomic.score.middle` and `.high`): Greece 0.106 and 0.439, Albania 0.107 and 0.440. `scripts/ses_thresholds.py` finds them by simulating each country's scores so that the categories have the US shares (Low 4.0%, Middle 63.7%, High 32.3%). Low then means the lowest 4% of each country, as in the US, and the modules keep their average US risk. The COPD copy (section 3.3) was fitted with these cut-offs in place. Confirmed by the user.

### 3.3 Deaths
- **Two ways to die:** in Synthea a patient dies either from a disease module (heart failure, cancer, COPD, an injury and so on) or from "natural causes", a yearly chance of death by age that stands for every cause Synthea does not model. Upstream, natural causes are off, so patients die only from modules and most live too long.
- **What:** natural causes are switched on, with each country's own rates. A new setting (Java), `lifecycle.death_risk_file`, points to `config/<cc>/death_risks.csv`: deaths per 100,000 people a year for each age group.
- **Top-ups, not the WHO rate:** the modules already kill people, so adding the full WHO rate would count those deaths twice. Each value is the WHO 2023 death rate for that age minus the deaths the modules already cause. Where the modules already cause more deaths than WHO, the value is 0. For example, Greeks 85 and over get 13,731 per 100,000 on top of their module deaths. Babies, whom almost no module kills, get the whole WHO rate (Greece 334, Albania 847). Top-ups for 65-69, 70-74, 75-79, 80-84 and 85 and over: Greece 320, 644, 1,154, 2,519, 13,731; Albania 434, 1,355, 2,317, 5,529, 12,894.
- **How they are computed:** `scripts/death_risks.py` measures the module deaths in a run with natural causes off and the dead kept (3,000 living patients per country, `-s 404`) and subtracts them from WHO. Any change to a module or to smoking that alters deaths means rerunning it; it was last run after the lung cancer fit (section 3.4), which added lung cancer deaths. The later pregnancy change needed no rerun, because those modules kill nobody.
- **Check:** a separate run with everything on (3,000 living patients plus the dead, `-s 918`) compared with WHO, as a ratio where 1.0 is exactly WHO:
  - Greece from age 45: 0.91 to 1.27. Albania from age 40: 0.83 to 1.25 (lowest at 60 to 74).
  - Greeks aged 35 to 44 die too often: 1.73 at 35 to 39 and 1.75 at 40 to 44. The modules alone cause more deaths there than WHO's total, and a top-up can only add deaths.
  - Children and young adults: so few die among 3,000 patients that their ratios are noise.
- **Effect on the export:** only living patients are exported, and each one who dies is replaced by a new life for the same age, sex and place (Synthea's `Generator` retries until the person is alive at the end). So deaths do not change the age mix in the files; module deaths change which illnesses the living have (too many deaths from a disease leave too little of it among the living). The natural-death rates, which do not depend on illness, matter only for a run that keeps the dead.
- **Source:** [WHO GHO LIFE_0000000029](https://ghoapi.azureedge.net/api/LIFE_0000000029) (death rate by age, both sexes, 2023) and LIFE_0000000035 (life expectancy: Greece 81.93, Albania 79.25).
- **Module fixes behind it:** the top-ups only work if the modules do not already kill too many people. Several did before age 65, so they were fixed first:

| Module | Problem | Change | Result |
|---|---|---|---|
| `epilepsy` | sudden death 10% per treatment pass; about a third of treated patients died, 66% of child deaths | death chance per pass from published rates (children 0.22, adults 1.2 per 1,000 patient-years) | no sudden cardiac death |
| `injuries` | US gunshot incidence 0.000318 a year, 29.8% fatal | gunshot share 0 (other injuries unchanged) | no gunshot wounds |
| `copd` | flat smoker onset from 18; about 160 deaths at 40 to 84 against about 7 expected | below 40 the non-smoker chance; from 40 the upstream chance times 0.15; hospice check times 0.12 | Greece, two runs: COPD deaths at 40 to 84: 7 and 7 against about 5 expected; adult COPD 1.4% and 2.5% (EHIS 1.9%). Albania: 5 and 1 deaths against about 7; adult COPD 2.2% and 2.1% |
| `lung_cancer` | onset age uniform 45 to 65 | onset age drawn in proportion to Greek lung cancer deaths by band; 80% continue | with the per-country lung cancer risks of section 3.4 (two runs per country): lung cancer deaths from 2000 on, Greece 0.98 and 1.03 of the expected number, Albania 1.06 and 0.83 (before that fit about half in Greece) |
| `chronic_kidney_disease` | stage 4 to end-stage 1% a month | 0.003 a month | end-stage 301 per million adults a year (target about 300) |
| `dialysis` | sessions every 3 days from CKD stage 4; tripled encounters after the kidney change | starts at stage 5 | encounters per patient 188 and 237 to 150 |
| `congestive_heart_failure` | 18% died in hospital and 61% in a year after a first admission | in-hospital death chance at each 12-hour check 0.008 (was 0.03), 0.015 from the fourth admission (was 0.8); post-discharge deaths 3% at 28 days, 10% at a year; no daily home blood pressure encounter (US telemonitoring, see 2.4) | 4.3% in hospital and 24.6% at a year (registry 5.1% and 23.6%) |

The results were measured when each fix was made. The lung cancer row comes from the cancer comparison of section 3.4 (GLOBOCAN death rates by age). The COPD row was measured again after the smoking refit (2,000 living patients plus the dead per country, natural deaths off, `-s 914` and `-s 915`): expected deaths are the person-years in each age group times the WHO 2023 death rate times that cause's share of Greek deaths (Eurostat 2022; the Greek shares are used for Albania).

- **Sources of the module fixes:**
  - Which diseases Greeks die of at each age: [Eurostat hlth_cd_aro](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_cd_aro?geo=EL&sex=T&unit=NR&resid=TOT_IN&time=2022) (2022). No Albanian figures were found, so the Greek shares are used for Albania too.
  - Epilepsy: the AAN guideline, [Harden et al., Neurology 2017](https://discovery.ucl.ac.uk/id/eprint/1555449/1/Cross_Neurology-2017-Harden-1674-80.pdf) (read from the search summary).
  - Kidney failure: [ERA-EDTA Registry 2016](https://pmc.ncbi.nlm.nih.gov/articles/PMC6768305/) (251 new patients per million a year in Greece).
  - Heart failure: ESC Heart Failure Long-Term Registry (Crespo-Leiro 2016) and ESC HF III (Lund 2026), both from search summaries.
- **Limits:**
  - Heart failure is still the main cause of death at 40 to 64.
  - Greeks aged 35 to 44 die about 1.7 times as often as WHO says (in earlier checks 35 to 54 ranged from 1.1 to 2.2, depending on the seed).
  - The death-risk files can only add deaths. Too many deaths from a module can only be fixed in the module.

### 3.4 Disease prevalence
How common each disease is among the patients, compared with a real figure for Greece or Albania. Where a figure is "age-standardised", it is recalculated for a standard age mix, so that two populations with different ages (such as old Finiq and the national population) can be compared fairly.

- **Heart attack and ischemic heart disease (narrowed heart arteries):** Synthea's US risk formula gave Greek adults about 3 times too many heart attacks (8.3%) and 11 times too much ischemic heart disease (33.5%).
  - Change (Java): two new settings in the shared file scale the monthly risks down, `lifecycle.cardiovascular.mi_risk_factor` 0.27 and `ihd_risk_factor` 0.045, for both countries.
  - Result: Greece 3.1% and 2.8% when fitted, against 3.0% and 2.9% in the Eurostat health survey (EHIS 2019). With the final configuration (two 3,000-patient runs per country): Greece 3.3 to 3.5% and 3.0 to 3.4%, Albania 3.3 to 4.4% and 3.4 to 3.7%. Full-size run (section 5): Greece 3.6% and 3.4%, Albania 3.5% and 3.6%. There is no Albanian figure.
- **Smoking:** smokers had vanished with the veteran modules (section 3.1).
  - Change (Java): the chance of starting to smoke, `lifecycle.smoking.start_probability.male` and `.female`: Greece 0.53 and 0.42, Albania 0.47 and 0.082. The yearly chance of quitting (Synthea's own setting `lifecycle.quit_smoking.baseline`, normally 0.01): Greece 0.0003, Albania 0.0001.
  - These were fitted twice. The first values (Greece 0.64 and 0.53, Albania 0.53 and 0.11) were set before the COPD, lung cancer and heart failure fixes; once fewer smokers died early, they gave too many smokers (Greek men 33.0%, Albanian men 41.5%).
  - Target: Greece, WHO 2024 (men 34.1%, women 26.2%) scaled down to Eurostat's daily smokers (25.6%): men 28.9%, women 22.2%. Albania, WHO 2024: men 36.7%, women 6.1%.
  - Result (two runs): Greek men 30.5% and 27.9%, women 22.3% and 20.6%; Albanian men 36.3% and 37.6%, women 5.8% and 6.0%. Full-size run (section 5): Greek men 27.4%, women 22.1%; Albanian men 36.3%, women 6.0%.
- **Type 2 diabetes:** Synthea's US value fits Greece but is too low for Albania.
  - Change: Greece keeps Synthea's module (a final share of 0.25). Albania has its own copy, `config/al/modules/metabolic_syndrome_disease.json`, with 0.385 (in the branch for White patients, which every patient takes, see section 2.2).
  - Target: WHO, age-standardised, Greece 7.2%, Albania 10.8%. Result: 7.5% and 11.3% when fitted, 6.9% and 10.3% in the full-size run, accepted (section 5).
- **High blood pressure (hypertension):** the same situation as diabetes.
  - Change: Greece keeps Synthea's module. Albania has its own copy, `config/al/modules/hypertension.json`, with base chances for men 0.76 (was 0.51) and women 0.59 (was 0.397).
  - Target: WHO, ages 30 to 79, Greece 31.3%, Albania 41.8%. Result: 31.9% and 42.1% when fitted, 30.6% and 40.8% in the full-size run.
- **Osteoarthritis (worn joints):** the US share was about 2 times too high.
  - Change: a shared copy, `osteoarthritis.json`, with chances 0.077 for men and 0.083 for women (were 0.21 and 0.2267).
  - Target: Eurostat survey, Greece 5.4% (no Albanian figure). Result: Greece 6.0%, Albania 4.6%; in the full-size run 4.6% and 5.2% (section 5).
- **Depression:** only veterans could get it, so with no veterans nobody did.
  - Change: a shared copy, `veteran_mdd.json`, gives it to everyone else: a lifetime chance of 0.09 for women and 0.045 for men, with the first episode at a random age from 18 to 78. The rest of the module is Synthea's.
  - Target: Eurostat survey, chronic depression in Greece 3.8% (also used for Albania). Result: chances of 0.10 and 0.05 gave 4.4% and 4.3%, so they were lowered in proportion; the full-size run gave 3.9% in both countries; after the later lung cancer and leukaemia changes it gave 4.2% and 4.3% (section 5).
- **How cancers are compared:** cancer depends strongly on age, and Finiq and Filiates are much older than their countries. So the simulation is compared with what the national rates would give for the same simulated people: GLOBOCAN 2024 gives the yearly new cases per 100,000 for each 5-year age group in Greece and Albania; applied to the years each simulated person spent in each age group, they give the expected number of new cases, and the result is the ratio of the simulated number to it (1.0 is exactly right). Breast cancer is counted for women only. Only new cases from 2000 to the reference date are counted, because GLOBOCAN describes today's rates (counted over whole lifetimes, colorectal cancer comes out about 1.3 because of earlier decades). The runs keep the dead (4,000 living patients plus the dead per country, `-s 1010` and `-s 1011`), so cancers that kill are counted. Cancer deaths were compared the same way with GLOBOCAN's death rates.
  - An earlier comparison set the simulated rates at the two areas' age mix against the national rate for the whole population, which is younger. That compared an older population with a younger one, so the simulation looked sicker than it was: lung cancer looked about right but was half the target in Greece. It was replaced in December 2026; the results below come from the corrected comparison.
- **Lung cancer:** half the target in Greece (0.51 and 0.54) and about two thirds in Albania (0.69 and 0.60); lung cancer deaths were as low.
  - Change: each country has its own copy of the small module that sets a person's lifetime chance of lung cancer by sex and smoking, `config/<cc>/modules/lung_cancer/lung_cancer_probabilities.json`: every chance times 1.92 (Greece) and 1.55 (Albania). For example, a Greek man who smokes now has 0.47 instead of 0.244. Synthea's chances are US lifetime risks for a person's smoking today; real Greek and Albanian lung cancer comes from decades of heavier smoking in the past, which the simulation does not model. The factors are a fitting choice.
  - Result: Greece 0.99 and 1.05, Albania 1.07 and 0.98; lung cancer deaths Greece 0.98 and 1.03, Albania 1.06 and 0.83.
  - The shared copy `config/common/modules/lung_cancer.json` (section 3.3) still sets the age at which the risk is drawn.
- **Colorectal cancer:** several times too common. In Synthea nearly every case is found through routine colonoscopy screening, and the module assumes US screening rates.
  - Change: each country has its own copy, `config/<cc>/modules/colorectal_cancer.json`, where fewer people enter screening: Greece 0.25, Albania 0.155 (Synthea 0.7).
  - Result: Greece 1.07 and 0.88, Albania 1.07 and 1.09. Deaths: Greece 0.80 and 0.69, Albania 0.90 and 0.75.
- **Breast cancer:** too common in Albania (about 1.5 times, estimated from the Greek result: the Albanian rates by age are about 0.6 of the Greek ones); Greece uses Synthea's module.
  - Change: an Albanian copy, `config/al/modules/breast_cancer.json`, with a chance of the pre-cancer stage of 0.078 (was 0.13).
  - Result: Albania 1.00 and 0.99, Greece 0.92 and 0.84. Breast cancer kills too few: 0.21 to 0.61 of the expected deaths.
- **Leukaemia:** Synthea gives adults leukaemia only at age 65 to 70. Its bone marrow transplant module (`trigger_bone_marrow_transplant`) gives 1.6% of people leukaemia at that age (a US lifetime figure) so that they can get a transplant. Children get it from a separate childhood leukaemia module (`acute_myeloid_leukemia`), at about 2 to 3 times the real childhood rates. In total Greece came out about right (1.08 and 1.29), but Albania about 3 times too high (2.73 and 3.08), and in both countries the ages were wrong.
  - Change: each country has its own copy of both modules, in `config/<cc>/modules/`.
  - Adults: at birth each person is given leukaemia or not, and the age at which it starts. The age is drawn so that the yearly chance at every age from 20 to 95 equals the country's rate for that 5-year age group. In total 2.3% of Greeks and 0.97% of Albanians are given it; those who die before that age never get it. The old draw at 65 to 70 is switched off. The multiple myeloma part of the module is unchanged.
  - Children: the chance is cut to the country's rates at 0 to 19 (about 0.1% in total instead of 0.25%), and the share of cases at each age follows those rates.
  - Result, cases by age at onset against the number the national rates give (one run for Greece, two for Albania):

    | | 0 to 19 | 20 to 64 | 65 and over | Total |
    |---|---|---|---|---|
    | Greece | 0.80 | 0.96 | 0.94 | 0.93 |
    | Albania, run 1 | 0.72 | 1.89 | 1.27 | 1.42 |
    | Albania, run 2 | 0.91 | 1.18 | 1.21 | 1.13 |

    With 5 to 25 cases per group, a ratio between about 0.5 and 1.5 can be chance. Counted from the simulated people's ages, the new modules should give exactly the national numbers (Greece 40.7 adult cases against 41.1, Albania 20.5 against 20.6), so the high first Albanian run is most likely chance. Breast, colorectal and lung cancer did not move. Leukaemia here causes no deaths, so the death-risk files are unchanged.
- **Sources:**
  - [Eurostat EHIS 2019](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_ehis_cd1e?geo=EL&lang=EN) (tables hlth_ehis_cd1e, hlth_ehis_sk1e, hlth_ehis_mh1e): a health survey where people report their own conditions. Eurostat flags it as low reliability, and it does not cover Albania.
  - WHO Global Health Observatory: [smoking M_Est_smk_curr_std](https://ghoapi.azureedge.net/api/M_Est_smk_curr_std?$filter=SpatialDim%20eq%20%27ALB%27), [diabetes NCD_DIABETES_PREVALENCE_AGESTD](https://ghoapi.azureedge.net/api/NCD_DIABETES_PREVALENCE_AGESTD), hypertension NCD_HYP_PREVALENCE_A.
  - Albanian smoking cross-check: WHO [tobacco country profile, Albania 2021](https://cdn.who.int/media/docs/default-source/country-profiles/tobacco/who_rgte_2021_albania.pdf), citing the Albania Demographic and Health Survey 2017-18 (the table could not be read; about 36% of men and 5% of women).
  - GLOBOCAN 2024 fact sheets ([Greece](https://gco.iarc.who.int/media/globocan/factsheets/populations/300-greece-fact-sheet.pdf), [Albania](https://gco.iarc.who.int/media/globocan/factsheets/populations/8-albania-fact-sheet.pdf)): new cases 63,549 and 9,176; population 10,047,819 and 2,791,771. The Albanian sheet gives its data sources: new cases from the national registry ("National rates applied to 2024 population"), deaths "No data" ("National incidence estimates applied to model-based M:I ratios (neighbouring country registry data)").
  - GLOBOCAN 2024 new cases, deaths and population by 5-year age group for Greece and Albania (breast, colorectum, lung, leukaemia, all cancers), read on 2026-12-07 from the data service behind IARC's [Cancer Today](https://gco.iarc.who.int/today) web page (`https://canapi.iarc.who.int/api/globocan/v3/2024/data/rate/...`; not a documented public interface). The groups 75 to 79, 80 to 84 and 85 and over are returned only as running totals and were taken as differences. The totals match the fact sheets.
- **Limits:**
  - Leukaemia: nobody gets it after 95, and the childhood cases start on a birthday (the childhood module uses whole years).
  - The Albanian new-case figures come from the national cancer registry, but GLOBOCAN has no Albanian death data: its Albanian death rates are modelled from neighbouring countries' registries, so the Albanian cancer death comparisons are weaker.
  - Breast cancer kills fewer women than it should (0.21 to 0.61 of the expected deaths), and colorectal cancer somewhat fewer (0.69 to 0.90): Synthea's treatment pathways, not changed.
  - The lung cancer factors make up for past smoking, which the simulation does not model.
  - Bladder, stomach, uterus and kidney cancer do not exist in Synthea. Prostate cancer exists only for veterans, so it is absent here.
  - The Albanian chance of quitting smoking is a fitting choice, not a measured figure.
  - Gallstones, anemia and self-harm were not compared with any figure.
  - Albanian overweight (BMI 25 and over) is below its target (section 3.5).

### 3.5 Weight and BMI
How heavy the adult patients are, measured by BMI (weight divided by height squared). A BMI of 25 or more counts as overweight, 30 or more as obese, and under 18.5 as underweight.

- **The problem:** with Synthea's settings, obesity (BMI 30 or more) stopped at about 12% of adults, against about a quarter in Greece and Albania. There were two reasons:
  - Synthea draws each adult's weight gain again every year, so the ups and downs cancel out and everyone ends up with a similar BMI.
  - A weight-management programme starts for 49.3% of adults who reach BMI 30, a US figure (CDC), and holds them near BMI 30 for years.
- **Change (Java):**
  - A new setting, `generate.biometrics.override_file`, lets `config/common/biometrics.yml` replace single values of Synthea's `biometrics.yml`.
  - Another new setting, `lifecycle.adult_weight_gain_mode: person`, makes each person draw one yearly weight gain (between 0 and 1 kg) and keep it until age 49. Some people now stay lean and others gain steadily, as in real life.
  - Weight loss in old age starts at 70 instead of 60 (0.3 to 0.6 kg a year).
  - Nobody starts the weight-management programme (`start_prob: 0.0`). No Greek or Albanian figure was found, so turning it off is a fitting choice.
- **Result** (adults, age-standardised; overweight means BMI 25 or more, obese means 30 or more):

  | | Overweight | Obese | Underweight |
  |---|---|---|---|
  | Greece, when fitted | 63.7% | 25.8% | 1.8% |
  | Greece, full-size run | 60.2% | 24.1% | 1.1% |
  | Greece, WHO | 61.2% | 27.4% | 2.0% |
  | Albania, when fitted | 56.5% | 22.1% | 1.5% |
  | Albania, full-size run | 59.7% | 23.5% | 1.1% |
  | Albania, WHO | 62.2% | 24.1% | 1.7% |

  The full-size run is the check of the final settings in section 5.
- **Checked and left unchanged:** height, the BMI of young adults (18 to 29) and children, and birth weight were compared with NCD-RisC and WHO and are close enough. Albanian men are about 3 cm too tall.
- **Sources:**
  - [WHO Global Health Observatory](https://ghoapi.azureedge.net/api/): NCD_BMI_25A, NCD_BMI_30A and NCD_BMI_18A (adults), NCD_BMI_PLUS1C and NCD_BMI_PLUS2C (children), LBW_PREVALENCE (low birth weight).
  - [NCD-RisC height](https://ncdrisc.org/downloads/height/NCD_RisC_eLife_2016_height_age18_countries.csv).
  - [CDC MMWR 2018](https://www.cdc.gov/mmwr/volumes/67/wr/mm6741a10.htm), the source of Synthea's 49.3% (not opened).
  - Compared but not used as the target: the Eurostat health survey (EHIS 2019), where Greeks report their own weight: 57.6% overweight and 16.7% obese ([hlth_ehis_bm1e](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_ehis_bm1e?geo=EL&geo=AL&lang=EN)). People tend to under-report their weight, so the measured WHO figures were chosen.
- **Limits:**
  - Both countries use the same values.
  - Albanian overweight is a little low, because the BMI at age 20 comes from US CDC growth tables.
  - The standard age mix used for age-standardising is in `Synthetic Data Generation.md`.

### 3.6 Reproduction
How many children the simulated women have.

- **The problem:** Synthea's women had far too many pregnancies. In a Greek run (`-s 4040`), women aged 50 and over had had 6.9 pregnancies and about 4.7 births each. The real figure is about 1.3 children per woman (fertility rate 2023: Greece 1.26, Albania about 1.35).
  - Births are counted as pregnancies minus terminations, miscarriages and ectopic pregnancies.
- **Change:** a shared copy of the module, `config/common/modules/female_reproduction.json`, multiplies every monthly chance of getting pregnant by 0.27. Synthea sets this chance by contraception type, and all types get the same factor.
  - What happens to a pregnancy is unchanged (Synthea's `pregnancy.json`). Before the change, about 20% of pregnancies ended in a termination and 16% in a miscarriage.
- **Result:** women who have finished their childbearing years now have about 2.95 pregnancies, 0.55 terminations, 0.47 miscarriages and about 1.9 births each (Greece, `-s 4041`). The full-size check (section 5) gave 2.89 pregnancies in Greece and 2.87 in Albania.
- **Why 1.9 and not 1.3:** the women measured were born before 1977, and women of those generations had more children than women today. Their completed fertility is taken as about 1.9 to 2.0, but this figure was **not checked** against Eurostat's data by generation (table `demo_find`).
- **Limits:**
  - One factor applies at every age and in every year, so the simulation can't show fertility falling over time. Young women today are expected to have about 1.9 children instead of 1.26 (not measured).
  - The factor was fitted on Greece and is used unchanged for Albania.
- **Sources:**
  - Fertility rate 2023: World Bank through FRED ([Greece](https://fred.stlouisfed.org/series/SPDYNTFRTINGRC), [Albania](https://fred.stlouisfed.org/series/SPDYNTFRTINALB)). Eurostat (Greece) and Our World in Data (Albania) give the same values (no table or link was recorded for these two).
  - INSTAT's 1.21 for Albania in 2022, as reported by Euronews Albania (no link recorded).

## 4. Post-processing (`scripts/postprocess.py`)
Reads `output/<cc>/{csv,text}` and writes `output/<cc>/postprocessed/`; never changes the input. Each step is named (`--steps`).

| Step | What it does |
|---|---|
| `costs` | drops the cost columns (invented US prices); keeps `INCOME` |
| `race` | drops `RACE`, `ETHNICITY` and the matching text lines (placeholders: every patient is `white`, `nonhispanic`) |
| `prefix` | blanks `PREFIX` |
| `national_id` | replaces `SSN` by `NATIONAL_ID` (AMKA in Greece, Albanian NID), and drops the US-format `DRIVERS` and `PASSPORT` columns |
| `phone` | adds `PHONE` (mobile, `+30 69X ...` and `+355 6X ...`) |
| `blood_type` | adds `BLOOD_TYPE` from each country's frequencies |
| `email` | adds `EMAIL` to `patients.csv` and `providers.csv` (and an `Email:` line to the text files): the transliterated first and last name on `example.org`, a number added if two are equal |
| `provider_fields` | adds `PHONE` (mobile), `BIRTHDATE` (a doctor aged 28 to 68 on the date of the latest encounter) and `LICENSE` (6 digits) to `providers.csv` |
| `form` | adds `FORM` to `medications.csv`: the RxNorm dose form from `config/common/rxnorm_forms.csv` (empty for packs and drugs RxNorm gives no form) |
| `batch` | adds `BATCH` to `immunizations.csv`: a lot number that depends on the vaccine and the month, so people vaccinated the same month share it |
| `sdoh` | not a default; drops PRAPARE rows from a run made without the replacement module |

Values are drawn from a generator seeded on country, patient id and purpose, so a rerun gives the same values. The Albanian check letter is synthetic (the real algorithm is not public), so those IDs are not valid NIDs. The licence number and the lot number are synthetic too: no public format was found for the Greek or Albanian medical licence, and the lot format is made up.

**Fields exported by Java.** Two fields are simulated but were never written, so they come from the exporters, not from post-processing: `FATHERS_NAME` (last column of `patients.csv`, the first name of the father that the birth step already draws, and a `Father's Name:` line in the text files) and `DOSAGE` (last column of `medications.csv`, and the text in brackets after the medication in the text files). `DOSAGE` is the prescription of the module in words, for example `1 dose 3 times per day for 2 weeks`; it is empty where the module gives no prescription details (49% of the Greek medications and 54% of the Albanian ones in the 100-patient samples have one). The `COVER` column of `encounters.csv` and `covers.csv` (section 2.11) follow the same switch. They are on only when `exporter.extra_fields = true` (set in `config/common/synthea.properties`; the upstream default is false, so the standard output is unchanged). The code is `export/ExtraFields.java`. The simulation itself is unchanged: the same seed gives the same rows with the property on and off.

- **Sources:** e-mail domain [RFC 2606](https://www.rfc-editor.org/rfc/rfc2606) (`example.org` is reserved for documentation, so no address is real); Greek letters [ELOT 743](https://en.wikipedia.org/wiki/romanization_of_Greek#Modern_Greek) without the av/af/ev/ef rule (accessed 2026-12-08); dose forms [RxNav REST `related.json?tty=DF`](https://rxnav.nlm.nih.gov/REST/rxcui/308192/related.json?tty=DF) for the 477 RxNorm codes of the module folders, built by `scripts/rxnorm_forms.py` (accessed 2026-12-08); AMKA, [python-stdnum `gr/amka.py`](https://raw.githubusercontent.com/arthurdejong/python-stdnum/master/stdnum/gr/amka.py) (11 digits, DDMMYY, serial, gender digit, Luhn); Albanian NID, [python-stdnum `al/nipt.py`](https://raw.githubusercontent.com/arthurdejong/python-stdnum/master/stdnum/al/nipt.py), the [OECD TIN profile](https://www.oecd.org/tax/automatic-exchange/crs-implementation-and-assistance/tax-identification-numbers/Albania-TIN.pdf) (search text only) and a [secondary data file](https://github.com/SixArm/data-for-business/blob/main/national-person-identifiers.tsv); blood types [Wikipedia](https://en.wikipedia.org/wiki/Blood_type_distribution_by_country) (Greece O+ 37.8, A+ 32.2, B+ 11.0, AB+ 4.0, O- 6.6, A- 5.7, B- 2.0, AB- 0.7; Albania 34.1, 31.2, 14.5, 5.2, 6.0, 5.5, 2.6, 0.9; the table is marked disputed); phones [Greece](https://en.wikipedia.org/wiki/Telephone_numbers_in_Greece), [Albania](https://en.wikipedia.org/wiki/Telephone_numbers_in_Albania).
- **Decided not to do:** ICD-10 and ATC code mapping (dropped on request: records keep Synthea's codes and English descriptions; an ATC map is feasible from RxNorm, which carries ATC for 459 of the 482 drugs Synthea emits (checked through the RxNav REST service), but there is no free official SNOMED to ICD-10 map); lab unit conversion (no source shows Greek or Albanian labs report SI units, so mg/dL and percent stay, consistent with the exported LOINC codes). The FHIR output was left unlocalized.
- **Sources of the lab-unit decision** (accessed 2026-11-25): Wikipedia [Blood sugar level](https://en.wikipedia.org/wiki/Blood_sugar_level) and [Reference ranges for blood tests](https://en.wikipedia.org/wiki/Reference_ranges_for_blood_tests) (neither names Greece or Albania); a Greek university course document with fasting glucose 70 to 110 mg/dL ([eclass.hmu.gr](https://eclass.hmu.gr/modules/document/file.php/NDS252/)); Albanian private labs with cholesterol in mg/dL ([sigal.com.al](https://sigal.com.al/shendet/checkup/paketa1.html)) and triglycerides in both units ([dpa.gov.al](https://dpa.gov.al/wp-content/uploads/2023/11/salus-total.pdf)). If reopened, the molar-form LOINC codes can be looked up in the [NLM Clinical Tables LOINC service](https://clinicaltables.nlm.nih.gov/api/loinc_items/v3/search) (for example 14749-6, `Glucose [Moles/volume]`).

## 5. Validation
- **Tests:** 93 script tests (`python3 -m unittest discover scripts/tests`: post-processing, replacement modules against upstream, death-risk script, biometrics override, run wrapper); `scripts/validate_geography.py`; Java unit tests for covers, the location offset, the extra export fields, names, demographics, immunization files, COVID configuration, encounter settings, biometrics, lifecycle (deaths, smoking, weight gain) and cardiovascular factors; `./gradlew test checkstyleMain checkstyleTest` built successfully at the acceptance run (Java has changed since only by Javadoc fixes in the COVID classes (`C19Vaccine.selectShot` restored, a duplicate on `C19Vaccine.initialize` merged, the age range `contains` in `C19VaccineAgeDistributions` restored), after which `checkstyleMain` was rerun; checkstyle reports three warnings, all upstream: `App.java` line length and two in `CCDAExporterTest.java`).
- **Acceptance run** (configuration before the fertility change, `-s 2026 -cs 5 -r 20261120`, living patients): Greece 6,328 patients and Albania 11,413, then post-processing. Greek names in Greek script and Albanian names in Latin; no US place strings; one payer (`NO_INSURANCE`); no dental, social-risk, homelessness or veteran findings; encounters per patient 152 (GR) and 161 (AL), measured before pregnancies were cut by more than half; vaccines follow each country's schedule. The run found the US-format driver's licence and passport columns (now dropped), the reproduction rate (section 3.6) and a suspicious Albanian age mix (checked, correct: section 2.2), and confirmed the known US care patterns and cancer gaps.
- **Full-size check of the final configuration** (`-s 2026 -cs 5 -r 20261120`, Greece 6,328 and Albania 11,413 living patients, run on 2026-12-07 after the lung cancer and leukaemia changes and the last death-risk files). Measured against the targets, Greece ; Albania:

| Measure | Result | Target | Decision |
|---|---|---|---|
| Current smokers 15+, men / women | 27.4 / 22.1% ; 36.3 / 6.0% | 28.9 / 22.2% ; 36.7 / 6.1% | fitted (section 3.4) |
| Heart attack, ischemic heart disease (15+) | 3.6%, 3.4% ; 3.5%, 3.6% | Greece 3.0%, 2.9% (EHIS); none for Albania | accepted: about half a point above a self-reported benchmark flagged low reliability |
| Type 2 diabetes, age-standardised 20+ | 6.9% ; 10.3% | 7.2% ; 10.8% (WHO) | accepted: both within half a point |
| BMI 25+ / 30+, age-standardised 20+ | 60.2 / 24.1% ; 59.7 / 23.5% | 61.2 / 27.4% ; 62.2 / 24.1% (WHO) | accepted: Greek obesity about 3 points low, but the same settings swing 2 to 3 points between runs and the self-reported figure is 16.7% |
| Hypertension, age-standardised 30 to 79 | 30.6% ; 40.8% | 31.3% ; 41.8% (WHO) | fitted |
| COPD (15+) | 1.8% ; 1.8% | 1.9% (EHIS, Greece) | fitted |
| Osteoarthritis (15+) | 4.6% ; 5.2% | 5.4% (EHIS, Greece) | fitted; Greece 0.8 points low in this run (6.0% when fitted) |
| Active depression (15+) | 4.2% ; 4.3% | 3.8% (EHIS, Greece) | fitted; about half a point high in this run (3.9% in the earlier full-size run) |
| Pregnancies per woman 50 and over | 2.89 ; 2.87 | 2.95 at the fit, about 1.9 births (cohort figure unverified) | fitted (section 3.6) |
| COVID first-dose uptake by age band | within 2 points, except Greece 18 to 24 (2.8 low) ; within 2.2 points | configured uptake | as configured |

Also checked: every settlement, state, county and postal code; sex and age shares within one point; names and addresses in the local script and form; only `NO_INSURANCE`; only the listed providers; none of the removed US conditions; all scheduled vaccines given; encounters per patient 140 (Greece) and 148 (Albania). Some meningococcal and shingles doses come before the schedule's start year: they and the other vaccines outside the schedules (pneumococcal, tetanus booster) are given by Synthea's HIV care module to people with HIV, not by the schedule. Deaths and cancers cannot be checked in this run, because it exports living patients only: deaths see section 3.3, cancers section 3.4.
- **Earlier full-size check** (2026-12-03, before the smoking refit, the lung cancer and leukaemia changes and the last death-risk files): smokers Greek men 33.0%, women 27.9%, Albanian 41.5% and 8.2%; COPD 2.1% and 1.8%, osteoarthritis 5.3% and 5.0%, depression 3.9% in both; diabetes 6.5% and 9.8%; hypertension 31.6% and 41.4%; BMI 25+/30+ 58.3/23.3% and 59.6/24.7%; 2.93 and 2.90 pregnancies. The differences from the check above are mainly the smoking refit and the usual variation between runs.
- **Benchmark review before calibration** (accessed 2026-11-26): Eurostat [tps00205](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/tps00205?geo=EL&geo=AL&lang=EN) (life expectancy 2024: Greece 81.9, Albania 80.4; the death calibration uses WHO LIFE_0000000035 for 2023, Albania 79.25), [hlth_ehis_sk1e](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_ehis_sk1e?geo=EL&lang=EN), [hlth_ehis_bm1e](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_ehis_bm1e?geo=EL&geo=AL&lang=EN) and [hlth_cd_aro](https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/hlth_cd_aro?geo=EL&sex=T&age=TOTAL&unit=NR&resid=TOT_IN&time=2022&lang=EN); WHO GHO WHOSIS_000001 (life expectancy), NCD_BMI_30A, NCD_BMI_25A, NCD_HYP_PREVALENCE_A and NCD_DIABETES_PREVALENCE_AGESTD ([ghoapi.azureedge.net/api](https://ghoapi.azureedge.net/api/)). The review also compared each finding with a Massachusetts run with the upstream defaults.

## 6. Corrections made along the way
- **Dental module emptied by mistake.** Emptying it left `dental_referral` set forever, so kidney and bone-marrow transplants, aortic valve surgery and jaw treatment never finished (kidney transplants 0 against 184 in a 4,000-patient run). Fixed by a clearing module; a test now guards the set of modules that wait for it.
- **Cancer comparison.** Cancers were first compared with crude national rates (lung looked 0.4 times its target), then by weighting the simulated rates to the settlement age mix against the national rate for the whole population, which made the simulation look sicker than it was (lung looked about right). The final comparison applies the national rates of each 5-year age group to the same simulated people (section 3.4): lung cancer was in fact half the target in Greece and about two thirds in Albania, and was fitted.
- **Leukaemia.** A first Albanian fit scaled the old leukaemia chance by 0.42, which matched the total but kept every adult case at 65 to 70. It was replaced by an age-by-age fit for both countries (section 3.4).
- **Mean age at death.** The first comparison of deaths by mean age was biased low and was withdrawn; deaths are compared by age-specific rates.
- **Ignored property.** Two death-risk reruns gave unchanged numbers because the natural-deaths flag came after `-d`; the wrapper now fixes the order.
- **Heart failure.** In the kidney piece it was checked and left unchanged because no 5-year target existed; it was recalibrated later to the registry's in-hospital and 1-year figures.
- **Weight.** A Java option for a skewed weight gain was tried and dropped; the causes were the US weight management program and weight loss starting at 60.
- **Diabetes.** A common copy fitted to the crude EHIS figure (0.175) gave age-standardised 5.2% (Greece) and 4.5% (Albania), below WHO's 7.2% and 10.8%; it was removed (Greece upstream, Albania its own copy).
- **Depression.** First left missing by decision, then added back at the user's request.
- **Checkstyle.** Earlier edits displaced the Javadoc of `C19Vaccine.selectShot` (it ended up as a second Javadoc on `initialize`) and dropped the one of the age range `contains` in `C19VaccineAgeDistributions`; both were restored and the duplicate merged.
- **Lab units.** The plan assumed Greek and Albanian labs use SI units; no source supported it.
- **Provider and spec details.** The Igoumenitsa ΤΕΠ was removed; the spec's education tables (Α03, Tab 1.15) were replaced by the ones actually used (Β02, Tab 2.10); the provider search distance is in degrees, not km; `DRIVERS` and `PASSPORT` were first kept and then dropped.

## 7. Known limitations
- Care patterns and drug choices follow US guidelines (hypertension, diabetes and insulin lead the prescriptions); encounter rates were never compared with Greek or Albanian utilisation.
- Cancer: bladder, stomach, uterus and kidney cancer are not modelled, and prostate cancer exists upstream only as a veteran model (absent here). Breast and colorectal cancer kill fewer people than they should (section 3.4).
- Greeks aged 35 to 44 die about 1.7 times as often as WHO says (earlier checks: 1.1 to 2.2 at 35 to 54, depending on the seed; mainly heart failure); the death-risk files only add deaths.
- Fertility is fitted to older cohorts; the period rate of young women is expected to stay near 1.9 against 1.26 (not measured); the cohort figure is unverified.
- Depression has no remission model of its own (the upstream veteran model).
- The same values are used for both countries for the heart disease factors, osteoarthritis and depression (no Albanian figure was found), for the death-related module fixes (COPD, the lung cancer onset ages, kidney disease, heart failure, epilepsy, gunshots), fitted to Greek cause-of-death and registry figures and applied to Albania unchanged, and for weight and fertility (Albanian figures exist: weight leaves Albanian BMI 25+ below target, and Albanian pregnancies were measured, 2.87 per woman 50 and over, but not births). The lung cancer risks and leukaemia are fitted per country.
- Race and ethnicity are placeholders; `INCOME` and the income thresholds use national Eurostat distributions.
- Vaccines: no end date for a schedule entry; risk-group vaccines and priority groups are not modelled.
- Names: low surname variety, mixed Albanian religious names, street names are surnames.
- Synthea never loads dialysis providers. Costs and FHIR are out of scope.
- Urinary tract infection visits keep Synthea's US shares for the uninsured: 35% emergency, 65% ambulatory.
- Several benchmarks are weak: the Eurostat EHIS figures are self-reported and flagged "low reliability", and several registry and guideline figures were read only from search summaries (marked in the sources above). GLOBOCAN has no Albanian death data (its Albanian cancer death rates are modelled from neighbouring countries), and its figures by age group were read from the data service behind the Cancer Today page, which is not documented for public use.
