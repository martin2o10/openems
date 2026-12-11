package io.openems.edge.controller.surplus.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.function.IntUnaryOperator;

import org.junit.jupiter.api.Test;

public class UsablePowerTest {

	private static final int MAX_POWER = 9000;
	private static final int TOLERANCE = 200;

	private final UsablePower sut = new UsablePower();
	private Instant now = Instant.EPOCH;

	private void run(int seconds, int allowedPower, Integer activePower) {
		this.run(seconds, i -> allowedPower, activePower);
	}

	private void run(int seconds, IntUnaryOperator allowedPower, Integer activePower) {
		for (var i = 0; i < seconds; i++) {
			this.now = this.now.plusSeconds(1);
			this.sut.update(this.now, allowedPower.applyAsInt(i), activePower, TOLERANCE);
		}
	}

	@Test
	public void testLimit() {
		this.run(60, 6000, 3000);
		assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
		this.run(1, 6000, 3000);
		assertEquals(3200, this.sut.get(MAX_POWER));

		// Stays stable with the reduced power
		this.run(300, 3200, 3010);
		assertEquals(3200, this.sut.get(MAX_POWER));
		// ... and after a phase without surplus
		this.run(300, 0, 0);
		assertEquals(3200, this.sut.get(MAX_POWER));

		// Consumer uses the tolerance -> no limit
		this.run(1, 3200, 3150);
		assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
	}

	@Test
	public void testRampWithDelayIsNoLimit() {
		for (var power = 0; power <= MAX_POWER; power += 100) {
			this.run(1, power, Math.max(0, power - 1000));
			assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
		}
	}

	@Test
	public void testSmallDifferenceAndUnknownPower() {
		this.run(300, 6000, 5800);
		assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
		this.run(300, 6000, null);
		assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
	}

	@Test
	public void testProportionalConsumerHasNoLimit() {
		// Single-phase car at a three-phase charge point
		this.run(61, 9000, 3000);
		assertEquals(3200, this.sut.get(MAX_POWER));
		this.run(5, 3200, 3000); // reacts with a delay
		this.run(70, 3200, 1067);
		assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
		this.run(300, 9000, 3000);
		assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
	}

	@Test
	public void testFallingPower() {
		this.run(61, 9000, 6000);
		assertEquals(6200, this.sut.get(MAX_POWER));
		this.run(61, 6200, 2000);
		assertEquals(2200, this.sut.get(MAX_POWER));
	}

	@Test
	public void testConsumerWithoutReaction() {
		this.run(61, 6000, 0);
		assertEquals(TOLERANCE, this.sut.get(MAX_POWER));
		this.sut.reset();
		assertEquals(MAX_POWER, this.sut.get(MAX_POWER));
	}
}
