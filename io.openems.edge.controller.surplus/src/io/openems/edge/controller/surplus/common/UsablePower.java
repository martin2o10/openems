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
 *
 * <p>
 * Some consumers always use the same share of the allowed power, e.g. a
 * single-phase car at a three-phase charge point. A limit would reduce their
 * power again and again, so there is no limit for them.
 */
public class UsablePower {

	/** The consumer has this time to follow the allowed power. */
	public static final Duration SETTLING_TIME = Duration.ofSeconds(60);

	/** Measured power is ignored for this time, because it may still be the old one. */
	private static final Duration REACTION_TIME = SETTLING_TIME.dividedBy(2);

	/** Maximum difference to be treated as the same share. */
	private static final double SHARE_TOLERANCE = 0.1;

	private Instant since = null;
	private int expectedPower = 0;
	private int peakPower = 0;
	private Integer limit = null;
	/** Share of the allowed power that was used when the limit was set. */
	private double share = 0;
	private boolean isProportional = false;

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
			this.restart(now, allowedPower);
			return;
		}

		// Compare with the lowest allowed power since the start, because the consumer
		// follows a rising power with a delay
		this.expectedPower = Math.min(this.expectedPower, allowedPower);
		if (!now.isBefore(this.since.plus(REACTION_TIME))) {
			this.peakPower = Math.max(this.peakPower, activePower);
		}
		if (activePower >= this.expectedPower - tolerance) {
			this.restart(now, allowedPower);

		} else if (!now.isBefore(this.since.plus(SETTLING_TIME))) {
			this.updateLimit(tolerance);
			this.restart(now, allowedPower);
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
		this.isProportional = false;
	}

	private void updateLimit(int tolerance) {
		if (this.isProportional) {
			return;
		}
		final var share = this.peakPower / (double) this.expectedPower;
		if (this.limit != null && share > 0 && Math.abs(share - this.share) < SHARE_TOLERANCE) {
			// Power was reduced by the limit itself
			this.isProportional = true;
			this.limit = null;
			return;
		}
		this.share = share;
		this.limit = this.peakPower + tolerance;
	}

	private void restart(Instant now, int allowedPower) {
		this.since = now;
		this.expectedPower = allowedPower;
		this.peakPower = 0;
	}
}
