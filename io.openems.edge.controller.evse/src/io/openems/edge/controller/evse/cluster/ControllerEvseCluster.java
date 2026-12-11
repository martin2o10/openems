package io.openems.edge.controller.evse.cluster;

import static io.openems.common.channel.PersistencePriority.HIGH;
import static io.openems.common.types.OpenemsType.INTEGER;

import java.util.List;

import io.openems.common.channel.Unit;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.controller.evse.single.Mode;
import io.openems.edge.controller.evse.single.Params;

public interface ControllerEvseCluster extends OpenemsComponent {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		POWER_BUDGET(Doc.of(INTEGER) //
				.unit(Unit.WATT) //
				.persistencePriority(HIGH) //
				.text("Power budget of a different Controller; undefined if there is none")), //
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
	 * State of one Evse.Controller.Single.
	 *
	 * @param params the {@link Params}
	 * @param mode   the actual {@link Mode}; possibly set by the Energy Scheduler
	 */
	public static record SingleState(Params params, Mode mode) {
	}

	/**
	 * Gets the state of all controlled Evse.Controller.Singles.
	 *
	 * @return a list of {@link SingleState}s
	 */
	public List<SingleState> getSingleStates();

	/**
	 * Is the power budget set by a different Controller?.
	 *
	 * @return true if {@link #setPowerBudget(int)} is required in every Cycle
	 */
	public boolean isExternalPowerBudget();

	/**
	 * Sets the power budget for surplus charging in the current Cycle.
	 *
	 * <p>
	 * Has to be called in every Cycle before this Controller is executed. Otherwise
	 * charging is stopped. The budget does not apply to {@link Mode#FORCE} and
	 * {@link Mode#MINIMUM}. Delays between start and stop are up to the caller.
	 *
	 * @param power the power in [W]
	 */
	public void setPowerBudget(int power);
}
