package io.openems.edge.controller.surplus.priority;

import io.openems.edge.common.filter.RampFilter;

/**
 * Damps the surplus power by a PT1 filter and a ramp. The result is never
 * negative and starts at zero after a reset.
 *
 * <p>
 * {@link io.openems.edge.common.filter.PT1Filter} has one fixed time constant.
 * Here it depends on the direction, so that a falling surplus is followed
 * faster than a rising one.
 */
class SurplusFilter {

	record Settings(int timeConstantDown, int timeConstantUp, int maxIncreasePerSecond, int maxDecreasePerSecond) {
	}

	private final RampFilter ramp = new RampFilter(0F);

	private Double lastFiltered = null;
	private int lastResult = 0;

	/**
	 * Applies filter and ramp.
	 *
	 * @param settings the {@link Settings}
	 * @param power    the raw surplus power in [W]
	 * @param seconds  the time since the last call in [s]
	 * @return the damped surplus power in [W]
	 */
	public int apply(Settings settings, int power, double seconds) {
		this.lastFiltered = applyPt1(settings, this.lastFiltered, power, seconds);

		final var target = Math.max(0, (int) Math.round(this.lastFiltered));
		final var maxChangePerSecond = target > this.lastResult //
				? settings.maxIncreasePerSecond //
				: settings.maxDecreasePerSecond;
		this.lastResult = this.ramp.getFilteredValueAsInteger((float) target, (float) (maxChangePerSecond * seconds));
		return this.lastResult;
	}

	private static double applyPt1(Settings settings, Double last, int power, double seconds) {
		final var timeConstant = last != null && power < last //
				? settings.timeConstantDown //
				: settings.timeConstantUp;
		if (last == null || timeConstant == 0) {
			return power;
		}
		return last + (power - last) * seconds / (timeConstant + seconds);
	}

	/**
	 * Resets filter and ramp to zero.
	 */
	public void reset() {
		this.lastFiltered = null;
		this.lastResult = 0;
		this.ramp.resetTo(0F);
	}
}
