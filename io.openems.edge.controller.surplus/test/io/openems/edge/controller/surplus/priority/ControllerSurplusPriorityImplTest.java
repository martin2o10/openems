package io.openems.edge.controller.surplus.priority;

import static io.openems.edge.common.sum.Sum.ChannelId.ESS_DISCHARGE_POWER;
import static io.openems.edge.common.sum.Sum.ChannelId.ESS_SOC;
import static io.openems.edge.common.sum.Sum.ChannelId.GRID_ACTIVE_POWER;
import static io.openems.edge.common.sum.Sum.ChannelId.PRODUCTION_DC_ACTUAL_POWER;
import static io.openems.edge.controller.surplus.api.SurplusConsumer.Status.AVAILABLE;
import static io.openems.edge.controller.surplus.api.SurplusConsumer.Status.EXTERNALLY_CONTROLLED;
import static io.openems.edge.controller.surplus.api.SurplusConsumer.Status.NOT_AVAILABLE;
import static io.openems.edge.controller.surplus.api.SurplusConsumer.Status.SATISFIED;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.CONFIG_INVALID;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.DATA_FROZEN;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.DATA_UNAVAILABLE;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.DISTRIBUTED_POWER;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.ESS_CHARGE_COUNTS_AS_SURPLUS;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.ESS_RESERVED_CHARGE_POWER;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.STATE_MACHINE;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.SURPLUS_POWER;
import static io.openems.edge.controller.surplus.priority.ControllerSurplusPriority.ChannelId.SURPLUS_POWER_RAW;
import static io.openems.edge.controller.surplus.priority.EssPriority.CONSUMERS_FIRST;
import static java.time.temporal.ChronoUnit.HOURS;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.openems.common.test.TimeLeapClock;
import io.openems.edge.common.sum.DummySum;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.controller.surplus.api.DummySurplusConsumer;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Status;
import io.openems.edge.controller.test.ControllerTest;

public class ControllerSurplusPriorityImplTest {

	private static final String EVSE_THEN_HEAT = """
			[
				{ "strategy": "FIXED_ORDER", "consumers": [
					{ "id": "evse0", "minRuntime": 300, "hysteresis": 300 } ] },
				{ "strategy": "LARGEST_DEVIATION_FIRST", "consumers": [ { "id": "heat0" }, { "id": "heat1" } ] }
			]""";
	private static final String HEAT = """
			[ { "strategy": "%s", "consumers": [ { "id": "heat0" }, { "id": "heat1" } ] } ]""";

	private TimeLeapClock clock;
	private DummySurplusConsumer evse;
	private DummySurplusConsumer heat0;
	private DummySurplusConsumer heat1;
	private ControllerTest test;
	/** Alternates DC production by 1 W, because real measurements always change. */
	private int productionNoise = 0;

	@BeforeEach
	public void setup() throws Exception {
		this.clock = new TimeLeapClock();
		this.evse = new DummySurplusConsumer("evse0").withLimits(4140, 11040, 690);
		this.heat0 = new DummySurplusConsumer("heat0");
		this.heat1 = new DummySurplusConsumer("heat1");
		this.test = new ControllerTest(new ControllerSurplusPriorityImpl()) //
				.addReference("componentManager", new DummyComponentManager(this.clock)) //
				.addReference("sum", new DummySum()) //
				.addReference("consumers", List.of(this.heat1, this.evse, this.heat0));
	}

	/**
	 * Creates a configuration without damping and delays.
	 *
	 * @param priorities the priorities
	 * @return the {@link MyConfig.Builder}
	 */
	private static MyConfig.Builder undamped(String priorities) {
		return MyConfig.create() //
				.setId("ctrl0") //
				.setPriorities(priorities) //
				.setReservePower(0) //
				.setFilterTimeConstantDown(0) //
				.setFilterTimeConstantUp(0) //
				.setMaxIncreasePerSecond(1_000_000) //
				.setMaxDecreasePerSecond(1_000_000) //
				.setRecoveryDelay(0);
	}

	/**
	 * Activates the Controller and executes the first Cycle, where the ramp starts
	 * at zero.
	 *
	 * @param config the {@link MyConfig.Builder}
	 * @throws Exception on error
	 */
	private void activate(MyConfig.Builder config) throws Exception {
		this.test.activate(config.build());
		this.next(0, 0, 50, new TestCase());
	}

	private void next(Integer grid, Integer battery, Integer soc, TestCase testCase) throws Exception {
		this.productionNoise = 1 - this.productionNoise;
		this.next(grid, battery, soc, 8000 + this.productionNoise, testCase);
	}

	private void next(Integer grid, Integer battery, Integer soc, Integer production, TestCase testCase)
			throws Exception {
		this.test.next(testCase //
				.timeleap(this.clock, 1, SECONDS) //
				.input(Sum.SINGLETON_COMPONENT_ID, GRID_ACTIVE_POWER, grid) //
				.input(Sum.SINGLETON_COMPONENT_ID, ESS_DISCHARGE_POWER, battery) //
				.input(Sum.SINGLETON_COMPONENT_ID, ESS_SOC, soc) //
				.input(Sum.SINGLETON_COMPONENT_ID, PRODUCTION_DC_ACTUAL_POWER, production));
	}

	/**
	 * Executes one Cycle with the given surplus power.
	 *
	 * @param power the surplus power
	 * @throws Exception on error
	 */
	private void nextWithSurplus(int power) throws Exception {
		final var consumers = List.of(this.evse, this.heat0, this.heat1).stream() //
				.mapToInt(c -> c.getParams().activePower()) //
				.sum();
		this.next(consumers - power, 0, 50, new TestCase() //
				.output(SURPLUS_POWER_RAW, power));
	}

	private void assertPowers(int evse, int heat0, int heat1) {
		assertEquals(List.of(evse, heat0, heat1), List.of(this.evse.getAppliedPower(), this.heat0.getAppliedPower(),
				this.heat1.getAppliedPower()));
	}

	private void assertPowersOfHeat(int heat0, int heat1) {
		assertEquals(List.of(heat0, heat1), List.of(this.heat0.getAppliedPower(), this.heat1.getAppliedPower()));
	}

	@ParameterizedTest(name = "{0}: consumer {1}, grid {2}, battery {3}, SoC {4} -> {5}")
	@CsvSource({ //
			// Below threshold: charge power does not count, discharge reduces
			"ESS_FIRST, 0, 0, -5000, 50, -250", //
			"ESS_FIRST, 0, -3000, -5000, 50, 2750", //
			"ESS_FIRST, 3000, 1000, 500, 79, 1250", //
			// From threshold on: charge power above the reserved power counts
			"ESS_FIRST, 0, 0, -7500, 80, 5250", //
			"ESS_FIRST, 5250, 0, -2250, 99, 5250", //
			"ESS_FIRST, 5000, 0, 1000, 80, 1750", //
			// Full battery: nothing is reserved
			"ESS_FIRST, 0, -7500, 0, 100, 7250", //
			"ESS_FIRST, 4000, -3000, -500, 100, 7250", //
			"CONSUMERS_FIRST, 0, 0, -5000, 10, 4750", //
			"CONSUMERS_FIRST, 3000, 1000, 500, 10, 1250", //
	})
	public void testSurplusPower(EssPriority essPriority, int consumer, int grid, int battery, int soc, int expected)
			throws Exception {
		this.heat0.withActivePower(consumer);
		this.test.activate(undamped(HEAT.formatted("FIXED_ORDER")) //
				.setEssPriority(essPriority) //
				.setReservePower(250) //
				.build());

		this.next(grid, battery, soc, new TestCase() //
				.output(SURPLUS_POWER_RAW, expected) //
				.output(ESS_CHARGE_COUNTS_AS_SURPLUS, essPriority == CONSUMERS_FIRST || soc >= 80));
	}

	@Test
	public void testSocHysteresis() throws Exception {
		this.activate(undamped("[]"));
		this.next(0, -5000, 79, new TestCase() //
				.output(SURPLUS_POWER_RAW, 0) //
				.output(ESS_RESERVED_CHARGE_POWER, null));
		this.next(0, -5000, 80, new TestCase() //
				.output(SURPLUS_POWER_RAW, 3000) //
				.output(ESS_RESERVED_CHARGE_POWER, 2000));
		this.next(0, -5000, 75, new TestCase() //
				.output(SURPLUS_POWER_RAW, 3000));
		this.next(0, -5000, 74, new TestCase() //
				.output(SURPLUS_POWER_RAW, 0));
	}

	@Test
	public void testNoReservedChargePower() throws Exception {
		this.activate(undamped("[]").setEssReservedChargePower(0));
		this.next(0, -5000, 85, new TestCase() //
				.output(SURPLUS_POWER_RAW, 5000) //
				.output(ESS_RESERVED_CHARGE_POWER, 0));
	}

	@Test
	public void testBatteryTakesLessThanReserved() throws Exception {
		this.heat0.withActivePower(4750);
		this.activate(undamped(HEAT.formatted("FIXED_ORDER")).setReservePower(250));
		for (var i = 0; i < 59; i++) {
			this.next(-1500, -500, 97, new TestCase() //
					.output(SURPLUS_POWER_RAW, 4500));
		}
		this.next(-1500, -500, 97, new TestCase() //
				.output(SURPLUS_POWER_RAW, 6000) //
				.output(ESS_RESERVED_CHARGE_POWER, 500));

		// Remaining export equals the reserve power: stable
		this.heat0.withActivePower(6000);
		for (var i = 0; i < 300; i++) {
			this.next(-250, -500, 97, new TestCase() //
					.output(SURPLUS_POWER_RAW, 6000));
		}

		// Export ends: returns by ramp
		this.next(0, -500, 97, new TestCase() //
				.output(ESS_RESERVED_CHARGE_POWER, 510));
		for (var i = 0; i < 200; i++) {
			this.next(0, -500, 97, new TestCase());
		}
		this.next(0, -500, 97, new TestCase() //
				.output(ESS_RESERVED_CHARGE_POWER, 2000));
	}

	@Test
	public void testFilterAndRamp() throws Exception {
		this.test.activate(undamped("[]") //
				.setFilterTimeConstantDown(25) //
				.setFilterTimeConstantUp(45) //
				.setMaxIncreasePerSecond(100) //
				.setMaxDecreasePerSecond(500) //
				.build());
		this.next(-5000, 0, 50, new TestCase() //
				.output(SURPLUS_POWER, 0));
		this.next(-5000, 0, 50, new TestCase() //
				.output(SURPLUS_POWER, 100));
		// Ramp is independent of the Cycle time
		this.clock.leap(9, SECONDS);
		this.next(-5000, 0, 50, new TestCase() //
				.output(SURPLUS_POWER, 1100));
		for (var i = 0; i < 39; i++) {
			this.next(-5000, 0, 50, new TestCase());
		}
		this.next(-5000, 0, 50, new TestCase() //
				.output(SURPLUS_POWER, 5000));

		// Filter: about 63 % of the step after the time constant
		for (var i = 0; i < 24; i++) {
			this.next(0, 0, 50, new TestCase());
		}
		this.next(0, 0, 50, new TestCase() //
				.output(SURPLUS_POWER, 1876));
		// Never negative
		for (var i = 0; i < 60; i++) {
			this.next(5000, 0, 50, new TestCase());
		}
		this.next(5000, 0, 50, new TestCase() //
				.output(SURPLUS_POWER, 0));
	}

	@Test
	public void testEvseStartsAboveMinimumPower() throws Exception {
		this.activate(undamped(EVSE_THEN_HEAT));
		// Not enough for the charge point including hysteresis: next stage gets it
		this.nextWithSurplus(4400);
		this.assertPowers(0, 4400, 0);
		// Rounded down to 10 A; remaining power for the next stage
		this.nextWithSurplus(7000);
		this.assertPowers(6900, 100, 0);
		// Continues without hysteresis
		this.nextWithSurplus(4200);
		this.assertPowers(4140, 0, 0);
		this.nextWithSurplus(4200);
		this.assertPowers(4140, 0, 0);
	}

	@Test
	public void testMinRuntime() throws Exception {
		this.activate(undamped(EVSE_THEN_HEAT));
		this.nextWithSurplus(5000);
		this.assertPowers(4830, 170, 0);
		for (var i = 0; i < 299; i++) {
			this.nextWithSurplus(1000);
			this.assertPowers(4140, 0, 0);
		}
		this.nextWithSurplus(1000);
		this.assertPowers(0, 0, 0);
		this.nextWithSurplus(1000);
		this.assertPowers(0, 1000, 0);
	}

	@Test
	public void testMinRuntimeEndsIfNotAvailable() throws Exception {
		this.activate(undamped(EVSE_THEN_HEAT));
		this.nextWithSurplus(5000);
		this.evse.withStatus(NOT_AVAILABLE);
		this.nextWithSurplus(1000);
		assertEquals(0, this.evse.getAppliedPower());
	}

	@Test
	public void testPowerOfStoppingConsumerIsNotDistributed() throws Exception {
		this.activate(undamped(EVSE_THEN_HEAT));
		// Switch-off delay of the charge point
		this.evse.withStatus(SATISFIED).withActivePower(4140);
		this.nextWithSurplus(6000);
		this.assertPowers(0, 1860, 0);
		// A running consumer uses more than it is allowed to
		this.evse.withStatus(AVAILABLE).withActivePower(5500);
		this.nextWithSurplus(5000);
		this.assertPowers(4830, 0, 0);
	}

	@ParameterizedTest
	@EnumSource(value = Status.class, names = { "SATISFIED", "NOT_AVAILABLE" })
	public void testSkipsConsumer(Status status) throws Exception {
		this.heat0.withStatus(status);
		this.activate(undamped(HEAT.formatted("FIXED_ORDER")));
		this.nextWithSurplus(5000);
		this.assertPowersOfHeat(0, 5000);
	}

	@Test
	public void testExternallyControlledIsHouseLoad() throws Exception {
		this.evse.withStatus(EXTERNALLY_CONTROLLED).withActivePower(11000);
		this.activate(undamped(EVSE_THEN_HEAT));
		this.next(-2000, 0, 50, new TestCase() //
				.output(SURPLUS_POWER_RAW, 2000) //
				.output(DISTRIBUTED_POWER, 2000));
		this.assertPowers(0, 2000, 0);
	}

	@Test
	public void testUnknownPowerReducesSurplus() throws Exception {
		this.activate(undamped(HEAT.formatted("FIXED_ORDER")));
		this.nextWithSurplus(5000);
		this.heat0.withActivePower(null);
		this.next(0, 0, 50, new TestCase() //
				.output(SURPLUS_POWER_RAW, 0));
		this.assertPowersOfHeat(0, 0);
	}

	@Test
	public void testLargestDeviationFirst() throws Exception {
		this.activate(undamped(HEAT.formatted("LARGEST_DEVIATION_FIRST")));
		this.heat0.withDeviation(100);
		this.heat1.withDeviation(150);
		this.nextWithSurplus(12000);
		this.assertPowersOfHeat(3000, 9000);
		// Less than 1 K: no change of the order
		this.heat1.withDeviation(91);
		this.nextWithSurplus(12000);
		this.assertPowersOfHeat(3000, 9000);
		this.heat1.withDeviation(90);
		this.nextWithSurplus(12000);
		this.assertPowersOfHeat(9000, 3000);
		// No measurement: last of the group
		this.heat0.withDeviation(null);
		this.nextWithSurplus(8000);
		this.assertPowersOfHeat(0, 8000);
	}

	@Test
	public void testEqual() throws Exception {
		this.activate(undamped(HEAT.formatted("EQUAL")));
		this.nextWithSurplus(5000);
		this.assertPowersOfHeat(2500, 2500);
		// Power that one consumer is not able to use is for the other one
		this.heat0.withLimits(0, 1000, 0);
		this.nextWithSurplus(5000);
		this.assertPowersOfHeat(1000, 4000);
		// Not enough for both
		this.heat0.withLimits(3000, 9000, 0);
		this.heat1.withLimits(3000, 9000, 0);
		this.nextWithSurplus(5000);
		this.assertPowersOfHeat(5000, 0);
	}

	@Test
	public void testModifiedKeepsRuntimeAndFilter() throws Exception {
		this.activate(undamped(EVSE_THEN_HEAT));
		this.nextWithSurplus(5000);
		this.assertPowers(4830, 170, 0);

		// Change order: charge point keeps its minimum runtime
		final var heatThenEvse = """
				[
					{ "strategy": "FIXED_ORDER", "consumers": [ { "id": "heat0" } ] },
					{ "strategy": "FIXED_ORDER", "consumers": [
						{ "id": "evse0", "minRuntime": 300 }, { "id": "heat1", "enabled": false } ] }
				]""";
		this.test.modified(undamped(heatThenEvse).setFilterTimeConstantUp(45).build());
		final var calls = this.heat1.getApplyPowerCalls();
		this.nextWithSurplus(5000);
		this.assertPowers(4140, 5000, 0);

		// Filter continues with the last value
		this.next(0, 0, 50, new TestCase() //
				.output(SURPLUS_POWER_RAW, 9140) //
				.output(SURPLUS_POWER, 5090));
		// Removed consumers are stopped exactly once
		assertEquals(calls + 1, this.heat1.getApplyPowerCalls());
	}

	@Test
	public void testDeactivateStopsConsumers() throws Exception {
		this.activate(undamped(HEAT.formatted("FIXED_ORDER")));
		this.nextWithSurplus(5000);
		this.test.deactivate();
		this.assertPowersOfHeat(0, 0);
		assertTrue(this.heat0.isFallback());
	}

	@ParameterizedTest
	@ValueSource(strings = { //
			// Unknown and duplicated consumers
			"""
					[ { "strategy": "FIXED_ORDER", "consumers": [ { "id": "foo0" }, { "id": "heat0" } ] } ]""", //
			"""
					[ { "strategy": "FIXED_ORDER", "consumers": [ { "id": "heat0" }, { "id": "heat0" } ] } ]""", //
			// Faulty consumers and stages
			"""
					[ { "strategy": "FIXED_ORDER", "consumers": [ 1, {}, { "id": "heat1", "minPower": -1 },
						{ "id": "heat0" } ] } ]""", //
			"""
					[ { "strategy": "FOO", "consumers": [ { "id": "heat1" } ] }, {}, 1,
						{ "strategy": "FIXED_ORDER", "consumers": [ { "id": "heat0" } ] } ]""", //
	})
	public void testInvalidPriorities(String priorities) throws Exception {
		this.activate(undamped(priorities));
		this.next(-5000, 0, 50, new TestCase() //
				.output(CONFIG_INVALID, true) //
				.output(DISTRIBUTED_POWER, 5000));
		assertEquals(5000, this.heat0.getAppliedPower());
	}

	@Test
	public void testInvalidJson() throws Exception {
		this.activate(undamped("foo"));
		this.next(-5000, 0, 50, new TestCase() //
				.output(CONFIG_INVALID, true) //
				.output(DISTRIBUTED_POWER, 0));
		this.test.modified(undamped(HEAT.formatted("FIXED_ORDER")).build());
		this.next(-5000, 0, 50, new TestCase() //
				.output(CONFIG_INVALID, false) //
				.output(DISTRIBUTED_POWER, 5000));
	}

	@ParameterizedTest(name = "Missing value {0}")
	@ValueSource(ints = { 0, 1, 2 })
	public void testMissingValue(int missing) throws Exception {
		final Integer[] values = { -5000, 0, 50 };
		values[missing] = null;
		this.activate(undamped(EVSE_THEN_HEAT).setRecoveryDelay(30));
		for (var i = 0; i < 29; i++) {
			this.next(-5000, 0, 50, new TestCase() //
					.output(STATE_MACHINE, State.FALLBACK));
			this.assertPowers(0, 0, 0);
		}
		this.next(-5000, 0, 50, new TestCase() //
				.output(STATE_MACHINE, State.RUNNING));
		this.nextWithSurplus(5000);
		this.assertPowers(4830, 170, 0);

		// Last powers are kept for a short time
		for (var i = 0; i < 10; i++) {
			this.next(values[0], values[1], values[2], new TestCase() //
					.output(STATE_MACHINE, State.WAITING_FOR_DATA) //
					.output(DATA_UNAVAILABLE, false) //
					.output(SURPLUS_POWER_RAW, null) //
					.output(DISTRIBUTED_POWER, 5000));
			this.assertPowers(4830, 170, 0);
		}
		// Fallback ignores the minimum runtime
		this.next(values[0], values[1], values[2], new TestCase() //
				.output(STATE_MACHINE, State.FALLBACK) //
				.output(DATA_UNAVAILABLE, true) //
				.output(DISTRIBUTED_POWER, 0));
		this.assertPowers(0, 0, 0);
		assertTrue(this.evse.isFallback());
		assertTrue(this.heat0.isFallback());

		// Restart after all values were valid for 30 seconds
		for (var i = 0; i < 30; i++) {
			this.next(-5000, 0, 50, new TestCase() //
					.output(STATE_MACHINE, State.FALLBACK) //
					.output(DATA_UNAVAILABLE, false));
		}
		this.next(-5000, 0, 50, new TestCase() //
				.output(STATE_MACHINE, State.RUNNING));
		assertFalse(this.evse.isFallback());
	}

	@Test
	public void testShortInterruption() throws Exception {
		this.activate(undamped(HEAT.formatted("FIXED_ORDER")).setRecoveryDelay(30));
		for (var i = 0; i < 30; i++) {
			this.next(-5000, 0, 50, new TestCase());
		}
		for (var i = 0; i < 5; i++) {
			this.next(null, 0, 50, new TestCase() //
					.output(STATE_MACHINE, State.WAITING_FOR_DATA));
		}
		this.next(-5000, 0, 50, new TestCase() //
				.output(STATE_MACHINE, State.RUNNING));
	}

	@Test
	public void testValuesReturnOneAfterTheOther() throws Exception {
		this.test.activate(undamped(HEAT.formatted("FIXED_ORDER")).setRecoveryDelay(30).build());
		// Battery after 7 s, production after 9 s, grid after 19 s; grid is missing
		// again at 40 s
		for (var t = 0; t < 41 + 30; t++) {
			this.next(t < 19 || t == 40 ? null : Integer.valueOf(-5000), //
					t < 7 ? null : Integer.valueOf(0), //
					t < 7 ? null : Integer.valueOf(50), //
					t < 9 ? null : Integer.valueOf(8000 + t), //
					new TestCase() //
							.output(STATE_MACHINE, State.FALLBACK));
		}
		this.next(-5000, 0, 50, new TestCase() //
				.output(STATE_MACHINE, State.RUNNING));
	}

	@ParameterizedTest
	@ValueSource(ints = { 60, 20 })
	public void testFrozenValues(int timeout) throws Exception {
		this.test.activate(undamped(HEAT.formatted("FIXED_ORDER")) //
				.setFrozenValuesTimeout(timeout) //
				.setRecoveryDelay(10) //
				.build());
		for (var i = 0; i < 10; i++) {
			this.next(-5000, 0, 50, new TestCase());
		}
		for (var i = 0; i < timeout; i++) {
			this.next(-4000, 0, 50, 8000, new TestCase() //
					.output(STATE_MACHINE, State.RUNNING) //
					.output(DATA_FROZEN, false));
		}
		// No additional fallback delay
		this.next(-4000, 0, 50, 8000, new TestCase() //
				.output(STATE_MACHINE, State.FALLBACK) //
				.output(DATA_FROZEN, true) //
				.output(DATA_UNAVAILABLE, false));
		assertTrue(this.heat0.isFallback());

		// Recovery delay starts with the first change
		for (var i = 0; i < 10; i++) {
			this.next(-5000, 0, 50, new TestCase() //
					.output(STATE_MACHINE, State.FALLBACK) //
					.output(DATA_FROZEN, false));
		}
		this.next(-5000, 0, 50, new TestCase() //
				.output(STATE_MACHINE, State.RUNNING));
	}

	@ParameterizedTest(name = "Only value {0} changes")
	@ValueSource(ints = { 0, 1, 2 })
	public void testOneChangingValueIsNotFrozen(int changing) throws Exception {
		this.test.activate(undamped("[]").build());
		for (var i = 0; i < 200; i++) {
			final var change = i / 59; // changes every 59 seconds
			this.next(changing == 0 ? change : 0, changing == 1 ? change : 0, 50, changing == 2 ? change : 0,
					new TestCase() //
							.output(STATE_MACHINE, State.RUNNING));
		}
	}

	@Test
	public void testFrozenValuesDisabled() throws Exception {
		this.test.activate(undamped("[]").setFrozenValuesTimeout(0).build());
		for (var i = 0; i < 200; i++) {
			this.next(0, 0, 50, 0, new TestCase() //
					.output(STATE_MACHINE, State.RUNNING));
		}
	}

	@Test
	public void testClockIsSetBack() throws Exception {
		this.activate(undamped(HEAT.formatted("FIXED_ORDER")).setRecoveryDelay(30));
		for (var i = 0; i < 30; i++) {
			this.next(-5000, 0, 50, new TestCase());
		}
		this.clock.leap(-1, HOURS);
		for (var i = 0; i < 30; i++) {
			this.next(-5000, 0, 50, new TestCase() //
					.output(STATE_MACHINE, State.FALLBACK));
		}
		this.next(-5000, 0, 50, new TestCase() //
				.output(STATE_MACHINE, State.RUNNING));
	}
}
