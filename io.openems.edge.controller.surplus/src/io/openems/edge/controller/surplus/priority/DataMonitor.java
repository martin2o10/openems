package io.openems.edge.controller.surplus.priority;

import java.time.Duration;
import java.time.Instant;

/**
 * Decides if the measurements are reliable.
 *
 * <p>
 * A missing value is never treated as zero. After a fallback all values have to
 * be valid without interruption for a while, because they do not return at the
 * same time.
 */
class DataMonitor {

	record Settings(Duration fallbackDelay, Duration recoveryDelay, Duration frozenValuesTimeout) {
	}

	/**
	 * Measurements in [W] and [%]; null if undefined.
	 */
	record Data(Integer gridPower, Integer essDischargePower, Integer essSoc, Integer productionDcPower) {

		private boolean isComplete() {
			return this.gridPower != null && this.essDischargePower != null && this.essSoc != null;
		}

		private Data withoutSoc() {
			return new Data(this.gridPower, this.essDischargePower, null, this.productionDcPower);
		}
	}

	private State state = State.FALLBACK;
	private boolean missing = false;
	private boolean frozen = false;

	private Instant lastUpdate = null;
	private Instant missingSince = null;
	private Instant validSince = null;
	private Instant unchangedSince = null;
	private Data lastPowers = null;

	/**
	 * Evaluates the measurements of the current Cycle.
	 *
	 * @param settings the {@link Settings}
	 * @param now      the current time
	 * @param data     the {@link Data}
	 * @return the new {@link State}
	 */
	public State update(Settings settings, Instant now, Data data) {
		if (this.lastUpdate != null && now.isBefore(this.lastUpdate)) {
			// Clock was set back; none of the periods is valid anymore
			this.reset();
		}
		this.lastUpdate = now;

		// The State-of-Charge is not considered, because it regularly does not change
		final var powers = data.withoutSoc();
		if (!powers.equals(this.lastPowers)) {
			this.lastPowers = powers;
			this.unchangedSince = now;
		}

		this.missing = !data.isComplete();
		this.frozen = !this.missing && settings.frozenValuesTimeout.isPositive()
				&& hasElapsed(this.unchangedSince, now, settings.frozenValuesTimeout);

		if (this.missing || this.frozen) {
			this.validSince = null;
		} else if (this.validSince == null) {
			this.validSince = now;
		}
		if (!this.missing) {
			this.missingSince = null;
		} else if (this.missingSince == null) {
			this.missingSince = now;
		}

		this.state = this.getNextState(settings, now);
		return this.state;
	}

	private State getNextState(Settings settings, Instant now) {
		if (this.frozen) {
			return State.FALLBACK;
		}
		if (this.state == State.FALLBACK) {
			return !this.missing && hasElapsed(this.validSince, now, settings.recoveryDelay) //
					? State.RUNNING //
					: State.FALLBACK;
		}
		if (!this.missing) {
			return State.RUNNING;
		}
		return hasElapsed(this.missingSince, now, settings.fallbackDelay) //
				? State.FALLBACK //
				: State.WAITING_FOR_DATA;
	}

	private void reset() {
		this.state = State.FALLBACK;
		this.missingSince = null;
		this.validSince = null;
		this.unchangedSince = null;
		this.lastPowers = null;
	}

	/**
	 * Is at least one required value missing?.
	 *
	 * @return true if so
	 */
	public boolean isMissing() {
		return this.missing;
	}

	/**
	 * Did the powers not change for too long?.
	 *
	 * @return true if so
	 */
	public boolean isFrozen() {
		return this.frozen;
	}

	private static boolean hasElapsed(Instant since, Instant now, Duration duration) {
		return Duration.between(since, now).compareTo(duration) >= 0;
	}
}
