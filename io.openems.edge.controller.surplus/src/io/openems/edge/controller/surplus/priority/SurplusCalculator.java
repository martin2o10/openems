package io.openems.edge.controller.surplus.priority;

import static java.lang.Math.max;
import static java.lang.Math.min;

/**
 * Calculates the surplus power before filter and ramp.
 *
 * <p>
 * Signs: grid positive = buy; energy storage system positive = discharge.
 */
class SurplusCalculator {

	/** The battery is at its limit, if power is sold to grid for this time. */
	private static final double EXPORT_DELAY = 60; // [s]
	/** Detection of export needs a minimum distance to zero. */
	private static final int MIN_EXPORT_POWER = 50; // [W]
	/** Ramp to return to the configured reserved charge power. */
	private static final double RESERVED_CHARGE_POWER_RAMP = 10; // [W/s]

	record Settings(EssPriority essPriority, int essSocThreshold, int essSocHysteresis, int essReservedChargePower,
			int reservePower) {
	}

	private boolean isAboveThreshold = false;
	private boolean isChargeSurplus = false;
	private Double reservedChargePower = null;
	private double exportDuration = 0; // [s]

	/**
	 * Calculates the surplus power.
	 *
	 * @param settings       the {@link Settings}
	 * @param consumerPower  the measured power of all controlled consumers in [W]
	 * @param gridPower      the grid power in [W]
	 * @param dischargePower the discharge power of the battery without DC
	 *                       production in [W]
	 * @param soc            the State-of-Charge in [%]
	 * @param seconds        the time since the last call in [s]
	 * @return the surplus power in [W]; negative if there is none
	 */
	public int calculate(Settings settings, int consumerPower, int gridPower, int dischargePower, int soc,
			double seconds) {
		if (soc >= settings.essSocThreshold) {
			this.isAboveThreshold = true;
		} else if (soc < settings.essSocThreshold - settings.essSocHysteresis) {
			this.isAboveThreshold = false;
		}

		this.isChargeSurplus = this.isAboveThreshold || settings.essPriority == EssPriority.CONSUMERS_FIRST;

		final var power = consumerPower - gridPower - settings.reservePower;
		return switch (settings.essPriority) {
		case CONSUMERS_FIRST -> {
			this.resetReservedChargePower();
			this.reservedChargePower = 0.;
			yield power - dischargePower;
		}
		case ESS_FIRST -> {
			if (!this.isChargeSurplus) {
				this.resetReservedChargePower();
				yield power - max(0, dischargePower);
			}
			this.updateReservedChargePower(settings, gridPower, dischargePower, soc, seconds);
			yield power - dischargePower - this.getReservedChargePower();
		}
		};
	}

	private void updateReservedChargePower(Settings settings, int gridPower, int dischargePower, int soc,
			double seconds) {
		final double configured = settings.essReservedChargePower;
		if (this.reservedChargePower == null) {
			this.reservedChargePower = configured;
		}

		if (soc >= 100) {
			this.exportDuration = 0;
			this.reservedChargePower = 0.;

		} else if (gridPower < -max(MIN_EXPORT_POWER, settings.reservePower / 2)) {
			// Power is only sold to grid if the battery does not take more
			this.exportDuration += seconds;
			if (this.exportDuration >= EXPORT_DELAY) {
				this.reservedChargePower = min(this.reservedChargePower, max(0, -dischargePower));
			}

		} else {
			this.exportDuration = 0;
			this.reservedChargePower += RESERVED_CHARGE_POWER_RAMP * seconds;
		}
		this.reservedChargePower = min(configured, this.reservedChargePower);
	}

	/**
	 * Resets the reserved charge power after an interruption.
	 */
	public void resetReservedChargePower() {
		this.reservedChargePower = null;
		this.exportDuration = 0;
	}

	/**
	 * Gets the charge power that is currently kept free.
	 *
	 * @return the power in [W]; null below the threshold
	 */
	public Integer getReservedChargePower() {
		return this.reservedChargePower == null //
				? null //
				: Integer.valueOf((int) Math.round(this.reservedChargePower));
	}

	/**
	 * Was charge power of the battery treated as surplus?.
	 *
	 * @return true if so
	 */
	public boolean isChargeSurplus() {
		return this.isChargeSurplus;
	}
}
