package io.openems.edge.edge2edge.sum.meter;

import static io.openems.common.types.MeterType.GRID;
import static io.openems.edge.common.test.TestUtils.withValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import io.openems.common.channel.AccessMode;
import io.openems.common.test.DummyConfigurationAdmin;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.DummySum;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.edge2edge.common.DummyRemoteEdge;
import io.openems.edge.meter.api.ElectricityMeter;

public class Edge2EdgeSumMeterImplTest {

	@Test
	public void test() throws Exception {
		final var remoteSum = new DummySum();
		withValue(remoteSum, Sum.ChannelId.GRID_ACTIVE_POWER, -1000);
		withValue(remoteSum, Sum.ChannelId.GRID_ACTIVE_POWER_L1, -600);
		withValue(remoteSum, Sum.ChannelId.GRID_ACTIVE_POWER_L2, 0);
		withValue(remoteSum, Sum.ChannelId.GRID_ACTIVE_POWER_L3, -400);
		withValue(remoteSum, Sum.ChannelId.GRID_BUY_ACTIVE_ENERGY, 12_345_678L);
		// GRID_SELL_ACTIVE_ENERGY stays undefined
		final var remoteEdge = new DummyRemoteEdge("modbus0") //
				.addComponent(remoteSum, //
						OpenemsComponent.getModbusSlaveNatureTable(AccessMode.READ_ONLY), //
						Sum.getModbusSlaveNatureTable(AccessMode.READ_ONLY));
		final var sut = new Edge2EdgeSumMeterImpl();

		new ComponentTest(sut) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", remoteEdge) //
				.activate(MyConfig.create() //
						.setId("meter0") //
						.setModbusId("modbus0") //
						.build()) //
				.next(new TestCase(), 10) //
				.next(new TestCase() //
						.output(ElectricityMeter.ChannelId.ACTIVE_POWER, -1000) //
						.output(ElectricityMeter.ChannelId.ACTIVE_POWER_L1, -600) //
						.output(ElectricityMeter.ChannelId.ACTIVE_POWER_L2, 0) //
						.output(ElectricityMeter.ChannelId.ACTIVE_POWER_L3, -400) //
						.output(ElectricityMeter.ChannelId.ACTIVE_PRODUCTION_ENERGY, 12_345_678L) //
						.output(ElectricityMeter.ChannelId.ACTIVE_CONSUMPTION_ENERGY, null)) //
				.deactivate();

		assertEquals(GRID, sut.getMeterType());
	}
}
