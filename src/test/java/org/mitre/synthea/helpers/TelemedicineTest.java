package org.mitre.synthea.helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.junit.Test;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.concepts.HealthRecord.EncounterType;

public class TelemedicineTest {

  @Test
  public void shouldEncounterBeVirtual() {
    long beforeTelemedicine = LocalDateTime.of(2015, 1, 1, 12, 0)
        .toInstant(ZoneOffset.UTC).toEpochMilli();
    assertFalse(Telemedicine.shouldEncounterBeVirtual(new Person(0), beforeTelemedicine));
    long duringPandemic = LocalDateTime.of(2021, 1, 1, 12, 0)
        .toInstant(ZoneOffset.UTC).toEpochMilli();
    assertTrue(Telemedicine.shouldEncounterBeVirtual(new Person(8456), duringPandemic));
  }

  @Test
  public void neverVirtualWhenSwitchedOff() {
    long duringPandemic = LocalDateTime.of(2021, 1, 1, 12, 0)
        .toInstant(ZoneOffset.UTC).toEpochMilli();
    try {
      Config.set(Telemedicine.ENABLED_PROPERTY, "false");
      // the same person and time is virtual when telemedicine is on (test above)
      assertFalse(Telemedicine.shouldEncounterBeVirtual(new Person(8456), duringPandemic));
      Person person = new Person(1);
      for (int i = 0; i < 1000; i++) {
        assertFalse(Telemedicine.shouldEncounterBeVirtual(person, duringPandemic));
      }
    } finally {
      Config.remove(Telemedicine.ENABLED_PROPERTY);
    }
    assertTrue(Telemedicine.isEnabled());
  }

  @Test
  public void virtualBecomesAmbulatoryOnlyWhenSwitchedOff() {
    assertEquals(EncounterType.VIRTUAL, Telemedicine.allowedType(EncounterType.VIRTUAL));
    try {
      Config.set(Telemedicine.ENABLED_PROPERTY, "false");
      assertEquals(EncounterType.AMBULATORY, Telemedicine.allowedType(EncounterType.VIRTUAL));
      assertEquals(EncounterType.EMERGENCY, Telemedicine.allowedType(EncounterType.EMERGENCY));
    } finally {
      Config.remove(Telemedicine.ENABLED_PROPERTY);
    }
  }
}
