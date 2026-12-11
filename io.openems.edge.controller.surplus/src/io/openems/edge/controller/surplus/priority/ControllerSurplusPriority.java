package io.openems.edge.controller.surplus.priority;

import static io.openems.common.channel.PersistencePriority.HIGH;
import static io.openems.common.types.OpenemsType.BOOLEAN;
import static io.openems.common.types.OpenemsType.INTEGER;

import io.openems.common.channel.Level;
import io.openems.common.channel.Unit;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.controller.api.Controller;

public interface ControllerSurplusPriority extends Controller, OpenemsComponent {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		STATE_MACHINE(Doc.of(State.values()) //
				.persistencePriority(HIGH) //
				.text("Current state of the Controller")), //
		SURPLUS_POWER_RAW(Doc.of(INTEGER) //
				.unit(Unit.WATT) //
				.persistencePriority(HIGH) //
				.text("Surplus power before filter and ramp")), //
		SURPLUS_POWER(Doc.of(INTEGER) //
				.unit(Unit.WATT) //
				.persistencePriority(HIGH) //
				.text("Surplus power after filter and ramp; never negative")), //
		DISTRIBUTED_POWER(Doc.of(INTEGER) //
				.unit(Unit.WATT) //
				.persistencePriority(HIGH) //
				.text("Sum of the allowed powers of all consumers")), //
		ESS_RESERVED_CHARGE_POWER(Doc.of(INTEGER) //
				.unit(Unit.WATT) //
				.persistencePriority(HIGH) //
				.text("Charge power that is currently kept free; undefined below the SoC threshold")), //
		ESS_CHARGE_COUNTS_AS_SURPLUS(Doc.of(BOOLEAN) //
				.persistencePriority(HIGH) //
				.text("Charge power of the energy storage system is surplus")), //
		DATA_UNAVAILABLE(Doc.of(Level.WARNING) //
				.translationKey(ControllerSurplusPriority.class, "dataUnavailable")), //
		DATA_FROZEN(Doc.of(Level.WARNING) //
				.translationKey(ControllerSurplusPriority.class, "dataFrozen")), //
		CONFIG_INVALID(Doc.of(Level.WARNING) //
				.translationKey(ControllerSurplusPriority.class, "configInvalid")), //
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
}
