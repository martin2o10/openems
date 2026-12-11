package io.openems.edge.controller.surplus.priority;

import static io.openems.edge.common.test.TestUtils.withValue;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.function.IntUnaryOperator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.openems.common.test.TimeLeapClock;
import io.openems.edge.common.sum.DummySum;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.controller.surplus.api.DummySurplusConsumer;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Status;
import io.openems.edge.controller.test.ControllerTest;

/**
 * Controller with default settings in a closed loop with a simulated plant. The
 * battery is controlled by a different Edge, that balances the grid to zero.
 */
public class ClosedLoopTest {

	private static final String PRIORITIES = """
			[
				{ "strategy": "FIXED_ORDER", "consumers": [
					{ "id": "evse0", "minRuntime": 300, "hysteresis": 300 } ] },
				{ "strategy": "LARGEST_DEVIATION_FIRST", "consumers": [ { "id": "heat0" }, { "id": "heat1" } ] }
			]""";

	private static class Plant {

		private static final int HOUSE_POWER = 500;
		private static final int HOUSE_NOISE = 20;

		private final TimeLeapClock clock = new TimeLeapClock();
		private final Random random = new Random(0); // reproducible
		private final DummySum sum = new DummySum();
		private final DummySurplusConsumer evse = new DummySurplusConsumer("evse0") //
				.withLimits(4140, 11040, 690) //
				.withActivePower(0);
		private final DummySurplusConsumer heat0 = new DummySurplusConsumer("heat0") //
				.withDeviation(100) //
				.withActivePower(0);
		private final DummySurplusConsumer heat1 = new DummySurplusConsumer("heat1") //
				.withDeviation(95) //
				.withActivePower(0);
		private final List<DummySurplusConsumer> consumers = List.of(this.evse, this.heat0, this.heat1);
		private final ControllerSurplusPriorityImpl sut = new ControllerSurplusPriorityImpl();

		private final IntUnaryOperator production;
		private final int soc;
		private final Delay gridDelay;
		private final Delay batteryDelay;
		private final Delay productionDelay;

		private int time = 0;
		private int battery = 0;
		private int dischargeDuration = 0;

		private Plant(IntUnaryOperator production, int soc, int gridDelay, int batteryDelay, int productionDelay,
				int filterDown, int filterUp) throws Exception {
			this.production = production;
			this.soc = soc;
			this.gridDelay = new Delay(gridDelay);
			this.batteryDelay = new Delay(batteryDelay);
			this.productionDelay = new Delay(productionDelay);
			new ControllerTest(this.sut) //
					.addReference("componentManager", new DummyComponentManager(this.clock)) //
					.addReference("sum", this.sum) //
					.addReference("consumers", this.consumers) //
					.activate(MyConfig.create() //
							.setId("ctrl0") //
							.setPriorities(PRIORITIES) //
							.setFilterTimeConstantDown(filterDown) //
							.setFilterTimeConstantUp(filterUp) //
							.build());
		}

		private int getConsumerPower() {
			return this.consumers.stream() //
					.mapToInt(c -> c.getParams().activePower()) //
					.sum();
		}

		private int getAllowedPower() {
			return this.consumers.stream() //
					.mapToInt(DummySurplusConsumer::getAppliedPower) //
					.sum();
		}

		private void run(int seconds, Runnable afterCycle) {
			for (var i = 0; i < seconds; i++) {
				this.clock.leap(1, SECONDS);
				this.time++;

				final var production = this.production.applyAsInt(this.time);
				final var load = HOUSE_POWER + this.random.nextInt(-HOUSE_NOISE, HOUSE_NOISE + 1)
						+ this.getConsumerPower();
				this.battery += (load - production - this.battery) / 2;
				final var grid = load - production - this.battery;
				this.dischargeDuration = this.battery > 100 //
						? this.dischargeDuration + 1 //
						: 0;

				withValue(this.sum, Sum.ChannelId.GRID_ACTIVE_POWER, this.gridDelay.next(grid));
				withValue(this.sum, Sum.ChannelId.ESS_DISCHARGE_POWER, this.batteryDelay.next(this.battery));
				withValue(this.sum, Sum.ChannelId.PRODUCTION_DC_ACTUAL_POWER, this.productionDelay.next(production));
				withValue(this.sum, Sum.ChannelId.ESS_SOC, this.soc);
				this.sut.run();

				// Consumers follow within a few seconds
				for (var c : this.consumers) {
					final var power = c.getParams().activePower().intValue();
					c.withActivePower(power + (c.getAppliedPower() - power) / 2);
				}
				afterCycle.run();
			}
		}
	}

	/** Provides values some Cycles later. */
	private static class Delay {

		private final Deque<Integer> values = new ArrayDeque<>();
		private final int cycles;

		private Delay(int cycles) {
			this.cycles = cycles;
		}

		private int next(int value) {
			this.values.addLast(value);
			if (this.values.size() > this.cycles + 1) {
				this.values.removeFirst();
			}
			return this.values.getFirst();
		}
	}

	@ParameterizedTest(name = "Delay of grid {0}, battery {1}, production {2}; filter {3}/{4} s")
	@CsvSource({ //
			"0, 0, 0, 25, 45", //
			"1, 0, 0, 25, 45", "2, 0, 0, 25, 45", //
			"0, 1, 0, 25, 45", "0, 2, 0, 25, 45", //
			"0, 0, 1, 25, 45", "0, 0, 2, 25, 45", //
			"2, 1, 0, 25, 45", "1, 2, 0, 25, 45", "2, 2, 2, 25, 45", //
			"2, 2, 2, 25, 25", "2, 2, 2, 45, 45", //
	})
	public void testDelayedValuesDoNotOscillate(int grid, int battery, int production, int filterDown,
			int filterUp) throws Exception {
		// Production drops and returns
		final var plant = new Plant(t -> t <= 900 || t > 1800 ? 9000 : 6000, 85, grid, battery, production,
				filterDown, filterUp);

		// House load, reserved charge power and reserve power
		for (var expected : List.of(9000 - 2750, 6000 - 2750, 9000 - 2750)) {
			plant.run(600, () -> {
				// settle
			});
			final var evsePowers = new ArrayList<Integer>();
			plant.run(300, () -> {
				evsePowers.add(plant.evse.getAppliedPower());
				assertEquals(expected, plant.getAllowedPower(), 60);
			});
			assertEquals(1, evsePowers.stream().distinct().count(), "Charge point has to be stable");
			assertEquals(-2250, plant.battery, 100);
		}
	}

	@Test
	public void testBatteryFirst() throws Exception {
		final var plant = new Plant(t -> 8000, 50, 1, 1, 1, 25, 45);
		plant.run(600, () -> assertEquals(0, plant.getAllowedPower()));
		assertEquals(-7500, plant.battery, 100);
	}

	@ParameterizedTest(name = "Filter {0}/{1} s: battery discharges up to {2} s")
	@CsvSource({ "45, 45, 52", "25, 25, 30", "25, 45, 30" })
	public void testClouds(int filterDown, int filterUp, int expected) throws Exception {
		final var plant = new Plant(t -> t <= 600 || t > 900 ? 9000 : 2000, 85, 1, 2, 1, filterDown, filterUp);
		plant.evse.withStatus(Status.NOT_AVAILABLE);
		plant.run(600, () -> {
			// settle
		});

		// Cloud
		final var longestDischarge = new int[1];
		plant.run(300, () -> longestDischarge[0] = Math.max(longestDischarge[0], plant.dischargeDuration));
		assertEquals(expected, longestDischarge[0], 2);
		assertEquals(0, plant.getConsumerPower(), 1);

		// Sun returns: power rises steadily, without any discharge
		final var last = new int[1];
		plant.run(300, () -> {
			final var power = plant.getAllowedPower();
			assertEquals(Math.max(last[0], power), power, 60);
			assertEquals(0, plant.dischargeDuration);
			last[0] = power;
		});
		assertEquals(9000 - 2750, last[0], 60);
	}

	@Test
	public void testRisingSurplusIsFollowedSlower() {
		final var settings = new SurplusFilter.Settings(25, 45, 10_000, 10_000);
		final var sut = new SurplusFilter();
		sut.apply(settings, 1000, 1);
		assertEquals(1000 + 1000 / 46, sut.apply(settings, 2000, 1), 1);
		sut.reset();
		sut.apply(settings, 1000, 1);
		assertEquals(1000 - 1000 / 26, sut.apply(settings, 0, 1), 1);
	}
}
