package io.openems.edge.controller.surplus.common;

import java.time.Duration;
import java.time.Instant;

/**
 * Learns the maximum power a consumer is actually able to use.
 *
 * <p>
 * If a consumer permanently uses less power than allowed, the difference would
 * be blocked for all following consumers. The limit is slightly above the
 * measured power. It is removed as soon as the consumer makes use of that
 * distance.
 */
public class UsablePower {

	/** The consumer has this time to follow the allowed power. */
	public static final Duration SETTLING_TIME = Duration.ofSeconds(60);

	private Instant since = null;
	private int expectedPower = 0;
	private int peakPower = 0;
	private Integer limit = null;

	/**
	 * Updates the limit; to be called in every Cycle.
	 *
	 * @param now          the current time
	 * @param allowedPower the allowed power in [W]
	 * @param activePower  the measured power in [W]; null if unknown
	 * @param tolerance    the accepted difference between allowed and measured
	 *                     power in [W]
	 */
	public void update(Instant now, int allowedPower, Integer activePower, int tolerance) {
		if (allowedPower <= 0 || activePower == null) {
			this.since = null;
			return;
		}
		if (this.limit != null && activePower >= this.limit - tolerance / 2) {
			this.limit = null;
		}
		if (this.since == null) {
			this.restart(now, allowedPower, activePower);
			return;
		}

		// Compare with the lowest allowed power since the start, because the consumer
		// follows a rising power with a delay
		this.expectedPower = Math.min(this.expectedPower, allowedPower);
		this.peakPower = Math.max(this.peakPower, activePower);
		if (activePower >= this.expectedPower - tolerance) {
			this.restart(now, allowedPower, activePower);

		} else if (!now.isBefore(this.since.plus(SETTLING_TIME))) {
			this.limit = Math.max(0, this.peakPower) + tolerance;
			this.restart(now, allowedPower, activePower);
		}
	}

	/**
	 * Gets the usable power.
	 *
	 * @param maxPower the nominal maximum power in [W]
	 * @return the usable power in [W]
	 */
	public int get(int maxPower) {
		return this.limit == null //
				? maxPower //
				: Math.min(maxPower, this.limit);
	}

	/**
	 * Forgets the learned limit.
	 */
	public void reset() {
		this.since = null;
		this.limit = null;
	}

	private void restart(Instant now, int allowedPower, int activePower) {
		this.since = now;
		this.expectedPower = allowedPower;
		this.peakPower = activePower;
	}
}
