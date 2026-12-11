package io.openems.edge.edge2edge.sum.charger;

import static io.openems.edge.common.test.TestUtils.withValue;

import org.junit.jupiter.api.Test;

import io.openems.common.channel.AccessMode;
import io.openems.common.test.DummyConfigurationAdmin;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.DummySum;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.edge2edge.common.DummyRemoteEdge;
import io.openems.edge.ess.dccharger.api.EssDcCharger;

public class Edge2EdgeSumChargerImplTest {

	@Test
	public void test() throws Exception {
		final var remoteSum = new DummySum();
		withValue(remoteSum, Sum.ChannelId.PRODUCTION_ACTIVE_POWER, 9500);
		withValue(remoteSum, Sum.ChannelId.PRODUCTION_AC_ACTIVE_POWER, 500);
		withValue(remoteSum, Sum.ChannelId.PRODUCTION_DC_ACTUAL_POWER, 9000);
		withValue(remoteSum, Sum.ChannelId.PRODUCTION_DC_ACTIVE_ENERGY, 12_345_678L);
		final var remoteEdge = new DummyRemoteEdge("modbus0") //
				.addComponent(remoteSum, //
						OpenemsComponent.getModbusSlaveNatureTable(AccessMode.READ_ONLY), //
						Sum.getModbusSlaveNatureTable(AccessMode.READ_ONLY));

		new ComponentTest(new Edge2EdgeSumChargerImpl()) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", remoteEdge) //
				.activate(MyConfig.create() //
						.setId("charger0") //
						.setModbusId("modbus0") //
						.build()) //
				.next(new TestCase(), 10) //
				.next(new TestCase() //
						.output(EssDcCharger.ChannelId.ACTUAL_POWER, 9000) //
						.output(EssDcCharger.ChannelId.ACTUAL_ENERGY, 12_345_678L)) //
				.deactivate();
	}
}
