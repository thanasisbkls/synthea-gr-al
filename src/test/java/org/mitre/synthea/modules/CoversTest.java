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
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import org.mitre.synthea.TestHelper;
import org.mitre.synthea.engine.Generator;
import org.mitre.synthea.engine.Generator.GeneratorOptions;
import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.agents.Provider;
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
    Covers.reset();
  }

  /** Switch covers off again. */
  @After
  public void tearDown() {
    Config.set(Covers.SCHEDULE_FILE, "");
    Config.set(Covers.SITES_FILE, "");
    Config.set("generate.covers.attendance", "0.06");
    Covers.reset();
  }

  /** The end of the simulated time, the same in every generator so that people are comparable. */
  private static final long NOW = 1_780_000_000_000L;

  private Generator generator() {
    GeneratorOptions options = new GeneratorOptions();
    options.referenceTime = NOW;
    options.endTime = NOW;
    options.population = 4;
    options.seed = 7;
    options.clinicianSeed = 7;
    options.city = town;
    options.overflow = false;
    options.minAge = 20;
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

  private static List<String> fingerprint(Person person) {
    List<String> out = new ArrayList<>();
    for (Encounter e : person.record.encounters) {
      if (e.coverId == null) {
        out.add(e.start + "|" + e.type + "|" + e.codes.get(0).code + "|" + e.conditions.size()
            + "|" + e.observations.size() + "|" + e.medications.size() + "|" + e.procedures.size()
            + "|" + e.uuid);
      }
    }
    return out;
  }

  @Test
  public void coversAreOffByDefault() {
    assertFalse(Covers.enabled());
    assertTrue(Covers.all().isEmpty());
  }

  @Test
  public void coversAddEncountersAndLeaveTheSimulationUnchanged() throws Exception {
    Generator plain = generator();
    List<List<String>> before = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      Person person = plain.generatePerson(i, 1000L + i);
      before.add(fingerprint(person));
      for (Encounter e : person.record.encounters) {
        assertEquals(null, e.coverId);
      }
    }

    Generator control = generator();
    for (int i = 0; i < 4; i++) {
      assertEquals("control: the same options give the same life " + i, before.get(i),
          fingerprint(control.generatePerson(i, 1000L + i)));
    }

    Generator withCovers = generator();
    writeCovers(Provider.getProviderList().get(0), 600);
    int covered = 0;
    for (int i = 0; i < 4; i++) {
      Person person = withCovers.generatePerson(i, 1000L + i);
      assertEquals("the life of person " + i + " must not change", before.get(i),
          fingerprint(person));
      long last = Long.MIN_VALUE;
      for (Encounter e : person.record.encounters) {
        if (e.coverId != null) {
          assertTrue("cover encounters stay in time order", e.start >= last);
          last = e.start;
          covered++;
          assertNotNull(Covers.byId(e.coverId));
          assertEquals("ambulatory", e.type);
          assertEquals(7, e.observations.size());
          for (Observation o : e.observations) {
            assertEquals("vital-signs", o.category);
            assertEquals(e.start, o.start);
          }
          assertEquals(Covers.byId(e.coverId).facility, e.provider);
          assertTrue(Covers.byId(e.coverId).team.contains(e.clinician));
        }
      }
    }
    assertTrue("some residents attended a cover", covered > 0);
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
}
