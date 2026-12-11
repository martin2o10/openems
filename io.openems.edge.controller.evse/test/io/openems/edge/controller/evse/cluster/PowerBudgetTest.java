package io.openems.edge.controller.evse.cluster;

import static io.openems.edge.common.type.Phase.SingleOrThreePhase.THREE_PHASE;
import static io.openems.edge.controller.evse.TestUtils.generateClusterSut;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;

import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.controller.evse.TestUtils.ClusterSut;
import io.openems.edge.controller.evse.single.ControllerEvseSingle;
import io.openems.edge.controller.evse.single.EvseSingleState;
import io.openems.edge.controller.evse.single.Mode;
import io.openems.edge.evse.api.chargepoint.EvseChargePoint;
import io.openems.edge.evse.api.chargepoint.Profile.ChargePointAbilities;
import io.openems.edge.evse.api.common.ApplySetPoint;
import io.openems.edge.evse.api.electricvehicle.Profile.ElectricVehicleAbilities;
import io.openems.edge.meter.api.ElectricityMeter;

public class PowerBudgetTest {

	private static final int MIN_POWER = 4140;

	/**
	 * Generates a charge point with a connected car.
	 *
	 * @param mode the {@link Mode}
	 * @return the {@link ClusterSut}
	 * @throws Exception on error
	 */
	private static ClusterSut generate(Mode mode) throws Exception {
		final var sut = generateClusterSut(c -> c //
				.setExternalPowerBudget(true), //
				c -> c //
						.setMode(mode) //
						.setManualEnergySessionLimit(0));
		final var single = sut.singles()[0];
		single.chargePoint().withChargePointAbilities(ChargePointAbilities.create() //
				.setApplySetPoint(new ApplySetPoint.Ability.Ampere(THREE_PHASE, 6, 16)) //
				.setIsEvConnected(true) //
				.setIsReadyForCharging(true) //
				.build());
		single.electricVehicle().withElectricVehicleAbilities(ElectricVehicleAbilities.create() //
				.setCanInterrupt(true) //
				.setSinglePhaseLimitInMilliAmpere(6000, 16000) //
				.setThreePhaseLimitInMilliAmpere(6000, 16000) //
				.build());
		return sut;
	}

	/**
	 * Executes one Cycle per second.
	 *
	 * @param sut         the {@link ClusterSut}
	 * @param seconds     the number of seconds
	 * @param powerBudget the budget; null for none
	 * @param activePower the measured power of the charge point
	 * @throws Exception on error
	 */
	private static void next(ClusterSut sut, int seconds, Integer powerBudget, Integer activePower) throws Exception {
		final var chargePoint = sut.singles()[0].chargePoint();
		for (var i = 0; i < seconds; i++) {
			sut.test().next(new TestCase() //
					.timeleap(sut.clock(), 1, ChronoUnit.SECONDS) //
					.input(chargePoint.id(), EvseChargePoint.ChannelId.IS_READY_FOR_CHARGING, true) //
					.input(chargePoint.id(), ElectricityMeter.ChannelId.ACTIVE_POWER, activePower) //
					.onBeforeControllersCallbacks(() -> {
						if (powerBudget != null) {
							sut.cluster().setPowerBudget(powerBudget);
						}
					}) //
					.output(ControllerEvseCluster.ChannelId.POWER_BUDGET, powerBudget));
		}
	}

	private static void assertCurrent(ClusterSut sut, int ampere) {
		assertEquals(ampere, sut.singles()[0].chargePoint().getLastChargePointActions().applySetPoint().value());
	}

	private static void assertState(ClusterSut sut, EvseSingleState state) {
		assertEquals(state, sut.singles()[0].ctrlSingle()
				.channel(ControllerEvseSingle.ChannelId.STATE_MACHINE).getNextValue().asEnum());
	}

	/**
	 * Brings the car to {@link EvseSingleState#CHARGING}.
	 *
	 * @return the {@link ClusterSut}
	 * @throws Exception on error
	 */
	private static ClusterSut generateCharging() throws Exception {
		final var sut = generate(Mode.SURPLUS);
		next(sut, 20, MIN_POWER, MIN_POWER);
		assertState(sut, EvseSingleState.CHARGING);
		assertCurrent(sut, 6);
		return sut;
	}

	@Test
	public void testFollowsBudget() throws Exception {
		final var sut = generateCharging();
		next(sut, 60, 8000, MIN_POWER);
		assertCurrent(sut, 11); // 7590 W
		next(sut, 1, 7000, 7590);
		assertCurrent(sut, 10);

		// Pause and start again without delay of the Cluster
		next(sut, 2, MIN_POWER - 1, 6900);
		assertCurrent(sut, 0);
		next(sut, 3, MIN_POWER, 0);
		assertCurrent(sut, 6);
	}

	@Test
	public void testGridAndEssAreIgnored() throws Exception {
		final var sut = generateCharging();
		sut.test().next(new TestCase() //
				.input(Sum.ChannelId.GRID_ACTIVE_POWER, 20_000) //
				.input(Sum.ChannelId.ESS_DISCHARGE_POWER, 20_000));
		next(sut, 2, MIN_POWER, MIN_POWER);
		next(sut, 5, MIN_POWER, MIN_POWER);
		assertCurrent(sut, 6);
		next(sut, 2, 0, MIN_POWER);
		sut.test().next(new TestCase() //
				.input(Sum.ChannelId.GRID_ACTIVE_POWER, -20_000) //
				.input(Sum.ChannelId.ESS_DISCHARGE_POWER, -20_000));
		next(sut, 5, 0, 0);
		assertCurrent(sut, 0);
	}

	@Test
	public void testMissingBudgetStopsImmediately() throws Exception {
		final var sut = generateCharging();
		next(sut, 1, null, MIN_POWER);
		assertCurrent(sut, 0);
		next(sut, 100, null, 0);
		assertCurrent(sut, 0);
		assertState(sut, EvseSingleState.CHARGE_DISABLED);

		// Budget is back
		next(sut, 4, MIN_POWER, 0);
		assertCurrent(sut, 6);
	}

	@Test
	public void testBudgetOfLastCycleIsNotUsed() throws Exception {
		final var sut = generateCharging();
		sut.cluster().setPowerBudget(MIN_POWER); // before the next Cycle starts
		next(sut, 1, null, MIN_POWER);
		assertCurrent(sut, 0);
	}

	@Test
	public void testMissingBudgetStopsFromStart() throws Exception {
		final var sut = generate(Mode.SURPLUS);
		next(sut, 100, null, 0);
		assertCurrent(sut, 0);
	}

	@Test
	public void testMissingBudgetStopsFullCarAndForce() throws Exception {
		final var full = generate(Mode.SURPLUS);
		next(full, 400, MIN_POWER, 0);
		assertState(full, EvseSingleState.FINISHED_EV_STOP);
		assertCurrent(full, 6); // is allowed to start again
		next(full, 1, null, 0);
		assertCurrent(full, 0);

		final var force = generate(Mode.FORCE);
		next(force, 60, 0, MIN_POWER);
		assertTrue(force.singles()[0].chargePoint().getLastChargePointActions().applySetPoint().value() > 6);
		next(force, 1, null, MIN_POWER);
		assertCurrent(force, 0);
	}

	@Test
	public void testSingleStates() throws Exception {
		final var sut = generate(Mode.SURPLUS);
		assertTrue(sut.cluster().isExternalPowerBudget());
		final var state = sut.cluster().getSingleStates().getFirst();
		assertEquals(Mode.SURPLUS, state.mode());
		assertEquals("ctrlEvseSingle0", state.params().ctrlSingleId());
	}
}
