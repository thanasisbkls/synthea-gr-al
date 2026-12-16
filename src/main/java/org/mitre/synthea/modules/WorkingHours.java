package org.mitre.synthea.modules;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.helpers.DefaultRandomNumberGenerator;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.concepts.HealthRecord.Encounter;
import org.mitre.synthea.world.concepts.HealthRecord.EncounterType;

/**
 * Routine visits (wellness, ambulatory and outpatient) take place on working days, in working
 * hours. The simulation moves in steps of seven days from the birth of the person, so a visit
 * that a module starts at the start of a step has the time of day of the birth and any day of the
 * week. After the modules of a step ran, a routine visit that falls outside the working hours is
 * moved forward, inside the same step, to a free quarter-hour of the next working day, with
 * everything the modules recorded in it. Emergency, urgent care, inpatient, home, nursing home and
 * hospice visits, visits that last more than half a day and visits at covers stay where they are.
 * A visit that the modules end in a later step is moved when it ends.
 *
 * <p>Properties: {@code generate.working_hours.enabled} (false: nothing changes),
 * {@code .timezone}, {@code .open_hour} and {@code .close_hour} (local hours).
 */
public final class WorkingHours {
  /** Property: switches the working hours on. */
  public static final String ENABLED = "generate.working_hours.enabled";
  private static final String TIMEZONE = "generate.working_hours.timezone";
  private static final String OPEN_HOUR = "generate.working_hours.open_hour";
  private static final String CLOSE_HOUR = "generate.working_hours.close_hour";
  /** Attribute: how many encounters of the record were looked at. */
  private static final String CHECKED = "working_hours_checked";
  /** Attribute: the places in the record of the routine visits that had not ended yet. */
  private static final String OPEN = "working_hours_open";
  /** Visits that last longer than this stay where they are. */
  private static final long LONGEST_MILLIS = TimeUnit.HOURS.toMillis(12);
  /** Length of a slot. */
  private static final long SLOT_MILLIS = TimeUnit.MINUTES.toMillis(15);
  /** How many days ahead a visit can move. */
  private static final int MAX_DAYS = 7;

  private WorkingHours() {
  }

  /**
   * Whether routine visits are kept to working hours.
   * @return true if the property is set
   */
  public static boolean enabled() {
    return Config.getAsBoolean(ENABLED, false);
  }

  /**
   * Move the routine visits that the modules started in a step into working hours.
   *
   * @param person the person, after the modules of the step ran
   * @param to end of the step, in milliseconds (exclusive): a visit does not move past it
   */
  public static void apply(Person person, long to) {
    if (!enabled()) {
      return;
    }
    List<Encounter> encounters = person.record.encounters;
    int from = (Integer) person.attributes.getOrDefault(CHECKED, 0);
    person.attributes.put(CHECKED, encounters.size());
    @SuppressWarnings("unchecked")
    List<Integer> open = (List<Integer>) person.attributes.computeIfAbsent(OPEN,
        k -> new ArrayList<Integer>());
    // the visits of the earlier steps that had not ended then, and the visits of this step
    List<Integer> candidates = new ArrayList<>(open);
    open.clear();
    for (int i = from; i < encounters.size(); i++) {
      candidates.add(i);
    }
    ZoneId zone = ZoneId.of(Config.get(TIMEZONE, "UTC"));
    LocalTime opens = LocalTime.of(Config.getAsInteger(OPEN_HOUR, 8), 0);
    LocalTime closes = LocalTime.of(Config.getAsInteger(CLOSE_HOUR, 17), 0);
    for (int index : candidates) {
      Encounter encounter = encounters.get(index);
      if (encounter.coverId != null || !isRoutineType(encounter)) {
        continue;
      }
      if (!encounter.ended) {
        // still open (the modules end it in a later step): looked at again then
        open.add(index);
      } else if (isShort(encounter)) {
        move(person, encounter, to, zone, opens, closes);
      }
    }
  }

  private static boolean isShort(Encounter encounter) {
    return encounter.stop > encounter.start
        && encounter.stop - encounter.start <= LONGEST_MILLIS;
  }

  private static boolean isRoutineType(Encounter encounter) {
    return EncounterType.WELLNESS.toString().equals(encounter.type)
        || EncounterType.AMBULATORY.toString().equals(encounter.type)
        || EncounterType.OUTPATIENT.toString().equals(encounter.type);
  }

  private static void move(Person person, Encounter encounter, long to, ZoneId zone,
      LocalTime open, LocalTime close) {
    long length = Math.max(encounter.stop - encounter.start, SLOT_MILLIS);
    ZonedDateTime start = Instant.ofEpochMilli(encounter.start).atZone(zone);
    if (fits(start, length, open, close)) {
      return;
    }
    long slots = (millisOf(close) - millisOf(open) - length) / SLOT_MILLIS + 1;
    if (slots < 1) {
      return;
    }
    DefaultRandomNumberGenerator random = new DefaultRandomNumberGenerator(
        (person.attributes.get(Person.ID) + "|" + encounter.start + "|hours").hashCode());
    LocalDate day = start.toLocalDate();
    for (int k = 0; k <= MAX_DAYS; k++, day = day.plusDays(1)) {
      if (isWeekend(day)) {
        continue;
      }
      int first = random.randInt((int) slots);
      for (int j = 0; j < slots; j++) {
        long at = day.atTime(open).atZone(zone).toInstant().toEpochMilli()
            + ((first + j) % slots) * SLOT_MILLIS;
        if (at < encounter.start) {
          continue;
        }
        if (at + length > to || !person.alive(at + length)) {
          return;
        }
        if (!busy(person, encounter, at, length)) {
          long delta = at - encounter.start;
          Covers.shift(encounter, delta);
          encounter.start += delta;
          encounter.stop += delta;
          person.record.reordered = true;
          return;
        }
      }
    }
  }

  private static long millisOf(LocalTime time) {
    return TimeUnit.SECONDS.toMillis(time.toSecondOfDay());
  }

  private static boolean isWeekend(LocalDate day) {
    return day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
  }

  private static boolean fits(ZonedDateTime start, long length, LocalTime open, LocalTime close) {
    if (isWeekend(start.toLocalDate())) {
      return false;
    }
    LocalTime end = start.toLocalTime().plusNanos(TimeUnit.MILLISECONDS.toNanos(length));
    return !start.toLocalTime().isBefore(open) && end.isAfter(start.toLocalTime())
        && !end.isAfter(close);
  }

  /** Whether the person has another visit that overlaps the slot. */
  private static boolean busy(Person person, Encounter self, long start, long length) {
    for (Encounter other : person.record.encounters) {
      if (other != self && other.start < start + length
          && start < Math.max(other.stop, other.start + SLOT_MILLIS)) {
        return true;
      }
    }
    return false;
  }
}
