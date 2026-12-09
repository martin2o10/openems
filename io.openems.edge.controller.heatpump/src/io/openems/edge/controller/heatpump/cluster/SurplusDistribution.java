package io.openems.edge.controller.heatpump.cluster;

import java.util.List;
import java.util.Map;

import io.openems.edge.controller.heatpump.single.Params;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;

/**
 * Distributes surplus power to heat pumps in {@code SURPLUS} mode.
 *
 * <p>
 * The surplus is calculated like in the EVSE Cluster: the current power of all
 * heat pumps that take surplus and currently get power requested by the
 * Controller, minus grid buy and storage discharge. The surplus is then
 * distributed in the configured order of the heat pumps.
 */
public final class SurplusDistribution {

	/**
	 * The on/off delay of a heat pump in {@code SURPLUS} mode, like the Mode
	 * adjustment of the EVSE Cluster.
	 */
	public enum OnOffDelay {
		/** No delay; surplus is distributed normally. */
		NONE,
		/** Stop is delayed: at least the minimum power is kept (EVSE: MINIMUM). */
		KEEP_MINIMUM,
		/** Start is delayed: no surplus is distributed (EVSE: ZERO). */
		BLOCK_START;
	}

	private SurplusDistribution() {
	}

	/**
	 * Calculates the available surplus power.
	 *
	 * @param params            the {@link Params} of all heat pumps
	 * @param gridActivePower   the grid power [W]; positive for buy from grid
	 * @param essDischargePower the storage discharge power [W]; positive for
	 *                          discharge
	 * @return the surplus power [W]; never negative
	 */
	public static int calculateSurplus(List<Params> params, int gridActivePower, int essDischargePower) {
		// read-only heat pumps ("shadow operation") run their own control; their
		// power is neither controllable nor available as surplus. The same applies
		// to a heat pump that runs under its own control while the Controller does
		// not request power
		var heatPumpPower = 0;
		for (var p : params) {
			if (!p.takesSurplus() || p.readOnly() || !p.powerRequested() || p.activePower() == null) {
				continue;
			}
			heatPumpPower += p.activePower();
		}
		return Math.max(0, heatPumpPower - gridActivePower - essDischargePower);
	}

	/**
	 * Distributes the surplus power and stores the resulting actions.
	 *
	 * <p>
	 * Like in the EVSE Cluster, the minimum power of heat pumps with
	 * {@link OnOffDelay#KEEP_MINIMUM} is reserved first; the remaining surplus is
	 * then distributed in the order of priority. Heat pumps with
	 * {@link OnOffDelay#BLOCK_START} get no surplus.
	 *
	 * <p>
	 * Read-only heat pumps ("shadow operation") get the action a writable heat pump
	 * would get at their position in the priority order, so the decision of the
	 * Controller stays visible. The action is never applied to the device and does
	 * not reduce the surplus for writable heat pumps.
	 *
	 * @param params  the {@link Params} of all heat pumps, in order of priority
	 * @param surplus the available surplus power [W]
	 * @param delays  the {@link OnOffDelay} per Controller-ID; missing means
	 *                {@link OnOffDelay#NONE}
	 * @param actions the map of actions per Controller-ID; updated in place
	 */
	public static void distribute(List<Params> params, int surplus, Map<String, OnOffDelay> delays,
			Map<String, HeatPumpAction> actions) {
		var remaining = surplus;
		for (var p : params) {
			if (p.takesSurplus() && !p.readOnly() && getDelay(delays, p) == OnOffDelay.KEEP_MINIMUM) {
				remaining -= p.abilities().applyPower().minPower();
			}
		}
		remaining = Math.max(0, remaining);

		for (var p : params) {
			if (!p.takesSurplus()) {
				continue;
			}
			var applyPower = p.abilities().applyPower();
			var power = switch (getDelay(delays, p)) {
			case NONE -> applyPower.fit(remaining);
			// the minimum power of read-only heat pumps was not reserved
			case KEEP_MINIMUM -> p.readOnly() //
					? applyPower.fit(Math.max(applyPower.minPower(), remaining)) //
					: applyPower.fit(applyPower.minPower() + remaining);
			case BLOCK_START -> 0;
			};
			actions.put(p.ctrlSingleId(), power > 0 //
					? new HeatPumpAction.Power(power, false) //
					: HeatPumpAction.OWN_CONTROL);
			if (p.readOnly()) {
				continue;
			}
			remaining -= getDelay(delays, p) == OnOffDelay.KEEP_MINIMUM //
					? power - applyPower.minPower() //
					: power;
		}
	}

	private static OnOffDelay getDelay(Map<String, OnOffDelay> delays, Params p) {
		var delay = delays.get(p.ctrlSingleId());
		return delay == null ? OnOffDelay.NONE : delay;
	}
}
