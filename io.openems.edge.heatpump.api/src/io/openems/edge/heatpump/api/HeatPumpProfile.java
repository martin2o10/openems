package io.openems.edge.heatpump.api;

/**
 * Declares what a {@link ManagedHeatPump} can do ({@link HeatPumpAbilities})
 * and what a Controller wants it to do ({@link HeatPumpAction}).
 *
 * <p>
 * The structure follows the EVSE Profile of Charge-Points: the device only
 * describes its abilities and applies actions; all decisions are taken by
 * Controllers.
 */
public final class HeatPumpProfile {

	private HeatPumpProfile() {
	}

	/**
	 * Describes how the electric power consumption of a heat pump can be increased.
	 */
	public sealed interface ApplyPower {

		/**
		 * The lowest electric power [W] that can be requested.
		 *
		 * @return the power
		 */
		public int minPower();

		/**
		 * The highest electric power [W] that can be requested.
		 *
		 * @return the power
		 */
		public int maxPower();

		/**
		 * Fits the given available power to the abilities of the heat pump.
		 *
		 * @param availablePower the available power [W]
		 * @return the power [W] that can be requested; 0 if the available power is not
		 *         sufficient
		 */
		public int fit(int availablePower);

		/**
		 * The electric power can be set continuously, e.g. via Modbus.
		 *
		 * @param minPower the lowest electric power [W]
		 * @param maxPower the highest electric power [W]
		 */
		public static record Continuous(int minPower, int maxPower) implements ApplyPower {

			@Override
			public int fit(int availablePower) {
				if (availablePower < this.minPower) {
					return 0;
				}
				return Math.min(availablePower, this.maxPower);
			}
		}
	}

	/**
	 * Declares the Abilities of a {@link ManagedHeatPump}.
	 *
	 * @param applyPower the {@link ApplyPower}; null if the power can not be
	 *                   influenced
	 */
	public static record HeatPumpAbilities(ApplyPower applyPower) {

		/**
		 * Can the electric power of the heat pump be increased?.
		 *
		 * @return true if {@link #applyPower()} is available
		 */
		public boolean canApplyPower() {
			return this.applyPower != null;
		}
	}

	/**
	 * An Action for a {@link ManagedHeatPump}.
	 */
	public sealed interface HeatPumpAction {

		/**
		 * Gets the {@link HeatPumpActionType} for monitoring.
		 *
		 * @return the type
		 */
		public HeatPumpActionType type();

		/**
		 * The heat pump follows its own control; no intervention (SG-Ready state 2).
		 */
		public static record OwnControl() implements HeatPumpAction {

			@Override
			public HeatPumpActionType type() {
				return HeatPumpActionType.OWN_CONTROL;
			}
		}

		/**
		 * The heat pump should consume the given electric power.
		 *
		 * @param power the requested electric power [W]
		 */
		public static record Power(int power) implements HeatPumpAction {

			@Override
			public HeatPumpActionType type() {
				return HeatPumpActionType.POWER;
			}
		}

		/** Singleton for {@link OwnControl}. */
		public static final HeatPumpAction OWN_CONTROL = new OwnControl();
	}
}
