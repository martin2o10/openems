package io.openems.edge.controller.surplus.api;

import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.test.AbstractDummyOpenemsComponent;

/**
 * Simulates a consumer, that follows the allowed power immediately unless a
 * measured power is set explicitly.
 */
public class DummySurplusConsumer extends AbstractDummyOpenemsComponent<DummySurplusConsumer>
		implements SurplusConsumer, OpenemsComponent {

	private Status status = Status.AVAILABLE;
	private Integer activePower = 0;
	private boolean isFollowing = true;
	private int minPower = 0;
	private int maxPower = 9000;
	private int step = 0;
	private Integer deviation = null;

	private Integer appliedPower = null;
	private int applyPowerCalls = 0;
	private boolean isFallback = false;

	public DummySurplusConsumer(String id) {
		super(id, //
				OpenemsComponent.ChannelId.values(), //
				SurplusConsumer.ChannelId.values() //
		);
	}

	@Override
	protected DummySurplusConsumer self() {
		return this;
	}

	/**
	 * Sets the {@link SurplusConsumer.Status}.
	 *
	 * @param status the status
	 * @return myself
	 */
	public DummySurplusConsumer withStatus(Status status) {
		this.status = status;
		return this;
	}

	/**
	 * Sets a fixed measured power.
	 *
	 * @param activePower the power; possibly null
	 * @return myself
	 */
	public DummySurplusConsumer withActivePower(Integer activePower) {
		this.activePower = activePower;
		this.isFollowing = false;
		return this;
	}

	/**
	 * Sets the limits.
	 *
	 * @param minPower the minimum power
	 * @param maxPower the maximum power
	 * @param step     the step width
	 * @return myself
	 */
	public DummySurplusConsumer withLimits(int minPower, int maxPower, int step) {
		this.minPower = minPower;
		this.maxPower = maxPower;
		this.step = step;
		return this;
	}

	/**
	 * Sets the deviation from the target.
	 *
	 * @param deviation the deviation; possibly null
	 * @return myself
	 */
	public DummySurplusConsumer withDeviation(Integer deviation) {
		this.deviation = deviation;
		return this;
	}

	@Override
	public Params getParams() {
		return new Params(this.status, this.activePower, this.minPower, this.maxPower, this.step, this.deviation);
	}

	@Override
	public void applyPower(int power) {
		this.applyPowerCalls++;
		this.isFallback = false;
		this.setAppliedPower(power);
	}

	@Override
	public void applyFallback() {
		this.isFallback = true;
		this.setAppliedPower(0);
	}

	private void setAppliedPower(int power) {
		this.appliedPower = power;
		if (this.isFollowing) {
			this.activePower = power;
		}
	}

	/**
	 * Gets the last allowed power.
	 *
	 * @return the power; null if there was no call
	 */
	public Integer getAppliedPower() {
		return this.appliedPower;
	}

	public int getApplyPowerCalls() {
		return this.applyPowerCalls;
	}

	public boolean isFallback() {
		return this.isFallback;
	}
}
