package io.openems.edge.evse.chargepoint.goe;

import static io.openems.edge.bridge.modbus.api.ElementToChannelConverters.SCALE_FACTOR_2;
import static io.openems.edge.bridge.modbus.api.ElementToChannelConverters.SCALE_FACTOR_3;
import static io.openems.edge.bridge.modbus.api.ElementToChannelConverters.SCALE_FACTOR_MINUS_2;
import static io.openems.edge.bridge.modbus.api.ModbusUtils.FunctionCode.FC4;
import static io.openems.edge.bridge.modbus.api.ModbusUtils.readElementOnce;
import static io.openems.edge.common.channel.ChannelUtils.setValue;
import static io.openems.edge.common.event.EdgeEventConstants.TOPIC_CYCLE_BEFORE_PROCESS_IMAGE;
import static io.openems.edge.common.type.Phase.SingleOrThreePhase.SINGLE_PHASE;
import static io.openems.edge.common.type.Phase.SingleOrThreePhase.THREE_PHASE;
import static io.openems.edge.evcs.api.Evcs.evaluatePhaseCountFromCurrent;
import static io.openems.edge.evse.api.common.ApplySetPoint.MIN_CURRENT;
import static io.openems.edge.evse.api.common.ApplySetPoint.convertMilliAmpereToWatt;
import static org.osgi.service.component.annotations.ConfigurationPolicy.REQUIRE;
import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicy.DYNAMIC;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.time.Duration;
import java.time.Instant;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;
import org.osgi.service.event.propertytypes.EventTopics;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.common.types.Tuple2;
import io.openems.edge.bridge.modbus.api.AbstractOpenemsModbusComponent;
import io.openems.edge.bridge.modbus.api.BridgeModbus;
import io.openems.edge.bridge.modbus.api.ElementToChannelConverter;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.bridge.modbus.api.ModbusProtocol;
import io.openems.edge.bridge.modbus.api.ModbusUtils;
import io.openems.edge.bridge.modbus.api.element.DummyRegisterElement;
import io.openems.edge.bridge.modbus.api.element.StringWordElement;
import io.openems.edge.bridge.modbus.api.element.UnsignedDoublewordElement;
import io.openems.edge.bridge.modbus.api.element.UnsignedWordElement;
import io.openems.edge.bridge.modbus.api.task.FC16WriteRegistersTask;
import io.openems.edge.bridge.modbus.api.task.FC3ReadRegistersTask;
import io.openems.edge.bridge.modbus.api.task.FC4ReadInputRegistersTask;
import io.openems.edge.common.channel.EnumReadChannel;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.taskmanager.Priority;
import io.openems.edge.common.type.Phase.SingleOrThreePhase;
import io.openems.edge.evse.api.chargepoint.EvseChargePoint;
import io.openems.edge.evse.api.chargepoint.Profile.ChargePointAbilities;
import io.openems.edge.evse.api.chargepoint.Profile.ChargePointActions;
import io.openems.edge.evse.api.common.ApplyPhaseSwitch.PhaseSwitchDirection;
import io.openems.edge.evse.api.common.ApplySetPoint;
import io.openems.edge.meter.api.ElectricityMeter;
import io.openems.edge.meter.api.PhaseRotation;
import io.openems.edge.timedata.api.Timedata;
import io.openems.edge.timedata.api.TimedataProvider;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Evse.ChargePoint.GoE", //
		immediate = true, //
		configurationPolicy = REQUIRE //
)
@EventTopics({ //
		TOPIC_CYCLE_BEFORE_PROCESS_IMAGE, //
})
@GenerateTargetsFromReferences("Modbus")
public class EvseGoeImpl extends AbstractOpenemsModbusComponent implements EvseGoe, EvseChargePoint,
		ElectricityMeter, OpenemsComponent, TimedataProvider, EventHandler, ModbusComponent {

	private static final int PHASE_SWITCH_MODE_SINGLE_PHASE = 1;
	private static final int PHASE_SWITCH_MODE_THREE_PHASE = 2;
	private static final long SET_POINT_WRITE_INTERVAL_SECONDS = 5;
	private static final long FORCE_STATE_REPEAT_INTERVAL_SECONDS = 2;

	/** Maps unknown values of register 107 to INTERNAL, as documented by go-e. */
	private static final ElementToChannelConverter TO_ERROR_CODE = new ElementToChannelConverter(//
			value -> value instanceof Number n ? ErrorCode.fromValue(n.intValue()).getValue() : null);

	private final Logger log = LoggerFactory.getLogger(EvseGoeImpl.class);

	@Reference(policy = DYNAMIC, policyOption = GREEDY, cardinality = OPTIONAL)
	private volatile Timedata timedata = null;

	@Reference
	private ComponentManager componentManager;

	@Override
	@Reference(policy = STATIC, policyOption = GREEDY, cardinality = MANDATORY, //
			target = "(&(id=${config.modbus_id})(enabled=true))")
	protected void setModbus(BridgeModbus modbus) {
		super.setModbus(modbus);
	}

	private Config config;

	private Instant previousSetPointWrite = null;
	private Tuple2<Instant, ForceState> previousForceState = null;

	public EvseGoeImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				ModbusComponent.ChannelId.values(), //
				ElectricityMeter.ChannelId.values(), //
				EvseChargePoint.ChannelId.values(), //
				EvseGoe.ChannelId.values() //
		);
		ElectricityMeter.calculateAverageVoltageFromPhases(this);
		ElectricityMeter.calculateSumCurrentFromPhases(this);
	}

	@Activate
	private void activate(ComponentContext context, Config config) {
		this.config = config;
		super.activate(context, config.id(), config.alias(), config.enabled(), config.modbusUnitId());
		readElementOnce(FC4, this.getModbusProtocol(), ModbusUtils::retryOnNull, new StringWordElement(304, 6)) //
				.thenAccept(serialNumber -> setValue(this, EvseGoe.ChannelId.SERIAL_NUMBER, serialNumber));
	}

	@Modified
	private void modified(ComponentContext context, Config config) {
		this.config = config;
		super.modified(context, config.id(), config.alias(), config.enabled(), config.modbusUnitId());
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	protected ModbusProtocol defineModbusProtocol() {
		final var pr = this.getPhaseRotation();
		var modbusProtocol = new ModbusProtocol(this, //
				new FC4ReadInputRegistersTask(100, Priority.HIGH, //
						m(EvseGoe.ChannelId.CAR_STATE, new UnsignedWordElement(100)), //
						new DummyRegisterElement(101, 104), //
						m(EvseGoe.ChannelId.FIRMWARE_VERSION, new StringWordElement(105, 2)), //
						m(EvseGoe.ChannelId.ERROR, new UnsignedWordElement(107), TO_ERROR_CODE), //
						// 32-bit values: high word first (msr and msb disabled, see readme)
						m(pr.channelVoltageL1(), new UnsignedDoublewordElement(108), SCALE_FACTOR_3), //
						m(pr.channelVoltageL2(), new UnsignedDoublewordElement(110), SCALE_FACTOR_3), //
						m(pr.channelVoltageL3(), new UnsignedDoublewordElement(112), SCALE_FACTOR_3), //
						m(pr.channelCurrentL1(), new UnsignedDoublewordElement(114), SCALE_FACTOR_2), //
						m(pr.channelCurrentL2(), new UnsignedDoublewordElement(116), SCALE_FACTOR_2), //
						m(pr.channelCurrentL3(), new UnsignedDoublewordElement(118), SCALE_FACTOR_2), //
						m(ElectricityMeter.ChannelId.ACTIVE_POWER, new UnsignedDoublewordElement(120),
								SCALE_FACTOR_MINUS_2)), //
				new FC4ReadInputRegistersTask(128, Priority.LOW, //
						m(ElectricityMeter.ChannelId.ACTIVE_CONSUMPTION_ENERGY, new UnsignedDoublewordElement(128),
								SCALE_FACTOR_2)), //
				new FC4ReadInputRegistersTask(144, Priority.LOW, //
						m(EvseGoe.ChannelId.VOLTAGE_N, new UnsignedDoublewordElement(144), SCALE_FACTOR_3), //
						m(pr.channelActivePowerL1(), new UnsignedDoublewordElement(146), SCALE_FACTOR_2), //
						m(pr.channelActivePowerL2(), new UnsignedDoublewordElement(148), SCALE_FACTOR_2), //
						m(pr.channelActivePowerL3(), new UnsignedDoublewordElement(150), SCALE_FACTOR_2), //
						m(EvseGoe.ChannelId.POWER_FACTOR_L1, new UnsignedDoublewordElement(152)), //
						m(EvseGoe.ChannelId.POWER_FACTOR_L2, new UnsignedDoublewordElement(154)), //
						m(EvseGoe.ChannelId.POWER_FACTOR_L3, new UnsignedDoublewordElement(156))), //
				new FC4ReadInputRegistersTask(205, Priority.LOW, //
						m(EvseGoe.ChannelId.PHASES, new UnsignedWordElement(205))), //
				new FC3ReadRegistersTask(200, Priority.LOW, //
						m(EvseGoe.ChannelId.ALLOW_CHARGING, new UnsignedWordElement(200))), //
				new FC3ReadRegistersTask(211, Priority.LOW, //
						m(EvseGoe.ChannelId.HARDWARE_MAX_CURRENT, new UnsignedWordElement(211), SCALE_FACTOR_3)), //
				new FC3ReadRegistersTask(299, Priority.HIGH, //
						m(EvseGoe.ChannelId.SET_CHARGING_CURRENT, new UnsignedWordElement(299), SCALE_FACTOR_3)), //
				new FC3ReadRegistersTask(332, Priority.LOW, //
						m(EvseGoe.ChannelId.SET_PHASE_SWITCH_MODE, new UnsignedWordElement(332))), //
				new FC3ReadRegistersTask(337, Priority.HIGH, //
						m(EvseGoe.ChannelId.SET_FORCE_STATE, new UnsignedWordElement(337))));

		if (!this.config.readOnly()) {
			// FC6 is not supported by go-e. Register 299 is volatile; the EEPROM register
			// 300 must never be written cyclically. Charging is started and stopped via
			// FORCE_STATE (337); ALLOW (200) is only the result of the charging logic.
			modbusProtocol.addTasks(//
					new FC16WriteRegistersTask(299, //
							m(EvseGoe.ChannelId.SET_CHARGING_CURRENT, new UnsignedWordElement(299),
									SCALE_FACTOR_3)), //
					new FC16WriteRegistersTask(337, //
							m(EvseGoe.ChannelId.SET_FORCE_STATE, new UnsignedWordElement(337))), //
					new FC16WriteRegistersTask(332, //
							m(EvseGoe.ChannelId.SET_PHASE_SWITCH_MODE, new UnsignedWordElement(332))));
		}
		return modbusProtocol;
	}

	@Override
	public void handleEvent(Event event) {
		if (!this.isEnabled()) {
			return;
		}
		if (TOPIC_CYCLE_BEFORE_PROCESS_IMAGE.equals(event.getTopic())) {
			final CarState carState = this.getCarStateChannel().getNextValue().asEnum();
			final boolean isReadyForCharging = carState != null && carState.isReadyForCharging;
			setValue(this, EvseChargePoint.ChannelId.IS_READY_FOR_CHARGING, isReadyForCharging);

			final EnumReadChannel errorChannel = this.channel(EvseGoe.ChannelId.ERROR);
			final ErrorCode errorCode = errorChannel.getNextValue().asEnum();
			setValue(this, EvseGoe.ChannelId.ERR_RCCB, errorCode == ErrorCode.RCCB);
			setValue(this, EvseGoe.ChannelId.ERR_PHASE, errorCode == ErrorCode.PHASE);
			setValue(this, EvseGoe.ChannelId.ERR_NO_GROUND, errorCode == ErrorCode.NO_GROUND);
			setValue(this, EvseGoe.ChannelId.ERR_INTERNAL, errorCode == ErrorCode.INTERNAL);
		}
	}

	@Override
	public ChargePointAbilities getChargePointAbilities() {
		if (this.config.readOnly()) {
			return ChargePointAbilities.create().build();
		}

		final var phases = this.getPhases();
		final var maxCurrent = this.getMaxCurrentInMilliAmpere();
		final var phaseSwitchDirection = this.getPhaseSwitchAbility(phases);

		return ChargePointAbilities.create() //
				.setApplySetPoint(new ApplySetPoint.Ability.MilliAmpere(phases, MIN_CURRENT, maxCurrent)) //
				.setPhaseSwitchManual(phaseSwitchDirection,
						getOppositePhaseApplySetPointAbility(phaseSwitchDirection, maxCurrent)) //
				.setIsEvConnected(this.getCarState().isEvConnected) //
				.setIsReadyForCharging(this.getIsReadyForCharging()) //
				.build();
	}

	@Override
	public void apply(ChargePointActions actions) {
		if (this.config.readOnly()) {
			return;
		}
		this.applySetPoint(actions.getApplySetPointInMilliAmpere().value());

		final var phaseSwitch = actions.phaseSwitch();
		if (phaseSwitch != null && phaseSwitch.direction() != null) {
			this.applyPhaseSwitch(phaseSwitch.direction());
		}
	}

	@Override
	public PhaseRotation getPhaseRotation() {
		return this.config.phaseRotation();
	}

	@Override
	public boolean isReadOnly() {
		return this.config.readOnly();
	}

	@Override
	public Timedata getTimedata() {
		return this.timedata;
	}

	@Override
	public String debugLog() {
		var b = new StringBuilder() //
				.append("L:").append(this.getActivePower().asString());
		if (!this.config.readOnly()) {
			b //
					.append("|SetCurrent:") //
					.append(this.channel(EvseGoe.ChannelId.DEBUG_SET_CHARGING_CURRENT).value().asString()) //
					.append("|Force:") //
					.append(this.channel(EvseGoe.ChannelId.DEBUG_SET_FORCE_STATE).value().asOptionString());
		}
		return b.toString();
	}

	private SingleOrThreePhase getPhases() {
		// A single-phase wired charge point can never charge three-phased
		if (this.config.wiring() == SINGLE_PHASE) {
			return SINGLE_PHASE;
		}
		final var configuredPhases = switch (this.getSetPhaseSwitchModeChannel().value().orElse(0)) {
		case PHASE_SWITCH_MODE_SINGLE_PHASE -> SINGLE_PHASE;
		case PHASE_SWITCH_MODE_THREE_PHASE -> THREE_PHASE;
		default -> null; // register not available or automatic mode of the charge point
		};
		if (configuredPhases != null) {
			return configuredPhases;
		}
		// Fall back to the phases that actually carry current
		final var phaseCount = evaluatePhaseCountFromCurrent(//
				this.getCurrentL1().get(), //
				this.getCurrentL2().get(), //
				this.getCurrentL3().get());
		return phaseCount == null || phaseCount == 3 //
				? THREE_PHASE // no current at all: assume the default wiring
				: SINGLE_PHASE;
	}

	private int getMaxCurrentInMilliAmpere() {
		final var configuredMax = this.config.maxCurrent();
		return Math.min(configuredMax, this.getHardwareMaxCurrentChannel().value().orElse(configuredMax));
	}

	private PhaseSwitchDirection getPhaseSwitchAbility(SingleOrThreePhase phases) {
		if (this.config.wiring() == SINGLE_PHASE //
				|| this.getSetPhaseSwitchModeChannel().value().get() == null) {
			return null;
		}
		return phases == THREE_PHASE //
				? PhaseSwitchDirection.TO_SINGLE_PHASE //
				: PhaseSwitchDirection.TO_THREE_PHASE;
	}

	private static ApplySetPoint.Ability.Watt getOppositePhaseApplySetPointAbility(
			PhaseSwitchDirection phaseSwitchDirection, int maxCurrent) {
		if (phaseSwitchDirection == null) {
			return null;
		}
		final var oppositePhase = phaseSwitchDirection.getTargetPhase();
		return new ApplySetPoint.Ability.Watt(oppositePhase, //
				convertMilliAmpereToWatt(oppositePhase, MIN_CURRENT), //
				convertMilliAmpereToWatt(oppositePhase, maxCurrent));
	}

	private void applySetPoint(int requestedSetPointInMilliAmpere) {
		// register 299 holds whole Amperes
		final var setPointInMilliAmpere = requestedSetPointInMilliAmpere / 1000 * 1000;
		final var now = Instant.now(this.componentManager.getClock());
		try {
			// register 299 accepts only 6..32 A, so charging is started and stopped via
			// FORCE_STATE; both registers are reconciled with their readback
			this.applyForceState(now, setPointInMilliAmpere > 0 ? ForceState.ON : ForceState.OFF);
			if (setPointInMilliAmpere == 0) {
				this.previousSetPointWrite = null; // the current is written immediately on restart
				return;
			}
			this.applyChargingCurrent(now, setPointInMilliAmpere);
		} catch (OpenemsNamedException e) {
			this.log.error("Failed to apply set-point", e);
		}
	}

	private void applyForceState(Instant now, ForceState forceState) throws OpenemsNamedException {
		final ForceState readback = this.getSetForceStateChannel().value().asEnum();
		if (readback == forceState) {
			return;
		}
		// the readback follows a write with a delay; do not repeat the same value in
		// every Cycle until then
		final var previous = this.previousForceState;
		if (previous != null && previous.b() == forceState
				&& isWithinSeconds(previous.a(), now, FORCE_STATE_REPEAT_INTERVAL_SECONDS)) {
			return;
		}
		this.previousForceState = Tuple2.of(now, forceState);
		this.setSetForceState(forceState);
	}

	private void applyChargingCurrent(Instant now, int setPointInMilliAmpere) throws OpenemsNamedException {
		// register 299 is reset to the EEPROM value on every boot of the charge point
		final var readback = this.getSetChargingCurrentChannel().value().get();
		if (readback != null && readback == setPointInMilliAmpere) {
			return;
		}
		final var previous = this.previousSetPointWrite;
		if (previous != null && isWithinSeconds(previous, now, SET_POINT_WRITE_INTERVAL_SECONDS)) {
			return;
		}
		this.previousSetPointWrite = now;
		this.setSetChargingCurrent(setPointInMilliAmpere);
	}

	private static boolean isWithinSeconds(Instant since, Instant now, long seconds) {
		return Duration.between(since, now).getSeconds() < seconds;
	}

	private void applyPhaseSwitch(PhaseSwitchDirection direction) {
		final var phaseSwitchMode = direction == PhaseSwitchDirection.TO_SINGLE_PHASE //
				? PHASE_SWITCH_MODE_SINGLE_PHASE //
				: PHASE_SWITCH_MODE_THREE_PHASE;
		if (this.getSetPhaseSwitchModeChannel().value().orElse(0) == phaseSwitchMode) {
			return;
		}
		try {
			this.setSetPhaseSwitchMode(phaseSwitchMode);
		} catch (OpenemsNamedException e) {
			this.log.error("Failed to apply phase switch", e);
		}
	}
}
