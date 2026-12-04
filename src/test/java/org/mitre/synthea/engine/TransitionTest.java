package org.mitre.synthea.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;
import org.mitre.synthea.TestHelper;
import org.mitre.synthea.helpers.Config;
import org.mitre.synthea.helpers.Telemedicine;
import org.mitre.synthea.world.agents.PayerManager;
import org.mitre.synthea.world.agents.Person;

public class TransitionTest {

  private Person person;
  private long time = TestHelper.timestamp(2021, 1,1,0,0,0);

  /**
   * Set up the test by creating a person with a coverage record.
   */
  @Before
  public void setup() {
    person = new Person(19L); // seed chosen specifically for testDistributedTransition()
    person.attributes.put(Person.BIRTHDATE, 0L);
    PayerManager.loadNoInsurance();
    person.coverage.setPlanToNoInsurance(0L);
    person.coverage.setPlanToNoInsurance(time + 1);
  }

  @Test
  public void testDistributedTransition() throws Exception {
    Module distributedTransition = TestHelper.getFixture("distributed_transition.json");

    Map<String, Integer> counts = new HashMap<>();
    counts.put("Terminal1", 0);
    counts.put("Terminal2", 0);
    counts.put("Terminal3", 0);

    for (int i = 0; i < 100; i++) {
      distributedTransition.process(person, 0L);
      @SuppressWarnings("unchecked")
      List<State> history = (List<State>) person.attributes.remove("Distributed Module");
      String finalStateName = history.get(0).name;
      int count = counts.get(finalStateName);
      counts.put(finalStateName, count + 1);
    }

    assertEquals(15, counts.get("Terminal1").intValue());
    assertEquals(55, counts.get("Terminal2").intValue());
    assertEquals(30, counts.get("Terminal3").intValue());
  }

  @Test
  public void testDistributedTransitionWithAttributes() throws Exception {
    person.attributes.put("probability1", 1.0);

    Module distributedTransitionWithAttrs = TestHelper
        .getFixture("distributed_transition_with_attrs.json");

    Map<String, Integer> counts = new HashMap<>();
    counts.put("Terminal1", 0);
    counts.put("Terminal2", 0);
    counts.put("Terminal3", 0);

    for (int i = 0; i < 100; i++) {
      distributedTransitionWithAttrs.process(person, 0L);
      @SuppressWarnings("unchecked")
      List<State> history = (List<State>) person.attributes
          .remove("Distributed With Attributes Module");
      String finalStateName = history.get(0).name;
      int count = counts.get(finalStateName);
      counts.put(finalStateName, count + 1);
    }

    assertEquals(100, counts.get("Terminal1").intValue());
    assertEquals(0, counts.get("Terminal2").intValue());
    assertEquals(0, counts.get("Terminal3").intValue());

    person.attributes.put("probability1", 0.0);
    person.attributes.put("probability2", 0.0);
    person.attributes.put("probability3", 1.0);

    counts.put("Terminal1", 0);
    counts.put("Terminal2", 0);
    counts.put("Terminal3", 0);

    for (int i = 0; i < 100; i++) {
      distributedTransitionWithAttrs.process(person, 0L);
      @SuppressWarnings("unchecked")
      List<State> history = (List<State>) person.attributes
          .remove("Distributed With Attributes Module");
      String finalStateName = history.get(0).name;
      int count = counts.get(finalStateName);
      counts.put(finalStateName, count + 1);
    }

    assertEquals(0, counts.get("Terminal1").intValue());
    assertEquals(0, counts.get("Terminal2").intValue());
    assertEquals(100, counts.get("Terminal3").intValue());
  }

  @Test
  public void testTypeOfCareTransition() throws Exception {
    Module typeOfCareTransition = TestHelper.getFixture("virtual_medicine_transition.json");

    Map<String, Integer> counts = new HashMap<>();
    counts.put("Terminal1", 0);
    counts.put("Terminal2", 0);
    counts.put("Terminal3", 0);

    for (int i = 0; i < 100; i++) {
      typeOfCareTransition.process(person, time);
      @SuppressWarnings("unchecked")
      List<State> history = (List<State>) person.attributes.remove("Telemedicine Module");
      String finalStateName = history.get(0).name;
      int count = counts.get(finalStateName);
      counts.put(finalStateName, count + 1);
    }

    // Numbers are off of actual probabilities, but I didn't want to mess with the seed and
    // upset the distributed transition test.
    assertEquals(76, counts.get("Terminal1").intValue());
    assertEquals(8, counts.get("Terminal2").intValue());
    assertEquals(16, counts.get("Terminal3").intValue());
  }

  @Test
  public void testTypeOfCareTransitionWithTelemedicineOff() throws Exception {
    Module typeOfCareTransition = TestHelper.getFixture("virtual_medicine_transition.json");
    Map<String, Integer> first = new HashMap<>();
    Map<String, Integer> second = new HashMap<>();
    try {
      Config.set(Telemedicine.ENABLED_PROPERTY, "false");
      for (Map<String, Integer> counts : List.of(first, second)) {
        Person p = new Person(19L);
        p.attributes.put(Person.BIRTHDATE, 0L);
        p.coverage.setPlanToNoInsurance(0L);
        p.coverage.setPlanToNoInsurance(time + 1);
        for (int i = 0; i < 1000; i++) {
          typeOfCareTransition.process(p, time);
          @SuppressWarnings("unchecked")
          List<State> history = (List<State>) p.attributes.remove("Telemedicine Module");
          counts.merge(history.get(0).name, 1, Integer::sum);
        }
      }
    } finally {
      Config.remove(Telemedicine.ENABLED_PROPERTY);
    }
    // the same seed gives the same choices
    assertEquals(first, second);
    // Terminal2 is the telemedicine state: never chosen; the uninsured get the pre-2020
    // high-emergency shares (65% ambulatory, 35% emergency)
    assertEquals(null, first.get("Terminal2"));
    int ambulatory = first.get("Terminal1");
    assertTrue("ambulatory " + ambulatory, ambulatory > 600 && ambulatory < 700);
  }
}
