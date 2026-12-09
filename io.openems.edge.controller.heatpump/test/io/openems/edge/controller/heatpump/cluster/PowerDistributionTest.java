package io.openems.edge.controller.heatpump.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.openems.edge.controller.heatpump.single.Mode;
import io.openems.edge.controller.heatpump.single.Params;
import io.openems.edge.controller.heatpump.single.Types.History;
import io.openems.edge.heatpump.api.HeatPumpProfile.ApplyPower;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAbilities;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;

class PowerDistributionTest {

	private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
	private static final ApplyPower CONTINUOUS = new ApplyPower.Continuous(800, 3500);

	private static Params params(String id, Mode mode, Integer activePower, ApplyPower applyPower) {
		return params(id, mode, activePower, applyPower, false);
	}

	// power is requested by default, so the consumption counts as surplus
	private static Params params(String id, Mode mode, Integer activePower, ApplyPower applyPower, boolean readOnly) {
		return params(id, mode, activePower, applyPower, readOnly, true);
	}

	private static Params params(String id, Mode mode, Integer activePower, ApplyPower applyPower, boolean readOnly,
			boolean powerRequested) {
		var history = new History();
		if (powerRequested) {
			history.addEntry(NOW.minusSeconds(1), activePower, 1000, 1000);
		}
		return params(id, mode, activePower, applyPower, readOnly, history);
	}

	private static Params params(String id, Mode mode, Integer activePower, ApplyPower applyPower, boolean readOnly,
			History history) {
		return new Params(id, mode, activePower, new HeatPumpAbilities(applyPower), readOnly, history);
	}

	/**
	 * Creates a {@link History} with one entry per second.
	 *
	 * @param seconds       the number of seconds before {@link #NOW}
	 * @param setPoint      the set-point of all entries
	 * @param idealSetPoint the ideal set-point of all entries
	 * @return the {@link History}
	 */
	private static History history(int seconds, int setPoint, int idealSetPoint) {
		var history = new History();
		for (var i = seconds; i > 0; i--) {
			history.addEntry(NOW.minusSeconds(i), 0, setPoint, idealSetPoint);
		}
		return history;
	}

	private static Map<String, HeatPumpAction> distribute(List<Params> params, int surplus) {
		var actions = new LinkedHashMap<String, HeatPumpAction>();
		SurplusDistribution.distribute(params, surplus, Map.of(), actions);
		return actions;
	}

	@Test
	void surplusIsCalculatedLikeEvse() {
		var params = List.of(params("0", Mode.SURPLUS, 1000, CONTINUOUS),
				params("1", Mode.OWN_CONTROL, 2000, CONTINUOUS));

		// Feed-in 1500 W, battery charges with 500 W
		assertEquals(3000, SurplusDistribution.calculateSurplus(params, -1500, -500));
		// Own-control consumption of heat pump 1 is not taken as surplus
		assertEquals(0, SurplusDistribution.calculateSurplus(params, 2500, 0));
	}

	@Test
	void ownControlConsumptionIsNotSurplus() {
		// heat pump runs with 3 kW under its own control, grid buy 500 W, no PV
		var ownControl = List.of(params("0", Mode.SURPLUS, 3000, CONTINUOUS, false, false));
		var result = PowerDistribution.calculate(ownControl, 500, 0, NOW);

		assertEquals(0, result.surplus());
		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));

		// the same consumption requested by the Controller is taken as surplus
		var requested = List.of(params("0", Mode.SURPLUS, 3000, CONTINUOUS, false, true));
		assertEquals(2500, PowerDistribution.calculate(requested, 500, 0, NOW).surplus());
	}

	@Test
	void ownControlByDefault() {
		var result = PowerDistribution.calculate(List.of(params("0", Mode.OWN_CONTROL, 0, CONTINUOUS)), -5000, 0, NOW);

		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));
	}

	@Test
	void surplusIsDistributedInOrder() {
		var params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS),
				params("1", Mode.SURPLUS, 0, new ApplyPower.SgReady(1500, 3000)));

		var actions = distribute(params, 4500);
		assertEquals(new HeatPumpAction.Power(3500, false), actions.get("0"));
		assertEquals(HeatPumpAction.OWN_CONTROL, actions.get("1")); // only 1000 W left

		actions = distribute(params, 5000);
		assertEquals(new HeatPumpAction.Power(1500, false), actions.get("1"));
	}

	@Test
	void surplusBelowMinPowerIsOwnControl() {
		var actions = distribute(List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS)), 500);

		assertEquals(HeatPumpAction.OWN_CONTROL, actions.get("0"));
	}

	@Test
	void forceUsesMaxPower() {
		var result = PowerDistribution.calculate(List.of(params("0", Mode.FORCE, 0, CONTINUOUS)), 0, 0, NOW);

		assertEquals(new HeatPumpAction.Power(3500, true), result.actions().get("0"));
	}

	@Test
	void readOnlyHeatPumpDoesNotConsumeSurplus() {
		// read-only heat pump 0 runs its own control at 2000 W; writable pump 1
		var params = List.of(params("0", Mode.SURPLUS, 2000, CONTINUOUS, true),
				params("1", Mode.SURPLUS, 0, CONTINUOUS));

		// the own-control power of the read-only pump is not available surplus
		assertEquals(0, SurplusDistribution.calculateSurplus(params, 500, 0));

		// the read-only pump gets its shadow decision (never applied) and does
		// not reduce the surplus for the writable pump
		var actions = distribute(params, 4500);
		assertEquals(new HeatPumpAction.Power(3500, false), actions.get("0"));
		assertEquals(new HeatPumpAction.Power(3500, false), actions.get("1"));
	}

	@Test
	void readOnlyHeatPumpShowsShadowDecisionAtItsPriority() {
		// writable pump 0 takes the surplus first; read-only pump 1 shows what
		// it would get from the remaining surplus
		var params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS), //
				params("1", Mode.SURPLUS, 0, CONTINUOUS, true), //
				params("2", Mode.SURPLUS, 0, CONTINUOUS));

		var actions = distribute(params, 4500);
		assertEquals(new HeatPumpAction.Power(3500, false), actions.get("0"));
		assertEquals(new HeatPumpAction.Power(1000, false), actions.get("1"));
		// the shadow decision of pump 1 did not consume the remaining 1000 W
		assertEquals(new HeatPumpAction.Power(1000, false), actions.get("2"));

		// below the minimum power the shadow decision is OwnControl
		assertEquals(HeatPumpAction.OWN_CONTROL, distribute(params, 4000).get("1"));
	}

	@Test
	void startIsDelayedUntilSurplusIsStable() {
		// no History yet: the ideal power is known, but the start is blocked
		var params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS, false, new History()));
		var result = PowerDistribution.calculate(params, -3000, 0, NOW);
		assertEquals(3000, result.idealPowers().get("0"));
		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));

		// surplus for more than 20 seconds: start
		params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS, false, history(25, 0, 3000)));
		result = PowerDistribution.calculate(params, -3000, 0, NOW);
		assertEquals(new HeatPumpAction.Power(3000, false), result.actions().get("0"));
	}

	@Test
	void startIsBlockedWithoutRecentSurplus() {
		var history = history(25, 0, 3000);
		history.addEntry(NOW.minusMillis(500), 0, 0, 0);
		assertFalse(PowerDistribution.canStart(history, NOW));
	}

	@Test
	void startNeedsNinetyPercentWithSurplus() {
		var history = new History();
		for (var i = 25; i > 0; i--) {
			// 3 of the 20 entries of the last 20 seconds without surplus
			history.addEntry(NOW.minusSeconds(i), 0, 0, i > 10 && i % 3 == 0 ? 0 : 3000);
		}
		assertFalse(PowerDistribution.canStart(history, NOW));
		assertTrue(PowerDistribution.canStart(history(25, 0, 3000), NOW));
	}

	@Test
	void pauseIsDelayedAndKeepsMinimumPower() {
		// power is requested, the surplus is gone just now: keep the minimum power
		var params = List.of(params("0", Mode.SURPLUS, 800, CONTINUOUS, false, history(65, 3000, 3000)));
		var result = PowerDistribution.calculate(params, 500, 0, NOW);
		assertEquals(0, result.idealPowers().get("0"));
		assertEquals(new HeatPumpAction.Power(800, false), result.actions().get("0"));

		// no surplus for more than 60 seconds: stop
		params = List.of(params("0", Mode.SURPLUS, 800, CONTINUOUS, false, history(65, 800, 0)));
		result = PowerDistribution.calculate(params, 500, 0, NOW);
		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));
	}

	@Test
	void keptMinimumPowerIsReservedFirst() {
		// pump 0 is stopping with its minimum power; pump 1 gets only the rest
		var params = List.of(params("0", Mode.SURPLUS, 800, CONTINUOUS, false, history(65, 3000, 3000)),
				params("1", Mode.SURPLUS, 0, CONTINUOUS, false, history(25, 0, 3000)));
		var actions = new HashMap<String, HeatPumpAction>();
		SurplusDistribution.distribute(params, 2000,
				Map.of("0", SurplusDistribution.OnOffDelay.KEEP_MINIMUM, "1", SurplusDistribution.OnOffDelay.NONE),
				actions);
		assertEquals(new HeatPumpAction.Power(2000, false), actions.get("0"));
		assertEquals(HeatPumpAction.OWN_CONTROL, actions.get("1"));

		// without surplus the minimum power is kept
		SurplusDistribution.distribute(params, 0, Map.of("0", SurplusDistribution.OnOffDelay.KEEP_MINIMUM), actions);
		assertEquals(new HeatPumpAction.Power(800, false), actions.get("0"));

		// a blocked start gets no surplus
		SurplusDistribution.distribute(params, 5000, Map.of("1", SurplusDistribution.OnOffDelay.BLOCK_START), actions);
		assertEquals(new HeatPumpAction.Power(3500, false), actions.get("0"));
		assertEquals(HeatPumpAction.OWN_CONTROL, actions.get("1"));
	}

	@Test
	void readOnlyHeatPumpKeepsMinimumInShadowDecision() {
		var params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS, true));
		var actions = new HashMap<String, HeatPumpAction>();
		var delays = Map.of("0", SurplusDistribution.OnOffDelay.KEEP_MINIMUM);

		SurplusDistribution.distribute(params, 3000, delays, actions);
		assertEquals(new HeatPumpAction.Power(3000, false), actions.get("0"));
		SurplusDistribution.distribute(params, 0, delays, actions);
		assertEquals(new HeatPumpAction.Power(800, false), actions.get("0"));
	}

	@Test
	void surplusTriggeredStateChangeIsLockedForFiveMinutes() {
		var history = history(25, 0, 3000);
		history.setLastStateChangeTriggeredBySurplus(NOW.minusSeconds(60));
		assertFalse(PowerDistribution.canStart(history, NOW));

		history.setLastStateChangeTriggeredBySurplus(NOW.minusSeconds(301));
		assertTrue(PowerDistribution.canStart(history, NOW));
	}
}
