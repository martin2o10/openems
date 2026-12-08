package io.openems.edge.controller.heatpump.single;

import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAbilities;

/**
 * Parameters of one Controller.HeatPump.Single, used by the
 * Controller.HeatPump.Cluster to distribute power.
 *
 * @param ctrlSingleId   the Component-ID of the Controller.HeatPump.Single
 * @param mode           the effective {@link Mode}; for {@link Mode#SMART} the
 *                       Mode of the current Energy Scheduler period
 * @param activePower    the measured electric power [W]; possibly null
 * @param abilities      the {@link HeatPumpAbilities}
 * @param readOnly       true if the heat pump is in read-only mode ("shadow
 *                       operation"): actions are not applied
 * @param powerRequested true if the Controller currently requests power from
 *                       the heat pump ({@link AntiCyclingState#POWER} or
 *                       {@link AntiCyclingState#MIN_RUN_TIME}); only then its
 *                       consumption is caused by the Controller
 */
public record Params(String ctrlSingleId, Mode mode, Integer activePower, HeatPumpAbilities abilities, boolean readOnly,
		boolean powerRequested) {

	/**
	 * Can this heat pump take surplus power?.
	 *
	 * @return true if the mode is {@link Mode#SURPLUS} and the power can be applied
	 */
	public boolean takesSurplus() {
		return this.mode.isSurplus() && this.abilities != null && this.abilities.canApplyPower();
	}
}
