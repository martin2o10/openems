package io.openems.edge.controller.heatpump.single;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.openems.common.test.TestUtils;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.controller.test.ControllerTest;
import io.openems.edge.heatpump.api.HeatPumpOperatingState;
import io.openems.edge.heatpump.api.HeatPumpProfile.ApplyPower;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAbilities;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heatpump.api.test.DummyManagedHeatPump;

class ControllerHeatPumpSingleImplTest {

	@Test
	void surplusModeWithUnavailableHeatPump() throws Exception {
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
						.setMode(Mode.SURPLUS) //
						.build()) //
				.next(new TestCase("Heat pump unavailable: no action is written") //
						.onAfterControllersCallbacks(() -> {
							// the Cycle resets the channels before the Controllers, so no
							// stale values remain when the cluster skips this controller
							assertNull(sut.getParams());
							assertFalse(sut.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER).getNextValue()
									.isDefined());

							sut.apply(Mode.SURPLUS, new HeatPumpAction.Power(2000, false), 2000);
							// no write to the heat pump
							assertNull(heatPump.getLastAction());
							// channels reflect the request
							assertEquals(2000, sut.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER)
									.getNextValue().get());
						}));
	}

	@Test
	void warnsIfNotEvaluatedByCluster() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500))) //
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
						.onExecuteControllersCallbacks(sut::getParams) //
						.output(ControllerHeatPumpSingle.ChannelId.NOT_EVALUATED_BY_CLUSTER, false)) //
				.next(new TestCase("Not evaluated again") //
						.output(ControllerHeatPumpSingle.ChannelId.NOT_EVALUATED_BY_CLUSTER, true));
	}

	@Test
	void getParamsHasNoSideEffectsWhileUnavailable() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500))) //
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
						.onAfterControllersCallbacks(() -> sut.apply(Mode.SURPLUS, HeatPumpAction.OWN_CONTROL, 0))) //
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
							assertFalse(sut.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER).getNextValue()
									.isDefined());
						}));
	}

	@Test
	void actualModeIsClearedWhenHeatPumpBecomesUnavailable() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500))) //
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
							sut.apply(Mode.SURPLUS, HeatPumpAction.OWN_CONTROL, 0);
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

	@Test
	void surplusTriggeredStateChangesAreRecordedInHistory() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500))) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0);
		final var sut = new ControllerHeatPumpSingleImpl();
		new ControllerTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SURPLUS) //
						.build());
		var history = sut.getParams().history();

		sut.apply(Mode.SURPLUS, HeatPumpAction.OWN_CONTROL, 3000);
		assertNull(history.getLastStateChangeTriggeredBySurplus());
		assertEquals(3000, history.getLastEntry().idealSetPoint());

		// surplus start
		sut.apply(Mode.SURPLUS, new HeatPumpAction.Power(3000, false), 3000);
		assertEquals(clock.instant(), history.getLastStateChangeTriggeredBySurplus());
		assertTrue(sut.getParams().powerRequested());
		assertEquals(new HeatPumpAction.Power(3000, false), heatPump.getLastAction());

		// another Mode resets the lock, like in EVSE
		sut.apply(Mode.FORCE, new HeatPumpAction.Power(3500, true), 0);
		assertNull(history.getLastStateChangeTriggeredBySurplus());
	}
}
