package org.mitre.synthea.modules;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import org.mitre.synthea.TestHelper;
import org.mitre.synthea.engine.Generator;
import org.mitre.synthea.engine.Generator.GeneratorOptions;
import org.mitre.synthea.export.CSVConstants;
import org.mitre.synthea.export.CSVExporter;
import org.mitre.synthea.export.ExtraFields;
import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.agents.Provider;
import org.mitre.synthea.world.concepts.HealthRecord;
import org.mitre.synthea.world.concepts.HealthRecord.Encounter;
import org.mitre.synthea.world.concepts.HealthRecord.Observation;

public class CoversTest {
  @Rule
  public TemporaryFolder tempFolder = new TemporaryFolder();

  private String town;

  /**
   * Load the test properties and switch covers off.
   * @throws Exception on configuration loading error
   */
  @Before
  public void setUp() throws Exception {
    TestHelper.loadTestProperties();
    Generator.DEFAULT_STATE = Config.get("test_state.default", "Massachusetts");
    TestHelper.exportOff();
    town = Config.get("test_town.default", "Bedford");
    // other tests may leave this on, and then a person who dies is replaced by another one
    onlyAlive = Config.get("generate.only_alive_patients");
    Config.set("generate.only_alive_patients", "false");
    Covers.reset();
  }

  /** Switch covers off again. */
  @After
  public void tearDown() {
    Config.set("generate.only_alive_patients", onlyAlive == null ? "false" : onlyAlive);
    Config.set(Covers.SCHEDULE_FILE, "");
    Config.set(Covers.SITES_FILE, "");
    Config.set(Covers.VISITS_FILE, "");
    Config.set(Covers.HOSPITAL_PROCEDURES_FILE, "");
    Config.set("generate.covers.skip_submodules", "");
    Config.set("generate.covers.country", "");
    Config.set("generate.covers.wellness_defer_days", "0");
    Covers.reset();
  }

  /** The end of the simulated time, the same in every generator so that people are comparable. */
  private static final long NOW = 1_780_000_000_000L;

  private static final int PEOPLE = 40;

  private String onlyAlive;

  private Generator generator() {
    GeneratorOptions options = new GeneratorOptions();
    options.referenceTime = NOW;
    options.endTime = NOW;
    options.population = 40;
    options.seed = 7;
    options.clinicianSeed = 7;
    options.city = town;
    options.overflow = false;
    options.minAge = 5;
    options.maxAge = 80;
    return new Generator(options);
  }

  /** Daily covers in the town for the last two years, served by the first provider. */
  private void writeCovers(Provider unit, int days) throws Exception {
    File sites = tempFolder.newFile();
    Files.write(sites.toPath(), ("VILLAGE,AREA,MUNICIPALITY,EXAMLOCATION,LAT,LON,POPULATION,"
        + "FACILITY\n" + town + ",Area,Municipality,Centre of " + town + ",42.5,-71.2,1,"
        + unit.id + "\n").getBytes(StandardCharsets.UTF_8));
    StringBuilder schedule = new StringBuilder("DATE,START,END,VILLAGE,ROUTE,TEAM\n");
    LocalDate today = java.time.Instant.ofEpochMilli(NOW).atZone(ZoneOffset.UTC).toLocalDate();
    for (int i = days; i >= 2; i--) {
      schedule.append(today.minusDays(i)).append(",10:00,12:30,").append(town).append(",R01,")
          .append(unit.id).append("\n");
    }
    File file = tempFolder.newFile();
    Files.write(file.toPath(), schedule.toString().getBytes(StandardCharsets.UTF_8));
    Config.set(Covers.SITES_FILE, sites.getPath());
    Config.set(Covers.SCHEDULE_FILE, file.getPath());
    Config.set("generate.covers.timezone", "UTC");
    Config.set(Covers.VISITS_FILE, "config/gr/covers/visits.csv");
    Config.set(Covers.HOSPITAL_PROCEDURES_FILE, "config/common/covers/hospital_procedures.csv");
    Covers.reset();
  }

  /** The visit steps that the table says can take place at a cover, as module|step. */
  private static Set<String> coverSteps() throws Exception {
    String text = new String(Files.readAllBytes(
        java.nio.file.Paths.get("config/gr/covers/visits.csv")), StandardCharsets.UTF_8);
    Set<String> steps = new TreeSet<>();
    for (java.util.Map<String, String> row : org.mitre.synthea.helpers.SimpleCSV.parse(text)) {
      if ("yes".equals(row.get("VERDICT"))) {
        steps.add(row.get("MODULE") + "|" + row.get("STATE"));
      }
    }
    return steps;
  }

  private static List<String> fingerprint(Person person, long before) {
    List<String> out = new ArrayList<>();
    for (Encounter e : person.record.encounters) {
      if (e.coverId == null && e.start < before) {
        // entries that no encounter claims go to the last one, so only the encounter itself is
        // compared, not what it holds
        out.add(e.start + "|" + e.type + "|" + e.codes.get(0).code + "|" + e.uuid);
      }
    }
    Collections.sort(out);
    return out;
  }

  @Test
  public void coversAreOffByDefault() {
    assertFalse(Covers.enabled());
    assertTrue(Covers.all().isEmpty());
  }

  @Test
  public void nothingChangesBeforeTheFirstCover() throws Exception {
    Generator plain = generator();
    long[] horizon = new long[1];
    List<Person> people = new ArrayList<>();
    for (int i = 0; i < PEOPLE; i++) {
      Person person = plain.generatePerson(i, 1000L + i);
      people.add(person);
      for (Encounter e : person.record.encounters) {
        assertEquals(null, e.coverId);
      }
    }

    Generator withCovers = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    // one week of margin: the step that holds the first cover starts before it
    horizon[0] = Covers.all().get(0).start - TimeUnit.DAYS.toMillis(8);
    int covered = 0;
    int compared = 0;
    for (int i = 0; i < PEOPLE; i++) {
      Person person = withCovers.generatePerson(i, 1000L + i);
      // Synthea replaces a person who does not meet the criteria (for example one who died
      // when only living patients are wanted) by one with another seed, so only the same person
      // is compared
      // The export step trims old history relative to the end of the life, so a person whose
      // death differs is not comparable either
      if (person.attributes.get(Person.ID).equals(people.get(i).attributes.get(Person.ID))
          && java.util.Objects.equals(person.attributes.get(Person.DEATHDATE),
          people.get(i).attributes.get(Person.DEATHDATE))) {
        compared++;
        List<String> expected = fingerprint(people.get(i), horizon[0]);
        List<String> actual = fingerprint(person, horizon[0]);
        for (int k = 0; k < Math.max(expected.size(), actual.size()); k++) {
          assertEquals("person " + i + " differs at encounter " + k, k < expected.size()
              ? expected.get(k) : null, k < actual.size() ? actual.get(k) : null);
        }
      }
      long last = Long.MIN_VALUE;
      for (Encounter e : person.record.encounters) {
        if (e.coverId != null) {
          assertTrue("cover encounters stay in time order", e.start >= last);
          last = e.start;
          covered++;
          assertNotNull(Covers.byId(e.coverId));
          assertTrue(e.type, e.type.equals("ambulatory") || e.type.equals("outpatient")
              || e.type.equals("wellness"));
          for (String code : new String[] {"8480-6", "8462-4", "8867-4", "9279-1", "8302-2",
              "29463-7", "39156-5", "59408-5"}) {
            assertTrue("vital " + code, e.observations.stream().anyMatch(o ->
                o.codes.get(0).code.equals(code) || o.observations.stream()
                    .anyMatch(part -> part.codes.get(0).code.equals(code))));
          }
          for (Observation o : e.observations) {
            assertTrue("inside the exam " + (o.start - e.start) + " " + e.name,
                o.start >= e.start && o.start <= e.stop);
          }
          assertEquals(Covers.byId(e.coverId).facility, e.provider);
          assertTrue(Covers.byId(e.coverId).team.contains(e.clinician));
        }
      }
      if (person.record.encounters.stream().anyMatch(e -> e.coverId != null)) {
        long previous = Long.MIN_VALUE;
        for (Encounter e : person.record.encounters) {
          assertTrue("the encounters of an attendee are in time order", e.start >= previous);
          previous = e.start;
        }
      }
    }
    assertTrue("most people are compared", compared >= PEOPLE / 2);
    assertTrue("some residents attended a cover", covered > 0);
  }

  @Test
  public void coverHasNoLaboratoryReportOrImaging() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    Covers.reset();
    int checkups = 0;
    int withModules = 0;
    for (int i = 0; i < PEOPLE; i++) {
      Person person = g.generatePerson(i, 1000L + i);
      for (Encounter e : person.record.encounters) {
        if (e.coverId == null) {
          continue;
        }
        checkups++;
        assertTrue("reports", e.reports.isEmpty());
        assertTrue("imaging", e.imagingStudies.isEmpty());
        for (HealthRecord.Procedure p : e.procedures) {
          assertFalse("equipment " + p.codes.get(0).display, Covers.hospitalProcedure(p.codes));
        }
        for (Observation o : e.observations) {
          assertTrue("laboratory " + o.codes.get(0).display, !"laboratory".equals(o.category));
        }
        if (e.observations.size() > 7 || !e.medications.isEmpty() || !e.immunizations.isEmpty()
            || !e.procedures.isEmpty()) {
          withModules++;
        }
      }
    }
    assertTrue("covers", checkups > 0);
    assertTrue("the modules ran at the covers", withModules > 0);
  }

  @Test
  public void screeningsAreLeftOutOfACoverAndNothingStraysToOlderVisits() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    Config.set("generate.covers.skip_submodules",
        "encounter/fall_risk_screening,encounter/depression_screening");
    Covers.reset();
    int exams = 0;
    int screeningsElsewhere = 0;
    for (int i = 0; i < PEOPLE; i++) {
      Person person = g.generatePerson(i, 1000L + i);
      for (Encounter e : person.record.encounters) {
        if (e.coverId == null) {
          continue;
        }
        exams++;
        for (HealthRecord.Procedure p : e.procedures) {
          assertTrue("no screening at a cover " + p.codes.get(0).display, !isScreening(p));
        }
      }
      for (Encounter e : person.record.encounters) {
        for (HealthRecord.Procedure p : e.procedures) {
          if (e.coverId == null && isScreening(p)) {
            screeningsElsewhere++;
            assertTrue("a screening is recorded in the visit it belongs to " + e.name,
                p.start < e.start + TimeUnit.DAYS.toMillis(1));
          }
        }
      }
    }
    assertTrue("covers", exams > 0);
    assertTrue("ordinary visits keep their screenings", screeningsElsewhere > 0);
  }

  private static boolean isScreening(HealthRecord.Procedure procedure) {
    String display = procedure.codes.get(0).display;
    return display.contains("Depression screening") || display.contains("Morse Fall Scale");
  }

  @Test
  public void doctorSeesOnePatientAtATimeAndOnlyTheVisitsOfTheTableMove() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    Set<String> steps = coverSteps();
    Set<String> booked = new TreeSet<>();
    int exams = 0;
    int plain = 0;
    for (int i = 0; i < PEOPLE; i++) {
      Person person = g.generatePerson(i, 4000L + i);
      for (Encounter e : person.record.encounters) {
        if (e.coverId == null) {
          plain++;
          continue;
        }
        exams++;
        Covers.Cover cover = Covers.byId(e.coverId);
        assertTrue("inside the cover " + e.name,
            e.start >= cover.start && e.stop <= cover.stop);
        assertTrue("a doctor sees one patient at a time",
            booked.add(e.clinician.getResourceID() + "|" + e.start));
        assertTrue("a visit of the table " + e.name, steps.stream()
            .anyMatch(step -> step.endsWith("|" + e.name)));
      }
    }
    assertTrue("visits moved to covers", exams > 0);
    assertTrue("other visits stay where they were", plain > exams);
  }

  @Test
  public void personInHospitalDoesNotGoToACover() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 3);
    Covers.Cover cover = Covers.all().get(0);
    String[] step = coverSteps().iterator().next().split("\\|");
    long from = cover.start - TimeUnit.DAYS.toMillis(1);
    long to = cover.stop + TimeUnit.HOURS.toMillis(1);
    Config.set(Covers.SCHEDULE_FILE, "");
    Covers.reset();
    List<Person> people = new ArrayList<>();
    for (int i = 0; people.size() < 2 && i < PEOPLE; i++) {
      Person person = g.generatePerson(i, 5000L + i);
      if (person.alive(cover.stop)) {
        people.add(person);
      }
    }
    assertEquals(2, people.size());
    Encounter stay = people.get(0).record.encounterStart(cover.start - TimeUnit.HOURS.toMillis(1),
        HealthRecord.EncounterType.INPATIENT);
    stay.stop = cover.stop + TimeUnit.HOURS.toMillis(1);
    stay.ended = true;
    writeCovers(Provider.getProviderList().get(0), 3);
    for (Person person : people) {
      person.attributes.put(Person.CITY, town);
      Covers.begin(person, from, to);
    }
    assertFalse("the person in hospital stays", Covers.plan(people.get(0), from, step[0], step[1],
        HealthRecord.EncounterType.AMBULATORY));
    assertFalse("a step that is not in the table stays", Covers.plan(people.get(1), from,
        step[0], "No such step", HealthRecord.EncounterType.AMBULATORY));
    assertFalse("a virtual visit stays", Covers.plan(people.get(1), from, step[0], step[1],
        HealthRecord.EncounterType.VIRTUAL));
    assertTrue("the other person goes", Covers.plan(people.get(1), from, step[0], step[1],
        HealthRecord.EncounterType.AMBULATORY));
    assertNotNull(Covers.planned(people.get(1)));
  }

  @Test
  public void everyCoverHasAStableIdAndVisitNumbers() throws Exception {
    generator();
    writeCovers(Provider.getProviderList().get(0), 5);
    List<Covers.Cover> covers = Covers.all();
    assertEquals(4, covers.size());
    Set<String> ids = new TreeSet<>();
    for (int i = 0; i < covers.size(); i++) {
      assertEquals(i + 1, covers.get(i).visitNumber);
      ids.add(covers.get(i).id);
      assertEquals(town, covers.get(i).village);
      assertEquals(covers.get(i).start + 150 * 60 * 1000L, covers.get(i).stop);
    }
    assertEquals(4, ids.size());
    Covers.reset();
    assertEquals(ids, new TreeSet<>(Covers.all().stream().map(c -> c.id)
        .collect(java.util.stream.Collectors.toList())));
  }

  @Test
  public void coversFileHasTheCountryAndEmptyRemarks() throws Exception {
    generator();
    writeCovers(Provider.getProviderList().get(0), 3);
    Config.set("generate.covers.country", "GR");
    String[] header = CSVConstants.COVER_HEADER_LINE.trim().split(",", -1);
    String[] row = CSVExporter.coverLine(Covers.all().get(0)).trim().split(",", -1);
    assertEquals(header.length, row.length);
    assertEquals("COUNTRY", header[header.length - 2]);
    assertEquals("REMARKS", header[header.length - 1]);
    assertEquals("GR", row[row.length - 2]);
    assertEquals("", row[row.length - 1]);
  }

  @Test
  public void encounterFileHasTheReferralColumnsWhenCoversAreOn() throws Exception {
    generator();
    Config.set(ExtraFields.PROPERTY, "true");
    try {
      assertEquals(",DISCHARGE", ExtraFields.csvHeader(CSVConstants.ENCOUNTER_KEY));
      writeCovers(Provider.getProviderList().get(0), 3);
      assertEquals(",DISCHARGE,COVER,COVER_NOTE,FURTHER_EVALUATION,FURTHER_EVALUATION_NOTE",
          ExtraFields.csvHeader(CSVConstants.ENCOUNTER_KEY));
    } finally {
      Config.set(ExtraFields.PROPERTY, "false");
    }
  }

  @Test
  public void coverAddsNoClinicalRulesExceptTheEquipmentRule() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    Covers.reset();
    int exams = 0;
    for (int i = 0; i < PEOPLE; i++) {
      Person person = g.generatePerson(i, 1000L + i);
      for (Encounter e : person.record.encounters) {
        if ("Referral from community cover".equals(e.name)) {
          throw new AssertionError("a cover causes no hospital visit of its own");
        }
        if (e.coverId == null) {
          continue;
        }
        exams++;
        assertTrue(e.coverNote.startsWith("Community cover exam in " + town));
        assertTrue(e.coverNote, e.coverNote.contains("Blood pressure"));
        for (Observation o : e.observations) {
          assertTrue("no finding of the project", !"exam".equals(o.category));
        }
        boolean referral = false;
        for (HealthRecord.Procedure p : e.procedures) {
          if (Covers.REFERRAL.code.equals(p.codes.get(0).code)) {
            assertFalse("a referral names the test", p.reasons.isEmpty());
          }
          referral |= p.codes.get(0).display.toLowerCase().contains("referral");
        }
        assertEquals(referral, Covers.referred(e));
        assertEquals(referral, !Covers.referralText(e).isEmpty());
        assertTrue(Covers.note(e), referral
            ? Covers.note(e).contains("Referred for further evaluation (")
            : Covers.note(e).endsWith("No referral."));
      }
    }
    assertTrue("covers", exams > 0);
  }

  /**
   * A table in which every visit without a timed procedure may move, the hospital-only list
   * ignored, so that the visits that reach a test (rare in the real table) are covered too.
   */
  private void writeOpenVisits() throws Exception {
    String text = new String(Files.readAllBytes(
        java.nio.file.Paths.get("config/gr/covers/visits.csv")), StandardCharsets.UTF_8);
    StringBuilder out = new StringBuilder("MODULE,STATE,VERDICT\n");
    for (java.util.Map<String, String> row : org.mitre.synthea.helpers.SimpleCSV.parse(text)) {
      boolean open = "0".equals(row.get("TIMED"))
          && !("check".equals(row.get("KIND")) && !"0".equals(row.get("TESTS")));
      out.append(row.get("MODULE")).append(',').append(row.get("STATE")).append(',')
          .append(open ? "yes" : "no").append('\n');
    }
    File file = tempFolder.newFile();
    Files.write(file.toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
    Config.set(Covers.VISITS_FILE, file.getPath());
    Covers.reset();
  }

  @Test
  public void moduleWaitsForTheHospitalAndGoesOnThere() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    writeOpenVisits();
    int referred = 0;
    int visits = 0;
    int resumed = 0;
    int onTime = 0;
    for (int i = 0; i < 6 * PEOPLE; i++) {
      Person person = g.generatePerson(i, 1000L + i);
      List<Encounter> list = person.record.encounters;
      for (int k = 0; k < list.size(); k++) {
        Encounter exam = list.get(k);
        if (exam.coverId == null) {
          continue;
        }
        HealthRecord.Procedure referral = null;
        for (HealthRecord.Procedure p : exam.procedures) {
          if (Covers.REFERRAL.code.equals(p.codes.get(0).code)) {
            referral = p;
          }
        }
        if (referral == null) {
          continue;
        }
        referred++;
        Encounter visit = null;
        for (int j = k + 1; j < list.size() && visit == null; j++) {
          Encounter other = list.get(j);
          if (other.coverId == null && other.start > exam.start
              && (Covers.REFERRAL_VISIT.equals(other.name) || other.type.equals("wellness"))) {
            visit = other;
          }
        }
        if (visit == null || !Covers.REFERRAL_VISIT.equals(visit.name)) {
          // a routine wellness visit that came first has seen the referral
          continue;
        }
        boolean again = false;
        for (Encounter other : list) {
          again |= other != exam && other.coverId != null && Covers.referred(other)
              && other.start > exam.start && other.start < visit.start;
        }
        for (Encounter other : list) {
          // a hospital stay in between holds the person, and the visit waits for the end of it
          again |= other.type.equals("inpatient") && other.start > exam.start
              && other.start < visit.start;
        }
        if (again) {
          // a second referral or a hospital stay before the visit moves its date
          continue;
        }
        visits++;
        long days = TimeUnit.MILLISECONDS.toDays(visit.start - exam.start);
        // a hospital stay or a busy day can hold the visit back, so it is counted, not required
        assertTrue("the visit comes after a day: " + days, days >= 1);
        if (days <= 14) {
          onTime++;
        }
        assertEquals(Covers.byId(exam.coverId).facility, visit.provider);
        assertEquals("outpatient", visit.type);
        assertEquals(Covers.CONSULTATION.code, visit.codes.get(0).code);
        assertTrue("not a wellness visit", visit.immunizations.isEmpty());
        for (HealthRecord.Code reason : referral.reasons) {
          boolean done = visit.observations.stream()
              .anyMatch(o -> o.codes.get(0).code.equals(reason.code))
              || visit.reports.stream().anyMatch(r -> r.codes.get(0).code.equals(reason.code))
              || visit.imagingStudies.size() > 0;
          if (done) {
            resumed++;
          }
        }
      }
    }
    assertTrue("people were referred", referred > 0);
    assertTrue("they had the referral visit", visits > 0);
    assertTrue("most visits come within 14 days: " + onTime + " of " + visits,
        onTime * 4 >= visits * 3);
    assertTrue("a waiting module went on at the hospital", resumed > 0);
  }

  @Test
  public void wellnessVisitAtACoverCountsAsTheWellnessVisit() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    int wellness = 0;
    int referred = 0;
    int vaccinated = 0;
    for (int i = 0; i < 3 * PEOPLE; i++) {
      Person person = g.generatePerson(i, 1000L + i);
      List<Encounter> list = person.record.encounters;
      for (int k = 0; k < list.size(); k++) {
        Encounter e = list.get(k);
        if (e.coverId == null || !e.type.equals("wellness")) {
          continue;
        }
        wellness++;
        assertTrue("from the minimum age", person.ageInYears(e.start) >= 65);
        assertEquals("Encounter Module Scheduled Wellness", e.name);
        assertEquals(Covers.byId(e.coverId).facility, e.provider);
        assertTrue("no screening at a cover",
            e.reports.isEmpty() && e.imagingStudies.isEmpty());
        referred += Covers.referred(e) ? 1 : 0;
        vaccinated += e.immunizations.isEmpty() ? 0 : 1;
        // the visit is the person's wellness visit: no other wellness visit follows within a month
        for (int j = k + 1; j < list.size(); j++) {
          Encounter next = list.get(j);
          if (next.type.equals("wellness") && next.coverId == null) {
            assertTrue("the wellness clock is reset " + e.start,
                next.start - e.start > TimeUnit.DAYS.toMillis(28));
            break;
          }
        }
      }
    }
    assertTrue("wellness visits took place at covers", wellness > 0);
    assertTrue("they refer for tests", referred > 0);
    assertTrue("they vaccinate", vaccinated > 0);
  }

  @Test
  public void proceduresThatNeedEquipmentAreHospitalProcedures() throws Exception {
    writeCovers(Provider.getProviderList().get(0), 10);
    HealthRecord.Code spirometry = new HealthRecord.Code("SNOMED-CT", "127783003", "Spirometry");
    HealthRecord.Code injection = new HealthRecord.Code("SNOMED-CT", "76601001", "Injection");
    assertTrue(Covers.hospitalProcedure(java.util.Arrays.asList(injection, spirometry)));
    assertFalse(Covers.hospitalProcedure(java.util.Arrays.asList(injection)));
    Config.set(Covers.SCHEDULE_FILE, "");
    assertFalse("nothing is held when covers are off",
        Covers.hospitalProcedure(java.util.Arrays.asList(spirometry)));
  }

  @Test
  public void wellnessWaitsForTheNextCoverOnlyInsideTheDeferralWindow() throws Exception {
    Provider unit = Provider.getProviderList().get(0);
    writeCovers(unit, 2);
    File sites = tempFolder.newFile();
    Files.write(sites.toPath(), ("VILLAGE,AREA,MUNICIPALITY,EXAMLOCATION,LAT,LON,POPULATION,"
        + "FACILITY\n" + town + ",Area,Municipality,Centre of " + town + ",42.5,-71.2,1,"
        + unit.id + "\n").getBytes(StandardCharsets.UTF_8));
    File schedule = tempFolder.newFile();
    LocalDate day = java.time.Instant.ofEpochMilli(NOW).atZone(ZoneOffset.UTC).toLocalDate()
        .minusDays(100);
    Files.write(schedule.toPath(), ("DATE,START,END,VILLAGE,ROUTE,TEAM\n" + day + ",10:00,12:30,"
        + town + ",R01," + unit.id + "\n").getBytes(StandardCharsets.UTF_8));
    Config.set(Covers.SITES_FILE, sites.getPath());
    Config.set(Covers.SCHEDULE_FILE, schedule.getPath());
    Config.set("generate.covers.wellness_defer_days", "14");
    Covers.reset();
    long cover = day.atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
    long week = TimeUnit.DAYS.toMillis(7);
    Person old = new Person(1);
    old.attributes.put(Person.CITY, town);
    old.attributes.put(Person.BIRTHDATE, cover - TimeUnit.DAYS.toMillis(70 * 365L));
    Covers.begin(old, cover - 2 * week, cover - week);
    assertTrue("the cover is within 14 days after the step", Covers.defersWellness(old,
        cover - 2 * week));
    Covers.begin(old, cover - week / 2, cover + week / 2);
    assertFalse("a cover falls in the step, so the visit is planned there",
        Covers.defersWellness(old, cover - week / 2));
    Covers.begin(old, cover - 5 * week, cover - 4 * week);
    assertFalse("the cover is too far away", Covers.defersWellness(old, cover - 5 * week));
    Person young = new Person(2);
    young.attributes.put(Person.CITY, town);
    young.attributes.put(Person.BIRTHDATE, cover - TimeUnit.DAYS.toMillis(30 * 365L));
    Covers.begin(young, cover - 2 * week, cover - week);
    assertFalse("under the age for a wellness visit at a cover",
        Covers.defersWellness(young, cover - 2 * week));
    Config.set("generate.covers.wellness_defer_days", "0");
    Covers.reset();
    Covers.begin(old, cover - 2 * week, cover - week);
    assertFalse("no deferral when the property is 0", Covers.defersWellness(old,
        cover - 2 * week));
  }
}
