package io.openems.edge.heatpump.broetje.neo;

import static io.openems.common.utils.ReflectionUtils.getValueViaReflection;
import static io.openems.edge.common.test.TestUtils.withValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.openems.common.test.TimeLeapClock;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.bridge.modbus.api.ModbusProtocol;
import io.openems.edge.bridge.modbus.api.element.UnsignedWordElement;
import io.openems.edge.bridge.modbus.api.task.FC6WriteRegisterTask;
import io.openems.edge.bridge.modbus.api.task.Task.ExecuteState;
import io.openems.edge.bridge.modbus.test.DummyModbusBridge;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.heat.api.Heat;
import io.openems.edge.heatpump.api.HeatPumpActionType;
import io.openems.edge.heatpump.api.HeatPumpOperatingState;
import io.openems.edge.heatpump.api.HeatPumpProfile.ApplyPower;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heatpump.api.ManagedHeatPump;
import io.openems.edge.heat.api.Status;
import io.openems.edge.heatpump.broetje.neo.SetpointHandler.Group;
import io.openems.edge.meter.api.ElectricityMeter;

class HeatPumpBroetjeNeoImplTest {

	private static final Instant START = Instant.parse("2026-11-06T12:00:00Z");
	private static final List<Integer> NO_WRITE = Arrays.asList(null, null, null);

	private static DummyModbusBridge createBridge() {
		return new DummyModbusBridge("modbus0") //
				.withInputRegisters(10, //
						50, 480, 350, 300, 420, // outdoor, DHW, flow, return, buffer [0.1 °C]
						0, 0, 0, 0, 0, 0, 0, 0, 0, 0, // 15-24
						1, 0, 0, // running, fault, 4-way valve
						0, // volume flow
						450, 42, // compressor speed [‰], COP [0.1]
						0, // fresh water temperature
						1, // grid operator release
						0, // delayed outdoor temperature
						450, // return/storage setpoint [0.1 °C]
						0, 0, 0, 0, 0, 0, // 35-40
						20) // demand: space heating
				.withInputRegisters(60, //
						0, 10, // thermal energy heating [kWh]
						0, 20, // electric energy heating [kWh]
						0, 5, // thermal energy DHWS [kWh]
						0, 6, // electric energy DHWS [kWh]
						0, 1234, // total electric energy [kWh]
						0, 1500, // electric power [W]
						0, 7, // total thermal energy [kWh]
						0, 52) // thermal power [0.1 kW]
				.withRegister(100, 1) // operating mode: automatic
				.withRegister(125, 0) // power setpoint readback
				.withRegisters(149, 0, 0); // grid operator release readback
	}

	private static ComponentTest createWritable(HeatPumpBroetjeNeoImpl sut, TimeLeapClock clock) throws Exception {
		return new ComponentTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("setModbus", createBridge().withClock(clock)) //
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.setReadOnly(false) //
						.build());
	}

	/**
	 * Mandatory Channels are invalidated by the Modbus bridge after a failed read.
	 *
	 * @param testCase the {@link TestCase}
	 * @return the {@link TestCase}
	 */
	private static TestCase invalid(TestCase testCase) {
		return testCase //
				.input(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_RUNNING, null) //
				.input(ElectricityMeter.ChannelId.ACTIVE_POWER, null);
	}

	private static Optional<Integer> writeValue(HeatPumpBroetjeNeoImpl sut, HeatPumpBroetjeNeo.ChannelId channelId) {
		return sut.<IntegerWriteChannel>channel(channelId).getNextWriteValue();
	}

	private static HeatPumpActionType action(HeatPumpBroetjeNeoImpl sut) {
		return sut.channel(ManagedHeatPump.ChannelId.ACTION).getNextValue().asEnum();
	}

	/**
	 * Runs a Cycle in which the device confirms the pending writes.
	 *
	 * @param test the {@link ComponentTest}
	 * @param sut  the {@link HeatPumpBroetjeNeoImpl}
	 * @throws Exception on error
	 */
	private static void confirmWrites(ComponentTest test, HeatPumpBroetjeNeoImpl sut) throws Exception {
		test.next(new TestCase() //
				.onExecuteWriteCallbacks(() -> executeWrites(sut, ExecuteState.OK)));
	}

	@Test
	void testReadOnly() throws Exception {
		var sut = new HeatPumpBroetjeNeoImpl();
		new ComponentTest(sut) //
				.addReference("componentManager", new DummyComponentManager()) //
				.addReference("setModbus", createBridge()) //
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.build()) //
				.next(new TestCase()) //
				.next(new TestCase("Values are read from the NEO-RKM") //
						.output(HeatPumpBroetjeNeo.ChannelId.OUTDOOR_TEMPERATURE, 50) //
						.output(HeatPumpBroetjeNeo.ChannelId.DOMESTIC_HOT_WATER_TEMPERATURE, 480) //
						.output(HeatPumpBroetjeNeo.ChannelId.FLOW_TEMPERATURE, 350) //
						.output(HeatPumpBroetjeNeo.ChannelId.RETURN_TEMPERATURE, 300) //
						.output(Heat.ChannelId.TEMPERATURE, 420) //
						.output(Heat.ChannelId.TARGET_TEMPERATURE, 450) //
						.output(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_RUNNING, true) //
						.output(HeatPumpBroetjeNeo.ChannelId.DEVICE_FAULT, false) //
						.output(HeatPumpBroetjeNeo.ChannelId.DEFROST_VALVE_ACTIVE, false) //
						.output(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE, true) //
						.output(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_SPEED, 450) //
						.output(HeatPumpBroetjeNeo.ChannelId.COEFFICIENT_OF_PERFORMANCE, 4.2) //
						.output(HeatPumpBroetjeNeo.ChannelId.DEMAND, Demand.SPACE_HEATING) //
						.output(HeatPumpBroetjeNeo.ChannelId.OPERATING_MODE, OperatingMode.AUTOMATIC) //
						.output(ElectricityMeter.ChannelId.ACTIVE_POWER, 1500) //
						.output(ElectricityMeter.ChannelId.ACTIVE_CONSUMPTION_ENERGY, 1_234_000L) //
						.output(HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_HEATING, 10_000L) //
						.output(HeatPumpBroetjeNeo.ChannelId.ELECTRIC_ENERGY_HEATING, 20_000L) //
						.output(HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_DHWS, 5_000L) //
						.output(HeatPumpBroetjeNeo.ChannelId.ELECTRIC_ENERGY_DHWS, 6_000L) //
						.output(HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_TOTAL, 7_000L) //
						.output(ManagedHeatPump.ChannelId.THERMAL_POWER, 5200)) //
				.next(new TestCase("Operating state is derived; without power action status is standby") //
						.output(ManagedHeatPump.ChannelId.OPERATING_STATE, HeatPumpOperatingState.SPACE_HEATING) //
						.output(Heat.ChannelId.STATUS, Status.STANDBY)) //
				.deactivate();

		assertTrue(sut.isReadOnly());
		var abilities = sut.getHeatPumpAbilities();
		// read-only "shadow operation": abilities are still reported
		assertEquals(new ApplyPower.Continuous(800, 3500), abilities.applyPower());
	}

	@Test
	void testSentinelIsNotWrittenToChannel() throws Exception {
		new ComponentTest(new HeatPumpBroetjeNeoImpl()) //
				.addReference("componentManager", new DummyComponentManager()) //
				.addReference("setModbus", createBridge().withInputRegister(10, -500)) //
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.build()) //
				.next(new TestCase()) //
				.next(new TestCase("Sentinel -500 stays undefined") //
						.output(HeatPumpBroetjeNeo.ChannelId.OUTDOOR_TEMPERATURE, null) //
						.output(HeatPumpBroetjeNeo.ChannelId.FLOW_TEMPERATURE, 350)) //
				.deactivate();
	}

	@Test
	void testSentinelMinus1000IsNotWrittenToChannel() throws Exception {
		new ComponentTest(new HeatPumpBroetjeNeoImpl()) //
				.addReference("componentManager", new DummyComponentManager()) //
				.addReference("setModbus", createBridge() //
						.withInputRegister(10, -1000) // sentinel variant observed at register 31
						.withInputRegister(12, 500)) // +500 (= 50.0 °C) is a valid temperature
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.build()) //
				.next(new TestCase()) //
				.next(new TestCase("Sentinel -1000 stays undefined; +500 stays valid") //
						.output(HeatPumpBroetjeNeo.ChannelId.OUTDOOR_TEMPERATURE, null) //
						.output(HeatPumpBroetjeNeo.ChannelId.FLOW_TEMPERATURE, 500)) //
				.deactivate();
	}

	@Test
	void testApplyDoesNotWriteInReadOnly() throws Exception {
		var sut = new HeatPumpBroetjeNeoImpl();
		new ComponentTest(sut) //
				.addReference("componentManager", new DummyComponentManager()) //
				.addReference("setModbus", createBridge()) //
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.build()) //
				.next(new TestCase()) //
				.next(new TestCase());

		sut.apply(new HeatPumpAction.Power(2000, false));

		// no unapplied action is reported in read-only mode: ACTION stays UNDEFINED ...
		assertEquals(HeatPumpActionType.UNDEFINED, action(sut));
		assertFalse(sut.channel(ManagedHeatPump.ChannelId.ACTION_POWER).getNextValue().isDefined());
		// ... and no Modbus write value is queued in read-only mode
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));

		sut.deactivate();
	}

	@Test
	void testApplyWritesPowerSetpointWhenWritable() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		// first valid read: available; the OwnControl fallback is written first
		test.next(new TestCase());
		confirmWrites(test, sut);

		var abilities = sut.getHeatPumpAbilities();
		assertEquals(new ApplyPower.Continuous(800, 3500), abilities.applyPower());

		clock.leap(10, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(2000, false));
		assertEquals(Optional.of(2000), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		executeWrites(sut, ExecuteState.OK);

		sut.deactivate();
	}

	@Test
	void testFallbackWritesOwnControlWhenNoActionApplied() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);

		// a Controller applies a Power action during the Cycle
		test.next(new TestCase("Power action is written; status is EXCESS in the same Cycle") //
				.timeleap(clock, 10, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(2000, false))) //
				.onExecuteWriteCallbacks(() -> {
					assertEquals(Optional.of(2000), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
					executeWrites(sut, ExecuteState.OK);
				}) //
				.output(Heat.ChannelId.STATUS, Status.EXCESS));

		// next Cycle without a new Controller apply: the fallback writes
		// register 125 = 0 and 150 = 0; register 149 is not part of the
		// OwnControl Result and its previous value is reset
		test.next(new TestCase("Fallback to own control") //
				.timeleap(clock, 10, ChronoUnit.SECONDS) //
				.onExecuteWriteCallbacks(() -> {
					assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
					assertEquals(Optional.empty(),
							writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE));
					assertEquals(Optional.of(0),
							writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));
					assertEquals(HeatPumpActionType.OWN_CONTROL, action(sut));
				}) //
				.output(Heat.ChannelId.STATUS, Status.STANDBY));

		sut.deactivate();
	}

	@Test
	void testStatusIsStandbyWhenControllerAppliesOwnControl() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);

		test.next(new TestCase("OwnControl by the Controller is not EXCESS") //
				.timeleap(clock, 10, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(HeatPumpAction.OWN_CONTROL)) //
				.output(ManagedHeatPump.ChannelId.OPERATING_STATE, HeatPumpOperatingState.SPACE_HEATING) //
				.output(Heat.ChannelId.STATUS, Status.STANDBY));
		test.next(new TestCase("Lock by the Controller is rejected: own control, not EXCESS") //
				.timeleap(clock, 10, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(HeatPumpAction.LOCK)) //
				.onExecuteWriteCallbacks(() -> assertEquals(HeatPumpActionType.OWN_CONTROL, action(sut))) //
				.output(Heat.ChannelId.STATUS, Status.STANDBY));

		sut.deactivate();
	}

	@Test
	void testCommunicationFailureReportsUndefinedAndNoAbilities() throws Exception {
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = new ComponentTest(sut) //
				.addReference("componentManager", new DummyComponentManager()) //
				.addReference("setModbus", createBridge()) //
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.build());
		test.next(new TestCase());
		assertNotNull(sut.getHeatPumpAbilities());

		withValue(sut, ModbusComponent.ChannelId.MODBUS_COMMUNICATION_FAILED, true);
		test.next(new TestCase("Communication failure: UNDEFINED state and status") //
				.output(ManagedHeatPump.ChannelId.OPERATING_STATE, HeatPumpOperatingState.UNDEFINED) //
				.output(Heat.ChannelId.STATUS, Status.UNDEFINED));

		assertNull(sut.getHeatPumpAbilities());

		sut.deactivate();
	}

	@Test
	void testNotAvailableBeforeFirstValidRead() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(invalid(new TestCase("No valid read yet") //
				.onAfterControllersCallbacks(() -> assertNull(sut.getHeatPumpAbilities()))));

		// no setpoint is calculated without a valid read
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(HeatPumpActionType.UNDEFINED, action(sut));

		sut.deactivate();
	}

	@Test
	void testWatchdogConnectionRefused() throws Exception {
		// Failure mode D: the connection is refused, the bridge invalidates the
		// mandatory Channels right after the first failed read
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);
		test.next(new TestCase("Last valid read; Power is calculated") //
				.timeleap(clock, 10, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3500, true))));
		assertEquals(Optional.of(3500), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));

		// the write can not be executed anymore: the pending values are
		// discarded in the first Cycle with invalid Channels
		test.next(invalid(new TestCase("Channels invalid, within the watchdog timeout") //
				.timeleap(clock, 1, ChronoUnit.SECONDS) //
				.output(ManagedHeatPump.ChannelId.OPERATING_STATE, HeatPumpOperatingState.UNDEFINED)));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));
		// tolerated briefly: abilities are still reported
		assertNotNull(sut.getHeatPumpAbilities());

		// a Controller applying an action while the Channels are invalid
		// does not queue a write
		sut.apply(new HeatPumpAction.Power(3500, true));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));

		test.next(invalid(new TestCase("29 s after the last valid read: still available") //
				.timeleap(clock, 28, ChronoUnit.SECONDS)));
		assertNotNull(sut.getHeatPumpAbilities());

		test.next(invalid(new TestCase("31 s after the last valid read: not available") //
				.timeleap(clock, 2, ChronoUnit.SECONDS) //
				.output(Heat.ChannelId.STATUS, Status.UNDEFINED)));
		assertNull(sut.getHeatPumpAbilities());
		// the bridge flag is not needed for this
		assertFalse(sut.getModbusCommunicationFailedChannel().getNextValue().orElse(false));

		sut.deactivate();
	}

	@Test
	void testWatchdogSilentDisappearance() throws Exception {
		// Failure mode E: the device silently disappears; requests time out, the
		// last values stay valid for some seconds before they are invalidated
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);

		test.next(new TestCase("Power is calculated, but never confirmed") //
				.timeleap(clock, 10, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(2000, false))));
		assertEquals(Optional.of(2000), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));

		// values stay valid for 20 s, the write is still unconfirmed: it is
		// discarded after the pending timeout (5 s) and replaced by the current
		// value in the next slot, so at most one write per slot is queued
		for (var i = 0; i < 4; i++) {
			clearWriteValues(sut);
			test.next(new TestCase() //
					.timeleap(clock, 5, ChronoUnit.SECONDS) //
					.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3000, false))));
			assertEquals(Optional.of(3000), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		}

		// then the Channels are invalidated; the watchdog counts from the last
		// valid read
		test.next(invalid(new TestCase().timeleap(clock, 5, ChronoUnit.SECONDS)));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertNotNull(sut.getHeatPumpAbilities());
		test.next(invalid(new TestCase().timeleap(clock, 26, ChronoUnit.SECONDS)));
		assertNull(sut.getHeatPumpAbilities());

		sut.deactivate();
	}

	@Test
	void testRecoveryWritesOwnControlFirst() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);
		clock.leap(10, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(3500, true));
		executeWrites(sut, ExecuteState.OK);

		test.next(invalid(new TestCase().timeleap(clock, 1, ChronoUnit.SECONDS)));
		test.next(invalid(new TestCase().timeleap(clock, 60, ChronoUnit.SECONDS)));
		assertNull(sut.getHeatPumpAbilities());

		// communication is back; the Controller immediately applies Power
		test.next(new TestCase("Recovery: OwnControl is written first") //
				.timeleap(clock, 1, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> {
					assertNotNull(sut.getHeatPumpAbilities());
					sut.apply(new HeatPumpAction.Power(3500, true));
				}) //
				.onExecuteWriteCallbacks(() -> {
					assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
					// no stale 149/150 values from before the communication loss
					assertEquals(Optional.empty(),
							writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE));
					assertEquals(Optional.of(0),
							writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));
					assertEquals(HeatPumpActionType.OWN_CONTROL, action(sut));
				}) //
				.output(Heat.ChannelId.STATUS, Status.STANDBY));

		writes(sut);

		// not yet confirmed: the Controller action is still not written
		test.next(new TestCase() //
				.timeleap(clock, 4, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3500, true))));
		assertEquals(NO_WRITE, writes(sut));

		// confirmed: the release follows in the next slot (register 125 repeats the
		// confirmed 0), the power setpoint after the write interval (10 s)
		executeWrites(sut, ExecuteState.OK);
		test.next(new TestCase() //
				.timeleap(clock, 5, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3500, true))));
		assertEquals(Arrays.asList(0, 1, 0), writes(sut));
		executeWrites(sut, ExecuteState.OK);
		test.next(new TestCase() //
				.timeleap(clock, 5, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3500, true))));
		assertEquals(3500, writes(sut).get(0));

		sut.deactivate();
	}

	@Test
	void testNoBurstAfterFailedWrite() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);

		clock.leap(10, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(2000, false));
		executeWrites(sut, ExecuteState.OK);

		// the next write fails; it is repeated with the current action in the next
		// slot, but not earlier
		clock.leap(10, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(2500, false));
		assertEquals(Arrays.asList(2500, 1, 0), writes(sut));
		executeWrites(sut, new ExecuteState.Error(new Exception("timeout")));
		clock.leap(4, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(3000, false));
		assertEquals(NO_WRITE, writes(sut));
		clock.leap(1, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(3000, false));
		assertEquals(Arrays.asList(3000, 1, 0), writes(sut));
		executeWrites(sut, ExecuteState.OK);

		clock.leap(4, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(3500, false));
		assertEquals(NO_WRITE, writes(sut));

		sut.deactivate();
	}

	@Test
	void testUnchangedSetpointIsWrittenOnlyAsKeepAlive() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);

		clock.leap(10, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(2000, false));
		assertEquals(Optional.of(2000), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		executeWrites(sut, ExecuteState.OK);
		clearWriteValues(sut);

		// the same action is applied in every Cycle: no write before the keep-alive
		// interval (8 s) ...
		for (var i = 0; i < 7; i++) {
			clock.leap(1, ChronoUnit.SECONDS);
			sut.apply(new HeatPumpAction.Power(2000, false));
			assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		}

		// ... and a keep-alive write afterwards
		clock.leap(1, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(2000, false));
		assertEquals(Optional.of(2000), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));

		sut.deactivate();
	}

	@Test
	void testOwnControlFallbackIsWrittenOnlyAsKeepAlive() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);
		clearWriteValues(sut);

		// no Controller applies an action: the fallback is not repeated in every
		// Cycle
		test.next(new TestCase().timeleap(clock, 5, ChronoUnit.SECONDS));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));
		test.next(new TestCase().timeleap(clock, 3, ChronoUnit.SECONDS));
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));

		sut.deactivate();
	}

	@Test
	void testPowerSetpointIsRetriedAfterPendingTimeout() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);
		writes(sut);

		clock.leap(10, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(2000, false));
		assertEquals(Arrays.asList(2000, 1, 0), writes(sut));
		// the bridge confirms the release, but neither confirms nor reports a
		// failure for register 125
		sut.onWriteExecuted(Group.RELEASE, ExecuteState.OK);

		// register 125 is not written again before the pending timeout (5 s)
		for (var second = 11; second < 15; second++) {
			clock.leap(1, ChronoUnit.SECONDS);
			sut.apply(new HeatPumpAction.Power(2000, false));
			var writes = writes(sut);
			assertNull(writes.get(0), "second " + second);
			if (writes.get(2) != null) {
				sut.onWriteExecuted(Group.RELEASE, ExecuteState.OK);
			}
		}

		// after the pending timeout (5 s) register 125 is written again
		clock.leap(1, ChronoUnit.SECONDS);
		sut.apply(new HeatPumpAction.Power(2000, false));
		assertEquals(2000, writes(sut).get(0));

		sut.deactivate();
	}

	@Test
	void testIdleSlotsAreExactlyKeepAliveApart() throws Exception {
		// after an initial OwnControl slot at 0 s; keep-alive 8 s
		assertEquals(List.of(8L, 16L, 24L, 32L, 40L, 48L, 56L), idleSlots(HeatPumpAction.OWN_CONTROL));
		// release at 5 s, power setpoint after the write interval at 10 s
		assertEquals(List.of(5L, 10L, 18L, 26L, 34L, 42L, 50L, 58L), idleSlots(new HeatPumpAction.Power(2000, false)));
	}

	@Test
	void testLockIsRejectedAndRegister150IsNeverSetTo1() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);

		// a running power setpoint first, so a lock would change registers 149/150
		test.next(new TestCase() //
				.timeleap(clock, 10, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(2000, false))) //
				.onExecuteWriteCallbacks(() -> {
					assertEquals(Arrays.asList(2000, 1, 0), writes(sut));
					executeWrites(sut, ExecuteState.OK);
				}));

		// the lock via registers 149/150 is not verified on a real device yet: over
		// several slots and keep-alives only the own control is written and reported
		var slots = new ArrayList<List<Integer>>();
		for (var second = 1; second <= 30; second++) {
			var written = new ArrayList<List<Integer>>();
			test.next(new TestCase() //
					.timeleap(clock, 1, ChronoUnit.SECONDS) //
					.onAfterControllersCallbacks(() -> sut.apply(HeatPumpAction.LOCK)) //
					.onExecuteWriteCallbacks(() -> {
						written.add(writes(sut));
						executeWrites(sut, ExecuteState.OK);
						assertEquals(HeatPumpActionType.OWN_CONTROL, action(sut));
					}) //
					.output(Heat.ChannelId.STATUS, Status.STANDBY));
			var writes = written.get(0);
			assertNotEquals(Integer.valueOf(1), writes.get(2));
			assertNotEquals(Integer.valueOf(0), writes.get(1));
			if (!writes.equals(NO_WRITE)) {
				slots.add(writes);
			}
		}
		// until the write interval has passed, a keep-alive repeats the confirmed
		// power setpoint; afterwards the own control is written
		assertTrue(slots.size() >= 3, "slots: " + slots);
		assertEquals(Arrays.asList(0, null, 0), slots.getLast());

		sut.deactivate();
	}

	@Test
	void testRecoveryEndsOnlyAfterBothGroupsConfirmed() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);

		test.next(invalid(new TestCase().timeleap(clock, 1, ChronoUnit.SECONDS)));
		test.next(invalid(new TestCase().timeleap(clock, 60, ChronoUnit.SECONDS)));

		// recovery: the OwnControl fallback is written for both Groups
		test.next(new TestCase() //
				.timeleap(clock, 1, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3500, false))));
		assertEquals(Arrays.asList(0, null, 0), writes(sut));

		// only the power setpoint confirmed the own control: Controller actions are
		// still blocked
		sut.onWriteExecuted(Group.POWER, ExecuteState.OK);
		test.next(new TestCase() //
				.timeleap(clock, 5, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3500, false))) //
				.onExecuteWriteCallbacks(() -> assertEquals(HeatPumpActionType.OWN_CONTROL, action(sut))) //
				.output(Heat.ChannelId.STATUS, Status.STANDBY));
		// the unconfirmed release is written again after its pending timeout, still
		// with the own control
		assertEquals(Arrays.asList(0, null, 0), writes(sut));

		// the release confirmed as well: the Controller action follows
		sut.onWriteExecuted(Group.POWER, ExecuteState.OK);
		sut.onWriteExecuted(Group.RELEASE, ExecuteState.OK);
		test.next(new TestCase() //
				.timeleap(clock, 5, ChronoUnit.SECONDS) //
				.onAfterControllersCallbacks(() -> sut.apply(new HeatPumpAction.Power(3500, false))) //
				.onExecuteWriteCallbacks(() -> assertEquals(HeatPumpActionType.POWER, action(sut))));
		// the write interval since the first confirmation of the own control (10 s)
		// has passed: the power setpoint is written together with the release
		assertEquals(Arrays.asList(3500, 1, 0), writes(sut));

		sut.deactivate();
	}

	@Test
	void testRecoveryWritesOwnControlEvenIfUnchanged() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);
		clearWriteValues(sut);

		// short unavailability; OwnControl was the last confirmed write
		test.next(invalid(new TestCase().timeleap(clock, 1, ChronoUnit.SECONDS)));
		test.next(invalid(new TestCase().timeleap(clock, 31, ChronoUnit.SECONDS)));
		assertNull(sut.getHeatPumpAbilities());

		// recovery: the device state is unknown, so OwnControl is written again
		// without waiting for the keep-alive interval
		test.next(new TestCase().timeleap(clock, 1, ChronoUnit.SECONDS));
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));

		sut.deactivate();
	}

	@Test
	void testReadOnlyRestoresOwnControlAfterSetpointRemained() throws Exception {
		// e.g. switched from writable to read-only mode while a power setpoint was
		// active, or the Edge was restarted
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var bridge = createBridge().withRegister(125, 2000);
		var test = createReadOnly(sut, bridge, clock, true);
		assertFalse(sut.hasWriteTasks());

		readAllLowPriorityTasks(test);

		// the readback shows the setpoint: the own control is written once
		assertTrue(sut.isReadOnly());
		assertTrue(sut.hasWriteTasks());
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE));
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));
		// no action is reported in read-only mode
		assertEquals(HeatPumpActionType.UNDEFINED, action(sut));

		// the device confirms the write and the readback shows the own control
		executeWrites(sut, ExecuteState.OK);
		clearWriteValues(sut);
		bridge.withRegister(125, 0);
		readAllLowPriorityTasks(test);

		// own control restored: no FC6 task and no further write
		assertFalse(sut.hasWriteTasks());
		clock.leap(60, ChronoUnit.SECONDS);
		readAllLowPriorityTasks(test);
		assertFalse(sut.hasWriteTasks());
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));
		assertEquals(HeatPumpActionType.UNDEFINED, action(sut));

		sut.deactivate();
	}

	@Test
	void testReadOnlyRestoresOwnControlAfterLockRemained() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createReadOnly(sut, createBridge().withRegisters(149, 0, 1), clock, true);

		readAllLowPriorityTasks(test);

		assertTrue(sut.hasWriteTasks());
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));

		sut.deactivate();
	}

	@Test
	void testReadOnlyRestoreKeepsWritingUntilReadbackConfirms() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createReadOnly(sut, createBridge().withRegister(125, 2000), clock, true);
		readAllLowPriorityTasks(test);
		executeWrites(sut, ExecuteState.OK);
		clearWriteValues(sut);

		// the device still reports the setpoint after the write: the release stays
		// active and the own control is repeated as keep-alive
		readAllLowPriorityTasks(test);
		assertTrue(sut.hasWriteTasks());
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		clock.leap(8, ChronoUnit.SECONDS);
		test.next(new TestCase());
		assertEquals(Optional.of(0), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));

		sut.deactivate();
	}

	@Test
	void testReadOnlyWritesNothingIfOwnControlIsActive() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createReadOnly(sut, createBridge(), clock, true);

		readAllLowPriorityTasks(test);

		assertEquals(Optional.of(0),
				sut.channel(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT_READBACK).value().asOptional());
		assertFalse(sut.hasWriteTasks());
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));

		sut.deactivate();
	}

	@Test
	void testReadOnlyWithoutRestoreWritesNothing() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createReadOnly(sut, createBridge().withRegister(125, 2000), clock, false);

		readAllLowPriorityTasks(test);

		// registers 125/149/150 are not even read
		assertFalse(sut.channel(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT_READBACK).value().isDefined());
		assertFalse(sut.hasWriteTasks());
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE));

		sut.deactivate();
	}

	@Test
	void testWritableIgnoresReadback() throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = new ComponentTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("setModbus", createBridge().withRegister(125, 2000).withClock(clock)) //
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.setReadOnly(false) //
						.build());
		test.next(new TestCase());
		confirmWrites(test, sut);
		clearWriteValues(sut);

		// a Controller holds the setpoint; the readback does not change the
		// write path
		readAllLowPriorityTasks(test);
		assertTrue(sut.hasWriteTasks());
		assertEquals(Optional.empty(), writeValue(sut, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT));

		sut.deactivate();
	}

	/**
	 * Resets the write values, like the Modbus bridge does after a write.
	 *
	 * @param sut the {@link HeatPumpBroetjeNeoImpl}
	 * @throws Exception on error
	 */
	private static void clearWriteValues(HeatPumpBroetjeNeoImpl sut) throws Exception {
		sut.<IntegerWriteChannel>channel(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT).setNextWriteValue(null);
		sut.<IntegerWriteChannel>channel(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE)
				.setNextWriteValue(null);
		sut.<IntegerWriteChannel>channel(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE)
				.setNextWriteValue(null);
	}

	private static void executeWrites(HeatPumpBroetjeNeoImpl sut, ExecuteState state) {
		for (var group : Group.values()) {
			sut.onWriteExecuted(group, state);
		}
	}

	private static List<Long> idleSlots(HeatPumpAction action) throws Exception {
		var clock = new TimeLeapClock(START, ZoneOffset.UTC);
		var sut = new HeatPumpBroetjeNeoImpl();
		var test = createWritable(sut, clock);
		test.next(new TestCase());
		confirmWrites(test, sut);
		writes(sut);

		var slots = new ArrayList<Long>();
		for (var second = 1L; second <= 60; second++) {
			clock.leap(1, ChronoUnit.SECONDS);
			sut.apply(action);
			var writes = writes(sut);
			if (!writes.equals(NO_WRITE)) {
				// every slot contains registers 125 and 150
				assertNotNull(writes.get(0));
				assertNotNull(writes.get(2));
				slots.add(second);
				executeWrites(sut, ExecuteState.OK);
			}
		}
		sut.deactivate();
		return slots;
	}

	// gets and resets the write values of registers 125, 149 and 150 like the
	// Modbus bridge when it executes the FC6 write tasks
	private static List<Integer> writes(HeatPumpBroetjeNeoImpl sut) throws Exception {
		ModbusProtocol protocol = getValueViaReflection(sut, "protocol");
		var writes = new ArrayList<Integer>();
		for (var address : List.of(125, 149, 150)) {
			var task = protocol.getTaskManager().getTasks().stream() //
					.filter(t -> t instanceof FC6WriteRegisterTask && t.getStartAddress() == address) //
					.findFirst() //
					.orElseThrow();
			var registers = ((UnsignedWordElement) task.getElements()[0]).getNextWriteValueAndReset();
			writes.add(registers == null ? null : registers[0].getValue());
		}
		return writes;
	}

	private static ComponentTest createReadOnly(HeatPumpBroetjeNeoImpl sut, DummyModbusBridge bridge,
			TimeLeapClock clock, boolean writeOwnControlOnDisable) throws Exception {
		return new ComponentTest(sut) //
				.addReference("componentManager", new DummyComponentManager(clock)) //
				.addReference("setModbus", bridge.withClock(clock)) //
				.activate(MyConfig.create() //
						.setId("heatPump0") //
						.setModbusId("modbus0") //
						.setWriteOwnControlOnDisable(writeOwnControlOnDisable) //
						.build());
	}

	private static void readAllLowPriorityTasks(ComponentTest test) throws Exception {
		for (var i = 0; i < 5; i++) {
			test.next(new TestCase());
		}
	}

	@Test
	void testEnergyCountersUseCumulatedUnit() {
		var sut = new HeatPumpBroetjeNeoImpl();
		for (var channelId : List.of(HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_HEATING,
				HeatPumpBroetjeNeo.ChannelId.ELECTRIC_ENERGY_HEATING, HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_DHWS,
				HeatPumpBroetjeNeo.ChannelId.ELECTRIC_ENERGY_DHWS, HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_TOTAL)) {
			assertTrue(sut.channel(channelId).channelDoc().getUnit().isCumulated(),
					channelId.name() + " must be a cumulated counter for energy queries");
		}
	}
}
