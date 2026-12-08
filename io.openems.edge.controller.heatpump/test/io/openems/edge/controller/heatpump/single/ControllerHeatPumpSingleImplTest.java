package io.openems.edge.controller.heatpump.single;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import io.openems.common.test.TestUtils;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.controller.test.ControllerTest;
import io.openems.edge.energy.api.test.EnergyScheduleTester;
import io.openems.edge.heat.api.HeatPumpOperatingState;
import io.openems.edge.heat.api.HeatPumpProfile.ApplyPower;
import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAbilities;
import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heat.test.DummyManagedHeatPump;

class ControllerHeatPumpSingleImplTest {

	@Test
	void smartModeWithUnavailableHeatPump() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(null) // e.g. communication failure
				.withOperatingState(HeatPumpOperatingState.UNDEFINED) //
				.withActivePower(null);
		final var sut = new ControllerHeatPumpSingleImpl();
		new ControllerTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SMART) //
						.build()) //
				.next(new TestCase("Heat pump unavailable: no action is written") //
						.onAfterControllersCallbacks(() -> {
							// the Cycle resets the channels before the Controllers, so no
							// stale values remain when the cluster skips this controller
							assertNull(sut.getParams());
							assertEquals(AntiCyclingState.UNDEFINED,
									sut.channel(ControllerHeatPumpSingle.ChannelId.ANTI_CYCLING_STATE).getNextValue()
											.asEnum());
							assertFalse(sut.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER).getNextValue()
									.isDefined());

							sut.apply(Mode.SMART, new HeatPumpAction.Power(2000, false));
							// no write to the heat pump
							assertNull(heatPump.getLastAction());
							// channels reflect the request and the undefined state
							assertEquals(2000, sut.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER)
									.getNextValue().get());
							assertEquals(AntiCyclingState.UNDEFINED,
									sut.channel(ControllerHeatPumpSingle.ChannelId.ANTI_CYCLING_STATE).getNextValue()
											.asEnum());
						}));
	}

	@Test
	void warnsIfNotEvaluatedByCluster() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500), 1200, 600)) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0);
		final var sut = new ControllerHeatPumpSingleImpl();
		new ControllerTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SURPLUS) //
						.build()) //
				.next(new TestCase("Not evaluated by a cluster (e.g. not in ctrl_ids)") //
						.output(ControllerHeatPumpSingle.ChannelId.NOT_EVALUATED_BY_CLUSTER, true)) //
				.next(new TestCase("Evaluated by a cluster") //
						.onExecuteControllersCallbacks(() -> sut.getParams()) //
						.output(ControllerHeatPumpSingle.ChannelId.NOT_EVALUATED_BY_CLUSTER, false)) //
				.next(new TestCase("Not evaluated again") //
						.output(ControllerHeatPumpSingle.ChannelId.NOT_EVALUATED_BY_CLUSTER, true));
	}

	@Test
	void getParamsHasNoSideEffectsWhileUnavailable() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500), 1200, 600)) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0);
		final var sut = new ControllerHeatPumpSingleImpl();
		new ControllerTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SURPLUS) //
						.build()) //
				.next(new TestCase("Heat pump available: actual mode is set") //
						.onAfterControllersCallbacks(() -> sut.apply(Mode.SURPLUS, HeatPumpAction.OWN_CONTROL))) //
				.next(new TestCase("Unavailable during the Controllers: getParams() is only a query") //
						.onAfterControllersCallbacks(() -> {
							heatPump.withAbilities(null);
							assertNull(sut.getParams());
							assertEquals(Mode.SURPLUS, sut.channel(ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE)
									.getNextValue().asEnum());
						})) //
				.next(new TestCase("The next Cycle resets the channels") //
						.onAfterControllersCallbacks(() -> {
							assertFalse(sut.channel(ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE).getNextValue()
									.isDefined());
							assertEquals(AntiCyclingState.UNDEFINED,
									sut.channel(ControllerHeatPumpSingle.ChannelId.ANTI_CYCLING_STATE).getNextValue()
											.asEnum());
						}));
	}

	@Test
	void energySchedulerOffersOnlyOwnControlForReadOnlyHeatPump() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500), 1200, 600)) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0) //
				.withReadOnly(true);
		final var sut = new ControllerHeatPumpSingleImpl();
		new ControllerTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SMART) //
						.build());

		var config = sut.createEnergySchedulerConfig();
		assertEquals(Mode.OWN_CONTROL, config.mode());
		assertEquals(0, config.maxPower());
		// the storage covers the demand of the period: no additional consumption
		var tester = EnergyScheduleTester.from(sut.getEnergyScheduleHandler());
		assertEquals(0, tester.simulatePeriod().ef().getManagedConsumption("ctrlHeatPumpSingle0"));

		// writable: the configured mode and the maximum power are offered
		heatPump.withReadOnly(false);
		config = sut.createEnergySchedulerConfig();
		assertEquals(Mode.SMART, config.mode());
		assertEquals(3500, config.maxPower());
	}

	@Test
	void actualModeIsClearedWhenHeatPumpBecomesUnavailable() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500), 1200, 600)) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0);
		final var sut = new ControllerHeatPumpSingleImpl();
		new ControllerTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SURPLUS) //
						.build()) //
				.next(new TestCase("Heat pump available: actual mode is set") //
						.onAfterControllersCallbacks(() -> {
							sut.apply(Mode.SURPLUS, HeatPumpAction.OWN_CONTROL);
							assertEquals(Mode.SURPLUS, sut.channel(ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE)
									.getNextValue().asEnum());
						})) //
				.next(new TestCase("Heat pump unavailable: actual mode is cleared") //
						.onBeforeControllersCallbacks(() -> heatPump.withAbilities(null)) //
						.onAfterControllersCallbacks(() -> {
							assertNull(sut.getParams());
							assertFalse(sut.channel(ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE).getNextValue()
									.isDefined());
						}));
	}
}
