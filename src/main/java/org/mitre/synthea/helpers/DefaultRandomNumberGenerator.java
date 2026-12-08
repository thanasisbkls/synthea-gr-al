package org.mitre.synthea.helpers;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A default implementation of the RandomNumberGenerator interface.
 * The goal is to isolate sources of randomness by consolidating the use of java.util.Random
 * or other sources of randomness for traceability.
 */
public class DefaultRandomNumberGenerator implements RandomNumberGenerator, Serializable {
  /** The starting value of the generator */
  private long seed;
  /** Java's pseudorandom number generator */
  private Random random;
  /** Thread safe counter for how many times this generator is called */
  private AtomicLong count;

  /**
   * Create a new default random number generator.
   * @param seed The random number generator seed.
   */
  public DefaultRandomNumberGenerator(long seed) {
    this.seed = seed;
    random = new Random(this.seed);
    count = new AtomicLong();
  }

  /**
   * Save the state of the generator, so that draws made later can be undone with
   * {@link #restoreState(Object)}.
   * @return an opaque state
   */
  public synchronized Object saveState() {
    try {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
        out.writeObject(random);
      }
      return new Object[] {bytes.toByteArray(), count.get()};
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Go back to a state saved with {@link #saveState()}.
   * @param state the state returned by saveState
   */
  public synchronized void restoreState(Object state) {
    Object[] saved = (Object[]) state;
    try (ObjectInputStream in = new ObjectInputStream(
        new ByteArrayInputStream((byte[]) saved[0]))) {
      random = (Random) in.readObject();
    } catch (IOException | ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
    count.set((Long) saved[1]);
  }

  public long getSeed() {
    return this.seed;
  }

  @Override
  public double rand() {
    count.incrementAndGet();
    return random.nextDouble();
  }

  @Override
  public boolean randBoolean() {
    count.incrementAndGet();
    return random.nextBoolean();
  }

  @Override
  public double randGaussian() {
    count.incrementAndGet();
    return random.nextGaussian();
  }

  @Override
  public int randInt() {
    count.incrementAndGet();
    return random.nextInt();
  }

  @Override
  public int randInt(int bound) {
    count.incrementAndGet();
    return random.nextInt(bound);
  }

  @Override
  public long randLong() {
    count.incrementAndGet();
    return random.nextLong();
  }

  @Override
  public UUID randUUID() {
    return new UUID(seed, randLong());
  }

  @Override
  public long getCount() {
    return count.get();
  }

}
