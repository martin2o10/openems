package io.openems.edge.controller.heatpump.cluster;

import static io.openems.edge.common.test.TestUtils.withValue;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.openems.common.test.TestUtils;
import io.openems.edge.common.sum.DummySum;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.controller.heatpump.single.ControllerHeatPumpSingle;
import io.openems.edge.controller.heatpump.single.ControllerHeatPumpSingleImpl;
import io.openems.edge.controller.heatpump.single.Mode;
import io.openems.edge.controller.test.ControllerTest;
import io.openems.edge.heatpump.api.HeatPumpOperatingState;
import io.openems.edge.heatpump.api.HeatPumpProfile.ApplyPower;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAbilities;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heatpump.api.test.DummyManagedHeatPump;

class ControllerHeatPumpClusterImplTest {

	@Test
	void surplusStartAndStopAreDelayedLikeEvse() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = createHeatPump();
		final var single = createSurplusSingle(heatPump, clock);
		final var sum = new DummySum().withGridActivePower(-3000);
		var test = new ControllerTest(new ControllerHeatPumpClusterImpl()) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("sum", sum) //
				.addReference("ctrls", List.of(single)) //
				.addComponent(heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpCluster0") //
						.setCtrlIds("ctrlHeatPumpSingle0") //
						.build());
		test.next(new TestCase("Surplus is detected, start is delayed") //
				.output(ControllerHeatPumpCluster.ChannelId.SURPLUS_POWER, 3000) //
				.onAfterControllersCallbacks(() -> assertEquals(HeatPumpAction.OWN_CONTROL, heatPump.getLastAction())));
		for (var i = 0; i < 17; i++) {
			test.next(new TestCase().timeleap(clock, 1, SECONDS));
		}
		assertEquals(HeatPumpAction.OWN_CONTROL, heatPump.getLastAction());
		// EVSE accepts a History that starts up to 3 seconds after the 20 seconds
		test.next(new TestCase("Power is applied after 18 seconds of surplus") //
				.timeleap(clock, 1, SECONDS) //
				.onAfterControllersCallbacks(
						() -> assertEquals(new HeatPumpAction.Power(3000), heatPump.getLastAction())));

		// Surplus is gone: the minimum power is kept during the 5 minutes lock after
		// the surplus-triggered start
		withValue(sum, Sum.ChannelId.GRID_ACTIVE_POWER, 500);
		for (var i = 0; i < 59; i++) {
			test.next(new TestCase().timeleap(clock, 5, SECONDS));
			assertEquals(new HeatPumpAction.Power(800), heatPump.getLastAction());
		}
		test.next(new TestCase("Stop after the lock and 60 seconds without surplus") //
				.timeleap(clock, 5, SECONDS) //
				.onAfterControllersCallbacks(() -> assertEquals(HeatPumpAction.OWN_CONTROL, heatPump.getLastAction())));
		test.deactivate();
	}

	@Test
	void readOnlyHeatPumpShowsSurplusShadowDecision() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withReadOnly(true) //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500))) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0);
		final var single = new ControllerHeatPumpSingleImpl();
		new ControllerTest(single) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(io.openems.edge.controller.heatpump.single.MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SURPLUS) //
						.build());

		new ControllerTest(new ControllerHeatPumpClusterImpl()) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("sum", new DummySum().withGridActivePower(-3000)) //
				.addReference("ctrls", List.of(single)) //
				.addComponent(heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpCluster0") //
						.setCtrlIds("ctrlHeatPumpSingle0") //
						.build()) //
				.next(new TestCase("Start is delayed, also in shadow operation") //
						.onAfterControllersCallbacks(() -> {
							assertEquals(null, heatPump.getLastAction());
							assertFalse(single.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER)
									.getNextValue().isDefined());
						})) //
				.next(new TestCase().timeleap(clock, 3, SECONDS)) //
				.next(new TestCase().timeleap(clock, 3, SECONDS)) //
				.next(new TestCase().timeleap(clock, 3, SECONDS)) //
				.next(new TestCase().timeleap(clock, 3, SECONDS)) //
				.next(new TestCase().timeleap(clock, 3, SECONDS)) //
				.next(new TestCase().timeleap(clock, 3, SECONDS)) //
				.next(new TestCase("Surplus decision is visible, but not applied") //
						.timeleap(clock, 3, SECONDS) //
						.onAfterControllersCallbacks(() -> {
							assertEquals(null, heatPump.getLastAction());
							assertEquals(3000, single.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER)
									.getNextValue().get());
						})) //
				.deactivate();
	}

	@Test
	void readOnlyHeatPumpIsNotControlled() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = new DummyManagedHeatPump("heatPump0") //
				.withReadOnly(true) //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500))) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0);
		final var single = new ControllerHeatPumpSingleImpl();
		new ControllerTest(single) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(io.openems.edge.controller.heatpump.single.MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.FORCE) //
						.build());

		new ControllerTest(new ControllerHeatPumpClusterImpl()) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("sum", new DummySum()) //
				.addReference("ctrls", List.of(single)) //
				.addComponent(heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpCluster0") //
						.setCtrlIds("ctrlHeatPumpSingle0") //
						.build()) //
				.next(new TestCase("Decision is visible, but not applied") //
						.onAfterControllersCallbacks(() -> {
							assertEquals(null, heatPump.getLastAction());
							assertEquals(3500, single.channel(ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER)
									.getNextValue().get());
						})) //
				.deactivate();
	}

	@Test
	void missingGridMeasurementCountsAsZero() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = createHeatPump();
		final var single = createSurplusSingle(heatPump, clock);
		final var sum = new DummySum().withGridActivePower(-3000);
		var test = new ControllerTest(new ControllerHeatPumpClusterImpl()) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("sum", sum) //
				.addReference("ctrls", List.of(single)) //
				.addComponent(heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpCluster0") //
						.setCtrlIds("ctrlHeatPumpSingle0") //
						.build());
		test.next(new TestCase("Valid measurement") //
				.output(ControllerHeatPumpCluster.ChannelId.SURPLUS_POWER, 3000));

		withValue(sum, Sum.ChannelId.GRID_ACTIVE_POWER, null);
		test.next(new TestCase("Missing grid measurement counts as zero, like in the EVSE Cluster") //
				.onBeforeControllersCallbacks(() -> assertFalse(sum.getGridActivePower().isDefined())) //
				.onAfterControllersCallbacks(() -> assertEquals(HeatPumpAction.OWN_CONTROL, heatPump.getLastAction())) //
				.output(ControllerHeatPumpCluster.ChannelId.SURPLUS_POWER, 0));
		test.deactivate();
	}

	@Test
	void missingStorageMeasurementCountsAsZero() throws Exception {
		final var clock = TestUtils.createDummyClock();
		final var heatPump = createHeatPump();
		final var single = createSurplusSingle(heatPump, clock);
		final var sum = new DummySum().withGridActivePower(-3000);
		var test = new ControllerTest(new ControllerHeatPumpClusterImpl()) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("sum", sum) //
				.addReference("ctrls", List.of(single)) //
				.addComponent(heatPump) //
				.activate(MyConfig.create() //
						.setId("ctrlHeatPumpCluster0") //
						.setCtrlIds("ctrlHeatPumpSingle0") //
						.build());
		test.next(new TestCase("No storage measurement") //
				.onBeforeControllersCallbacks(() -> assertFalse(sum.getEssDischargePower().isDefined())) //
				.output(ControllerHeatPumpCluster.ChannelId.SURPLUS_POWER, 3000));

		withValue(sum, Sum.ChannelId.ESS_DISCHARGE_POWER, -500);
		test.next(new TestCase("Storage charges with 500 W") //
				.output(ControllerHeatPumpCluster.ChannelId.SURPLUS_POWER, 3500));
		test.deactivate();
	}

	private static ControllerHeatPumpSingleImpl createSurplusSingle(DummyManagedHeatPump heatPump, Clock clock)
			throws Exception {
		final var single = new ControllerHeatPumpSingleImpl();
		new ControllerTest(single) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("heatPump", heatPump) //
				.activate(io.openems.edge.controller.heatpump.single.MyConfig.create() //
						.setId("ctrlHeatPumpSingle0") //
						.setMode(Mode.SURPLUS) //
						.build());
		return single;
	}

	private static DummyManagedHeatPump createHeatPump() {
		return new DummyManagedHeatPump("heatPump0") //
				.withAbilities(new HeatPumpAbilities(new ApplyPower.Continuous(800, 3500))) //
				.withOperatingState(HeatPumpOperatingState.OFF) //
				.withActivePower(0);
	}
}
