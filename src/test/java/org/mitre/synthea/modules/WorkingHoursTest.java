package org.mitre.synthea.modules;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mitre.synthea.TestHelper;
import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.world.agents.PayerManager;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.concepts.HealthRecord.Encounter;
import org.mitre.synthea.world.concepts.HealthRecord.EncounterType;
import org.mitre.synthea.world.geography.Location;

/** Routine visits are moved to working days and hours; nothing else changes. */
public class WorkingHoursTest {
  private static final ZoneId ZONE = ZoneId.of("Europe/Athens");
  private static final long STEP = TimeUnit.DAYS.toMillis(7);

  private Person person;

  /**
   * Load the test properties and payers.
   * @throws Exception on configuration loading error
   */
  @BeforeClass
  public static void load() throws Exception {
    TestHelper.loadTestProperties();
    PayerManager.loadPayers(new Location(Config.get("test_state.default", "Massachusetts"), null));
  }

  private static Person newPerson(long seed, String id) {
    Person person = new Person(seed);
    person.attributes.put(Person.ID, id);
    person.attributes.put(Person.BIRTHDATE, TestHelper.timestamp(1960, 1, 1, 0, 0, 0));
    person.coverage.setPlanToNoInsurance(TestHelper.timestamp(1960, 1, 1, 0, 0, 0));
    person.coverage.setPlanToNoInsurance(TestHelper.timestamp(2026, 1, 1, 0, 0, 0));
    return person;
  }

  /** A person and the settings of a working week. */
  @Before
  public void setup() {
    Config.set(WorkingHours.ENABLED, "true");
    Config.set("generate.working_hours.timezone", "Europe/Athens");
    Config.set("generate.working_hours.open_hour", "8");
    Config.set("generate.working_hours.close_hour", "17");
    person = newPerson(3L, "person-3");
  }

  /** Back to the defaults. */
  @After
  public void reset() {
    Config.remove(WorkingHours.ENABLED);
    Config.remove("generate.working_hours.timezone");
    Config.remove("generate.working_hours.open_hour");
    Config.remove("generate.working_hours.close_hour");
  }

  private Encounter visit(EncounterType type, ZonedDateTime when) {
    Encounter encounter = person.record.encounterStart(when.toInstant().toEpochMilli(), type);
    encounter.stop = encounter.start + TimeUnit.MINUTES.toMillis(15);
    encounter.ended = true;
    encounter.addObservation(encounter.start, "8302-2", 170, "Body Height");
    return encounter;
  }

  private static ZonedDateTime at(int year, int month, int day, int hour, int minute) {
    return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZONE);
  }

  private static ZonedDateTime local(long millis) {
    return Instant.ofEpochMilli(millis).atZone(ZONE);
  }

  @Test
  public void nightAndWeekendVisitsMoveForwardToWorkingHours() {
    // Saturday 03:44 and Wednesday 22:10
    Encounter weekend = visit(EncounterType.WELLNESS, at(2025, 3, 8, 3, 44));
    Encounter night = visit(EncounterType.AMBULATORY, at(2025, 3, 12, 22, 10));
    long weekendStart = weekend.start;
    long nightStart = night.start;
    WorkingHours.apply(person, weekendStart + STEP);
    for (Encounter moved : new Encounter[] {weekend, night}) {
      ZonedDateTime start = local(moved.start);
      ZonedDateTime stop = local(moved.stop);
      assertTrue(start.getDayOfWeek() != DayOfWeek.SATURDAY
          && start.getDayOfWeek() != DayOfWeek.SUNDAY);
      assertTrue(start.getHour() >= 8);
      assertTrue(stop.isBefore(start.toLocalDate().atTime(17, 1).atZone(ZONE)));
      assertEquals(TimeUnit.MINUTES.toMillis(15), moved.stop - moved.start);
    }
    assertTrue(weekend.start > weekendStart);
    assertTrue(night.start > nightStart);
    assertEquals(DayOfWeek.MONDAY, local(weekend.start).getDayOfWeek());
    assertEquals(DayOfWeek.THURSDAY, local(night.start).getDayOfWeek());
    // what was recorded in the visit moves with it
    assertEquals(weekend.start, weekend.observations.get(0).start);
    assertEquals(night.start, night.observations.get(0).start);
    assertTrue(person.record.reordered);
  }

  @Test
  public void visitsInWorkingHoursEmergenciesAndLongStaysStay() {
    Encounter inside = visit(EncounterType.WELLNESS, at(2025, 3, 12, 10, 0));
    Encounter emergency = visit(EncounterType.EMERGENCY, at(2025, 3, 8, 3, 0));
    Encounter urgent = visit(EncounterType.URGENTCARE, at(2025, 3, 9, 23, 0));
    Encounter stay = visit(EncounterType.OUTPATIENT, at(2025, 3, 8, 3, 0));
    stay.stop = stay.start + TimeUnit.DAYS.toMillis(2);
    long[] starts = {inside.start, emergency.start, urgent.start, stay.start};
    WorkingHours.apply(person, starts[0] + STEP);
    assertEquals(starts[0], inside.start);
    assertEquals(starts[1], emergency.start);
    assertEquals(starts[2], urgent.start);
    assertEquals(starts[3], stay.start);
    assertFalse(person.record.reordered);
  }

  @Test
  public void movedVisitsDoNotOverlapAndStayInTheStep() {
    Encounter first = visit(EncounterType.AMBULATORY, at(2025, 3, 8, 3, 0));
    Encounter second = visit(EncounterType.AMBULATORY, at(2025, 3, 8, 4, 0));
    WorkingHours.apply(person, first.start + STEP);
    assertTrue(first.stop <= second.start || second.stop <= first.start);
    // a step that ends before the next working day leaves a visit where it is
    Person other = newPerson(4L, "person-4");
    Encounter late = other.record.encounterStart(
        at(2025, 3, 8, 3, 0).toInstant().toEpochMilli(),
        EncounterType.WELLNESS);
    late.stop = late.start + TimeUnit.MINUTES.toMillis(15);
    late.ended = true;
    long start = late.start;
    WorkingHours.apply(other, start + TimeUnit.HOURS.toMillis(12));
    assertEquals(start, late.start);
  }

  @Test
  public void openVisitMovesWhenItEnds() {
    Encounter open = visit(EncounterType.OUTPATIENT, at(2025, 3, 8, 3, 0));
    open.ended = false;
    long start = open.start;
    WorkingHours.apply(person, start + STEP);
    assertEquals(start, open.start);
    // when the modules end it in a later step it moves, inside that step
    open.ended = true;
    WorkingHours.apply(person, start + 2 * STEP);
    assertTrue(open.start > start);
    assertEquals(DayOfWeek.MONDAY, local(open.start).getDayOfWeek());
  }

  @Test
  public void nothingChangesWhenOff() {
    Config.set(WorkingHours.ENABLED, "false");
    Encounter weekend = visit(EncounterType.WELLNESS, at(2025, 3, 8, 3, 44));
    long start = weekend.start;
    WorkingHours.apply(person, start + STEP);
    assertEquals(start, weekend.start);
  }

  @Test
  public void theChoiceDoesNotDependOnThePersonsRandomNumbers() {
    Encounter a = visit(EncounterType.WELLNESS, at(2025, 3, 8, 3, 44));
    long start = a.start;
    WorkingHours.apply(person, start + STEP);
    long moved = a.start;
    Person again = newPerson(99L, "person-3");
    Encounter b = again.record.encounterStart(start, EncounterType.WELLNESS);
    b.stop = b.start + TimeUnit.MINUTES.toMillis(15);
    b.ended = true;
    WorkingHours.apply(again, start + STEP);
    assertEquals(moved, b.start);
  }
}
