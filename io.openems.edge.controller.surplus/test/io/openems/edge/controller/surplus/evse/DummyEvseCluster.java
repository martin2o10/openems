package io.openems.edge.controller.surplus.evse;

import java.util.List;

import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.test.AbstractDummyOpenemsComponent;
import io.openems.edge.controller.evse.cluster.ControllerEvseCluster;

public class DummyEvseCluster extends AbstractDummyOpenemsComponent<DummyEvseCluster>
		implements ControllerEvseCluster, OpenemsComponent {

	private boolean isExternalPowerBudget = true;
	private List<SingleState> singleStates = List.of();
	private Integer powerBudget = null;

	public DummyEvseCluster(String id) {
		super(id, //
				OpenemsComponent.ChannelId.values(), //
				ControllerEvseCluster.ChannelId.values() //
		);
	}

	@Override
	protected DummyEvseCluster self() {
		return this;
	}

	/**
	 * Sets the {@link ControllerEvseCluster.SingleState}s.
	 *
	 * @param singleStates the states
	 * @return myself
	 */
	public DummyEvseCluster withSingleStates(SingleState... singleStates) {
		this.singleStates = List.of(singleStates);
		return this;
	}

	/**
	 * Activates the external power budget.
	 *
	 * @param value true to activate
	 * @return myself
	 */
	public DummyEvseCluster withExternalPowerBudget(boolean value) {
		this.isExternalPowerBudget = value;
		return this;
	}

	@Override
	public List<SingleState> getSingleStates() {
		return this.singleStates;
	}

	@Override
	public boolean isExternalPowerBudget() {
		return this.isExternalPowerBudget;
	}

	@Override
	public void setPowerBudget(int power) {
		this.powerBudget = power;
	}

	/**
	 * Gets and resets the power budget.
	 *
	 * @return the power in [W]; null if there was none
	 */
	public Integer takePowerBudget() {
		final var result = this.powerBudget;
		this.powerBudget = null;
		return result;
	}
}
