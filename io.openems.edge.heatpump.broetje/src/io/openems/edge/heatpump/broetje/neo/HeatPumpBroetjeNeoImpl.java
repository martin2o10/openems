package io.openems.edge.heatpump.broetje.neo;

import static io.openems.common.utils.FunctionUtils.doNothing;
import static io.openems.edge.bridge.modbus.api.ElementToChannelConverters.SCALE_FACTOR_2;
import static io.openems.edge.bridge.modbus.api.ElementToChannelConverters.SCALE_FACTOR_3;
import static io.openems.edge.common.channel.ChannelUtils.setValue;
import static io.openems.edge.meter.api.ElectricityMeter.calculatePhasesFromActivePower;
import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicy.DYNAMIC;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;
import org.osgi.service.event.propertytypes.EventTopics;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.bridge.modbus.api.AbstractOpenemsModbusComponent;
import io.openems.edge.bridge.modbus.api.BridgeModbus;
import io.openems.edge.bridge.modbus.api.ElementToChannelConverter;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.bridge.modbus.api.ModbusProtocol;
import io.openems.edge.bridge.modbus.api.element.DummyRegisterElement;
import io.openems.edge.bridge.modbus.api.element.ModbusElement;
import io.openems.edge.bridge.modbus.api.element.SignedWordElement;
import io.openems.edge.bridge.modbus.api.element.UnsignedDoublewordElement;
import io.openems.edge.bridge.modbus.api.element.UnsignedWordElement;
import io.openems.edge.bridge.modbus.api.task.FC3ReadRegistersTask;
import io.openems.edge.bridge.modbus.api.task.FC4ReadInputRegistersTask;
import io.openems.edge.bridge.modbus.api.task.FC6WriteRegisterTask;
import io.openems.edge.bridge.modbus.api.task.Task;
import io.openems.edge.bridge.modbus.api.task.Task.ExecuteState;
import io.openems.edge.bridge.modbus.api.task.WriteTask;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.event.EdgeEventConstants;
import io.openems.edge.common.taskmanager.Priority;
import io.openems.edge.heat.api.Heat;
import io.openems.edge.heatpump.api.HeatPumpOperatingState;
import io.openems.edge.heatpump.api.HeatPumpProfile.ApplyPower;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAbilities;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heatpump.api.ManagedHeatPump;
import io.openems.edge.heat.api.Status;
import io.openems.edge.heatpump.broetje.neo.SetpointHandler.Group;
import io.openems.edge.meter.api.ElectricityMeter;
import io.openems.edge.timedata.api.Timedata;
import io.openems.edge.timedata.api.TimedataProvider;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = HeatPumpBroetjeNeoImpl.FACTORY_ID, //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
@EventTopics({ //
		EdgeEventConstants.TOPIC_CYCLE_AFTER_PROCESS_IMAGE, //
		EdgeEventConstants.TOPIC_CYCLE_BEFORE_WRITE //
})
@GenerateTargetsFromReferences("Modbus")
public class HeatPumpBroetjeNeoImpl extends AbstractOpenemsModbusComponent implements HeatPumpBroetjeNeo,
		ManagedHeatPump, Heat, ElectricityMeter, ModbusComponent, OpenemsComponent, TimedataProvider, EventHandler {

	public static final String FACTORY_ID = "HeatPump.Broetje.Neo";

	/**
	 * Raw values of -500 (= -50.0 °C) and below mean "sensor not connected"; they
	 * must not be written to the channel. Besides -500, register 31 (fresh water
	 * temperature) was observed reporting -1000 (= -100.0 °C) on a real device.
	 * Temperature channels are in 0.1 °C, so the raw value is passed through
	 * unchanged otherwise.
	 */
	private static final int TEMPERATURE_SENTINEL = -500;

	/** Flags of the NEO-RKM are "active" for values greater than zero. */
	private static final ElementToChannelConverter FLAG = new ElementToChannelConverter(
			value -> value == null ? null : ((Number) value).intValue() > 0);

	/**
	 * Temperature converter that suppresses sentinel values (raw value &lt;= -500).
	 */
	private static final ElementToChannelConverter TEMPERATURE = new ElementToChannelConverter(
			value -> value instanceof Number n && n.intValue() <= TEMPERATURE_SENTINEL ? null : value);

	/** COP converter; register 30 is x 0.1 and the channel is DOUBLE. */
	private static final ElementToChannelConverter COP = new ElementToChannelConverter(
			value -> value instanceof Number n ? n.doubleValue() / 10 : null);

	private final Logger log = LoggerFactory.getLogger(HeatPumpBroetjeNeoImpl.class);

	@Reference
	private ComponentManager componentManager;

	@Reference(policy = DYNAMIC, policyOption = GREEDY, cardinality = OPTIONAL)
	private volatile Timedata timedata;

	@Reference(//
			policy = STATIC, policyOption = GREEDY, cardinality = MANDATORY, //
			target = "(&(id=${config.modbus_id})(enabled=true))")
	@Override
	protected void setModbus(BridgeModbus modbus) {
		super.setModbus(modbus);
	}

	private final AvailabilityWatchdog watchdog = new AvailabilityWatchdog();

	private volatile Config config;
	private SetpointHandler setpointHandler;
	/** True if a Controller applied an action in the current Cycle. */
	private volatile boolean actionApplied = false;
	/** True if a power action was applied in the current Cycle. */
	private volatile boolean powerActionApplied = false;
	/** True if the mandatory Channels are valid in the current Cycle. */
	private volatile boolean valid = false;
	/** True if the {@link AvailabilityWatchdog} reports the heat pump available. */
	private volatile boolean available = false;
	/**
	 * True after the heat pump became available again, until the OwnControl
	 * fallback was confirmed by the device for all {@link Group}s.
	 */
	private volatile boolean recoveryPending = false;
	/** The {@link Group}s that confirmed the OwnControl fallback of a recovery. */
	private final Set<Group> recoveryConfirmed = ConcurrentHashMap.newKeySet();
	/**
	 * True in read-only mode while the readback shows a power setpoint or lock that
	 * has to be released by writing the own control.
	 */
	private volatile boolean releasePending = false;
	/** The FC6 write tasks; added to the protocol only when writes are allowed. */
	private List<Task> writeTasks = List.of();
	private HeatPumpOperatingState operatingState = HeatPumpOperatingState.UNDEFINED;

	public HeatPumpBroetjeNeoImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				ModbusComponent.ChannelId.values(), //
				ElectricityMeter.ChannelId.values(), //
				Heat.ChannelId.values(), //
				ManagedHeatPump.ChannelId.values(), //
				HeatPumpBroetjeNeo.ChannelId.values() //
		);
		calculatePhasesFromActivePower(this);
	}

	@Activate
	private void activate(ComponentContext context, Config config) {
		this.applyConfig(config);
		super.activate(context, config.id(), config.alias(), config.enabled(), config.modbusUnitId());
	}

	private void applyConfig(Config config) {
		this.config = config;
		this.setpointHandler = new SetpointHandler(config.minPower(), config.maxPower(),
				Duration.ofSeconds(config.writeIntervalSeconds()), Duration.ofSeconds(config.keepAliveSeconds()));
	}

	@Override
	@Deactivate
	protected void deactivate() {
		// deactivate is synchronous and removes the protocol, so a final OwnControl
		// write is not possible here. A remaining setpoint or lock is released after
		// the next activation in read-only mode via the readback of registers
		// 125/150 (see Config#writeOwnControlOnDisable); 'enabled = false' or an
		// Edge stop write nothing. Open point: behavior of the device on write
		// silence
		super.deactivate();
	}

	@Override
	protected ModbusProtocol defineModbusProtocol() {
		var currentConfig = this.config;
		var protocol = new ModbusProtocol(this, //
				new FC4ReadInputRegistersTask(10, Priority.HIGH, //
						this.statusElements(currentConfig).toArray(new ModbusElement[0])), //
				new FC4ReadInputRegistersTask(60, Priority.HIGH, //
						// each UINT32 doubleword element covers two registers
						m(HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_HEATING, new UnsignedDoublewordElement(60),
								SCALE_FACTOR_3), // register is in kWh; scaled x1000 to Wh (verified on device)
						m(HeatPumpBroetjeNeo.ChannelId.ELECTRIC_ENERGY_HEATING, new UnsignedDoublewordElement(62),
								SCALE_FACTOR_3), //
						m(HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_DHWS, new UnsignedDoublewordElement(64),
								SCALE_FACTOR_3), //
						m(HeatPumpBroetjeNeo.ChannelId.ELECTRIC_ENERGY_DHWS, new UnsignedDoublewordElement(66),
								SCALE_FACTOR_3), //
						m(ElectricityMeter.ChannelId.ACTIVE_CONSUMPTION_ENERGY, new UnsignedDoublewordElement(68),
								SCALE_FACTOR_3), // register is in kWh; scaled x1000 to Wh (verified on device)
						m(ElectricityMeter.ChannelId.ACTIVE_POWER, new UnsignedDoublewordElement(70)), //
						m(HeatPumpBroetjeNeo.ChannelId.THERMAL_ENERGY_TOTAL, new UnsignedDoublewordElement(72),
								SCALE_FACTOR_3), //
						// register 74: x 0.1 kW -> W
						// doubleword at 74 also covers register 75 (verified on device)
						m(ManagedHeatPump.ChannelId.THERMAL_POWER, new UnsignedDoublewordElement(74), SCALE_FACTOR_2)), //
				new FC3ReadRegistersTask(100, Priority.LOW, //
						m(HeatPumpBroetjeNeo.ChannelId.OPERATING_MODE, new UnsignedWordElement(100))));

		// Optional register groups, each polled only if enabled
		if (currentConfig.readOperatingHours()) {
			protocol.addTask(new FC4ReadInputRegistersTask(42, Priority.LOW, //
					m(HeatPumpBroetjeNeo.ChannelId.OPERATING_HOURS_1, new UnsignedDoublewordElement(42)), //
					m(HeatPumpBroetjeNeo.ChannelId.OPERATING_HOURS_2, new UnsignedDoublewordElement(44))));
		}
		if (currentConfig.readHoldingRegisters()) {
			protocol.addTask(new FC3ReadRegistersTask(101, Priority.LOW, //
					m(HeatPumpBroetjeNeo.ChannelId.HOLDING_101, new UnsignedWordElement(101)), //
					m(HeatPumpBroetjeNeo.ChannelId.HOLDING_102, new UnsignedWordElement(102)), //
					m(HeatPumpBroetjeNeo.ChannelId.HOLDING_103, new UnsignedWordElement(103)), //
					m(HeatPumpBroetjeNeo.ChannelId.HOLDING_104, new UnsignedWordElement(104)), //
					m(HeatPumpBroetjeNeo.ChannelId.HOLDING_105, new UnsignedWordElement(105)), //
					m(HeatPumpBroetjeNeo.ChannelId.HOLDING_106, new UnsignedWordElement(106))));
		}
		if (currentConfig.readExternalRequest()) {
			protocol.addTask(new FC3ReadRegistersTask(117, Priority.LOW, //
					m(HeatPumpBroetjeNeo.ChannelId.EXTERNAL_REQUEST_117, new UnsignedWordElement(117), FLAG)));
			protocol.addTask(new FC3ReadRegistersTask(127, Priority.LOW, //
					m(HeatPumpBroetjeNeo.ChannelId.EXTERNAL_REQUEST_127, new UnsignedWordElement(127), FLAG)));
		}
		if (currentConfig.readSpeedSetpoint()) {
			protocol.addTask(new FC3ReadRegistersTask(126, Priority.LOW, //
					m(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_SPEED_SETPOINT, new SignedWordElement(126))));
		}
		if (currentConfig.readExternalSensorOverrides()) {
			protocol.addTask(new FC3ReadRegistersTask(129, Priority.LOW, //
					m(HeatPumpBroetjeNeo.ChannelId.SENSOR_OVERRIDE_129, new SignedWordElement(129)), //
					m(HeatPumpBroetjeNeo.ChannelId.SENSOR_OVERRIDE_130, new SignedWordElement(130)), //
					m(HeatPumpBroetjeNeo.ChannelId.SENSOR_OVERRIDE_131, new SignedWordElement(131)), //
					m(HeatPumpBroetjeNeo.ChannelId.SENSOR_OVERRIDE_132, new SignedWordElement(132)), //
					m(HeatPumpBroetjeNeo.ChannelId.SENSOR_OVERRIDE_133, new SignedWordElement(133)), //
					m(HeatPumpBroetjeNeo.ChannelId.SENSOR_OVERRIDE_134, new SignedWordElement(134))));
		}
		if (currentConfig.readSecondStage()) {
			protocol.addTask(new FC3ReadRegistersTask(147, Priority.LOW, //
					m(HeatPumpBroetjeNeo.ChannelId.SECOND_STAGE_147, new UnsignedWordElement(147)), //
					m(HeatPumpBroetjeNeo.ChannelId.SECOND_STAGE_148, new UnsignedWordElement(148))));
		}

		// Write path: active in non-read-only mode. In read-only mode the FC6
		// tasks are created, but added to the protocol only while the own control
		// is restored (see updateRelease()); otherwise no FC6 task exists, so no
		// Modbus write access happens at all. OwnControl also resets register 125
		// (power setpoint) - see SetpointHandler. Every executed
		// write reports its result, so the write interval is anchored to
		// confirmed writes.
		if (!currentConfig.readOnly() || currentConfig.writeOwnControlOnDisable()) {
			// Readback of the write registers (FC3 only), also in read-only mode,
			// to detect a setpoint or lock that is still active. Not read in
			// read-only mode without restoring the own control: a failed read
			// marks the whole device as defective
			protocol.addTasks(//
					new FC3ReadRegistersTask(125, Priority.LOW, //
							m(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT_READBACK, new UnsignedWordElement(125))), //
					new FC3ReadRegistersTask(149, Priority.LOW, //
							m(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE_READBACK,
									new UnsignedWordElement(149)), //
							m(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE_READBACK,
									new UnsignedWordElement(150))));
			this.writeTasks = List.of(//
					new FC6WriteRegisterTask(state -> this.onWriteExecuted(Group.POWER, state), 125, //
							m(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT, new UnsignedWordElement(125))), //
					new FC6WriteRegisterTask(state -> this.onWriteExecuted(Group.RELEASE, state), 149, //
							m(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE, new UnsignedWordElement(149))), //
					new FC6WriteRegisterTask(state -> this.onWriteExecuted(Group.RELEASE, state), 150, //
							m(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE,
									new UnsignedWordElement(150))));
		}
		if (!currentConfig.readOnly()) {
			protocol.addTasks(this.writeTasks);
		}
		return protocol;
	}

	/**
	 * Builds the elements of the main status task (registers 10-41); optional
	 * register groups are either mapped to channels or skipped as dummies.
	 *
	 * @param config the {@link Config}
	 * @return the elements in ascending register order
	 */
	private List<ModbusElement> statusElements(Config config) {
		var elements = new ArrayList<ModbusElement>();
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.OUTDOOR_TEMPERATURE, new SignedWordElement(10), TEMPERATURE));
		elements.add(
				m(HeatPumpBroetjeNeo.ChannelId.DOMESTIC_HOT_WATER_TEMPERATURE, new SignedWordElement(11), TEMPERATURE));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.FLOW_TEMPERATURE, new SignedWordElement(12), TEMPERATURE));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.RETURN_TEMPERATURE, new SignedWordElement(13), TEMPERATURE));
		elements.add(m(Heat.ChannelId.TEMPERATURE, new SignedWordElement(14), TEMPERATURE));
		addOptional(elements, config.readSourceTemperatures(), 15, 16, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.SOURCE_FLOW_TEMPERATURE, new SignedWordElement(15), TEMPERATURE), //
				m(HeatPumpBroetjeNeo.ChannelId.SOURCE_RETURN_TEMPERATURE, new SignedWordElement(16), TEMPERATURE)));
		addOptional(elements, config.readRefrigerantTemperatures(), 17, 20, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.SUCTION_GAS_TEMPERATURE, new SignedWordElement(17), TEMPERATURE), //
				m(HeatPumpBroetjeNeo.ChannelId.EVAPORATION_TEMPERATURE, new SignedWordElement(18), TEMPERATURE), //
				m(HeatPumpBroetjeNeo.ChannelId.CONDENSATION_TEMPERATURE, new SignedWordElement(19), TEMPERATURE), //
				m(HeatPumpBroetjeNeo.ChannelId.HOT_GAS_TEMPERATURE, new SignedWordElement(20), TEMPERATURE)));
		addOptional(elements, config.readPressures(), 21, 22, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.PRESSURE_1, new SignedWordElement(21)), //
				m(HeatPumpBroetjeNeo.ChannelId.PRESSURE_2, new SignedWordElement(22))));
		addOptional(elements, config.readPumpFlags(), 23, 24, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.PUMP_1_ACTIVE, new SignedWordElement(23), FLAG), //
				m(HeatPumpBroetjeNeo.ChannelId.PUMP_2_ACTIVE, new SignedWordElement(24), FLAG)));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_RUNNING, new SignedWordElement(25), FLAG));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.DEVICE_FAULT, new SignedWordElement(26), FLAG));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.DEFROST_VALVE_ACTIVE, new SignedWordElement(27), FLAG));
		addOptional(elements, config.readFlowRate(), 28, 28, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.VOLUME_FLOW, new SignedWordElement(28))));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_SPEED, new SignedWordElement(29)));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.COEFFICIENT_OF_PERFORMANCE, new SignedWordElement(30), COP));
		addOptional(elements, config.readFreshWaterTemperature(), 31, 31, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.FRESH_WATER_TEMPERATURE, new SignedWordElement(31), TEMPERATURE)));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE, new SignedWordElement(32), FLAG));
		addOptional(elements, config.readDelayedOutdoorTemperature(), 33, 33, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.OUTDOOR_TEMPERATURE_DELAYED, new SignedWordElement(33), TEMPERATURE)));
		elements.add(m(Heat.ChannelId.TARGET_TEMPERATURE, new SignedWordElement(34), TEMPERATURE));
		addOptional(elements, config.readMixerCircuitSetpoints(), 35, 36, () -> List.of(//
				m(HeatPumpBroetjeNeo.ChannelId.MIXER_CIRCUIT_SETPOINT_1, new SignedWordElement(35), TEMPERATURE), //
				m(HeatPumpBroetjeNeo.ChannelId.MIXER_CIRCUIT_SETPOINT_2, new SignedWordElement(36), TEMPERATURE)));
		addOptional(elements, config.readExpansionValve(), 37, 40, () -> List.of(//
				new DummyRegisterElement(37, 39), //
				m(HeatPumpBroetjeNeo.ChannelId.EXPANSION_VALVE, new SignedWordElement(40))));
		elements.add(m(HeatPumpBroetjeNeo.ChannelId.DEMAND, new UnsignedWordElement(41)));
		return elements;
	}

	/**
	 * Adds the elements of an optional register group if it is enabled, otherwise a
	 * dummy element that skips the registers.
	 *
	 * @param elements the elements of the task
	 * @param enabled  is the register group enabled in the {@link Config}?
	 * @param from     the first register of the group
	 * @param to       the last register of the group
	 * @param group    supplier for the elements of the group
	 */
	private static void addOptional(List<ModbusElement> elements, boolean enabled, int from, int to,
			Supplier<List<ModbusElement>> group) {
		if (enabled) {
			elements.addAll(group.get());
		} else {
			elements.add(new DummyRegisterElement(from, to));
		}
	}

	@Override
	public void handleEvent(Event event) {
		if (!this.isEnabled()) {
			return;
		}
		switch (event.getTopic()) {
		case EdgeEventConstants.TOPIC_CYCLE_AFTER_PROCESS_IMAGE -> this.onAfterProcessImage();
		case EdgeEventConstants.TOPIC_CYCLE_BEFORE_WRITE -> this.onBeforeWrite();
		default -> doNothing();
		}
	}

	private void onAfterProcessImage() {
		var now = Instant.now(this.componentManager.getClock());
		boolean communicationFailed = this.getModbusCommunicationFailedChannel().value().orElse(false);
		// Register 25 (compressor running) and register 70 (electric power) are
		// read in every Cycle; the bridge invalidates them after a failed read
		var isValid = !communicationFailed //
				&& this.channel(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_RUNNING).value().isDefined() //
				&& this.getActivePower().isDefined();
		this.watchdog.update(now, isValid);
		var isAvailable = !communicationFailed && this.watchdog.isAvailable(now);

		if (!isValid) {
			// nothing can be written now; drop values that would otherwise be
			// sent with a delay once the communication is back
			this.discardPendingWrites();
		}
		if (isAvailable && !this.available) {
			// available (again): the device state is unknown; the first write is
			// the OwnControl fallback, even if it equals the last confirmed write
			this.recoveryConfirmed.clear();
			this.recoveryPending = true;
			this.setpointHandler.forgetLastWrite();
		}
		this.valid = isValid;
		this.available = isAvailable;
		this.updateRelease();

		this.operatingState = communicationFailed //
				? HeatPumpOperatingState.UNDEFINED //
				: OperatingStateMapper.map(//
						this.<Boolean>channelValue(HeatPumpBroetjeNeo.ChannelId.DEVICE_FAULT), //
						this.<Boolean>channelValue(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE), //
						this.channel(HeatPumpBroetjeNeo.ChannelId.OPERATING_MODE).value().asEnum(), //
						this.<Boolean>channelValue(HeatPumpBroetjeNeo.ChannelId.COMPRESSOR_RUNNING), //
						this.<Boolean>channelValue(HeatPumpBroetjeNeo.ChannelId.DEFROST_VALVE_ACTIVE), //
						this.channel(HeatPumpBroetjeNeo.ChannelId.DEMAND).value().asEnum());
		setValue(this, ManagedHeatPump.ChannelId.OPERATING_STATE, this.operatingState);
	}

	private void onBeforeWrite() {
		var currentConfig = this.config;
		if (currentConfig != null && !currentConfig.readOnly() && !this.actionApplied) {
			this.applyToDevice(HeatPumpAction.OWN_CONTROL, true);
		} else if (currentConfig != null && currentConfig.readOnly() && this.releasePending) {
			// read-only mode: restore the own control; no action is reported
			this.applyToDevice(HeatPumpAction.OWN_CONTROL, false);
		}
		setValue(this, Heat.ChannelId.STATUS, mapStatus(this.operatingState, this.powerActionApplied));
		this.actionApplied = false;
		this.powerActionApplied = false;
	}

	/**
	 * Derives the {@link Status} from the {@link HeatPumpOperatingState}: running
	 * with a power action applied in this Cycle is {@link Status#EXCESS}, all other
	 * states are inactive.
	 *
	 * @param operatingState     the {@link HeatPumpOperatingState}
	 * @param powerActionApplied was a power action applied in this Cycle?
	 * @return the {@link Status}
	 */
	private static Status mapStatus(HeatPumpOperatingState operatingState, boolean powerActionApplied) {
		return switch (operatingState) {
		case UNDEFINED -> Status.UNDEFINED;
		case FAULT -> Status.ERROR;
		case BLOCKED -> Status.CONTROL_NOT_ALLOWED;
		default -> powerActionApplied && operatingState.isRunning() ? Status.EXCESS : Status.STANDBY;
		};
	}

	@SuppressWarnings("unchecked")
	private <T> T channelValue(HeatPumpBroetjeNeo.ChannelId channelId) {
		return (T) this.channel(channelId).value().get();
	}

	@Override
	public HeatPumpAbilities getHeatPumpAbilities() {
		var currentConfig = this.config;
		if (currentConfig == null || !this.available) {
			return null;
		}
		// Abilities are also reported in read-only mode ("shadow operation"):
		// they describe the device, not the write permission
		ApplyPower applyPower = new ApplyPower.Continuous(currentConfig.minPower(), currentConfig.maxPower());
		return new HeatPumpAbilities(applyPower);
	}

	@Override
	public void apply(HeatPumpAction action) {
		var currentConfig = this.config;
		if (currentConfig == null || currentConfig.readOnly()) {
			// read-only mode: never write to the device and never report an
			// action that was not applied
			return;
		}
		if (action instanceof HeatPumpAction.Lock) {
			// the lock via registers 149/150 is not verified on a real device yet:
			// rejected and not reported; the own-control fallback of this Cycle is
			// written and reported instead
			return;
		}
		this.actionApplied = true;
		this.applyToDevice(action, true);
	}

	private void reportAction(HeatPumpAction action) {
		setValue(this, ManagedHeatPump.ChannelId.ACTION, action == null ? null : action.type());
		setValue(this, ManagedHeatPump.ChannelId.ACTION_POWER,
				action instanceof HeatPumpAction.Power p ? p.power() : null);
	}

	private void applyToDevice(HeatPumpAction action, boolean reportAction) {
		if (!this.valid || !this.available) {
			// no setpoints while the device is not reachable
			if (reportAction) {
				this.reportAction(null);
			}
			return;
		}
		// after the heat pump became available again, the own control is written first
		var effective = this.recoveryPending ? HeatPumpAction.OWN_CONTROL : action;
		if (effective == null) {
			effective = HeatPumpAction.OWN_CONTROL;
		}
		if (reportAction) {
			this.reportAction(effective);
			this.powerActionApplied = effective instanceof HeatPumpAction.Power;
		}
		var now = Instant.now(this.componentManager.getClock());
		for (var group : this.setpointHandler.discardTimedOutPending(now)) {
			// the bridge reported neither success nor failure: drop the old values
			this.clearWriteValues(group);
		}
		var result = this.setpointHandler.apply(now, effective);
		if (result != null) {
			this.writeResult(result);
		}
	}

	/**
	 * Called by the Modbus bridge after a write task was executed.
	 *
	 * @param group the {@link Group} of the write task
	 * @param state the {@link ExecuteState}
	 */
	void onWriteExecuted(Group group, ExecuteState state) {
		var handler = this.setpointHandler;
		if (handler == null) {
			return;
		}
		switch (state) {
		case ExecuteState.Ok _ -> {
			handler.onWriteConfirmed(group, Instant.now(this.componentManager.getClock()));
			if (this.recoveryPending) {
				// Controller actions only after both the power setpoint and the release
				// confirmed the own control
				this.recoveryConfirmed.add(group);
				this.recoveryPending = !this.recoveryConfirmed.containsAll(EnumSet.allOf(Group.class));
			}
			if (this.releasePending) {
				// only a readback after this write may end the release
				this.clearReadback();
			}
		}
		case ExecuteState.Error _ -> handler.discardPending(group);
		case ExecuteState.NoOp _ -> doNothing();
		}
	}

	/**
	 * Does the Modbus protocol currently contain a write task?.
	 *
	 * @return true if FC6 write access is possible
	 */
	boolean hasWriteTasks() {
		return this.getModbusProtocol().getTaskManager().getTasks().stream() //
				.anyMatch(WriteTask.class::isInstance);
	}

	private void discardPendingWrites() {
		var handler = this.setpointHandler;
		if (handler == null || !handler.isPending()) {
			return;
		}
		for (var group : Group.values()) {
			handler.discardPending(group);
			this.clearWriteValues(group);
		}
	}

	// a Group with a pending write keeps its write value
	private void writeResult(SetpointHandler.Result result) {
		if (result.powerSetpoint() != null) {
			this.setWriteValue(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT, result.powerSetpoint());
		}
		if (result.gridOperatorReleaseActivate() != null) {
			this.setWriteValue(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE,
					result.gridOperatorReleaseValue());
			this.setWriteValue(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE,
					result.gridOperatorReleaseActivate());
		}
	}

	@Override
	public boolean isReadOnly() {
		return this.config == null || this.config.readOnly();
	}

	@Override
	public Timedata getTimedata() {
		return this.timedata;
	}

	@Override
	public String debugLog() {
		return new StringBuilder() //
				.append("P:").append(this.getActivePower().asString()) //
				.append("|T:").append(this.getThermalPower().asString()) //
				.append("|").append(this.getOperatingState().getName()) //
				.append(this.isReadOnly() ? "|ReadOnly" : "") //
				.append(this.available ? "" : "|Unavailable") //
				.toString();
	}

	private void clearWriteValues(Group group) {
		switch (group) {
		case POWER -> this.setWriteValue(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT, null);
		case RELEASE -> {
			this.setWriteValue(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE, null);
			this.setWriteValue(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE, null);
		}
		}
	}

	private void setWriteValue(HeatPumpBroetjeNeo.ChannelId channelId, Integer value) {
		try {
			this.<IntegerWriteChannel>channel(channelId).setNextWriteValue(value);
		} catch (OpenemsNamedException e) {
			this.logError(this.log, "Unable to write setpoints: " + e.getMessage());
		}
	}

	// read-only mode: restore the own control while the readback of registers
	// 125/150 shows a power setpoint or lock
	private void updateRelease() {
		var currentConfig = this.config;
		if (currentConfig == null || !currentConfig.readOnly() || !currentConfig.writeOwnControlOnDisable()) {
			return;
		}
		Integer powerSetpoint = this.channelValue(HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT_READBACK);
		Integer releaseActivate = this
				.channelValue(HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE_READBACK);
		if (!this.valid || powerSetpoint == null || releaseActivate == null) {
			// device state unknown: keep the current state
			return;
		}
		var ownControl = new SetpointHandler.Result(powerSetpoint, null, releaseActivate).isOwnControl();
		if (!this.releasePending && !ownControl) {
			this.logWarn(this.log,
					"Restore own control: register 125 = " + powerSetpoint + ", register 150 = " + releaseActivate);
			this.releasePending = true;
			this.setpointHandler.forgetLastWrite();
			this.getModbusProtocol().addTasks(this.writeTasks);

		} else if (this.releasePending && ownControl) {
			this.logInfo(this.log, "Own control restored");
			this.releasePending = false;
			for (var task : this.writeTasks) {
				this.getModbusProtocol().removeTask(task);
			}
			this.discardPendingWrites();
		}
	}

	private void clearReadback() {
		setValue(this, HeatPumpBroetjeNeo.ChannelId.POWER_SETPOINT_READBACK, null);
		setValue(this, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_VALUE_READBACK, null);
		setValue(this, HeatPumpBroetjeNeo.ChannelId.GRID_OPERATOR_RELEASE_ACTIVATE_READBACK, null);
	}
}
