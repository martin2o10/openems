package io.openems.edge.controller.surplus.priority;

import java.time.Clock;

import io.openems.edge.common.filter.PT1Filter;
import io.openems.edge.common.filter.RampFilter;

/**
 * Damps the surplus power by a PT1 filter and a ramp. The result is never
 * negative and starts at zero after a reset.
 */
class SurplusFilter {

	record Settings(int timeConstant, int maxIncreasePerSecond, int maxDecreasePerSecond) {
	}

	private final Clock clock;
	private final RampFilter ramp = new RampFilter(0F);

	private PT1Filter pt1Filter = null;
	private Integer lastFiltered = null;
	private int lastResult = 0;

	public SurplusFilter(Clock clock) {
		this.clock = clock;
	}

	/**
	 * Applies filter and ramp.
	 *
	 * @param settings the {@link Settings}
	 * @param power    the raw surplus power in [W]
	 * @param seconds  the time since the last call in [s]
	 * @return the damped surplus power in [W]
	 */
	public int apply(Settings settings, int power, double seconds) {
		final var timeConstant = settings.timeConstant * 1000; // [ms]
		if (this.pt1Filter == null || this.pt1Filter.timeConstant != timeConstant) {
			// Continue with the last value if the configuration was changed
			this.pt1Filter = new PT1Filter(this.clock, timeConstant);
			this.lastFiltered = this.pt1Filter.applyPT1Filter(this.lastFiltered == null ? power : this.lastFiltered);
		} else {
			this.lastFiltered = this.pt1Filter.applyPT1Filter(power);
		}

		final var target = Math.max(0, this.lastFiltered);
		final var maxChangePerSecond = target > this.lastResult //
				? settings.maxIncreasePerSecond //
				: settings.maxDecreasePerSecond;
		this.lastResult = this.ramp.getFilteredValueAsInteger((float) target, (float) (maxChangePerSecond * seconds));
		return this.lastResult;
	}

	/**
	 * Resets filter and ramp to zero.
	 */
	public void reset() {
		this.pt1Filter = null;
		this.lastFiltered = null;
		this.lastResult = 0;
		this.ramp.resetTo(0F);
	}
}
