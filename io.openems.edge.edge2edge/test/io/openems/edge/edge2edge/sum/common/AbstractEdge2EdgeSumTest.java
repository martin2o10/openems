package io.openems.edge.edge2edge.sum.common;

import static io.openems.common.channel.AccessMode.READ_ONLY;
import static io.openems.edge.common.test.TestUtils.withValue;
import static io.openems.edge.edge2edge.common.DummyRemoteEdge.FIRST_COMPONENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.openems.common.test.AbstractComponentConfig;
import io.openems.common.test.DummyConfigurationAdmin;
import io.openems.edge.bridge.modbus.api.task.FC3ReadRegistersTask;
import io.openems.edge.bridge.modbus.api.task.WriteTask;
import io.openems.edge.common.channel.ChannelId;
import io.openems.edge.common.channel.WriteChannel;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.DummySum;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.edge2edge.common.DummyRemoteEdge;
import io.openems.edge.edge2edge.common.Edge2Edge;
import io.openems.edge.edge2edge.sum.charger.Edge2EdgeSumChargerImpl;
import io.openems.edge.edge2edge.sum.ess.Edge2EdgeSumEssImpl;
import io.openems.edge.edge2edge.sum.meter.Edge2EdgeSumMeterImpl;
import io.openems.edge.ess.api.HybridEss;
import io.openems.edge.ess.dccharger.api.EssDcCharger;
import io.openems.edge.meter.api.ElectricityMeter;
import io.openems.edge.meter.test.DummyElectricityMeter;

/**
 * Tests the behavior that is common for all Edge2Edge.Sum Components.
 */
public class AbstractEdge2EdgeSumTest {

	/** Address of the Sum nature: header and OpenemsComponent nature before. */
	private static final int SUM_NATURE = FIRST_COMPONENT + 20 + 80;
	/** Enough Cycles to find the remote Sum, even behind another Component. */
	private static final int SEARCH_CYCLES = 15;

	private static record Sut(AbstractEdge2EdgeSum component, AbstractComponentConfig config, Sum.ChannelId remote,
			ChannelId local) {

		@Override
		public String toString() {
			return this.component.getClass().getSimpleName();
		}
	}

	private static Stream<Sut> suts() {
		return Stream.of(//
				new Sut(new Edge2EdgeSumMeterImpl(), //
						io.openems.edge.edge2edge.sum.meter.MyConfig.create() //
								.setId("meter0").setModbusId("modbus0").build(), //
						Sum.ChannelId.GRID_ACTIVE_POWER, ElectricityMeter.ChannelId.ACTIVE_POWER), //
				new Sut(new Edge2EdgeSumChargerImpl(), //
						io.openems.edge.edge2edge.sum.charger.MyConfig.create() //
								.setId("charger0").setModbusId("modbus0").build(), //
						Sum.ChannelId.PRODUCTION_DC_ACTUAL_POWER, EssDcCharger.ChannelId.ACTUAL_POWER), //
				new Sut(new Edge2EdgeSumEssImpl(), //
						io.openems.edge.edge2edge.sum.ess.MyConfig.create() //
								.setId("ess0").setModbusId("modbus0").build(), //
						Sum.ChannelId.ESS_DISCHARGE_POWER, HybridEss.ChannelId.DC_DISCHARGE_POWER));
	}

	private final DummySum remoteSum = new DummySum();
	private final DummyRemoteEdge remoteEdge = new DummyRemoteEdge("modbus0");

	private void addRemoteSum() {
		this.remoteEdge.addComponent(this.remoteSum, //
				OpenemsComponent.getModbusSlaveNatureTable(READ_ONLY), //
				Sum.getModbusSlaveNatureTable(READ_ONLY));
	}

	private ComponentTest activate(Sut sut) throws Exception {
		return new ComponentTest(sut.component) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", this.remoteEdge) //
				.activate(sut.config);
	}

	@ParameterizedTest
	@MethodSource("suts")
	public void testNeverWrites(Sut sut) throws Exception {
		this.addRemoteSum();
		final var test = this.activate(sut);

		for (var i = 0; i < SEARCH_CYCLES; i++) {
			for (var task : this.remoteEdge.getTasks()) {
				assertInstanceOf(FC3ReadRegistersTask.class, task);
				assertFalse(task instanceof WriteTask);
			}
			test.next(new TestCase());
		}
		// Exactly one request per Cycle
		assertEquals(1, this.remoteEdge.getTasks().size());
		assertEquals(SUM_NATURE, this.remoteEdge.getTasks().getFirst().getStartAddress());

		for (var channel : sut.component.channels()) {
			assertFalse(channel instanceof WriteChannel<?>, channel.address().toString());
			assertEquals(READ_ONLY, channel.channelDoc().getAccessMode(), channel.address().toString());
		}
	}

	@ParameterizedTest
	@MethodSource("suts")
	public void testUndefinedIsNotZero(Sut sut) throws Exception {
		this.addRemoteSum();
		final var test = this.activate(sut) //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, null) //
						.output(Edge2Edge.ChannelId.REMOTE_NO_OPENEMS, false) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, false));

		withValue(this.remoteSum, sut.remote, 0);
		this.remoteEdge.clear();
		this.addRemoteSum();
		test.next(new TestCase() //
				.output(sut.local, 0));

		withValue(this.remoteSum, sut.remote, null);
		this.remoteEdge.clear();
		this.addRemoteSum();
		test.next(new TestCase() //
				.output(sut.local, null));
	}

	@ParameterizedTest
	@MethodSource("suts")
	public void testConnectionLossAndMovedAddress(Sut sut) throws Exception {
		withValue(this.remoteSum, sut.remote, 1234);
		this.addRemoteSum();
		final var test = this.activate(sut) //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, 1234));

		this.remoteEdge.setConnected(false);
		test //
				.next(new TestCase() //
						.output(sut.local, null)) //
				.next(new TestCase(), 5) //
				.next(new TestCase() //
						.output(sut.local, null) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, false));

		// Another Component is now in front of the remote Sum
		this.remoteEdge.clear().addComponent(new DummyElectricityMeter("meter0"), //
				OpenemsComponent.getModbusSlaveNatureTable(READ_ONLY), //
				ElectricityMeter.getModbusSlaveNatureTable(READ_ONLY));
		this.addRemoteSum();
		this.remoteEdge.setConnected(true);
		test //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, 1234));
		assertTrue(this.remoteEdge.getTasks().getFirst().getStartAddress() > SUM_NATURE);
	}

	@ParameterizedTest
	@MethodSource("suts")
	public void testSingleLostMessage(Sut sut) throws Exception {
		withValue(this.remoteSum, sut.remote, 1234);
		this.addRemoteSum();
		final var test = this.activate(sut) //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, 1234));

		this.remoteEdge.setConnected(false);
		test.next(new TestCase() //
				.output(sut.local, null));
		this.remoteEdge.setConnected(true);
		test //
				.next(new TestCase() // validates the known address
						.output(sut.local, null)) //
				.next(new TestCase() //
						.output(sut.local, 1234));
	}

	// The remote Edge restarts its Modbus/TCP-Api so quickly, that no request fails
	@ParameterizedTest
	@MethodSource("suts")
	public void testMovedAddressWithoutConnectionLoss(Sut sut) throws Exception {
		withValue(this.remoteSum, sut.remote, 1234);
		this.addRemoteSum();
		final var test = this.activate(sut) //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, 1234));

		this.remoteEdge.clear().addComponent(new DummyElectricityMeter("meter0").withActivePower(9999), //
				OpenemsComponent.getModbusSlaveNatureTable(READ_ONLY), //
				ElectricityMeter.getModbusSlaveNatureTable(READ_ONLY));
		this.addRemoteSum();
		test //
				.next(new TestCase() //
						.output(sut.local, null) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, true)) //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, 1234) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, false));
	}

	@ParameterizedTest
	@MethodSource("suts")
	public void testUnexpectedStructure(Sut sut) throws Exception {
		withValue(this.remoteSum, sut.remote, 1234);
		this.addRemoteSum();
		// Length
		this.remoteEdge.withRegister(SUM_NATURE + 1, 240);
		final var test = this.activate(sut) //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, null) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, true));

		// Hash
		this.remoteEdge.clear();
		this.addRemoteSum();
		this.remoteEdge.withRegister(SUM_NATURE, 0x1234);
		test //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, null) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, true));

		// No remote Sum
		this.remoteEdge.clear().addComponent(new DummyElectricityMeter("meter0").withActivePower(9999), //
				OpenemsComponent.getModbusSlaveNatureTable(READ_ONLY), //
				ElectricityMeter.getModbusSlaveNatureTable(READ_ONLY));
		test //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, null) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, true));

		// Recovers on its own
		this.remoteEdge.clear();
		this.addRemoteSum();
		test //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, 1234) //
						.output(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT, false));
	}

	@ParameterizedTest
	@MethodSource("suts")
	public void testRemoteIsNotOpenems(Sut sut) throws Exception {
		withValue(this.remoteSum, sut.remote, 1234);
		this.addRemoteSum();
		this.remoteEdge.withRegister(0, 0x1234);
		this.activate(sut) //
				.next(new TestCase(), SEARCH_CYCLES) //
				.next(new TestCase() //
						.output(sut.local, null) //
						.output(Edge2Edge.ChannelId.REMOTE_NO_OPENEMS, true));
	}
}
