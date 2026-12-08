package io.openems.edge.controller.heatpump.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.openems.edge.controller.heatpump.single.Mode;
import io.openems.edge.controller.heatpump.single.Params;
import io.openems.edge.heat.api.HeatPumpProfile.ApplyPower;
import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAbilities;
import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAction;

class PowerDistributionTest {

	private static Params params(String id, Mode mode, Integer activePower, ApplyPower applyPower) {
		return params(id, mode, activePower, applyPower, false);
	}

	// power is requested by default, so the consumption counts as surplus
	private static Params params(String id, Mode mode, Integer activePower, ApplyPower applyPower, boolean readOnly) {
		return params(id, mode, activePower, applyPower, readOnly, true);
	}

	private static Params params(String id, Mode mode, Integer activePower, ApplyPower applyPower, boolean readOnly,
			boolean powerRequested) {
		return new Params(id, mode, activePower, new HeatPumpAbilities(applyPower, 1200, 600), readOnly,
				powerRequested);
	}

	private static final ApplyPower CONTINUOUS = new ApplyPower.Continuous(800, 3500);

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
		var result = PowerDistribution.calculate(ownControl, 500, 0);

		assertEquals(0, result.surplus());
		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));

		// the same consumption requested by the Controller is taken as surplus
		var requested = List.of(params("0", Mode.SURPLUS, 3000, CONTINUOUS, false, true));
		assertEquals(2500, PowerDistribution.calculate(requested, 500, 0).surplus());
	}

	@Test
	void noSurplusWithoutMeasurement() {
		var params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS), params("1", Mode.FORCE, 0, CONTINUOUS));

		for (var result : List.of(//
				PowerDistribution.calculate(params, null, 0), // grid measurement missing
				PowerDistribution.calculate(params, -4500, null), // storage measurement missing
				PowerDistribution.calculate(params, null, null))) {
			assertEquals(0, result.surplus());
			assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));
			// FORCE is not affected
			assertEquals(new HeatPumpAction.Power(3500, true), result.actions().get("1"));
		}
	}

	@Test
	void ownControlByDefault() {
		var result = PowerDistribution.calculate(List.of(params("0", Mode.OWN_CONTROL, 0, CONTINUOUS)), -5000, 0);

		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));
	}

	@Test
	void surplusIsDistributedInOrder() {
		var params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS),
				params("1", Mode.SURPLUS, 0, new ApplyPower.SgReady(1500, 3000)));

		var result = PowerDistribution.calculate(params, -4500, 0);

		assertEquals(4500, result.surplus());
		assertEquals(new HeatPumpAction.Power(3500, false), result.actions().get("0"));
		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("1")); // only 1000 W left

		result = PowerDistribution.calculate(params, -5000, 0);
		assertEquals(new HeatPumpAction.Power(1500, false), result.actions().get("1"));
	}

	@Test
	void surplusBelowMinPowerIsOwnControl() {
		var result = PowerDistribution.calculate(List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS)), -500, 0);

		assertEquals(HeatPumpAction.OWN_CONTROL, result.actions().get("0"));
	}

	@Test
	void forceUsesMaxPower() {
		var result = PowerDistribution.calculate(List.of(params("0", Mode.FORCE, 0, CONTINUOUS)), 0, 0);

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
		var result = PowerDistribution.calculate(params, -4500, 0);
		assertEquals(4500, result.surplus());
		assertEquals(new HeatPumpAction.Power(3500, false), result.actions().get("0"));
		assertEquals(new HeatPumpAction.Power(3500, false), result.actions().get("1"));
	}

	@Test
	void readOnlyHeatPumpShowsShadowDecisionAtItsPriority() {
		// writable pump 0 takes the surplus first; read-only pump 1 shows what
		// it would get from the remaining surplus
		var params = List.of(params("0", Mode.SURPLUS, 0, CONTINUOUS), //
				params("1", Mode.SURPLUS, 0, CONTINUOUS, true), //
				params("2", Mode.SURPLUS, 0, CONTINUOUS));

		var result = PowerDistribution.calculate(params, -4500, 0);
		assertEquals(new HeatPumpAction.Power(3500, false), result.actions().get("0"));
		assertEquals(new HeatPumpAction.Power(1000, false), result.actions().get("1"));
		// the shadow decision of pump 1 did not consume the remaining 1000 W
		assertEquals(new HeatPumpAction.Power(1000, false), result.actions().get("2"));

		// below the minimum power the shadow decision is OwnControl
		var low = PowerDistribution.calculate(params, -4000, 0);
		assertEquals(HeatPumpAction.OWN_CONTROL, low.actions().get("1"));
	}
}
