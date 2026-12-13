package org.mitre.synthea.modules;

import java.io.IOException;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.helpers.DefaultRandomNumberGenerator;
import org.mitre.synthea.helpers.SimpleCSV;
import org.mitre.synthea.helpers.Utilities;
import org.mitre.synthea.world.agents.Clinician;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.agents.Provider;
import org.mitre.synthea.world.concepts.ClinicianSpecialty;
import org.mitre.synthea.world.concepts.HealthRecord;
import org.mitre.synthea.world.concepts.HealthRecord.Code;
import org.mitre.synthea.world.concepts.HealthRecord.Encounter;
import org.mitre.synthea.world.concepts.HealthRecord.EncounterType;
import org.mitre.synthea.world.concepts.VitalSign;

/**
 * Covers: community exams in settlements that have no health care unit. A team of doctors of the
 * hospital travels to the settlement on a fixed schedule and examines the residents who come.
 *
 * <p>At the step that contains a cover, a resident may attend, with a probability drawn from a
 * random generator that belongs to the person and the cover. The exam is a real wellness encounter
 * of the record, started before the modules of the step run ({@link #begin}) and finished after
 * them ({@link #end}). The modules listed in {@code generate.covers.modules} run in it as at any
 * check-up: they diagnose, prescribe and vaccinate. Laboratory tests, reports and imaging are left
 * out, and the other modules wait for the next real wellness visit. Diagnoses, prescriptions,
 * vaccinations and referrals come only from what those modules do. The doctor adds the vital
 * signs that no module recorded and a description.
 *
 * <p>Covers are off unless {@code generate.covers.schedule_file} is set. The sites file has the
 * columns VILLAGE, AREA, MUNICIPALITY, EXAMLOCATION, LAT, LON, POPULATION, FACILITY (the id of a
 * provider). The schedule file has DATE, START, END (local time), VILLAGE, ROUTE and TEAM (the
 * doctors of the team, written HOSPITAL#n for doctor n of a hospital). Further properties:
 * {@code generate.covers.timezone}, {@code attendance}, {@code age_minimum}, {@code older_age},
 * {@code older_factor}, {@code max_expected_attendees} and {@code modules}.
 */
public final class Covers {
  /** Property: the sites file. */
  public static final String SITES_FILE = "generate.covers.sites_file";
  /** Property: the schedule file. Covers are off when it is empty. */
  public static final String SCHEDULE_FILE = "generate.covers.schedule_file";
  /**
   * Value of the category of the vital sign observations of a cover.
   */
  public static final String VITAL_SIGNS = "vital-signs";
  /** SNOMED CT: encounter for check up. */
  public static final Code EXAM = new Code("SNOMED-CT", "185349003",
      "Encounter for check up (procedure)");
  /** Attribute: the id of the cover whose exam is going on. */
  private static final String ACTIVE = "cover_exam_active";
  /** Attribute: the time of the exam inside the cover. */
  private static final String ACTIVE_START = "cover_exam_start";
  /** Attribute: the start times of the steps in which the person had a cover exam. */
  private static final String EXAM_STEPS = "cover_exam_steps";
  /** How long after the start of its step the states of a cover exam have their time. */
  private static final long EXAM_FLOW_MILLIS = TimeUnit.DAYS.toMillis(1);
  /** The share of older residents assumed when the attendance of a village is capped. */
  private static final double OLDER_SHARE = 0.25;
  /** The most known conditions that the description of a visit names. */
  private static final int KNOWN_SHOWN = 6;
  /** Time reserved for one attendee at a cover. */
  private static final long VISIT_MILLIS = TimeUnit.MINUTES.toMillis(15);

  private static Schedule schedule;

  private Covers() {
  }

  /** One scheduled cover. */
  public static final class Cover implements Serializable {
    private static final long serialVersionUID = 1L;
    /** Identifier, the same in every run. */
    public final String id;
    /** The local date of the cover, as in the schedule file. */
    public final String date;
    /** The settlement. */
    public final String village;
    /** The county. */
    public final String area;
    /** The municipality. */
    public final String municipality;
    /** The place of the exam. */
    public final String examLocation;
    /** Latitude of the settlement centre. */
    public final double lat;
    /** Longitude of the settlement centre. */
    public final double lon;
    /** Start, in milliseconds. */
    public final long start;
    /** End, in milliseconds. */
    public final long stop;
    /** The route: the settlements visited by the same team on the same day. */
    public final String route;
    /** The number of this cover among the covers of the settlement, from 1. */
    public final int visitNumber;
    /** The serving unit. */
    public final Provider facility;
    /** The doctors. */
    public final List<Clinician> team;
    /** The probability scale of the settlement (1 unless capped). */
    final double scale;
    /** Patients who attended, set when the record is exported. */
    public final AtomicInteger examined = new AtomicInteger();
    /** Attendees with a later visit that needs follow-up, set when the record is exported. */
    public final AtomicInteger evaluation = new AtomicInteger();
    /** The (doctor, quarter-hour) cells that are booked. */
    private final Set<Integer> booked = new HashSet<>();

    /** Book a cell if it is free. */
    synchronized boolean book(int cell) {
      return booked.add(cell);
    }

    Cover(String id, Map<String, String> site, Map<String, String> row, long start, long stop,
        int visitNumber, Provider facility, List<Clinician> team, double scale) {
      this.id = id;
      this.date = row.get("DATE");
      this.village = site.get("VILLAGE");
      this.area = site.get("AREA");
      this.municipality = site.get("MUNICIPALITY");
      this.examLocation = site.get("EXAMLOCATION");
      this.lat = Double.parseDouble(site.get("LAT"));
      this.lon = Double.parseDouble(site.get("LON"));
      this.start = start;
      this.stop = stop;
      this.route = row.get("ROUTE");
      this.visitNumber = visitNumber;
      this.facility = facility;
      this.team = team;
      this.scale = scale;
    }
  }

  /** The covers of a run, by settlement and in order. */
  private static final class Schedule {
    final Map<String, TreeMap<Long, Cover>> byVillage = new HashMap<>();
    final Map<String, Cover> byId = new HashMap<>();
    final List<Cover> all = new ArrayList<>();
    final double attendance = Config.getAsDouble("generate.covers.attendance", 0.06);
    final int ageMinimum = Config.getAsInteger("generate.covers.age_minimum", 5);
    final int olderAge = Config.getAsInteger("generate.covers.older_age", 65);
    final double olderFactor = Config.getAsDouble("generate.covers.older_factor", 2.5);
    /** The modules (by name) that run at a cover. */
    final Set<String> modules = new HashSet<>();
    /** The submodules (by name) that are left out of a cover exam. */
    final Set<String> skippedSubmodules = new HashSet<>();
  }

  /**
   * Whether covers are switched on.
   * @return true if a schedule file is configured
   */
  public static boolean enabled() {
    return !Config.get(SCHEDULE_FILE, "").isEmpty();
  }

  /**
   * Forget the loaded schedule (for tests and for a new run).
   */
  public static synchronized void reset() {
    schedule = null;
  }

  private static synchronized Schedule schedule() {
    if (schedule == null) {
      try {
        schedule = load();
      } catch (IOException e) {
        throw new IllegalStateException("cannot read the covers files", e);
      }
    }
    return schedule;
  }

  private static List<LinkedHashMap<String, String>> read(String file) throws IOException {
    String text = new String(Files.readAllBytes(Paths.get(file)), StandardCharsets.UTF_8);
    return SimpleCSV.parse(text);
  }

  private static Schedule load() throws IOException {
    Schedule result = new Schedule();
    ZoneId zone = ZoneId.of(Config.get("generate.covers.timezone", "UTC"));
    double maxExpected = Config.getAsDouble("generate.covers.max_expected_attendees", 8);
    Map<String, Map<String, String>> sites = new HashMap<>();
    for (Map<String, String> site : read(Config.get(SITES_FILE))) {
      sites.put(site.get("VILLAGE"), site);
    }
    Map<String, Provider> providers = new HashMap<>();
    for (Provider provider : Provider.getProviderList()) {
      providers.put(provider.id, provider);
    }
    for (String name : Config.get("generate.covers.modules", "").split(",")) {
      if (!name.trim().isEmpty()) {
        result.modules.add(name.trim());
      }
    }
    for (String name : Config.get("generate.covers.skip_submodules", "").split(",")) {
      if (!name.trim().isEmpty()) {
        result.skippedSubmodules.add(name.trim());
      }
    }
    Map<String, Integer> visits = new HashMap<>();
    for (Map<String, String> row : read(Config.get(SCHEDULE_FILE))) {
      Map<String, String> site = sites.get(row.get("VILLAGE"));
      if (site == null) {
        throw new IllegalArgumentException("cover in an unknown village: " + row.get("VILLAGE"));
      }
      LocalDate day = LocalDate.parse(row.get("DATE"));
      long start = ZonedDateTime.of(day, LocalTime.parse(row.get("START")), zone)
          .toInstant().toEpochMilli();
      long stop = ZonedDateTime.of(day, LocalTime.parse(row.get("END")), zone)
          .toInstant().toEpochMilli();
      String id = UUID.nameUUIDFromBytes(
          (row.get("DATE") + "|" + row.get("VILLAGE")).getBytes(StandardCharsets.UTF_8))
          .toString();
      Provider facility = providers.get(site.get("FACILITY"));
      if (facility == null) {
        throw new IllegalArgumentException("unknown unit " + site.get("FACILITY"));
      }
      List<Clinician> team = new ArrayList<>();
      for (String member : row.get("TEAM").split(";")) {
        // HOSPITAL#n is doctor n (from 1) of the hospital, a bare id any one doctor of the unit
        String[] parts = member.split("#");
        Provider provider = providers.get(parts[0]);
        List<Clinician> doctors = provider == null ? null
            : provider.clinicianMap.get(ClinicianSpecialty.GENERAL_PRACTICE);
        if (doctors != null && !doctors.isEmpty()) {
          int index = parts.length > 1 ? Integer.parseInt(parts[1]) - 1
              : id.hashCode() + parts[0].hashCode();
          team.add(doctors.get(Math.floorMod(index, doctors.size())));
        }
      }
      if (team.isEmpty()) {
        throw new IllegalArgumentException("no doctor for the cover " + row);
      }
      double population = Double.parseDouble(site.get("POPULATION"));
      double expected = result.attendance * population
          * (1 + (result.olderFactor - 1) * OLDER_SHARE);
      double scale = expected > maxExpected ? maxExpected / expected : 1.0;
      int visit = visits.merge(row.get("VILLAGE"), 1, Integer::sum);
      Cover cover = new Cover(id, site, row, start, stop, visit, facility, team, scale);
      result.byVillage.computeIfAbsent(cover.village, v -> new TreeMap<>()).put(start, cover);
      result.byId.put(id, cover);
      result.all.add(cover);
    }
    result.all.sort(Comparator.comparingLong((Cover c) -> c.start).thenComparing(c -> c.village));
    return result;
  }

  /**
   * All covers, in time order.
   * @return the covers, empty if covers are off
   */
  public static List<Cover> all() {
    return enabled() ? Collections.unmodifiableList(schedule().all) : Collections.emptyList();
  }

  /**
   * Find a cover.
   * @param id the cover identifier
   * @return the cover or null
   */
  public static Cover byId(String id) {
    return enabled() ? schedule().byId.get(id) : null;
  }

  /**
   * Whether a cover exam is going on for the person: between {@link #begin} and {@link #end}.
   * @param person the person
   * @return true during a cover exam
   */
  public static boolean active(Person person) {
    return person.attributes.containsKey(ACTIVE);
  }

  /**
   * Whether a time belongs to a cover exam of the person: modules that are held up by a procedure
   * with a duration go on in a later step, with the time of the exam, so the exam does not end
   * with its step.
   * @param person the person
   * @param time the time of a state
   * @return true if the time is in the first day of a step in which the person had a cover exam
   */
  @SuppressWarnings("unchecked")
  public static boolean inExam(Person person, long time) {
    Object steps = person.attributes.get(EXAM_STEPS);
    if (steps == null) {
      return false;
    }
    for (Long from : (List<Long>) steps) {
      if (time >= from && time < from + EXAM_FLOW_MILLIS) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether a module may use the wellness visit that is going on. A module that needs tests or
   * imaging is kept out of a cover exam and waits for the next real wellness visit.
   * @param person the person
   * @param moduleName the name of the module
   * @return true outside a cover exam, and for the modules a doctor can run at a cover
   */
  public static boolean moduleMayRun(Person person, String moduleName) {
    return !active(person) || schedule().modules.contains(moduleName);
  }

  /**
   * Whether a submodule is left out of a cover exam. A screening such as the PHQ questionnaires
   * and the Morse Fall Scale has steps that last until the next simulation step, so its results
   * would be recorded after the exam was moved to the date of the cover.
   * @param name the name of the submodule
   * @return true if the submodule is skipped in a cover exam
   */
  public static boolean skipsSubmodule(String name) {
    return schedule().skippedSubmodules.contains(name);
  }

  /** Whether the person has another encounter during a quarter-hour that starts at a time. */
  private static boolean busy(Person person, long start) {
    for (Encounter other : person.record.encounters) {
      if (other.start < start + VISIT_MILLIS
          && start < Math.max(other.stop, other.start + VISIT_MILLIS)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Start the cover exam of a person who attends a cover that falls in this step, before the
   * modules of the step run. The exam is a real wellness encounter in the record, so the modules
   * that may run at a cover (see {@link #moduleMayRun}) diagnose, prescribe and vaccinate in it as
   * at any check-up, but laboratory tests, reports and imaging are left out. Call {@link #end}
   * when the modules have run.
   *
   * @param person the person, already updated for the step
   * @param from start of the step window, in milliseconds
   * @param to end of the step window (exclusive), in milliseconds
   */
  @SuppressWarnings("unchecked")
  public static void begin(Person person, long from, long to) {
    if (!enabled() || person.hasCurrentEncounter()) {
      return;
    }
    Object city = person.attributes.get(Person.CITY);
    NavigableMap<Long, Cover> covers = city == null ? null : schedule().byVillage.get(city);
    if (covers == null) {
      return;
    }
    Schedule s = schedule();
    long born = (long) person.attributes.get(Person.BIRTHDATE);
    for (Cover cover : covers.subMap(from, true, to, false).values()) {
      if (cover.start < born || !person.alive(cover.start)) {
        continue;
      }
      int age = person.ageInYears(cover.start);
      if (age < s.ageMinimum) {
        continue;
      }
      DefaultRandomNumberGenerator random = new DefaultRandomNumberGenerator(
          (person.attributes.get(Person.ID) + "|" + cover.id).hashCode());
      double p = s.attendance * (age >= s.olderAge ? s.olderFactor : 1.0) * cover.scale;
      if (random.rand() < p) {
        // a free quarter-hour of one doctor inside the exam period: a doctor sees one patient
        // at a time, and the person is in one place at a time, so a person who finds no free
        // quarter-hour, or who is in hospital or at another visit, does not attend the cover
        int doctors = cover.team.size();
        int cells = (int) Math.max(1, (cover.stop - cover.start) / VISIT_MILLIS) * doctors;
        int first = random.randInt(cells);
        int cell = -1;
        for (int k = 0; k < cells && cell < 0; k++) {
          int candidate = (first + k) % cells;
          long slot = cover.start + (long) (candidate / doctors) * VISIT_MILLIS;
          if (!busy(person, slot) && cover.book(candidate)) {
            cell = candidate;
          }
        }
        if (cell < 0) {
          continue;
        }
        long start = cover.start + (long) (cell / doctors) * VISIT_MILLIS;
        person.reserveCurrentEncounter(from, EncounterModule.NAME);
        Encounter encounter = person.encounterStart(from, EncounterType.WELLNESS);
        encounter.codes.add(EXAM);
        encounter.name = "Community cover exam";
        encounter.provider = cover.facility;
        encounter.clinician = cover.team.get(cell % doctors);
        encounter.coverId = cover.id;
        cover.facility.incrementEncounters(EncounterType.WELLNESS, Utilities.getYear(start));
        encounter.clinician.incrementEncounters();
        person.attributes.put(EncounterModule.ACTIVE_WELLNESS_ENCOUNTER, true);
        person.attributes.put(ACTIVE, cover.id);
        person.attributes.put(ACTIVE_START, start);
        ((List<Long>) person.attributes.computeIfAbsent(EXAM_STEPS, k -> new ArrayList<Long>()))
            .add(from);
        Immunizations.performEncounter(person, from);
        return;
      }
    }
  }

  /**
   * Finish the cover exam: the encounter, which the modules recorded at the time of the step, is
   * moved to the time of the cover, and the doctor adds the vital signs the modules did not
   * record and a description of the visit.
   *
   * @param person the person, after the modules of the step ran and the encounter ended
   */
  public static void end(Person person) {
    Object id = person.attributes.remove(ACTIVE);
    if (id == null) {
      return;
    }
    long start = (Long) person.attributes.remove(ACTIVE_START);
    Schedule s = schedule();
    Encounter encounter = null;
    for (int i = person.record.encounters.size() - 1; i >= 0 && encounter == null; i--) {
      if (id.equals(person.record.encounters.get(i).coverId)) {
        encounter = person.record.encounters.get(i);
      }
    }
    if (encounter == null) {
      return;
    }
    long time = encounter.start;
    List<String> known = new ArrayList<>();
    for (HealthRecord.Entry condition : person.record.present.values()) {
      if (condition.getClass() == HealthRecord.Entry.class && condition.codes.size() > 0
          && condition.start < time) {
        known.add(condition.codes.get(0).display);
      }
    }
    Collections.sort(known);
    if (known.size() > KNOWN_SHOWN) {
      int more = known.size() - KNOWN_SHOWN;
      known = new ArrayList<>(known.subList(0, KNOWN_SHOWN));
      known.add(more + " more");
    }

    // everything the modules recorded in the step is moved to the time of the cover
    long delta = start - time;
    shift(encounter, delta);
    encounter.start = start;
    encounter.stop = start + VISIT_MILLIS;

    addMissingVitals(person, encounter, time);
    StringBuilder note = new StringBuilder();
    note.append("Community cover exam in ").append(s.byId.get(id).village).append(". ");
    note.append(String.format("Blood pressure %.0f/%.0f mmHg; heart rate %.0f per minute; "
        + "respiratory rate %.0f per minute; oxygen saturation %.0f%%; BMI %.1f. ",
        person.getVitalSign(VitalSign.SYSTOLIC_BLOOD_PRESSURE, time),
        person.getVitalSign(VitalSign.DIASTOLIC_BLOOD_PRESSURE, time),
        person.getVitalSign(VitalSign.HEART_RATE, time),
        person.getVitalSign(VitalSign.RESPIRATION_RATE, time),
        person.getVitalSign(VitalSign.OXYGEN_SATURATION, time),
        person.getVitalSign(VitalSign.BMI, time)));
    appendList(note, "Known conditions", known);
    List<String> diagnosed = new ArrayList<>();
    for (HealthRecord.Entry condition : encounter.conditions) {
      diagnosed.add(condition.codes.get(0).display);
    }
    appendList(note, "Diagnosed", diagnosed);
    List<String> prescribed = new ArrayList<>();
    for (HealthRecord.Medication medication : encounter.medications) {
      prescribed.add(medication.codes.get(0).display);
    }
    appendList(note, "Prescribed", prescribed);
    List<String> vaccines = new ArrayList<>();
    for (HealthRecord.Immunization immunization : encounter.immunizations) {
      vaccines.add(immunization.codes.get(0).display);
    }
    appendList(note, "Vaccinated", vaccines);
    encounter.coverNote = note.toString();
  }

  /**
   * The referrals of a cover exam: the referral procedures that a module recorded in it. A module
   * may record a procedure in a later step, so this is read when the record is exported.
   */
  private static List<String> referrals(Encounter encounter) {
    List<String> referrals = new ArrayList<>();
    for (HealthRecord.Procedure procedure : encounter.procedures) {
      String display = procedure.codes.get(0).display;
      if (display.toLowerCase().contains("referral")) {
        referrals.add(display.replaceAll(" \\(.*\\)$", "").toLowerCase());
      }
    }
    return referrals;
  }

  /**
   * Whether a module referred the person at the cover exam.
   * @param encounter the cover exam
   * @return true if the exam has a referral procedure
   */
  public static boolean referred(Encounter encounter) {
    return !referrals(encounter).isEmpty();
  }

  /**
   * The referrals of a cover exam as one text, for example "referral to hypertension clinic and
   * patient referral for dental care".
   * @param encounter the cover exam
   * @return the referrals joined with "and", or an empty text if there is none
   */
  public static String referralText(Encounter encounter) {
    return String.join(" and ", referrals(encounter));
  }

  /**
   * The description of a cover exam, with its referrals.
   * @param encounter the cover exam
   * @return the description, or null if the encounter is not a cover exam
   */
  public static String note(Encounter encounter) {
    if (encounter.coverNote == null) {
      return null;
    }
    String referrals = referralText(encounter);
    return encounter.coverNote + (referrals.isEmpty() ? "No referral."
        : "Referred for further evaluation (" + referrals + ").");
  }

  private static void appendList(StringBuilder note, String title, List<String> items) {
    if (!items.isEmpty()) {
      note.append(title).append(": ").append(String.join("; ", items)).append(". ");
    }
  }

  /** Move an encounter and everything recorded in it by some time. */
  private static void shift(Encounter encounter, long delta) {
    List<HealthRecord.Entry> entries = new ArrayList<>();
    entries.addAll(encounter.conditions);
    entries.addAll(encounter.allergies);
    entries.addAll(encounter.procedures);
    entries.addAll(encounter.immunizations);
    entries.addAll(encounter.medications);
    entries.addAll(encounter.careplans);
    entries.addAll(encounter.imagingStudies);
    entries.addAll(encounter.devices);
    for (HealthRecord.Observation observation : encounter.observations) {
      entries.add(observation);
      entries.addAll(observation.observations);
    }
    for (HealthRecord.Report report : encounter.reports) {
      entries.add(report);
      entries.addAll(report.observations);
    }
    for (HealthRecord.Entry entry : entries) {
      entry.start += delta;
      if (entry.stop > 0) {
        entry.stop += delta;
      }
    }
  }

  private static boolean hasObservation(Encounter encounter, String code) {
    for (HealthRecord.Observation observation : encounter.observations) {
      if (observation.codes.size() > 0 && code.equals(observation.codes.get(0).code)) {
        return true;
      }
      for (HealthRecord.Observation part : observation.observations) {
        if (part.codes.size() > 0 && code.equals(part.codes.get(0).code)) {
          return true;
        }
      }
    }
    return false;
  }

  /** Vital signs that the wellness modules did not record are read now. */
  private static void addMissingVitals(Person person, Encounter encounter, long time) {
    vital(person, encounter, time, "8480-6", "Systolic Blood Pressure", "mm[Hg]",
        VitalSign.SYSTOLIC_BLOOD_PRESSURE);
    vital(person, encounter, time, "8462-4", "Diastolic Blood Pressure", "mm[Hg]",
        VitalSign.DIASTOLIC_BLOOD_PRESSURE);
    vital(person, encounter, time, "8867-4", "Heart rate", "/min", VitalSign.HEART_RATE);
    vital(person, encounter, time, "9279-1", "Respiratory rate", "/min",
        VitalSign.RESPIRATION_RATE);
    vital(person, encounter, time, "8302-2", "Body Height", "cm", VitalSign.HEIGHT);
    vital(person, encounter, time, "29463-7", "Body Weight", "kg", VitalSign.WEIGHT);
    vital(person, encounter, time, "39156-5", "Body mass index (BMI) [Ratio]", "kg/m2",
        VitalSign.BMI);
    vital(person, encounter, time, "59408-5",
        "Oxygen saturation in Arterial blood by Pulse oximetry", "%", VitalSign.OXYGEN_SATURATION);
  }

  private static void vital(Person person, Encounter encounter, long time, String code,
      String display, String unit, VitalSign sign) {
    if (hasObservation(encounter, code)) {
      return;
    }
    HealthRecord.Observation observation = encounter.addObservation(
        encounter.start, code, person.getVitalSign(sign, time), display);
    observation.category = VITAL_SIGNS;
    observation.unit = unit;
  }

  /**
   * Count the cover visits of a person on their covers: the attendees of each cover, and those
   * who were referred to the hospital. Call it once per person, when the record is exported.
   *
   * @param record the complete health record of the person
   */
  public static void countExamined(HealthRecord record) {
    for (Encounter encounter : record.encounters) {
      Cover cover = encounter.coverId == null ? null : byId(encounter.coverId);
      if (cover == null) {
        continue;
      }
      cover.examined.incrementAndGet();
      if (referred(encounter)) {
        cover.evaluation.incrementAndGet();
      }
    }
  }
}
