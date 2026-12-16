"""Guards the replacement modules of config/common/modules (loaded with -d).

Each replaces the built-in module with the same path and name by an empty module. If upstream
renames or moves a module, or an empty module gets content, these tests fail.
Run: python3 -m unittest discover scripts/tests
"""
import json
import os
import unittest

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
REPLACEMENTS = os.path.join(ROOT, "config", "common", "modules")
ALBANIA = os.path.join(ROOT, "config", "al", "modules")
GREECE = os.path.join(ROOT, "config", "gr", "modules")
BUILT_IN = os.path.join(ROOT, "src", "main", "resources", "modules")
EMPTY = ["encounter/hark_screening.json", "encounter/sdoh_hrsn.json", "homelessness.json",
         "veteran.json", "med_rec.json", "encounter/substance_use_screening.json",
         "encounter/anxiety_screening.json", "encounter/depression_screening.json"]
OPIOID_ADDICTION = "opioid_addiction.json"
OPIOID_CHRONIC = "prescribing_opioids_for_chronic_pain_and_treatment_of_oud.json"
DIABETES = "metabolic_syndrome_disease.json"
HYPERTENSION = "hypertension.json"
COLORECTAL = "colorectal_cancer.json"
BREAST = "breast_cancer.json"
LUNG_RISK = "lung_cancer/lung_cancer_probabilities.json"
LEUKAEMIA = "trigger_bone_marrow_transplant.json"
AML = "acute_myeloid_leukemia.json"
OSTEOARTHRITIS = "osteoarthritis.json"
RETINOPATHY = "metabolic_syndrome/diabetic_retinopathy_progression.json"
DIABETES_CARE = "metabolic_syndrome_care.json"
EPILEPSY = "epilepsy.json"
INJURIES = "injuries.json"
COPD = "copd.json"
LUNG_CANCER = "lung_cancer.json"
KIDNEY = "chronic_kidney_disease.json"
DIALYSIS = "dialysis.json"
HEART_FAILURE = "congestive_heart_failure.json"
DENTAL = "dental_and_oral_examination.json"
WELLNESS = "wellness_encounters.json"
DEPRESSION = "veteran_mdd.json"
REPRODUCTION = "female_reproduction.json"
PREGNANCY = "pregnancy.json"
EXPECTED = EMPTY + [DIABETES, RETINOPATHY, DIABETES_CARE, OPIOID_ADDICTION, OPIOID_CHRONIC, OSTEOARTHRITIS, EPILEPSY,
                    INJURIES, COPD, LUNG_CANCER, KIDNEY, DIALYSIS,
                    HEART_FAILURE, DENTAL, WELLNESS, DEPRESSION,
                    REPRODUCTION, PREGNANCY]
# states of the chronic pain module that start an opioid prescription or an aberrant urine test
OPIOID_ENTRIES = {"Enter_IR/SA_Opioid_Directed_Use_1", "Enter_IR/SA_Opioid_Directed_Use_2",
                  "Enter_ER/LA_Opioid_Directed_Use", "Urine_Drug_Testing_Aberrant_Positive_1",
                  "Urine_Drug_Testing_Aberrant_Positive_2"}


def transitions(node):
    """All target state names in a module state or any part of it."""
    found = []
    if isinstance(node, dict):
        for key, value in node.items():
            if key in ("transition", "direct_transition") and isinstance(value, str):
                found.append(value)
            else:
                found += transitions(value)
    elif isinstance(node, list):
        for value in node:
            found += transitions(value)
    return found


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def without(module, *keys):
    """The module with the given state names and the remarks left out, to compare the rest."""
    copy = json.loads(json.dumps(module))
    copy.pop("remarks", None)
    for key in keys:
        copy["states"].pop(key)
    return copy


# the step of each progression loop and the states a stay at the same stage leaves out
STEPS = {DIABETES: "Neuropathy_Progression", KIDNEY: "Nephropathy_Progression",
         RETINOPATHY: "Retinopathy_Progression"}


def with_ranges(module, original, step=None):
    """The module with each fixed Symptom value turned back into the upstream range, and the
    transitions of the progression step (if given) as upstream has them."""
    copy = json.loads(json.dumps(module))
    for name, state in copy["states"].items():
        if state["type"] == "Symptom":
            state.pop("exact")
            state["range"] = original["states"][name]["range"]
    if step:
        copy["states"][step] = original["states"][step]
        copy["states"].pop("unused", None)
        if "Countdown to Diabetes" in copy["states"]:
            copy["states"]["Countdown to Diabetes"] = original["states"]["Countdown to Diabetes"]
    return copy


def distributions(state):
    """Every {distribution, transition} entry of a state, whatever kind of transition it has."""
    found = []
    if isinstance(state, dict):
        if "transition" in state and "distribution" in state:
            found.append(state)
        for value in state.values():
            found += distributions(value)
    elif isinstance(state, list):
        for value in state:
            found += distributions(value)
    return found


def successors(node):
    """Target state names of a state that can be taken (a distribution of 0 never is)."""
    found = []
    if isinstance(node, dict):
        for key, value in node.items():
            if key in ("transition", "direct_transition") and isinstance(value, str):
                if node.get("distribution", 1) != 0:
                    found.append(value)
            else:
                found += successors(value)
    elif isinstance(node, list):
        for value in node:
            found += successors(value)
    return found


def reachable(module):
    seen, todo = set(), ["Initial"]
    while todo:
        name = todo.pop()
        if name in seen or name not in module["states"]:
            continue
        seen.add(name)
        todo += successors(module["states"][name])
    return seen


def white_branch(module):
    state = module["states"]["Non_Veteran_Diabetes_Prevalence"]
    return [c for c in state["complex_transition"]
            if c.get("condition", {}).get("race") == "White"][0]["distributions"]


class ReplacementModulesTest(unittest.TestCase):
    def test_the_expected_modules_are_there_and_no_others(self):
        found = []
        for root, _, files in os.walk(REPLACEMENTS):
            for name in files:
                if name.endswith(".json"):
                    found.append(os.path.relpath(os.path.join(root, name), REPLACEMENTS))
        self.assertEqual(sorted(EXPECTED), sorted(found))

    def test_each_replaces_a_built_in_module_with_the_same_name(self):
        for relative in EXPECTED:
            replacement = load(os.path.join(REPLACEMENTS, relative))
            original_path = os.path.join(BUILT_IN, relative)
            self.assertTrue(os.path.exists(original_path), relative + " no longer exists upstream")
            self.assertEqual(load(original_path)["name"], replacement["name"], relative)

    def test_each_is_empty_and_says_why(self):
        for relative in EMPTY:
            module = load(os.path.join(REPLACEMENTS, relative))
            self.assertEqual({"Initial", "Terminal"}, set(module["states"]), relative)
            self.assertEqual("Initial", module["states"]["Initial"]["type"], relative)
            self.assertEqual("Terminal", module["states"]["Initial"]["direct_transition"],
                             relative)
            self.assertTrue(module.get("remarks"), relative + " must give its reason")

    def test_the_opioid_addiction_copy_only_ends_and_clears_the_prescription(self):
        module = load(os.path.join(REPLACEMENTS, OPIOID_ADDICTION))
        types = {state["type"] for state in module["states"].values()}
        self.assertEqual({"Initial", "Delay", "MedicationEnd", "SetAttribute"}, types)
        end = [s for s in module["states"].values() if s["type"] == "MedicationEnd"]
        self.assertEqual(["opioid_prescription"], [s["referenced_by_attribute"] for s in end])
        names = " ".join(module["states"]).lower()
        for word in ("misuse", "addiction", "overdose", "detox"):
            self.assertNotIn(word, names)
        self.assertTrue(module.get("remarks"))

    def test_the_chronic_pain_copy_keeps_every_state_and_never_starts_an_opioid(self):
        original = load(os.path.join(BUILT_IN, OPIOID_CHRONIC))
        copy = load(os.path.join(REPLACEMENTS, OPIOID_CHRONIC))
        self.assertEqual(sorted(original["states"]), sorted(copy["states"]))
        self.assertEqual(original["name"], copy["name"])
        targets = set()
        for state in copy["states"].values():
            targets |= set(transitions(state))
        self.assertEqual(set(), targets & OPIOID_ENTRIES)
        # the original does reach them, so the test would notice a change of the upstream module
        original_targets = set()
        for state in original["states"].values():
            original_targets |= set(transitions(state))
        self.assertEqual(OPIOID_ENTRIES, original_targets & OPIOID_ENTRIES)
        self.assertTrue(copy.get("remarks"))

    def test_the_non_opioid_prescriptions_of_chronic_pain_have_a_reason(self):
        original = load(os.path.join(BUILT_IN, OPIOID_CHRONIC))["states"]
        copy = load(os.path.join(REPLACEMENTS, OPIOID_CHRONIC))["states"]
        names = ["Rx_Ibuprofen_1", "Rx_Acetaminophen_1", "Rx_Ibuprofen_2", "Rx_Acetaminophen_2"]
        for name in names:
            self.assertNotIn("reason", original[name])
            self.assertEqual("Chronic_Pain_Reason", copy[name]["reason"])
            self.assertEqual("ConditionOnset", copy["Chronic_Pain_Reason"]["type"])
            without_reason = {k: v for k, v in copy[name].items() if k != "reason"}
            self.assertEqual(original[name], without_reason)

    def test_the_pregnancy_copy_only_adds_vitals_to_the_visits(self):
        original = load(os.path.join(BUILT_IN, PREGNANCY))
        copy = load(os.path.join(REPLACEMENTS, PREGNANCY))
        added = sorted(set(copy["states"]) - set(original["states"]))
        self.assertEqual(13, len(added))
        keys = ("direct_transition", "distributed_transition", "conditional_transition",
                "complex_transition", "lookup_table_transition")
        restored = json.loads(json.dumps(copy))
        for name in added:
            vitals = restored["states"].pop(name)
            self.assertEqual("CallSubmodule", vitals["type"])
            self.assertEqual("encounter/vitals", vitals["submodule"])
            visit = restored["states"][name[:-len("_Vitals")]]
            self.assertEqual("Encounter", visit["type"])
            self.assertEqual(name, visit.pop("direct_transition"))
            for key in keys:
                if key in vitals:
                    visit[key] = vitals[key]
        self.assertEqual(without(original), without(restored))
        self.assertTrue(copy.get("remarks"))

    def test_the_symptoms_of_the_progression_loops_have_a_fixed_value(self):
        # a Symptom state that is drawn again at every pass changes the symptom total and
        # EncounterModule sends the person to a visit each time
        for folder, name in ((REPLACEMENTS, DIABETES), (ALBANIA, DIABETES), (REPLACEMENTS, KIDNEY),
                             (REPLACEMENTS, RETINOPATHY)):
            original = load(os.path.join(BUILT_IN, name))
            copy = load(os.path.join(folder, name))
            symptoms = [k for k, s in original["states"].items() if s["type"] == "Symptom"]
            self.assertTrue(symptoms)
            for key in symptoms:
                state = copy["states"][key]
                self.assertNotIn("range", state, key)
                self.assertNotIn("distribution", state, key)
                self.assertGreater(state["exact"]["quantity"], 0)
                self.assertLessEqual(state["exact"]["quantity"], 100)
            for state in original["states"].values():
                if state["type"] == "Symptom":
                    self.assertTrue("range" in state or "distribution" in state)

    def test_a_stay_at_the_same_stage_does_not_set_the_stage_and_its_symptoms_again(self):
        # upstream goes through the states that set the stage and its symptoms every month, so
        # the symptoms are new each time and the person goes to a visit each time
        for folder, name in ((REPLACEMENTS, DIABETES), (ALBANIA, DIABETES), (REPLACEMENTS, KIDNEY),
                             (REPLACEMENTS, RETINOPATHY)):
            original = load(os.path.join(BUILT_IN, name))["states"][STEPS[name]]
            copy = load(os.path.join(folder, name))["states"][STEPS[name]]
            moved = 0
            for old, new in zip(original["complex_transition"], copy["complex_transition"]):
                self.assertEqual(old.get("condition"), new.get("condition"))
                old_t = [d["transition"] for d in old.get("distributions", [])] or [old["transition"]]
                new_t = [d["transition"] for d in new.get("distributions", [])] or [new["transition"]]
                self.assertEqual(len(old_t), len(new_t))
                for before, after in zip(old_t, new_t):
                    if before != after:
                        moved += 1
                        self.assertTrue(before.startswith("Set_"), before)
                        self.assertFalse(after.startswith("Set_"), after)
            self.assertEqual(4 if name != DIABETES else 3, moved, name)

    def test_the_diabetes_care_copy_only_ends_prediabetes_at_the_diagnosis(self):
        original = load(os.path.join(BUILT_IN, DIABETES_CARE))
        copy = load(os.path.join(REPLACEMENTS, DIABETES_CARE))
        added = sorted(set(copy["states"]) - set(original["states"]))
        self.assertEqual(["End_Prediabetes"], added)
        end = copy["states"]["End_Prediabetes"]
        self.assertEqual("ConditionEnd", end["type"])
        self.assertEqual("Diagnose_Prediabetes", end["condition_onset"])
        restored = json.loads(json.dumps(copy))
        restored["states"].pop("End_Prediabetes")
        self.assertEqual("End_Prediabetes", restored["states"]["Diagnose_Diabetes"]["direct_transition"])
        restored["states"]["Diagnose_Diabetes"]["direct_transition"] = end["direct_transition"]
        self.assertEqual(without(original), without(restored))
        self.assertTrue(copy.get("remarks"))

    def test_prediabetes_is_fitted_and_starts_shortly_before_diabetes(self):
        # the shares leave the diabetes share as upstream, 0.095 get prediabetes alone
        for folder in (REPLACEMENTS, ALBANIA):
            copy = load(os.path.join(folder, DIABETES))["states"]
            for row in copy["Non_Veteran_Diabetes_Prevalence"]["complex_transition"]:
                shares = {d["transition"]: d["distribution"] for d in row["distributions"]}
                self.assertEqual(0.095, shares["Eventual_Prediabetes"])
                self.assertAlmostEqual(1.0, sum(shares.values()), places=6)
            countdown = copy["Countdown to Diabetes"]
            self.assertNotIn("distributed_transition", countdown)
            first = countdown["conditional_transition"][0]
            self.assertEqual("Onset_Prediabetes_2", first["transition"])
            self.assertEqual(7, first["condition"]["value"])

    def test_the_albanian_diabetes_copy_only_changes_the_white_branch_shares(self):
        original = load(os.path.join(BUILT_IN, DIABETES))
        copy = with_ranges(load(os.path.join(ALBANIA, DIABETES)), original, STEPS[DIABETES])
        # the rest of the module is the upstream one; the shares are compared in other tests
        for module in (original, copy):
            for row in module["states"]["Non_Veteran_Diabetes_Prevalence"]["complex_transition"]:
                row["distributions"].clear()
        self.assertEqual(without(original), without(copy))
        self.assertTrue(copy.get("remarks"))
        # upstream still has the shares we replaced, so a change there is noticed
        upstream = {d["transition"]: d["distribution"]
                    for d in white_branch(load(os.path.join(BUILT_IN, DIABETES)))}
        self.assertEqual({"Eventual_Diabetes": 0.25, "Eventual_Prediabetes": 0.45,
                          "No_Diabetes": 0.3}, upstream)

    def test_the_albanian_diabetes_shares_sum_to_one_with_the_fitted_prediabetes(self):
        shares = {d["transition"]: d["distribution"]
                  for d in white_branch(load(os.path.join(ALBANIA, DIABETES)))}
        self.assertEqual(0.095, shares["Eventual_Prediabetes"])
        self.assertGreater(shares["Eventual_Diabetes"], 0.25)
        self.assertAlmostEqual(1.0, sum(shares.values()), places=6)

    def test_the_country_folders_hold_only_the_known_copies(self):
        def files(folder):
            return sorted(os.path.relpath(os.path.join(d, f), folder)
                          for d, _, names in os.walk(folder) for f in names)
        self.assertEqual(sorted([HYPERTENSION, DIABETES, COLORECTAL, BREAST, LUNG_RISK,
                                LEUKAEMIA, AML]),
                         files(ALBANIA))
        self.assertEqual(sorted([COLORECTAL, LUNG_RISK, LEUKAEMIA, AML]), files(GREECE))

    def test_the_leukaemia_copies_spread_the_onset_over_all_ages(self):
        def shares(transitions):
            return {d["transition"]: d["distribution"] for d in transitions}
        trigger_up = load(os.path.join(BUILT_IN, LEUKAEMIA))
        aml_up = load(os.path.join(BUILT_IN, AML))
        # upstream still has the values we replaced, so a change there is noticed
        self.assertEqual({"Leukemia": 0.016, "Terminal": 0.984},
                         shares(trigger_up["states"]["Check Leukemia"]["distributed_transition"]))
        self.assertEqual({"low": 65, "high": 70},
                         trigger_up["states"]["Delay"]["distribution"]["parameters"])
        self.assertEqual("Delay", trigger_up["states"]["Initial"]["direct_transition"])
        self.assertEqual([0.002, 0.003], [shares(b["distributions"])["Cancerous"]
                                          for b in aml_up["states"]["Initial"]["complex_transition"]])
        for folder in (GREECE, ALBANIA):
            trigger = load(os.path.join(folder, LEUKAEMIA))
            states = trigger["states"]
            self.assertTrue(trigger.get("remarks"))
            added = [k for k in states if k not in trigger_up["states"]]
            ages = [k for k in added if k.startswith("Leukemia_Ages_")]
            self.assertEqual(sorted(["Leukemia_Chance", "Leukemia_Age_Choice"] + ages), sorted(added))
            # only Initial and the myeloma check change among the upstream states
            self.assertEqual(without(trigger_up, "Initial", "Check Multiple Myeloma"),
                             without(trigger, "Initial", "Check Multiple Myeloma", *added))
            self.assertEqual("Leukemia_Chance", states["Initial"]["direct_transition"])
            chance = shares(states["Leukemia_Chance"]["distributed_transition"])
            self.assertTrue(0 < chance["Leukemia_Age_Choice"] < 0.05)
            self.assertAlmostEqual(1.0, sum(chance.values()), places=9)
            # the old leukaemia draw at 65 to 70 is off: the myeloma check no longer leads to it
            myeloma = shares(states["Check Multiple Myeloma"]["distributed_transition"])
            self.assertEqual({"Multiple Myeloma": 0.0076, "Terminal": 0.9924}, myeloma)
            self.assertNotIn("Check Leukemia", json.dumps({k: v for k, v in states.items()
                                                           if k != "Check Leukemia"}))
            # the age bands cover 20 to 95 without gaps, and the weights sum to 1
            weights = shares(states["Leukemia_Age_Choice"]["distributed_transition"])
            self.assertEqual(sorted(ages), sorted(weights))
            self.assertAlmostEqual(1.0, sum(weights.values()), places=6)
            ranges = sorted((states[k]["range"]["low"], states[k]["range"]["high"]) for k in ages)
            self.assertEqual(20, ranges[0][0])
            self.assertEqual(95, ranges[-1][1])
            for (_, high), (low, _) in zip(ranges, ranges[1:]):
                self.assertEqual(high, low)
            for k in ages:
                self.assertEqual("Leukemia", states[k]["direct_transition"])

            aml = load(os.path.join(folder, AML))
            self.assertTrue(aml.get("remarks"))
            self.assertEqual(without(aml_up, "Initial", "Cancerous"),
                             without(aml, "Initial", "Cancerous"))
            factors = []
            for branch_up, branch in zip(aml_up["states"]["Initial"]["complex_transition"],
                                         aml["states"]["Initial"]["complex_transition"]):
                self.assertEqual(branch_up["condition"], branch["condition"])
                old, new = shares(branch_up["distributions"]), shares(branch["distributions"])
                factors.append(new["Cancerous"] / old["Cancerous"])
                self.assertAlmostEqual(1.0, sum(new.values()), places=9)
            self.assertAlmostEqual(factors[0], factors[1], places=3)  # the same girl to boy ratio
            self.assertTrue(0 < factors[0] < 1)
            onset = shares(aml["states"]["Cancerous"]["distributed_transition"])
            self.assertEqual(sorted(shares(aml_up["states"]["Cancerous"]["distributed_transition"])),
                             sorted(onset))
            self.assertAlmostEqual(1.0, sum(onset.values()), places=6)
            self.assertEqual(0.0, onset["Delay_20"])  # adults come from the trigger copy
            self.assertEqual(0.0, onset["Delay_21"])

    def test_the_lung_cancer_risk_copies_only_scale_the_probabilities(self):
        original = load(os.path.join(BUILT_IN, LUNG_RISK))
        upstream = {k: v["value"] for k, v in original["states"].items() if "value" in v}
        # upstream still has the values we scaled, so a change there is noticed
        self.assertEqual({"Male_Smoker": 0.244, "Male_Quit": 0.055, "Male_Nonsmoker": 0.002,
                          "Female_Smoker": 0.185, "Female_Quit": 0.026,
                          "Female_Nonsmoker": 0.004}, upstream)
        for folder in (GREECE, ALBANIA):
            copy = load(os.path.join(folder, LUNG_RISK))
            self.assertTrue(copy.get("remarks"))
            self.assertEqual(without(original, *upstream), without(copy, *upstream))
            values = {k: copy["states"][k]["value"] for k in upstream}
            factors = [values[k] / upstream[k] for k in upstream]
            # one factor for every probability (the small ones are rounded to 4 decimals)
            self.assertLess(max(factors) / min(factors), 1.03)
            self.assertGreater(min(factors), 1.0)
            self.assertTrue(all(0 < v < 1 for v in values.values()))
            for k in upstream:
                rest = dict(copy["states"][k]); rest.pop("value")
                kept = dict(original["states"][k]); kept.pop("value")
                self.assertEqual(kept, rest)

    def test_the_albanian_hypertension_copy_only_changes_the_white_base_probabilities(self):
        original = load(os.path.join(BUILT_IN, HYPERTENSION))
        copy = load(os.path.join(ALBANIA, HYPERTENSION))
        self.assertEqual(without(original, "White Male", "White Female"),
                         without(copy, "White Male", "White Female"))
        self.assertTrue(copy.get("remarks"))
        # upstream still has the values we replaced, so a change there is noticed
        self.assertEqual((0.51, 0.397), (original["states"]["White Male"]["value"],
                                         original["states"]["White Female"]["value"]))
        for state in ("White Male", "White Female"):
            self.assertGreater(copy["states"][state]["value"], original["states"][state]["value"])
            self.assertLessEqual(copy["states"][state]["value"], 1.0)

    def test_the_colorectal_copies_only_lower_the_screening_share(self):
        original = load(os.path.join(BUILT_IN, COLORECTAL))
        screening = "Routine_Colonoscopy_Guard"
        self.assertEqual(0.7, [d["distribution"] for t in
                               original["states"]["Delay_For_Smoking_History"]["complex_transition"]
                               for d in t["distributions"] if d["transition"] == screening][0])
        for folder in (GREECE, ALBANIA):
            copy = load(os.path.join(folder, COLORECTAL))
            self.assertEqual(without(original, "Delay_For_Smoking_History"),
                             without(copy, "Delay_For_Smoking_History"))
            self.assertTrue(copy.get("remarks"))
            for t in copy["states"]["Delay_For_Smoking_History"]["complex_transition"]:
                shares = {d["transition"]: d["distribution"] for d in t["distributions"]}
                self.assertLess(shares[screening], 0.7)
                self.assertAlmostEqual(1.0, sum(shares.values()), places=6)
                self.assertIn(shares["Delay_Until_Symptoms_Start"], (0.01, 0.015))

    def test_the_albanian_breast_copy_only_lowers_the_white_chance(self):
        original = load(os.path.join(BUILT_IN, BREAST))
        copy = load(os.path.join(ALBANIA, BREAST))
        self.assertEqual(without(original, "Female"), without(copy, "Female"))
        self.assertTrue(copy.get("remarks"))
        def white(module):
            return [t for t in module["states"]["Female"]["complex_transition"]
                    if t.get("condition", {}).get("race") == "White"][0]["distributions"]
        self.assertEqual(0.13, [d["distribution"] for d in white(original)
                                if d["transition"] == "Pre_breastCancer"][0])
        shares = {d["transition"]: d["distribution"] for d in white(copy)}
        self.assertLess(shares["Pre_breastCancer"], 0.13)
        self.assertAlmostEqual(1.0, sum(shares.values()), places=6)

    def test_the_depression_copy_only_adds_a_branch_for_non_veterans(self):
        original = load(os.path.join(BUILT_IN, DEPRESSION))
        copy = load(os.path.join(REPLACEMENTS, DEPRESSION))
        added = {"NV_Female", "NV_Male", "NV_Onset_Delay"}
        self.assertEqual(added, set(copy["states"]) - set(original["states"]))
        self.assertEqual(without(original, "Non_Veteran"),
                         without(copy, "Non_Veteran", *added))
        self.assertTrue(copy.get("remarks"))
        # upstream still sends non-veterans nowhere, so a change there is noticed
        self.assertEqual("Terminal", original["states"]["Non_Veteran"]["direct_transition"])
        shares = {}
        for state in ("NV_Female", "NV_Male"):
            parts = {d["transition"]: d["distribution"]
                     for d in copy["states"][state]["distributed_transition"]}
            self.assertAlmostEqual(1.0, sum(parts.values()), places=6)
            shares[state] = parts["NV_Onset_Delay"]
        self.assertGreater(shares["NV_Female"], shares["NV_Male"])
        self.assertIn("MDD Episode", reachable(copy))

    def test_the_reproduction_copy_only_scales_the_monthly_pregnancy_chances(self):
        original = load(os.path.join(BUILT_IN, REPRODUCTION))
        copy = load(os.path.join(REPLACEMENTS, REPRODUCTION))
        self.assertEqual(without(original, "Contraceptive_Incidence"),
                         without(copy, "Contraceptive_Incidence"))
        self.assertTrue(copy.get("remarks"))
        before = original["states"]["Contraceptive_Incidence"]["complex_transition"]
        after = copy["states"]["Contraceptive_Incidence"]["complex_transition"]
        self.assertEqual(len(before), len(after))
        for old, new in zip(before, after):
            self.assertEqual(old["condition"], new["condition"])
            chance = {d["transition"]: d["distribution"] for d in new["distributions"]}
            old_chance = {d["transition"]: d["distribution"] for d in old["distributions"]}
            self.assertAlmostEqual(1.0, sum(chance.values()), places=6)
            self.assertAlmostEqual(0.27 * old_chance["Become_Pregnant"],
                                   chance["Become_Pregnant"], places=5)

    def test_the_osteoarthritis_copy_only_changes_the_non_veteran_shares(self):
        original = load(os.path.join(BUILT_IN, OSTEOARTHRITIS))
        copy = load(os.path.join(REPLACEMENTS, OSTEOARTHRITIS))
        self.assertEqual(without(original, "Non_Veteran"), without(copy, "Non_Veteran"))
        self.assertTrue(copy.get("remarks"))
        for module, expected in ((original, {"M": 0.21, "F": 0.2267}), (copy, None)):
            for branch in module["states"]["Non_Veteran"]["complex_transition"]:
                gender = branch["condition"]["gender"]
                shares = {d["transition"]: d["distribution"] for d in branch["distributions"]}
                self.assertEqual({"Delay_Until_Symptoms", "Terminal"}, set(shares))
                self.assertAlmostEqual(1.0, sum(shares.values()), places=6)
                if expected:  # upstream still has the shares we replaced
                    self.assertEqual(expected[gender], shares["Delay_Until_Symptoms"])
                else:
                    self.assertLess(shares["Delay_Until_Symptoms"], 0.21)

    def test_the_epilepsy_copy_only_replaces_the_exit_of_the_treatment_loop(self):
        original = load(os.path.join(BUILT_IN, EPILEPSY))
        copy = load(os.path.join(REPLACEMENTS, EPILEPSY))
        loop = "Undergoing_Seizure_Treatment"
        outcomes = ("Treatment_Outcome_Child", "Treatment_Outcome_Adult")
        self.assertEqual(set(original["states"]) | set(outcomes), set(copy["states"]))
        self.assertEqual(without(original, loop), without(copy, loop, *outcomes))
        self.assertTrue(copy.get("remarks"))
        # upstream still has the 10% death chance we replaced, so a change there is noticed
        upstream = {d["transition"]: d["distribution"]
                    for d in original["states"][loop]["distributed_transition"]}
        self.assertEqual({"Seizure_Encounter": 0.2, "Sudden_Cardiac_Death": 0.1,
                          "Medication_Guard": 0.7}, upstream)
        # the loop state now only waits (same delay) and branches on age
        self.assertEqual(original["states"][loop]["range"], copy["states"][loop]["range"])
        self.assertEqual(set(outcomes), {t.get("transition") for t in
                                         copy["states"][loop]["conditional_transition"]})

    def test_the_epilepsy_death_chances_follow_the_published_rates(self):
        copy = load(os.path.join(REPLACEMENTS, EPILEPSY))
        years = 0.396  # average length of one pass of the treatment loop
        for name, per_thousand_years in (("Treatment_Outcome_Child", 0.22),
                                         ("Treatment_Outcome_Adult", 1.2)):
            shares = {d["transition"]: d["distribution"]
                      for d in copy["states"][name]["distributed_transition"]}
            self.assertAlmostEqual(per_thousand_years / 1000 * years,
                                   shares["Sudden_Cardiac_Death"], places=5, msg=name)
            self.assertEqual(0.2, shares["Seizure_Encounter"])
            self.assertAlmostEqual(1.0, sum(shares.values()), places=6)

    def test_the_injuries_copy_never_reaches_the_gunshot_pathway(self):
        original = load(os.path.join(BUILT_IN, INJURIES))
        copy = load(os.path.join(REPLACEMENTS, INJURIES))
        self.assertEqual(sorted(original["states"]), sorted(copy["states"]))
        self.assertTrue(copy.get("remarks"))
        lists = {}
        for name, module in (("original", original), ("copy", copy)):
            lists[name] = [d for state in module["states"].values()
                           for d in distributions(state)]
        gunshot = {n: [d["distribution"] for d in lists[n] if d["transition"] == "Gunshot_Injury"]
                   for n in lists}
        # upstream has it in the child, adult and elderly (two branches) incidence lists
        self.assertEqual([0.000318] * 4, gunshot["original"])
        self.assertEqual([0] * 4, gunshot["copy"])
        # no state of the pathway can be reached from the start with a non-zero chance
        reached = reachable(copy)
        self.assertNotIn("Gunshot_Injury", reached)
        self.assertNotIn("Death_Gunshot_Wound", reached)
        self.assertNotIn("Gunshot_Wound", reached)
        # the original does reach them, so the test would notice a change of the upstream module
        self.assertIn("Death_Gunshot_Wound", reachable(original))

    def test_the_injuries_copy_keeps_every_other_injury_probability(self):
        original = load(os.path.join(BUILT_IN, INJURIES))
        copy = load(os.path.join(REPLACEMENTS, INJURIES))
        for name, state in original["states"].items():
            before = {d["transition"]: d["distribution"] for d in distributions(state)}
            after = {d["transition"]: d["distribution"] for d in distributions(copy["states"][name])}
            if "Gunshot_Injury" not in before:
                self.assertEqual(state, copy["states"][name], name)
                continue
            self.assertAlmostEqual(sum(v for v in before.values() if isinstance(v, float)),
                                   sum(v for v in after.values() if isinstance(v, float)),
                                   places=8, msg=name)
            for target, value in before.items():
                if target not in ("Gunshot_Injury", "Wait_For_Injury"):
                    self.assertEqual(value, after[target], name + " " + target)

    def test_the_copd_copy_starts_smokers_later_and_kills_fewer(self):
        original = load(os.path.join(BUILT_IN, COPD))
        copy = load(os.path.join(REPLACEMENTS, COPD))
        changed = ("Potential_COPD_Smoker", "Living_with_COPD_Active_Smoker",
                   "Living_with_COPD_Nonsmoker")
        self.assertEqual(sorted(original["states"]), sorted(copy["states"]))
        self.assertEqual(without(original, *changed), without(copy, *changed))
        self.assertTrue(copy.get("remarks"))
        # below 40 a smoker has the non-smoker onset chance; from 40 the upstream chances shrink
        branches = copy["states"]["Potential_COPD_Smoker"]["complex_transition"]
        young = branches[0]
        self.assertEqual("Age", young["condition"]["condition_type"])
        self.assertEqual(40, young["condition"]["quantity"])
        nonsmoker = {d["transition"]: d["distribution"] for d in
                     original["states"]["Potential_COPD_Nonsmoker"]["complex_transition"][-1][
                         "distributions"]}
        for d in young["distributions"]:
            if d["transition"] in ("Emphysema", "Chronic_Bronchitis"):
                self.assertEqual(nonsmoker[d["transition"]], d["distribution"])
        before = original["states"]["Potential_COPD_Smoker"]["complex_transition"]
        self.assertEqual(len(before), len(branches) - 1)
        for old, new in zip(before, branches[1:]):
            self.assertEqual(old["condition"], new["condition"])
            for o, n in zip(old["distributions"], new["distributions"]):
                self.assertEqual(o["transition"], n["transition"])
                if o["transition"] != "Potential_COPD_Smoker":
                    self.assertLess(n["distribution"], o["distribution"])
            self.assertAlmostEqual(1.0, sum(d["distribution"] for d in new["distributions"]),
                                   places=6)
        # upstream still has the low-status onset chances we replaced
        self.assertEqual(0.008, before[0]["distributions"][0]["distribution"])
        # the hospice check at each follow-up is rarer than upstream, and the rest sums to 1
        for name in changed[1:]:
            for old, new in zip(original["states"][name]["complex_transition"],
                                copy["states"][name]["complex_transition"]):
                if "distributions" not in old:
                    continue
                share = {d["transition"]: d["distribution"] for d in old["distributions"]}
                now = {d["transition"]: d["distribution"] for d in new["distributions"]}
                self.assertLess(now["Hospice Check"], share["Hospice Check"])
                self.assertAlmostEqual(1.0, sum(now.values()), places=6)

    def test_the_lung_cancer_copy_only_changes_how_the_age_is_drawn(self):
        original = load(os.path.join(BUILT_IN, LUNG_CANCER))
        copy = load(os.path.join(REPLACEMENTS, LUNG_CANCER))
        new_states = set(copy["states"]) - set(original["states"])
        self.assertTrue({"Thinning", "Age_Choice"} <= new_states)
        self.assertTrue(all(n in ("Thinning", "Age_Choice") or n.startswith("Ages_")
                            for n in new_states))
        self.assertEqual(without(original, "Initial"), without(copy, *new_states, "Initial"))
        self.assertTrue(copy.get("remarks"))
        self.assertEqual("Ages_45_65", original["states"]["Initial"]["direct_transition"])
        self.assertEqual("Thinning", copy["states"]["Initial"]["direct_transition"])
        # upstream's uniform age between 45 and 65 is no longer reachable
        self.assertIn("Ages_45_65", reachable(original))
        self.assertNotIn("Ages_45_65", reachable(copy))
        # the thinning keeps part of the people and the age bands start at 45
        thinning = {d["transition"]: d["distribution"]
                    for d in copy["states"]["Thinning"]["distributed_transition"]}
        self.assertEqual({"Age_Choice", "Terminal"}, set(thinning))
        self.assertAlmostEqual(1.0, sum(thinning.values()), places=6)
        self.assertTrue(0 < thinning["Age_Choice"] <= 1)
        choice = copy["states"]["Age_Choice"]["distributed_transition"]
        self.assertAlmostEqual(1.0, sum(d["distribution"] for d in choice), places=6)
        for d in choice:
            band = copy["states"][d["transition"]]
            self.assertEqual("Delay", band["type"])
            self.assertGreaterEqual(band["range"]["low"], 45)
            self.assertEqual("Lung Cancer Probabilities", band["direct_transition"])

    def test_the_kidney_copy_only_slows_the_step_to_end_stage_renal_disease(self):
        original = load(os.path.join(BUILT_IN, KIDNEY))
        copy = load(os.path.join(REPLACEMENTS, KIDNEY))
        step = "Nephropathy_Progression"
        self.assertEqual(sorted(original["states"]), sorted(copy["states"]))
        self.assertEqual(without(original, step), without(with_ranges(copy, original), step))
        self.assertTrue(copy.get("remarks"))
        before = original["states"][step]["complex_transition"]
        after = copy["states"][step]["complex_transition"]
        self.assertEqual(len(before), len(after))
        changed = 0
        for old, new in zip(before, after):
            self.assertEqual(old.get("condition"), new.get("condition"))
            self.assertEqual(old.get("transition"), new.get("transition"))
            old_d = {d["transition"]: d["distribution"] for d in old.get("distributions", [])}
            new_d = {d["transition"]: d["distribution"] for d in new.get("distributions", [])}
            # a stay at the same stage goes to the end of the loop (checked in another test)
            for key in set(old_d) - set(new_d):
                new_d[key] = new_d.pop("Loop_back_to_Start")
            self.assertEqual(set(old_d), set(new_d))
            self.assertAlmostEqual(1.0, sum(new_d.values()) or 1.0, places=6)
            if old_d != new_d:
                changed += 1
                # the step from stage 4 to end-stage disease (upstream 0.01 a month) is rarer
                self.assertEqual(0.01, old_d["Expected_Lifespan_for_ESRD"])
                self.assertLess(new_d["Expected_Lifespan_for_ESRD"], 0.01)
                self.assertGreater(new_d["Expected_Lifespan_for_ESRD"], 0)
        self.assertEqual(1, changed)

    def test_only_the_dental_module_sets_the_attribute_the_dentures_module_waits_for(self):
        # dentures starts only when missing_teeth is set, so it stays idle with the empty dental
        # module; a new upstream module that sets the attribute would start it unnoticed
        setters = []
        for root, _, files in os.walk(BUILT_IN):
            for name in files:
                if not name.endswith(".json"):
                    continue
                module = load(os.path.join(root, name))
                for state in module["states"].values():
                    if state.get("type") == "SetAttribute" and state.get("attribute") == "missing_teeth":
                        setters.append(name)
        self.assertEqual({"dental_and_oral_examination.json"}, set(setters))
        dentures = load(os.path.join(BUILT_IN, "dentures.json"))
        self.assertIn('"attribute": "missing_teeth"',
                      json.dumps(dentures["states"]["Wait for Missing Teeth"]))

    def test_the_dialysis_copy_starts_at_stage_5_and_nothing_else_changes(self):
        original = load(os.path.join(BUILT_IN, DIALYSIS))
        copy = load(os.path.join(REPLACEMENTS, DIALYSIS))
        self.assertEqual(sorted(original["states"]), sorted(copy["states"]))
        self.assertTrue(copy.get("remarks"))
        # the original starts dialysis at stage 4; so a change upstream is noticed
        self.assertIn('"operator": ">=", "value": 4', json.dumps(original["states"]["CKD guard"]))
        self.assertIn('"operator": "<", "value": 4',
                      json.dumps(original["states"]["3 day delay"]))
        # in the copy the only differences are those two numbers
        text = json.dumps(copy["states"], sort_keys=True)
        expected = json.dumps(original["states"], sort_keys=True).replace(
            '"operator": ">=", "value": 4', '"operator": ">=", "value": 5').replace(
            '"operator": "<", "value": 4', '"operator": "<", "value": 5')
        self.assertEqual(expected, text)

    def test_the_heart_failure_copy_only_lowers_the_death_chances(self):
        original = load(os.path.join(BUILT_IN, HEART_FAILURE))
        copy = load(os.path.join(REPLACEMENTS, HEART_FAILURE))
        changed = ["Inpatient Death decision", "Check Outcome", "Maintaining CHF with Telemedicine"]
        self.assertEqual(sorted(original["states"]), sorted(copy["states"]))
        self.assertEqual(without(original, *changed), without(copy, *changed))
        self.assertTrue(copy.get("remarks"))

        def chances(module):
            decision = module["states"]["Inpatient Death decision"]["complex_transition"]
            result = {"many admissions": decision[0]["distributions"],
                      "few admissions": decision[1]["distributions"],
                      "outcome": module["states"]["Check Outcome"]["distributed_transition"]}
            return {k: {d["transition"]: d["distribution"] for d in v}
                    for k, v in result.items()}
        old, new = chances(original), chances(copy)
        for key in old:
            self.assertEqual(set(old[key]), set(new[key]), key)
            self.assertAlmostEqual(1.0, sum(new[key].values()), places=6)
        # death in hospital per daily check, and death within 28 days / a year of discharge
        for key, state in (("many admissions", "Death"), ("few admissions", "Death"),
                           ("outcome", "Dead within 28 days"), ("outcome", "Dead within 1 year")):
            self.assertLess(new[key][state], old[key][state], (key, state))
            self.assertGreater(new[key][state], 0, (key, state))

    def test_the_heart_failure_copy_has_no_daily_telemonitoring(self):
        def daily(module):
            return {d["transition"]: d["distribution"] for d in
                    module["states"]["Maintaining CHF with Telemedicine"]["distributed_transition"]}
        old = daily(load(os.path.join(BUILT_IN, HEART_FAILURE)))
        new = daily(load(os.path.join(REPLACEMENTS, HEART_FAILURE)))
        # the original sends 60% of days to a telemedicine encounter; a change upstream is noticed
        self.assertAlmostEqual(0.6, old["Daily Self-Measurement Encounter"])
        self.assertNotIn("Daily Self-Measurement Encounter", new)
        self.assertEqual(old["Potential CHF Flare"], new["Potential CHF Flare"])
        self.assertAlmostEqual(old["Skip daily measurement"] + old["Daily Self-Measurement Encounter"],
                               new["Skip daily measurement"])

    def test_the_dental_copy_only_clears_the_dental_referral(self):
        module = load(os.path.join(REPLACEMENTS, DENTAL))
        states = module["states"]
        self.assertEqual({"Initial", "Wait for Dental Referral", "Reset Dental Referral"},
                         set(states))
        self.assertEqual("Wait for Dental Referral", states["Initial"]["direct_transition"])
        wait = states["Wait for Dental Referral"]
        self.assertEqual("Guard", wait["type"])
        self.assertEqual("dental_referral", wait["allow"]["attribute"])
        self.assertEqual("is not nil", wait["allow"]["operator"])
        reset = states["Reset Dental Referral"]
        self.assertEqual("SetAttribute", reset["type"])
        self.assertEqual("dental_referral", reset["attribute"])
        self.assertIsNone(reset["value"])
        self.assertEqual("Wait for Dental Referral", reset["direct_transition"])
        self.assertTrue(module.get("remarks"))
        # nothing is written to the record
        self.assertEqual({"Initial", "Guard", "SetAttribute"},
                         {state["type"] for state in states.values()})

    def test_every_module_that_waits_for_the_dental_referral_to_clear_is_known(self):
        # these set dental_referral and then loop until it is nil again; only the dental module
        # clears it, so a new upstream module of this kind must be seen (the loop never ends if
        # the dental module is emptied)
        waiting = set()
        for root, _, files in os.walk(BUILT_IN):
            for name in files:
                if not name.endswith(".json"):
                    continue
                text = open(os.path.join(root, name), encoding="utf-8").read()
                if '"attribute": "dental_referral"' in text and '"value_attribute"' in text:
                    waiting.add(os.path.relpath(os.path.join(root, name), BUILT_IN))
        self.assertEqual({"kidney_transplant.json", "bone_marrow_transplant.json",
                          "heart/avrr/avrr_referral.json", "heart/avrr/preoperative.json",
                          "injuries/broken_jaw.json"}, waiting)

    def test_the_wellness_copy_only_skips_the_dental_referral(self):
        original = load(os.path.join(BUILT_IN, WELLNESS))
        copy = load(os.path.join(REPLACEMENTS, WELLNESS))
        step = "Dental Referral?"
        self.assertEqual(sorted(original["states"]), sorted(copy["states"]))
        self.assertEqual(without(original, step), without(copy, step))
        self.assertTrue(copy.get("remarks"))
        self.assertEqual({"type": "Simple", "direct_transition": "End_Of_Wellness_Encounter"},
                         copy["states"][step])
        seen = reachable(copy)
        for name in ("Gingivitis", "Patient referral for dental care", "Go see a Dentist",
                     "Pediatric Dentist", "Refer to Dentist"):
            self.assertIn(name, original["states"])
            self.assertNotIn(name, seen)
        self.assertIn(step, seen)

    def test_every_module_that_reads_the_veteran_attribute_is_guarded_by_it(self):
        # the empty veteran module is enough only while each veteran module starts with a check
        # of the attribute (or reads it only to pick a branch); a new unguarded one must be seen
        guarded = 0
        for name in sorted(os.listdir(BUILT_IN)):
            if not name.startswith("veteran_"):
                continue
            text = open(os.path.join(BUILT_IN, name), encoding="utf-8").read()
            if name == "veteran_substance_abuse_treatment.json":
                continue  # reached only through the conditions module, which is guarded
            self.assertIn('"attribute": "veteran"', text, name)
            guarded += 1
        self.assertGreaterEqual(guarded, 7)


if __name__ == "__main__":
    unittest.main()
