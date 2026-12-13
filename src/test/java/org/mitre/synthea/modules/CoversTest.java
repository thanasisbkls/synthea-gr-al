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
    Config.set("generate.covers.attendance", "0.06");
    Config.set("generate.covers.modules", "");
    Config.set("generate.covers.skip_submodules", "");
    Config.set("generate.covers.country", "");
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
    Config.set("generate.covers.attendance", "0.5");
    Config.set("generate.covers.max_expected_attendees", "1000000");
    Covers.reset();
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
          assertEquals("wellness", e.type);
          for (String code : new String[] {"8480-6", "8462-4", "8867-4", "9279-1", "8302-2",
              "29463-7", "39156-5", "59408-5"}) {
            assertTrue("vital " + code, e.observations.stream()
                .anyMatch(o -> o.codes.get(0).code.equals(code)));
          }
          for (Observation o : e.observations) {
            assertEquals(e.start, o.start);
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
    Config.set("generate.covers.modules", "Wellness Encounters Module,Hypertension Module,"
        + "Asthma Module,Bronchitis Module,Ear Infections Module");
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
    Config.set("generate.covers.modules", "Wellness Encounters Module,Hypertension Module,"
        + "Asthma Module,Bronchitis Module,Ear Infections Module");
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
            assertTrue("a screening is recorded in the visit it belongs to",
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
  public void doctorSeesOnePatientAtATimeAndAFullCoverTurnsPeopleAway() throws Exception {
    Generator g = generator();
    // one cover of 2.5 hours with one doctor: 10 quarter-hours, and everybody wants to come
    writeCovers(Provider.getProviderList().get(0), 2);
    Config.set("generate.covers.attendance", "1.0");
    Covers.reset();
    Covers.Cover cover = Covers.all().get(0);
    Set<String> booked = new TreeSet<>();
    int exams = 0;
    for (int i = 0; i < PEOPLE; i++) {
      Person person = g.generatePerson(i, 4000L + i);
      for (Encounter e : person.record.encounters) {
        if (e.coverId == null) {
          continue;
        }
        exams++;
        assertTrue("inside the cover", e.start >= cover.start && e.stop <= cover.stop);
        assertTrue("a doctor sees one patient at a time",
            booked.add(e.clinician.getResourceID() + "|" + e.start));
      }
    }
    assertEquals("the cover is full and the others are turned away", 10, exams);
  }

  @Test
  public void personInHospitalDoesNotAttendACover() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 2);
    Config.set("generate.covers.attendance", "1.0");
    Covers.reset();
    Covers.Cover cover = Covers.all().get(0);
    long from = cover.start - TimeUnit.HOURS.toMillis(2);
    long to = cover.stop + TimeUnit.HOURS.toMillis(2);
    // people without covers (the schedule is read again below), one in hospital and one not
    Config.set(Covers.SCHEDULE_FILE, "");
    Covers.reset();
    List<Person> people = new ArrayList<>();
    for (int i = 0; people.size() < 2 && i < PEOPLE; i++) {
      Person person = g.generatePerson(i, 5000L + i);
      if (person.alive(cover.start) && person.ageInYears(cover.start) >= 5) {
        people.add(person);
      }
    }
    assertEquals(2, people.size());
    Encounter stay = people.get(0).record.encounterStart(cover.start - TimeUnit.HOURS.toMillis(1),
        org.mitre.synthea.world.concepts.HealthRecord.EncounterType.INPATIENT);
    stay.stop = cover.stop + TimeUnit.HOURS.toMillis(1);
    stay.ended = true;
    writeCovers(Provider.getProviderList().get(0), 2);
    Config.set("generate.covers.attendance", "1.0");
    Covers.reset();
    for (Person person : people) {
      person.attributes.put(Person.CITY, town);
      Covers.begin(person, from, to);
      Covers.end(person);
    }
    assertEquals("the person in hospital stays away", 0, people.get(0).record.encounters.stream()
        .filter(e -> e.coverId != null).count());
    assertEquals("the other person attends", 1, people.get(1).record.encounters.stream()
        .filter(e -> e.coverId != null).count());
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
  public void villageRateIsCapped() throws Exception {
    generator();
    writeCovers(Provider.getProviderList().get(0), 3);
    Config.set("generate.covers.attendance", "0.06");
    Config.set("generate.covers.max_expected_attendees", "8");
    // a village of 1,000 people would see 0.06 * 1000 * 1.375 = 82 people without the cap
    File sites = tempFolder.newFile();
    Files.write(sites.toPath(), ("VILLAGE,AREA,MUNICIPALITY,EXAMLOCATION,LAT,LON,POPULATION,"
        + "FACILITY\n" + town + ",A,M,E,42.5,-71.2,1000,"
        + Provider.getProviderList().get(0).id + "\n").getBytes(StandardCharsets.UTF_8));
    Config.set(Covers.SITES_FILE, sites.getPath());
    Covers.reset();
    double scale = scaleOf(Covers.all().get(0));
    assertEquals(8.0 / (0.06 * 1000 * 1.375), scale, 1e-9);
  }

  private static double scaleOf(Covers.Cover cover) throws Exception {
    java.lang.reflect.Field field = Covers.Cover.class.getDeclaredField("scale");
    field.setAccessible(true);
    return field.getDouble(cover);
  }

  @Test
  public void coverAddsNoClinicalRulesOfItsOwn() throws Exception {
    Generator g = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    Config.set("generate.covers.modules", "Wellness Encounters Module,Hypertension Module,"
        + "Asthma Module,Bronchitis Module,Ear Infections Module");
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
          assertTrue("no referral of the project", !"3457005".equals(p.codes.get(0).code));
          referral |= p.codes.get(0).display.toLowerCase().contains("referral");
        }
        assertEquals(referral, Covers.referred(e));
        assertEquals(referral, !Covers.referralText(e).isEmpty());
        assertFalse(Covers.referralText(e), Covers.referralText(e).contains(","));
        assertTrue(Covers.note(e), referral
            ? Covers.note(e).contains("Referred for further evaluation (")
            : Covers.note(e).endsWith("No referral."));
      }
    }
    assertTrue("covers", exams > 0);
  }
}
