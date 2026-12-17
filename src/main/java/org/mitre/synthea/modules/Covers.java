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
 * <p>A cover does not draw its patients by chance. The visits that the modules plan anyway (a
 * symptom visit, a problem visit, a regular check) take place at a cover when the table in
 * {@code generate.covers.visits_file} says that nothing in the visit needs more than a doctor with
 * minimal equipment, the person lives in a settlement with a cover that week, and a doctor has a
 * free quarter-hour ({@link #visit}). The visit is then a real encounter of the record, with the
 * cover's doctor and unit, and the module goes on in it as at any visit: it diagnoses and
 * prescribes. It is moved to the date of the cover when the step ends ({@link #end}). A cover has
 * no laboratory and no imaging, so a module that reaches a laboratory test, a report or an
 * imaging study waits there ({@link #holdsTest}), the person is referred to the hospital, and
 * the module goes on at the visit there, 1 to 14 days later. Diagnoses, prescriptions,
 * vaccinations and referrals come only from what the modules do and from that rule. The doctor
 * adds the vital signs that no module recorded and a description.
 *
 * <p>Covers are off unless {@code generate.covers.schedule_file} is set. The sites file has the
 * columns VILLAGE, AREA, MUNICIPALITY, EXAMLOCATION, LAT, LON, POPULATION, FACILITY (the id of a
 * provider). The schedule file has DATE, START, END (local time), VILLAGE, ROUTE and TEAM (the
 * doctors of the team, written HOSPITAL#n for doctor n of a hospital). Further properties:
 * {@code generate.covers.timezone}, {@code visits_file}, {@code wellness_min_age} and
 * {@code skip_submodules}.
 */
public final class Covers {
  /** Property: the sites file. */
  public static final String SITES_FILE = "generate.covers.sites_file";
  /** Property: the diagnostic procedures that need equipment a cover does not have. */
  public static final String HOSPITAL_PROCEDURES_FILE = "generate.covers.hospital_procedures_file";
  /** Property: the table of the visit steps that can take place at a cover. */
  public static final String VISITS_FILE = "generate.covers.visits_file";
  /** Property: the schedule file. Covers are off when it is empty. */
  public static final String SCHEDULE_FILE = "generate.covers.schedule_file";
  /**
   * Value of the category of the vital sign observations of a cover.
   */
  public static final String VITAL_SIGNS = "vital-signs";
  /** SNOMED CT: patient referral, for a test that a cover cannot do. */
  public static final Code REFERRAL = new Code("SNOMED-CT", "3457005",
      "Patient referral (procedure)");
  /** The name that holds the encounter of the hospital visit after a referral from a cover. */
  public static final String REFERRAL_VISIT = "Cover referral visit";
  /** SNOMED CT: consultation for treatment, the hospital visit after a referral. */
  public static final Code CONSULTATION = new Code("SNOMED-CT", "698314001",
      "Consultation for treatment (procedure)");
  /** Attribute: the id of the cover whose exam is going on. */
  private static final String ACTIVE = "cover_exam_active";
  /** Attribute: the time of the exam inside the cover. */
  private static final String ACTIVE_START = "cover_exam_start";
  /** Attribute: the cover and the cell of a visit that is about to start at a cover. */
  private static final String PLANNED = "cover_planned";
  /** Attribute: the modules that wait for a test that a cover cannot do. */
  private static final String WAITING = "cover_waiting_modules";
  /** Attribute: the time of the cover exam that referred the person to the hospital. */
  private static final String REFERRED_FROM = "cover_referred_from";
  /** Attribute: the id of the cover that referred the person to the hospital. */
  private static final String REFERRED_BY = "cover_referred_by";
  /** Attribute: the start of the step that is going on, in milliseconds. */
  private static final String WINDOW_FROM = "cover_window_from";
  /** Attribute: the starts of the steps in which the person had a wellness visit at a cover. */
  private static final String EXAM_STEPS = "cover_exam_steps";
  /** How long after the start of its step the states of a cover wellness visit have their time. */
  private static final long EXAM_FLOW_MILLIS = TimeUnit.DAYS.toMillis(1);
  /** Attribute: the end of the step that is going on, in milliseconds. */
  private static final String WINDOW_TO = "cover_window_to";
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
        int visitNumber, Provider facility, List<Clinician> team) {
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
    }
  }

  /** The covers of a run, by settlement and in order. */
  private static final class Schedule {
    final Map<String, TreeMap<Long, Cover>> byVillage = new HashMap<>();
    final Map<String, Cover> byId = new HashMap<>();
    final List<Cover> all = new ArrayList<>();
    /** The youngest age at which the routine wellness visit takes place at a cover. */
    final int wellnessMinAge = Config.getAsInteger("generate.covers.wellness_min_age", 65);
    final long wellnessDeferMillis = TimeUnit.DAYS.toMillis(
        Config.getAsInteger("generate.covers.wellness_defer_days", 0));
    /** The visit steps that can take place at a cover: module name, then step names. */
    final Map<String, Set<String>> visits = new HashMap<>();
    /** The codes of the procedures that need a laboratory or equipment (spirometry, scans). */
    final Set<String> hospitalProcedures = new HashSet<>();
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
    Map<String, Map<String, String>> sites = new HashMap<>();
    for (Map<String, String> site : read(Config.get(SITES_FILE))) {
      sites.put(site.get("VILLAGE"), site);
    }
    Map<String, Provider> providers = new HashMap<>();
    for (Provider provider : Provider.getProviderList()) {
      providers.put(provider.id, provider);
    }
    String visitsFile = Config.get(VISITS_FILE, "");
    if (!visitsFile.isEmpty()) {
      for (Map<String, String> row : read(visitsFile)) {
        if ("yes".equals(row.get("VERDICT"))) {
          result.visits.computeIfAbsent(row.get("MODULE"), m -> new HashSet<>())
              .add(row.get("STATE"));
        }
      }
    }
    String proceduresFile = Config.get(HOSPITAL_PROCEDURES_FILE, "");
    if (!proceduresFile.isEmpty()) {
      for (Map<String, String> row : read(proceduresFile)) {
        result.hospitalProcedures.add(row.get("CODE"));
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
      int visit = visits.merge(row.get("VILLAGE"), 1, Integer::sum);
      Cover cover = new Cover(id, site, row, start, stop, visit, facility, team);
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
   * Whether the person is in a cover exam now: the visit that is going on is held at a cover.
   * @param person the person
   * @param time the time of a state
   * @return true while a visit that takes place at a cover is open
   */
  @SuppressWarnings("unchecked")
  public static boolean inExam(Person person, long time) {
    if (active(person) && person.hasCurrentEncounter()) {
      List<Encounter> encounters = person.record.encounters;
      Encounter last = encounters.isEmpty() ? null : encounters.get(encounters.size() - 1);
      if (last != null && last.coverId != null && !last.ended) {
        return true;
      }
    }
    // a wellness visit has modules that go on in a later step, with the time of the visit
    Object steps = person.attributes.get(EXAM_STEPS);
    if (steps != null) {
      for (Long from : (List<Long>) steps) {
        if (time >= from && time < from + EXAM_FLOW_MILLIS) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Whether a procedure needs a laboratory or equipment that a cover does not have (spirometry,
   * a bone density scan, a culture), so that it waits for the hospital like a laboratory test.
   *
   * @param codes the codes of the procedure
   * @return true if one of them is in the file {@code generate.covers.hospital_procedures_file}
   */
  public static boolean hospitalProcedure(List<Code> codes) {
    if (!enabled()) {
      return false;
    }
    Set<String> list = schedule().hospitalProcedures;
    for (Code code : codes) {
      if (list.contains(code.code)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether a state that needs a laboratory or imaging has to wait. A cover has none, so a module
   * that reaches such a state in a cover exam waits there, the person is referred to the hospital
   * and the module goes on at the hospital visit that follows ({@link #referralDue}), or at the
   * next wellness visit if that comes first.
   *
   * @param person the person
   * @param time the time of the state
   * @param module the name of the module (or submodule) that holds the state
   * @param test the code of the test, for the referral
   * @return true if the state must wait
   */
  @SuppressWarnings("unchecked")
  public static boolean holdsTest(Person person, long time, String module, Code test) {
    Set<String> waiting = (Set<String>) person.attributes.get(WAITING);
    if (inExam(person, time)) {
      if (waiting == null) {
        waiting = new HashSet<>();
        person.attributes.put(WAITING, waiting);
      }
      waiting.add(module);
      refer(person, test);
      if (person.hasCurrentEncounter() && active(person)
          && !EncounterModule.NAME.equals(person.getCurrentEncounterModule())) {
        // the visit of a module ends here, the person is free to go to the hospital. A wellness
        // visit goes on, because the other modules of the check-up still have their part
        Encounter exam = person.record.encounters.get(person.record.encounters.size() - 1);
        person.record.encounterEnd(time, EncounterType.fromString(exam.type));
        person.releaseCurrentEncounter(time, person.getCurrentEncounterModule());
      }
      return true;
    }
    if (waiting == null || !waiting.contains(module)) {
      return false;
    }
    if (!active(person) && person.hasCurrentEncounter() && (
        REFERRAL_VISIT.equals(person.getCurrentEncounterModule())
        || EncounterModule.NAME.equals(person.getCurrentEncounterModule())
        && Boolean.TRUE.equals(person.attributes.get(EncounterModule.ACTIVE_WELLNESS_ENCOUNTER)))) {
      waiting.remove(module);
      return false;
    }
    return true;
  }

  /** Refer the person to the hospital for a test that the cover cannot do. */
  private static void refer(Person person, Code test) {
    Encounter exam = null;
    for (int i = person.record.encounters.size() - 1; i >= 0 && exam == null; i--) {
      if (person.record.encounters.get(i).coverId != null) {
        exam = person.record.encounters.get(i);
      }
    }
    if (exam == null) {
      return;
    }
    HealthRecord.Procedure referral = null;
    for (HealthRecord.Procedure procedure : exam.procedures) {
      if (REFERRAL.code.equals(procedure.codes.get(0).code)) {
        referral = procedure;
      }
    }
    if (referral == null) {
      referral = person.record.new Procedure(exam.start, REFERRAL.display);
      referral.codes.add(REFERRAL);
      exam.procedures.add(referral);
      exam.claim.addLineItem(referral);
      person.attributes.put(REFERRED_FROM, person.attributes.containsKey(ACTIVE_START)
          ? person.attributes.get(ACTIVE_START) : exam.start);
      person.attributes.put(REFERRED_BY, exam.coverId);
    }
    for (Code reason : referral.reasons) {
      if (reason.code.equals(test.code)) {
        return;
      }
    }
    referral.reasons.add(test);
  }

  /**
   * Whether the referral from a cover calls for a visit at the hospital now: one day after the
   * exam at the earliest, at the first step that starts after that.
   * @param person the person
   * @param time the start of the step
   * @return true if the person was referred and the visit has not happened yet
   */
  public static boolean referralDue(Person person, long time) {
    Object from = person.attributes.get(REFERRED_FROM);
    return from != null && time >= (Long) from + TimeUnit.DAYS.toMillis(1);
  }

  /**
   * The hospital to which the person was referred, if the referral has not been seen yet.
   * @param person the person
   * @return the hospital that sent the team, or null
   */
  public static Provider referralProvider(Person person) {
    Object id = person.attributes.get(REFERRED_BY);
    Cover cover = id == null ? null : byId((String) id);
    return cover == null ? null : cover.facility;
  }

  /**
   * The referral was seen: the visit at the hospital has started, or a wellness visit came first.
   * @param person the person
   */
  public static void referralSeen(Person person) {
    person.attributes.remove(REFERRED_FROM);
    person.attributes.remove(REFERRED_BY);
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
   * Note the window of the step that is about to run, so that a visit that a module starts in it
   * can move to a cover of the same step ({@link #plan}).
   *
   * @param person the person, already updated for the step
   * @param from start of the step window, in milliseconds
   * @param to end of the step window (exclusive), in milliseconds
   */
  public static void begin(Person person, long from, long to) {
    if (enabled()) {
      person.attributes.put(WINDOW_FROM, from);
      person.attributes.put(WINDOW_TO, to);
    }
  }

  /**
   * Decide whether a visit that a module is about to start takes place at a cover. It does if the
   * table of visits says that the step can ({@code generate.covers.visits_file}), the person
   * lives in a settlement that has a cover later in the step, and a doctor of the team has a free
   * quarter-hour in which the person has no other visit. The choice is kept until
   * {@link #started}, which the caller runs after the encounter was created.
   *
   * @param person the person
   * @param time the time the visit would start
   * @param module the name of the module that holds the step
   * @param step the name of the Encounter state
   * @param type the type of the visit
   * @return true if the visit moves to a cover
   */
  public static boolean plan(Person person, long time, String module, String step,
      EncounterType type) {
    person.attributes.remove(PLANNED);
    if (!enabled() || type == EncounterType.VIRTUAL || person.attributes.get(WINDOW_TO) == null
        || active(person)) {
      return false;
    }
    Schedule s = schedule();
    Set<String> steps = s.visits.get(module);
    Object city = person.attributes.get(Person.CITY);
    if (steps == null || !steps.contains(step) || city == null) {
      return false;
    }
    if (EncounterModule.WELLNESS_VISIT.equals(step) && person.ageInYears(time) < s.wellnessMinAge) {
      // younger residents keep their check-up at the unit, where the children follow the
      // vaccination programme and the adults can travel
      return false;
    }
    NavigableMap<Long, Cover> covers = s.byVillage.get(city);
    if (covers == null) {
      return false;
    }
    long to = (Long) person.attributes.get(WINDOW_TO);
    for (Cover cover : covers.subMap(time, true, to, false).values()) {
      if (!person.alive(cover.start)) {
        continue;
      }
      DefaultRandomNumberGenerator random = new DefaultRandomNumberGenerator(
          (person.attributes.get(Person.ID) + "|" + cover.id + "|" + step).hashCode());
      // a free quarter-hour of one doctor inside the exam period: a doctor sees one patient at
      // a time, and the person is in one place at a time
      int doctors = cover.team.size();
      int cells = (int) Math.max(1, (cover.stop - cover.start) / VISIT_MILLIS) * doctors;
      int first = random.randInt(cells);
      for (int k = 0; k < cells; k++) {
        int cell = (first + k) % cells;
        long slot = cover.start + (long) (cell / doctors) * VISIT_MILLIS;
        if (!busy(person, slot) && cover.book(cell)) {
          person.attributes.put(PLANNED, new Object[] {cover.id, cell});
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Whether the routine wellness visit of a person waits for the next cover of their settlement.
   * It does when the person is old enough for a wellness visit at a cover, lives in a settlement
   * with covers, no cover of it falls in this step and one falls within
   * {@code generate.covers.wellness_defer_days} after the step. The visit stays due, so it is
   * created in the first step with a cover. Other visits are never delayed.
   *
   * @param person the person
   * @param time the time of the step
   * @return true if the wellness visit is not created in this step
   */
  public static boolean defersWellness(Person person, long time) {
    if (!enabled() || person.attributes.get(WINDOW_TO) == null || active(person)) {
      return false;
    }
    Schedule s = schedule();
    Object city = person.attributes.get(Person.CITY);
    if (s.wellnessDeferMillis <= 0 || city == null || person.ageInYears(time) < s.wellnessMinAge) {
      return false;
    }
    NavigableMap<Long, Cover> covers = s.byVillage.get(city);
    if (covers == null) {
      return false;
    }
    long to = (Long) person.attributes.get(WINDOW_TO);
    if (!covers.subMap(time, true, to, false).isEmpty()) {
      return false;
    }
    return !covers.subMap(to, true, to + s.wellnessDeferMillis, false).isEmpty();
  }

  /**
   * The cover where the visit that is about to be created takes place.
   * @param person the person
   * @return the cover, or null if the visit does not move to a cover
   */
  public static Cover planned(Person person) {
    Object plan = person.attributes.get(PLANNED);
    return plan == null ? null : byId((String) ((Object[]) plan)[0]);
  }

  /**
   * The doctor of the visit that is about to be created at a cover.
   * @param person the person
   * @return the doctor
   */
  public static Clinician plannedDoctor(Person person) {
    Object[] plan = (Object[]) person.attributes.get(PLANNED);
    Cover cover = planned(person);
    int cell = (Integer) plan[1];
    Clinician doctor = cover.team.get(cell % cover.team.size());
    doctor.incrementEncounters();
    return doctor;
  }

  /**
   * Mark the visit that was just created as a visit at the planned cover. It is moved to the date
   * of the cover when the step ends ({@link #end}).
   *
   * @param person the person
   * @param encounter the visit, created with the doctor and the unit of the cover
   */
  @SuppressWarnings("unchecked")
  public static void started(Person person, Encounter encounter) {
    Object[] plan = (Object[]) person.attributes.remove(PLANNED);
    if (plan == null || encounter == null) {
      return;
    }
    Cover cover = byId((String) plan[0]);
    int cell = (Integer) plan[1];
    encounter.coverId = cover.id;
    if (EncounterType.WELLNESS.toString().equals(encounter.type)) {
      ((List<Long>) person.attributes.computeIfAbsent(EXAM_STEPS, k -> new ArrayList<Long>()))
          .add((Long) person.attributes.get(WINDOW_FROM));
    }
    person.attributes.put(ACTIVE, cover.id);
    person.attributes.put(ACTIVE_START,
        cover.start + (long) (cell / cover.team.size()) * VISIT_MILLIS);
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
        String text = display.replaceAll(" \\(.*\\)$", "").toLowerCase();
        if (REFERRAL.code.equals(procedure.codes.get(0).code) && procedure.reasons != null
            && !procedure.reasons.isEmpty()) {
          List<String> tests = new ArrayList<>();
          for (Code reason : procedure.reasons) {
            tests.add(reason.display.replaceAll(" \\(.*\\)$", "").toLowerCase());
          }
          text += " for " + String.join(" and ", tests);
        }
        referrals.add(text);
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
  static void shift(Encounter encounter, long delta) {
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
