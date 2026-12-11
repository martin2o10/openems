package io.openems.edge.edge2edge.ess;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.openems.common.channel.AccessMode;
import io.openems.common.test.DummyConfigurationAdmin;
import io.openems.edge.bridge.modbus.api.task.WriteTask;
import io.openems.edge.bridge.modbus.test.DummyModbusBridge;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.edge2edge.common.DummyRemoteEdge;
import io.openems.edge.ess.api.ManagedSymmetricEss;
import io.openems.edge.ess.api.SymmetricEss;
import io.openems.edge.ess.test.DummyManagedSymmetricEss;

public class Edge2EdgeEssImplTest {

	@Test
	public void test() throws Exception {
		new ComponentTest(new Edge2EdgeEssImpl()) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", new DummyModbusBridge("modbus0")) //
				.activate(MyConfig.create() //
						.setId("ess0") //
						.setModbusId("modbus0") //
						.setRemoteAccessMode(AccessMode.READ_WRITE) //
						.setRemoteComponentId("ess0") //
						.build())
				.next(new TestCase()) //
				.deactivate();
	}

	@Test
	public void testReadsAndWritesRemoteEss() throws Exception {
		final var remoteEdge = new DummyRemoteEdge("modbus0") //
				.addComponent(new DummyManagedSymmetricEss("ess0").withActivePower(1234), //
						OpenemsComponent.getModbusSlaveNatureTable(AccessMode.READ_WRITE), //
						SymmetricEss.getModbusSlaveNatureTable(AccessMode.READ_WRITE), //
						ManagedSymmetricEss.getModbusSlaveNatureTable(AccessMode.READ_WRITE));
		new ComponentTest(new Edge2EdgeEssImpl()) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", remoteEdge) //
				.activate(MyConfig.create() //
						.setId("ess0") //
						.setModbusId("modbus0") //
						.setRemoteAccessMode(AccessMode.READ_WRITE) //
						.setRemoteComponentId("ess0") //
						.build())
				.next(new TestCase(), 15) //
				.next(new TestCase() //
						.output(SymmetricEss.ChannelId.ACTIVE_POWER, 1234)) //
				.deactivate();
		assertTrue(remoteEdge.getTasks().stream().anyMatch(WriteTask.class::isInstance));
	}

}
