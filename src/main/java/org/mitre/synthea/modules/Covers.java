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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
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
 * nearby units travels to the settlement on a fixed schedule and examines the residents who come.
 *
 * <p>A cover is an addition to the simulation, never a change of it. The residents' normal care is
 * simulated as usual. At the step that contains a cover, a resident may attend, with a probability
 * drawn from a random generator that belongs to the person and the cover (so the simulated life
 * does not change). The visit is a short ambulatory encounter with vital signs only. It is kept in
 * a side list of the health record and merged into the record after the simulation, so that no
 * module ever sees it.
 *
 * <p>Covers are off unless {@code generate.covers.schedule_file} is set. The sites file has the
 * columns VILLAGE, AREA, MUNICIPALITY, EXAMLOCATION, LAT, LON, POPULATION, FACILITY (the id of a
 * provider). The schedule file has DATE, START, END (local time), VILLAGE, ROUTE and TEAM (provider
 * ids separated by ";", the first is the serving unit). Further properties: {@code
 * generate.covers.timezone}, {@code generate.covers.attendance} (probability that a resident aged
 * from {@code age_minimum} attends one cover), {@code older_age} and {@code older_factor} (older
 * residents attend more often) and {@code max_expected_attendees} (the attendance rate of a village
 * is lowered so that this many people are expected at one cover).
 */
public final class Covers {
  /** Property: the sites file. */
  public static final String SITES_FILE = "generate.covers.sites_file";
  /** Property: the schedule file. Covers are off when it is empty. */
  public static final String SCHEDULE_FILE = "generate.covers.schedule_file";
  /** Value of the {@code category} of the observations of a cover. */
  public static final String VITAL_SIGNS = "vital-signs";
  /** SNOMED CT: encounter for check up. */
  public static final Code EXAM = new Code("SNOMED-CT", "185349003",
      "Encounter for check up (procedure)");
  /** The share of older residents assumed when the attendance of a village is capped. */
  private static final double OLDER_SHARE = 0.25;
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
   * Let the person attend the covers of their settlement that start in [from, to).
   *
   * @param person the person, already updated for the step
   * @param from start of the step window, in milliseconds
   * @param to end of the step window (exclusive), in milliseconds
   */
  public static void process(Person person, long from, long to) {
    if (!enabled()) {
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
        attend(person, cover, from, random);
      }
    }
  }

  private static void attend(Person person, Cover cover, long time,
      DefaultRandomNumberGenerator random) {
    // Whatever the encounter draws from the person's generator is undone, and its entries take
    // their identifiers from the cover's generator: the person's life stays exactly as it was.
    Object state = person.saveRandomState();
    HealthRecord.setIndependentIds(random);
    try {
      visit(person, cover, time, random);
    } finally {
      HealthRecord.setIndependentIds(null);
      person.restoreRandomState(state);
    }
  }

  private static void visit(Person person, Cover cover, long time,
      DefaultRandomNumberGenerator random) {
    // a quarter-hour slot inside the exam period
    long slots = Math.max(1, (cover.stop - cover.start) / VISIT_MILLIS);
    long start = cover.start + (long) (random.rand() * slots) * VISIT_MILLIS;
    // created at the time of the step, when the person's insurance plan is known, then moved
    Encounter encounter = person.record.new Encounter(time, EncounterType.AMBULATORY.toString());
    encounter.start = start;
    encounter.stop = start + VISIT_MILLIS;
    encounter.codes.add(EXAM);
    encounter.name = "Community cover exam";
    encounter.provider = cover.facility;
    encounter.clinician = cover.team.get(random.randInt(cover.team.size()));
    encounter.coverId = cover.id;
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
    cover.facility.incrementEncounters(EncounterType.AMBULATORY, Utilities.getYear(start));
    encounter.clinician.incrementEncounters();
    person.record.addCoverEncounter(encounter, start + VISIT_MILLIS);
  }

  private static void vital(Person person, Encounter encounter, long time, String code,
      String display, String unit, VitalSign sign) {
    HealthRecord.Observation observation = encounter.addObservation(
        encounter.start, code, person.getVitalSign(sign, time), display);
    observation.category = VITAL_SIGNS;
    observation.unit = unit;
  }

  /**
   * Count the cover visits of a person on their covers: the attendees of each cover, and those who
   * have a later visit (not a wellness visit and not a cover) within thirty days.
   * Call it once per person, when the record is exported.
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
      long limit = encounter.start + TimeUnit.DAYS.toMillis(30);
      for (Encounter other : record.encounters) {
        if (other.coverId == null && other.start > encounter.start && other.start <= limit
            && !EncounterType.WELLNESS.toString().equalsIgnoreCase(other.type)) {
          cover.evaluation.incrementAndGet();
          break;
        }
      }
    }
  }
}
