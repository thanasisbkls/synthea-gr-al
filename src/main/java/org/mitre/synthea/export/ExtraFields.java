package org.mitre.synthea.export;

import com.google.gson.JsonObject;

import java.math.BigDecimal;

import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.modules.Covers;
import org.mitre.synthea.world.agents.Clinician;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.concepts.HealthRecord;
import org.mitre.synthea.world.concepts.HealthRecord.Medication;

/**
 * Fields that Synthea simulates but does not export: the father's first name and the dosage of a
 * prescription, the doctor's father's name and the country of providers.csv, and the cover of an
 * encounter when covers are on. They are written only when {@code exporter.extra_fields} is true
 * (default false, so the standard output is unchanged). The CSV exporter appends them as the last
 * columns of patients.csv, medications.csv and providers.csv and the text exporter adds a line to
 * each record.
 */
public final class ExtraFields {
  /** Property that turns the extra fields on. */
  public static final String PROPERTY = "exporter.extra_fields";

  private ExtraFields() {
  }

  /**
   * Whether the extra fields are exported.
   * @return true if {@code exporter.extra_fields} is set
   */
  public static boolean enabled() {
    return Config.getAsBoolean(PROPERTY, false);
  }

  /**
   * The names of the extra columns of a CSV file, each with a leading comma.
   * @param resourceKey a key of {@link CSVConstants}
   * @return the column names, or an empty string if the file has none or the fields are off
   */
  public static String csvHeader(String resourceKey) {
    if (!enabled()) {
      return "";
    }
    if (CSVConstants.PATIENT_KEY.equals(resourceKey)) {
      return ",FATHERS_NAME";
    }
    if (CSVConstants.PROVIDER_KEY.equals(resourceKey)) {
      return ",FATHERS_NAME,COUNTRY";
    }
    if (CSVConstants.MEDICATION_KEY.equals(resourceKey)) {
      return ",DOSAGE";
    }
    if (CSVConstants.ENCOUNTER_KEY.equals(resourceKey)) {
      return ",DISCHARGE" + (Covers.enabled()
          ? ",COVER,COVER_NOTE,FURTHER_EVALUATION,FURTHER_EVALUATION_NOTE" : "");
    }
    return "";
  }

  /**
   * How the stay of an encounter ended, as the module that ended it recorded it.
   * @param encounter the encounter
   * @return the discharge disposition, or an empty string if no module recorded one
   */
  public static String discharge(HealthRecord.Encounter encounter) {
    return encounter.discharge == null || encounter.discharge.display == null
        ? "" : encounter.discharge.display;
  }

  /**
   * The first name of the person's father.
   * @param person the person
   * @return the first name, or an empty string if none is stored
   */
  public static String fatherFirstName(Person person) {
    Object name = person.attributes.get(Person.NAME_FATHER);
    if (name == null) {
      return "";
    }
    return name.toString().split(" ", 2)[0];
  }

  /**
   * The first name of the clinician's father.
   * @param clinician the clinician
   * @return the first name, or an empty string if none is stored
   */
  public static String fatherFirstName(Clinician clinician) {
    Object name = clinician.attributes.get(Clinician.NAME_FATHER);
    return name == null ? "" : name.toString().split(" ", 2)[0];
  }

  /**
   * The country of the data set, from {@code generate.covers.country}.
   * @return the country code, or an empty string if the property is not set
   */
  public static String country() {
    return Config.get("generate.covers.country", "");
  }

  /**
   * The dosage of a prescription in words, for example "1 dose 2 times per day for 14 days".
   * It has no commas, which the CSV export would strip.
   * @param medication the medication
   * @return the text, or an empty string if the module gave no prescription details
   */
  public static String dosage(Medication medication) {
    JsonObject details = medication.prescriptionDetails;
    if (details == null || !details.has("dosage")) {
      return "";
    }
    JsonObject dose = details.getAsJsonObject("dosage");
    BigDecimal amount = dose.get("amount").getAsBigDecimal();
    BigDecimal frequency = dose.get("frequency").getAsBigDecimal();
    StringBuilder s = new StringBuilder();
    s.append(plain(amount)).append(isOne(amount) ? " dose " : " doses ");
    s.append(plain(frequency)).append(isOne(frequency) ? " time per " : " times per ");
    s.append(span(dose.get("period").getAsBigDecimal(), dose.get("unit").getAsString()));
    if (details.has("duration")) {
      JsonObject duration = details.getAsJsonObject("duration");
      s.append(" for ").append(plain(duration.get("quantity").getAsBigDecimal())).append(' ')
          .append(duration.get("unit").getAsString());
    }
    if (details.has("as_needed") && details.get("as_needed").getAsBoolean()) {
      s.append(" as needed");
    }
    return s.toString();
  }

  private static String span(BigDecimal period, String unit) {
    if (isOne(period)) {
      return unit.endsWith("s") ? unit.substring(0, unit.length() - 1) : unit;
    }
    return plain(period) + " " + unit;
  }

  private static boolean isOne(BigDecimal value) {
    return value.compareTo(BigDecimal.ONE) == 0;
  }

  private static String plain(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }
}
