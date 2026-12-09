package io.openems.edge.heatpump.broetje.neo;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class AvailabilityWatchdogTest {

	private static final Instant START = Instant.parse("2026-11-06T12:00:00Z");

	@Test
	void notAvailableBeforeFirstValidRead() {
		var sut = new AvailabilityWatchdog();
		sut.update(START, false);
		assertFalse(sut.isAvailable(START));
	}

	@Test
	void availableWithinTimeoutAfterLastValidRead() {
		var sut = new AvailabilityWatchdog();
		sut.update(START, true);
		sut.update(START.plusSeconds(10), false);

		assertTrue(sut.isAvailable(START.plusSeconds(10)));
		assertTrue(sut.isAvailable(START.plus(AvailabilityWatchdog.TIMEOUT)));
		assertFalse(sut.isAvailable(START.plus(AvailabilityWatchdog.TIMEOUT).plusSeconds(1)));
	}

	@Test
	void availableAgainAfterValidRead() {
		var sut = new AvailabilityWatchdog();
		sut.update(START, true);
		assertFalse(sut.isAvailable(START.plusSeconds(120)));

		sut.update(START.plusSeconds(120), true);
		assertTrue(sut.isAvailable(START.plusSeconds(120)));
	}
}
