package io.openems.edge.controller.heatpump.single;

import static com.google.common.base.MoreObjects.toStringHelper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

public class Types {

	private Types() {
	}

	/**
	 * History of the set-points of a {@link ControllerHeatPumpSingle}, following
	 * the History of the EVSE Single Controller.
	 */
	public static class History {
		protected static final int MAX_AGE = 300; // [s]

		private final TreeMap<Instant, Entry> entries = new TreeMap<>();

		/**
		 * The last time a heating state change (start or stop of the requested power)
		 * was triggered by surplus calculation. Used to prevent frequent state changes
		 * with a 5 min timer.
		 */
		private Instant lastStateChangeTriggeredBySurplus;

		/**
		 * One History Entry.
		 *
		 * @param time          the timestamp
		 * @param activePower   the measured ActivePower of the heat pump [W]; possibly
		 *                      null
		 * @param setPoint      the requested power [W]; 0 for no request
		 * @param idealSetPoint the requested power without on/off delays [W]
		 */
		public record Entry(Instant time, Integer activePower, int setPoint, int idealSetPoint) {
		}

		/**
		 * Adds a {@link Entry} to {@link History} and clears outdated entries.
		 *
		 * @param now           the timestamp
		 * @param activePower   the measured ActivePower of the heat pump [W]
		 * @param setPoint      the requested power [W]
		 * @param idealSetPoint the requested power without on/off delays [W]
		 */
		public synchronized void addEntry(Instant now, Integer activePower, int setPoint, int idealSetPoint) {
			this.entries.put(now, new Entry(now, activePower, setPoint, idealSetPoint));
			this.entries.headMap(now.minusSeconds(MAX_AGE)).clear();
		}

		/**
		 * Gets entries since the provided timestamp in reverse chronological order
		 * (latest first).
		 *
		 * @param time inclusive lower bound timestamp
		 * @return entries sorted from newest to oldest
		 */
		public synchronized List<Entry> getLastEntriesSince(Instant time) {
			var result = new ArrayList<Entry>();
			for (var entry : this.entries.tailMap(time, true).descendingMap().values()) {
				result.add(entry);
			}
			return result;
		}

		/**
		 * Gets the latest {@link Entry}.
		 *
		 * @return the {@link Entry}; null if there is none
		 */
		public synchronized Entry getLastEntry() {
			var entry = this.entries.lastEntry();
			return entry == null ? null : entry.getValue();
		}

		/**
		 * Gets the last timestamp when a state change was triggered by surplus.
		 *
		 * @return timestamp of the last surplus-triggered state change; null if never
		 *         triggered
		 */
		public synchronized Instant getLastStateChangeTriggeredBySurplus() {
			return this.lastStateChangeTriggeredBySurplus;
		}

		/**
		 * Sets the timestamp of the last state change triggered by surplus.
		 *
		 * @param time timestamp of the surplus-triggered state change; null to reset
		 */
		public synchronized void setLastStateChangeTriggeredBySurplus(Instant time) {
			this.lastStateChangeTriggeredBySurplus = time;
		}

		@Override
		public final String toString() {
			return toStringHelper(History.class) //
					.add("entries", this.entries.size()) //
					.toString();
		}
	}
}
