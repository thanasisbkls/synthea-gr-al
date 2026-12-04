package org.mitre.synthea.helpers;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.concepts.HealthRecord.EncounterType;

/**
 * A place for helpers related to telemedicine.
 */
public class Telemedicine {

  /**
   * Odds of an encounter being virtual, a.k.a. telemedicine are taken from the McKinsey report:
   * https://www.mckinsey.com/industries/healthcare-systems-and-services/our-insights/telehealth-a-quarter-trillion-dollar-post-covid-19-reality
   * <p>
   * The report claims that since April 2020, telemedicine accounted for 13 - 17% of visits. 15%
   * was used here for simplicity. It also claims that the current levels of telemedicine are 38
   * times the prepandemic baseline. That would make the prepandemic baseline 0.4%
   * </p>
   */
  public static final double CURRENT_CHANCE = 0.15;
  /** Chance of a telemedicine visit prior to the COVID pandemic */
  public static final double PREPANDEMIC_CHANCE = 0.004;
  /** The first date telemedicine was available to patients */
  public static final long TELEMEDICINE_START_DATE = LocalDateTime.of(2016, 1, 1, 12, 0)
      .toInstant(ZoneOffset.UTC).toEpochMilli();
  /** The date at which to switch from using the prepandemic chance
   * to the current chance of a telemedicine encounter
   */
  public static final long TELEMEDICINE_UPTAKE_DATE = LocalDateTime.of(2020, 4, 1, 12, 0)
      .toInstant(ZoneOffset.UTC).toEpochMilli();
  /** Property that switches telemedicine off (default on), for areas without video visits. */
  public static final String ENABLED_PROPERTY = "generate.telemedicine.enabled";

  /**
   * Whether telemedicine is available. Read on every call, so a value given on the command line
   * after the module folders are loaded still applies.
   * @return false when generate.telemedicine.enabled is false
   */
  public static boolean isEnabled() {
    return Config.getAsBoolean(ENABLED_PROPERTY, true);
  }

  /**
   * The encounter type to use: a virtual encounter becomes ambulatory when telemedicine is
   * switched off. This covers modules that set the class to virtual or mark an encounter as
   * always telemedicine.
   * @param type the type the module chose
   * @return the type, or AMBULATORY instead of VIRTUAL when telemedicine is off
   */
  public static EncounterType allowedType(EncounterType type) {
    if (type == EncounterType.VIRTUAL && !isEnabled()) {
      return EncounterType.AMBULATORY;
    }
    return type;
  }

  /**
   * Determines whether an encounter should be telemedicine, with different chances before and
   * after the start of the COVID-19 pandemic. Never virtual when telemedicine is switched off.
   * @param person source of randomness
   * @param time current time in the simulation
   * @return true if the encounter should be virtual
   */
  public static boolean shouldEncounterBeVirtual(Person person, long time) {
    if (!isEnabled() || time < TELEMEDICINE_START_DATE) {
      return false;
    }
    if (time < TELEMEDICINE_UPTAKE_DATE) {
      return person.rand() <= PREPANDEMIC_CHANCE;
    } else {
      return person.rand() <= CURRENT_CHANCE;
    }
  }
}