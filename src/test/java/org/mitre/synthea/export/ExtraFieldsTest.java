package org.mitre.synthea.export;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import org.mitre.synthea.TestHelper;
import org.mitre.synthea.engine.Generator;
import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.world.agents.Clinician;
import org.mitre.synthea.world.agents.PayerManager;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.concepts.HealthRecord;
import org.mitre.synthea.world.concepts.HealthRecord.Medication;

public class ExtraFieldsTest {
  @Rule
  public TemporaryFolder tempFolder = new TemporaryFolder();

  @Before
  public void setUp() throws Exception {
    TestHelper.loadTestProperties();
    Generator.DEFAULT_STATE = Config.get("test_state.default", "Massachusetts");
  }

  @After
  public void tearDown() {
    Config.set(ExtraFields.PROPERTY, "false");
  }

  private static JsonObject prescription(double amount, int frequency, int period, String unit,
      Integer duration, String durationUnit, boolean asNeeded) {
    JsonObject dosage = new JsonObject();
    dosage.addProperty("amount", amount);
    dosage.addProperty("frequency", frequency);
    dosage.addProperty("period", period);
    dosage.addProperty("unit", unit);
    JsonObject details = new JsonObject();
    details.add("dosage", dosage);
    if (duration != null) {
      JsonObject length = new JsonObject();
      length.addProperty("quantity", duration);
      length.addProperty("unit", durationUnit);
      details.add("duration", length);
    }
    details.addProperty("as_needed", asNeeded);
    return details;
  }

  @Test
  public void dosageText() {
    PayerManager.loadNoInsurance();
    Person holder = new Person(1L);
    holder.attributes.put(Person.BIRTHDATE, 0L);
    holder.coverage.setPlanToNoInsurance(0L);
    Medication medication = holder.record.new Medication(0L, "code");
    assertEquals("", ExtraFields.dosage(medication));
    medication.prescriptionDetails = prescription(1, 2, 1, "days", 14, "days", false);
    assertEquals("1 dose 2 times per day for 14 days", ExtraFields.dosage(medication));
    medication.prescriptionDetails = prescription(2.5, 1, 8, "hours", null, null, true);
    assertEquals("2.5 doses 1 time per 8 hours as needed", ExtraFields.dosage(medication));
  }

  @Test
  public void dischargeText() {
    PayerManager.loadNoInsurance();
    Person holder = new Person(1L);
    holder.attributes.put(Person.BIRTHDATE, 0L);
    holder.coverage.setPlanToNoInsurance(0L);
    HealthRecord.Encounter encounter = holder.record.encounterStart(0L,
        HealthRecord.EncounterType.INPATIENT);
    assertEquals("", ExtraFields.discharge(encounter));
    encounter.discharge = new HealthRecord.Code("NUBC", "01",
        "Discharged to home care or self care (routine discharge)");
    assertEquals("Discharged to home care or self care (routine discharge)",
        ExtraFields.discharge(encounter));
  }

  @Test
  public void fatherFirstName() {
    Person person = new Person(1L);
    assertEquals("", ExtraFields.fatherFirstName(person));
    person.attributes.put(Person.NAME_FATHER, "Γιώργος Παπαδόπουλος");
    assertEquals("Γιώργος", ExtraFields.fatherFirstName(person));
  }

  @Test
  public void doctorFatherFirstName() {
    Clinician clinician = new Clinician(1L, new Person(1L), 1L, null);
    assertEquals("", ExtraFields.fatherFirstName(clinician));
    clinician.attributes.put(Clinician.NAME_FATHER, "Γιώργος Παπαδόπουλος");
    assertEquals("Γιώργος", ExtraFields.fatherFirstName(clinician));
  }

  @Test
  public void headersOnlyWhenEnabled() {
    Config.set(ExtraFields.PROPERTY, "false");
    assertEquals("", ExtraFields.csvHeader(CSVConstants.PATIENT_KEY));
    assertEquals("", ExtraFields.csvHeader(CSVConstants.MEDICATION_KEY));
    Config.set(ExtraFields.PROPERTY, "true");
    assertEquals(",FATHERS_NAME", ExtraFields.csvHeader(CSVConstants.PATIENT_KEY));
    assertEquals(",DOSAGE", ExtraFields.csvHeader(CSVConstants.MEDICATION_KEY));
    assertEquals(",FATHERS_NAME,COUNTRY", ExtraFields.csvHeader(CSVConstants.PROVIDER_KEY));
    assertEquals(",DISCHARGE", ExtraFields.csvHeader(CSVConstants.ENCOUNTER_KEY));
  }

  private List<String> patientsCsv(boolean extra) throws Exception {
    Config.set(ExtraFields.PROPERTY, Boolean.toString(extra));
    File dir = tempFolder.newFolder();
    TestHelper.exportOff();
    Config.set("exporter.baseDirectory", dir.toString());
    Config.set("exporter.csv.export", "true");
    Config.set("exporter.csv.folder_per_run", "false");
    Config.set("exporter.csv.append_mode", "false");
    Config.set("exporter.csv.included_files", "");
    Config.set("exporter.csv.excluded_files", "");
    Config.set("exporter.csv.max_lines_per_file", "");
    CSVExporter.getInstance().init();
    Generator generator = new Generator(1);
    generator.options.overflow = false;
    Person person = generator.generatePerson(0);
    Exporter.export(person, System.currentTimeMillis());
    return Files.readAllLines(dir.toPath().resolve("csv").resolve("patients.csv"),
        StandardCharsets.UTF_8);
  }

  @Test
  public void patientsCsvGainsOneColumnOnlyWhenEnabled() throws Exception {
    List<String> off = patientsCsv(false);
    List<String> on = patientsCsv(true);
    assertFalse(off.get(0).contains("FATHERS_NAME"));
    assertTrue(on.get(0).endsWith(",INCOME,FATHERS_NAME"));
    assertEquals(off.get(0) + ",FATHERS_NAME", on.get(0));
  }
}
