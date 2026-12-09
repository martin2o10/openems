package io.openems.edge.controller.heatpump.single;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import io.openems.edge.controller.heatpump.single.Types.History;

class TypesTest {

	private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");

	@Test
	void historyKeepsEntriesForMaxAge() {
		var sut = new History();
		assertNull(sut.getLastEntry());

		sut.addEntry(NOW.minusSeconds(History.MAX_AGE + 1), 0, 0, 0);
		sut.addEntry(NOW.minusSeconds(10), 100, 800, 1000);
		sut.addEntry(NOW, 200, 0, 0);

		// the outdated entry was removed
		var entries = sut.getLastEntriesSince(NOW.minusSeconds(History.MAX_AGE + 10));
		assertEquals(2, entries.size());
		// latest first
		assertEquals(NOW, entries.get(0).time());
		assertEquals(new History.Entry(NOW.minusSeconds(10), 100, 800, 1000), entries.get(1));
		assertEquals(NOW, sut.getLastEntry().time());
		assertEquals(1, sut.getLastEntriesSince(NOW).size());
	}

	@Test
	void lastStateChangeTriggeredBySurplus() {
		var sut = new History();
		assertNull(sut.getLastStateChangeTriggeredBySurplus());
		sut.setLastStateChangeTriggeredBySurplus(NOW);
		assertEquals(NOW, sut.getLastStateChangeTriggeredBySurplus());
		sut.setLastStateChangeTriggeredBySurplus(null);
		assertNull(sut.getLastStateChangeTriggeredBySurplus());
	}
}
