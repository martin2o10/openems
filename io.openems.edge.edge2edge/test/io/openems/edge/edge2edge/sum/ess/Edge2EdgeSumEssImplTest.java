package io.openems.edge.edge2edge.sum.ess;

import static io.openems.edge.common.test.TestUtils.withValue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import io.openems.common.channel.AccessMode;
import io.openems.common.test.DummyConfigurationAdmin;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.DummySum;
import io.openems.edge.common.sum.GridMode;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.edge2edge.common.DummyRemoteEdge;
import io.openems.edge.ess.api.HybridEss;
import io.openems.edge.ess.api.ManagedSymmetricEss;
import io.openems.edge.ess.api.SymmetricEss;

public class Edge2EdgeSumEssImplTest {

	@Test
	public void test() throws Exception {
		final var remoteSum = new DummySum();
		withValue(remoteSum, Sum.ChannelId.ESS_SOC, 85);
		withValue(remoteSum, Sum.ChannelId.ESS_CAPACITY, 22_000);
		withValue(remoteSum, Sum.ChannelId.GRID_MODE, GridMode.ON_GRID);
		withValue(remoteSum, Sum.ChannelId.ESS_ACTIVE_POWER, 1500);
		withValue(remoteSum, Sum.ChannelId.ESS_REACTIVE_POWER, 0);
		withValue(remoteSum, Sum.ChannelId.ESS_DISCHARGE_POWER, -7500);
		withValue(remoteSum, Sum.ChannelId.ESS_ACTIVE_CHARGE_ENERGY, 1_000L);
		withValue(remoteSum, Sum.ChannelId.ESS_ACTIVE_DISCHARGE_ENERGY, 2_000L);
		withValue(remoteSum, Sum.ChannelId.ESS_DC_CHARGE_ENERGY, 3_000L);
		withValue(remoteSum, Sum.ChannelId.ESS_DC_DISCHARGE_ENERGY, 4_000L);
		final var remoteEdge = new DummyRemoteEdge("modbus0") //
				.addComponent(remoteSum, //
						OpenemsComponent.getModbusSlaveNatureTable(AccessMode.READ_ONLY), //
						Sum.getModbusSlaveNatureTable(AccessMode.READ_ONLY));
		final var sut = new Edge2EdgeSumEssImpl();

		new ComponentTest(sut) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", remoteEdge) //
				.activate(MyConfig.create() //
						.setId("ess0") //
						.setModbusId("modbus0") //
						.build()) //
				.next(new TestCase(), 10) //
				.next(new TestCase() //
						.output(SymmetricEss.ChannelId.SOC, 85) //
						.output(SymmetricEss.ChannelId.CAPACITY, 22_000) //
						.output(SymmetricEss.ChannelId.GRID_MODE, GridMode.ON_GRID) //
						.output(SymmetricEss.ChannelId.ACTIVE_POWER, 1500) //
						.output(SymmetricEss.ChannelId.REACTIVE_POWER, 0) //
						.output(SymmetricEss.ChannelId.ACTIVE_CHARGE_ENERGY, 1_000L) //
						.output(SymmetricEss.ChannelId.ACTIVE_DISCHARGE_ENERGY, 2_000L) //
						.output(HybridEss.ChannelId.DC_DISCHARGE_POWER, -7500) //
						.output(HybridEss.ChannelId.DC_CHARGE_ENERGY, 3_000L) //
						.output(HybridEss.ChannelId.DC_DISCHARGE_ENERGY, 4_000L)) //
				.deactivate();

		assertFalse(ManagedSymmetricEss.class.isInstance(sut));
	}
}
