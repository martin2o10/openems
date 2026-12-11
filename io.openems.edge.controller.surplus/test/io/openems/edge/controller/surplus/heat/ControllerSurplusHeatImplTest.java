package io.openems.edge.controller.surplus.heat;

import static io.openems.common.test.TestUtils.createDummyClock;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import io.openems.common.test.TimeLeapClock;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.controller.surplus.api.SurplusConsumer;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Status;
import io.openems.edge.controller.test.ControllerTest;

public class ControllerSurplusHeatImplTest {

	private final TimeLeapClock clock = createDummyClock();
	private final DummyHeatElement heat = new DummyHeatElement("heat0") //
			.withTemperatures(500, 700) //
			.withActivePower(0);
	private final ControllerSurplusHeatImpl sut = new ControllerSurplusHeatImpl();

	private ControllerTest activate(int targetTemperature) throws Exception {
		return new ControllerTest(this.sut) //
				.addReference("componentManager", new DummyComponentManager(this.clock)) //
				.addReference("heat", this.heat) //
				.addReference("heatElement", this.heat) //
				.addReference("meter", this.heat) //
				.activate(MyConfig.create() //
						.setId("surplusHeat0") //
						.setHeatId("heat0") //
						.setTargetTemperature(targetTemperature) //
						.build());
	}

	private void assertStatus(Status expected, Integer temperature) {
		this.heat.withTemperatures(temperature, 700);
		assertEquals(expected, this.sut.getParams().status());
	}

	@Test
	public void testPowerIsForwardedOnce() throws Exception {
		final var test = this.activate(0);

		this.sut.applyPower(2500);
		test.next(new TestCase() //
				.output(SurplusConsumer.ChannelId.ALLOWED_POWER, 2500) //
				.output(SurplusConsumer.ChannelId.USABLE_POWER, 9000) //
				.output(SurplusConsumer.ChannelId.CONSUMER_STATUS, Status.AVAILABLE));
		assertEquals(2500, this.heat.takeTargetActivePower());

		// Not called in this Cycle -> off
		test.next(new TestCase() //
				.output(SurplusConsumer.ChannelId.ALLOWED_POWER, 0));
		assertEquals(0, this.heat.takeTargetActivePower());

		this.sut.applyPower(2500);
		this.sut.applyFallback();
		test.next(new TestCase());
		assertEquals(0, this.heat.takeTargetActivePower());
		test.deactivate();
	}

	@Test
	public void testParams() throws Exception {
		this.activate(0);
		this.heat.withActivePower(1234);
		assertEquals(new SurplusConsumer.Params(Status.AVAILABLE, 1234, 0, 9000, 0, 200), this.sut.getParams());
	}

	@Test
	public void testSatisfiedWithHysteresis() throws Exception {
		this.activate(60);
		this.assertStatus(Status.AVAILABLE, 599);
		this.assertStatus(Status.SATISFIED, 600);
		this.assertStatus(Status.SATISFIED, 571);
		this.assertStatus(Status.AVAILABLE, 570);
		this.assertStatus(Status.AVAILABLE, 599);
	}

	@Test
	public void testTargetIsLimitedByDevice() throws Exception {
		this.activate(80);
		assertEquals(200, this.sut.getParams().deviation());
		this.assertStatus(Status.AVAILABLE, 699);
		this.assertStatus(Status.SATISFIED, 700);
	}

	@Test
	public void testDeviceStatus() throws Exception {
		this.activate(0);
		this.heat.withStatus(io.openems.edge.heat.api.Status.ERROR);
		this.assertStatus(Status.NOT_AVAILABLE, 500);
		this.heat.withStatus(io.openems.edge.heat.api.Status.CONTROL_NOT_ALLOWED);
		this.assertStatus(Status.EXTERNALLY_CONTROLLED, 500);

		// Device stops slightly below the target
		this.heat.withStatus(io.openems.edge.heat.api.Status.TEMPERATURE_REACHED);
		this.assertStatus(Status.SATISFIED, 695);
		this.heat.withStatus(io.openems.edge.heat.api.Status.STANDBY);
		this.assertStatus(Status.SATISFIED, 690);
		this.assertStatus(Status.AVAILABLE, 670);
	}

	@Test
	public void testMissingValues() throws Exception {
		this.activate(60);
		this.assertStatus(Status.NOT_AVAILABLE, null);
		assertNull(this.sut.getParams().deviation());
		this.heat.withTemperatures(500, null);
		assertEquals(Status.NOT_AVAILABLE, this.sut.getParams().status());
		this.assertStatus(Status.AVAILABLE, 500);
	}

	@Test
	public void testReadOnlyDeviceIsNotWritten() throws Exception {
		final var test = this.activate(0);
		this.heat.withControlNotAllowed(true);
		this.sut.applyPower(2500);
		test.next(new TestCase() //
				.output(SurplusConsumer.ChannelId.CONSUMER_STATUS, Status.EXTERNALLY_CONTROLLED));
		assertNull(this.heat.takeTargetActivePower());
	}

	@Test
	public void testReportsActualMaximumPower() throws Exception {
		final var test = this.activate(0);
		this.heat.withActivePower(3000);
		for (var i = 0; i <= 60; i++) {
			this.clock.leap(1, SECONDS);
			this.sut.applyPower(6000);
			test.next(new TestCase());
		}
		assertEquals(3200, this.sut.getParams().maxPower());

		// Starts again after the target was reached
		this.assertStatus(Status.SATISFIED, 700);
		this.assertStatus(Status.AVAILABLE, 600);
		assertEquals(9000, this.sut.getParams().maxPower());
	}
}
