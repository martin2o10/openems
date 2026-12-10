package io.openems.edge.evse.chargepoint.goe;

import static io.openems.common.channel.AccessMode.READ_WRITE;
import static io.openems.common.types.OpenemsType.BOOLEAN;
import static io.openems.common.types.OpenemsType.INTEGER;
import static io.openems.common.types.OpenemsType.STRING;

import io.openems.common.channel.Level;
import io.openems.common.channel.PersistencePriority;
import io.openems.common.channel.Unit;
import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.channel.EnumReadChannel;
import io.openems.edge.common.channel.EnumWriteChannel;
import io.openems.edge.common.channel.IntegerReadChannel;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.evse.api.chargepoint.EvseChargePoint;
import io.openems.edge.meter.api.ElectricityMeter;
import io.openems.edge.timedata.api.TimedataProvider;

/**
 * Interface for the go-e Gemini charging station.
 *
 * <p>
 * Values that have a matching {@link ElectricityMeter} Channel - voltages,
 * currents, active power and energy - are mapped directly to that Channel and
 * are therefore intentionally missing here.
 */
public interface EvseGoe extends EvseChargePoint, ElectricityMeter, OpenemsComponent, TimedataProvider {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {

		CAR_STATE(Doc.of(CarState.values())//
				.persistencePriority(PersistencePriority.LOW)//
				.text("Car state")), //
		ERROR(Doc.of(ErrorCode.values())//
				.persistencePriority(PersistencePriority.LOW)//
				.text("Error")), //
		ERR_RCCB(Doc.of(Level.FAULT)//
				.translationKey(EvseGoe.class, "errRccb")), //
		ERR_PHASE(Doc.of(Level.FAULT)//
				.translationKey(EvseGoe.class, "errPhase")), //
		ERR_NO_GROUND(Doc.of(Level.FAULT)//
				.translationKey(EvseGoe.class, "errNoGround")), //
		ERR_INTERNAL(Doc.of(Level.FAULT)//
				.translationKey(EvseGoe.class, "errInternal")), //
		VOLTAGE_N(Doc.of(INTEGER)//
				.unit(Unit.MILLIVOLT)//
				.persistencePriority(PersistencePriority.LOW)//
				.text("Voltage N")), //
		POWER_FACTOR_L1(Doc.of(INTEGER)//
				.unit(Unit.PERCENT)//
				.persistencePriority(PersistencePriority.LOW)//
				.text("Power factor L1")), //
		POWER_FACTOR_L2(Doc.of(INTEGER)//
				.unit(Unit.PERCENT)//
				.persistencePriority(PersistencePriority.LOW)//
				.text("Power factor L2")), //
		POWER_FACTOR_L3(Doc.of(INTEGER)//
				.unit(Unit.PERCENT)//
				.persistencePriority(PersistencePriority.LOW)//
				.text("Power factor L3")), //
		FIRMWARE_VERSION(Doc.of(STRING)//
				.text("Firmware version")), //
		SERIAL_NUMBER(Doc.of(STRING)//
				.text("Serial number")), //
		PHASES(Doc.of(INTEGER)//
				.text("Phase states before/after contactor")), //
		HARDWARE_MAX_CURRENT(Doc.of(INTEGER)//
				.unit(Unit.MILLIAMPERE)//
				.text("Maximum hardware current")), //
		DEBUG_SET_PHASE_SWITCH_MODE(Doc.of(INTEGER)), //
		SET_PHASE_SWITCH_MODE(Doc.of(INTEGER)//
				.accessMode(READ_WRITE)//
				.persistencePriority(PersistencePriority.LOW)//
				.onChannelSetNextWriteMirrorToDebugChannel(DEBUG_SET_PHASE_SWITCH_MODE)//
				.text("Phase switch mode: 1 = single-phase, 2 = three-phase")), //
		DEBUG_SET_CHARGING_CURRENT(Doc.of(INTEGER)), //
		SET_CHARGING_CURRENT(Doc.of(INTEGER)//
				.accessMode(READ_WRITE)//
				.unit(Unit.MILLIAMPERE)//
				.persistencePriority(PersistencePriority.LOW)//
				.onChannelSetNextWriteMirrorToDebugChannel(DEBUG_SET_CHARGING_CURRENT)//
				.text("Charging current")), //
		DEBUG_SET_FORCE_STATE(Doc.of(ForceState.values())), //
		SET_FORCE_STATE(Doc.of(ForceState.values())//
				.accessMode(READ_WRITE)//
				.persistencePriority(PersistencePriority.LOW)//
				.onChannelSetNextWriteMirrorToDebugChannel(DEBUG_SET_FORCE_STATE)//
				.text("Force state: 1 = off, 2 = on")), //
		// Result of the charging logic of the charge point; control is via
		// SET_FORCE_STATE
		ALLOW_CHARGING(Doc.of(BOOLEAN)//
				.persistencePriority(PersistencePriority.LOW)//
				.text("Charging allowed")) //
		;

		private final Doc doc;

		private ChannelId(Doc doc) {
			this.doc = doc;
		}

		@Override
		public Doc doc() {
			return this.doc;
		}
	}

	/**
	 * Gets the Channel for {@link ChannelId#CAR_STATE}.
	 *
	 * @return the Channel
	 */
	public default EnumReadChannel getCarStateChannel() {
		return this.channel(ChannelId.CAR_STATE);
	}

	/**
	 * Gets the {@link CarState}.
	 *
	 * @return the {@link CarState}
	 */
	public default CarState getCarState() {
		return this.getCarStateChannel().value().asEnum();
	}

	/**
	 * Gets the Channel for {@link ChannelId#HARDWARE_MAX_CURRENT}.
	 *
	 * @return the Channel
	 */
	public default IntegerReadChannel getHardwareMaxCurrentChannel() {
		return this.channel(ChannelId.HARDWARE_MAX_CURRENT);
	}

	/**
	 * Gets the Channel for {@link ChannelId#SET_CHARGING_CURRENT}.
	 *
	 * @return the Channel
	 */
	public default IntegerWriteChannel getSetChargingCurrentChannel() {
		return this.channel(ChannelId.SET_CHARGING_CURRENT);
	}

	/**
	 * Sets the next Write Value for {@link ChannelId#SET_CHARGING_CURRENT}.
	 *
	 * @param value the value in [mA]
	 * @throws OpenemsNamedException on error
	 */
	public default void setSetChargingCurrent(int value) throws OpenemsNamedException {
		this.getSetChargingCurrentChannel().setNextWriteValue(value);
	}

	/**
	 * Gets the Channel for {@link ChannelId#SET_FORCE_STATE}.
	 *
	 * @return the Channel
	 */
	public default EnumWriteChannel getSetForceStateChannel() {
		return this.channel(ChannelId.SET_FORCE_STATE);
	}

	/**
	 * Sets the next Write Value for {@link ChannelId#SET_FORCE_STATE}.
	 *
	 * @param value the {@link ForceState}
	 * @throws OpenemsNamedException on error
	 */
	public default void setSetForceState(ForceState value) throws OpenemsNamedException {
		this.getSetForceStateChannel().setNextWriteValue(value);
	}

	/**
	 * Gets the Channel for {@link ChannelId#SET_PHASE_SWITCH_MODE}.
	 *
	 * @return the Channel
	 */
	public default IntegerWriteChannel getSetPhaseSwitchModeChannel() {
		return this.channel(ChannelId.SET_PHASE_SWITCH_MODE);
	}

	/**
	 * Sets the next Write Value for {@link ChannelId#SET_PHASE_SWITCH_MODE}.
	 *
	 * @param value 1 for single-phase, 2 for three-phase
	 * @throws OpenemsNamedException on error
	 */
	public default void setSetPhaseSwitchMode(int value) throws OpenemsNamedException {
		this.getSetPhaseSwitchModeChannel().setNextWriteValue(value);
	}
}
