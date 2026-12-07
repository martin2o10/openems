package io.openems.edge.controller.heatpump.cluster;

import io.openems.common.channel.Level;
import io.openems.common.channel.PersistencePriority;
import io.openems.common.channel.Unit;
import io.openems.common.types.OpenemsType;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;

public interface ControllerHeatPumpCluster extends OpenemsComponent {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		SURPLUS_POWER(Doc.of(OpenemsType.INTEGER)//
				.unit(Unit.WATT)//
				.text("Surplus power available for heat pumps")//
				.persistencePriority(PersistencePriority.HIGH)), //
		MEASUREMENT_MISSING(Doc.of(Level.WARNING)//
				.text("Grid or storage power measurement missing; no surplus is distributed")//
				.persistencePriority(PersistencePriority.LOW)), //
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
