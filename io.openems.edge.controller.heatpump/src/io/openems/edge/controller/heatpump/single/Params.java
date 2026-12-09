package io.openems.edge.controller.heatpump.single;

import io.openems.edge.controller.heatpump.single.Types.History;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAbilities;

/**
 * Parameters of one Controller.HeatPump.Single, used by the
 * Controller.HeatPump.Cluster to distribute power.
 *
 * @param ctrlSingleId the Component-ID of the Controller.HeatPump.Single
 * @param mode         the configured {@link Mode}
 * @param activePower  the measured electric power [W]; possibly null
 * @param abilities    the {@link HeatPumpAbilities}
 * @param readOnly     true if the heat pump is in read-only mode ("shadow
 *                     operation"): actions are not applied
 * @param history      the {@link History} of the set-points
 */
public record Params(String ctrlSingleId, Mode mode, Integer activePower, HeatPumpAbilities abilities, boolean readOnly,
		History history) {

	/**
	 * Can this heat pump take surplus power?.
	 *
	 * @return true if the mode is {@link Mode#SURPLUS} and the power can be applied
	 */
	public boolean takesSurplus() {
		return this.mode == Mode.SURPLUS && this.abilities != null && this.abilities.canApplyPower();
	}

	/**
	 * Does the Controller currently request power from the heat pump?.
	 *
	 * <p>
	 * Only then its consumption is caused by the Controller; under its own control
	 * the consumption of the heat pump is not available as surplus.
	 *
	 * @return true if the latest set-point of the {@link History} is above zero
	 */
	public boolean powerRequested() {
		var entry = this.history.getLastEntry();
		return entry != null && entry.setPoint() > 0;
	}
}
