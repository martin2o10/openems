package io.openems.edge.controller.surplus.api;

import static io.openems.common.channel.PersistencePriority.HIGH;
import static io.openems.common.types.OpenemsType.INTEGER;

import io.openems.common.channel.Unit;
import io.openems.common.types.OptionsEnum;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;

/**
 * A consumer, that is able to use surplus power. The type of the device is not
 * known to the Controller that distributes the power.
 */
public interface SurplusConsumer extends OpenemsComponent {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		CONSUMER_STATUS(Doc.of(Status.values()) //
				.persistencePriority(HIGH) //
				.text("Ability of the consumer to use surplus power")), //
		ALLOWED_POWER(Doc.of(INTEGER) //
				.unit(Unit.WATT) //
				.persistencePriority(HIGH) //
				.text("Power that was assigned to the consumer")), //
		USABLE_POWER(Doc.of(INTEGER) //
				.unit(Unit.WATT) //
				.persistencePriority(HIGH) //
				.text("Maximum power that the consumer is currently able to use")), //
		;

		private final Doc doc;

		private ChannelId(Doc doc) {
			this.doc = doc;
		}

		@Override
		public Doc doc() {
			return this.doc;
		}
	}

	/**
	 * Gets a snapshot of the consumer for the current Cycle.
	 *
	 * @return the {@link Params}; null if there are no values yet
	 */
	public Params getParams();

	/**
	 * Sets the allowed power for the current Cycle.
	 *
	 * <p>
	 * This method is called in every Cycle. Implementations must stop the consumer
	 * if it was not called.
	 *
	 * @param power the allowed power in [W]; zero if the consumer has to stop
	 */
	public void applyPower(int power);

	/**
	 * Switches the consumer to a safe state immediately, because measurements are
	 * missing or because the Controller is deactivated.
	 */
	public void applyFallback();

	/**
	 * Snapshot of a {@link SurplusConsumer}.
	 *
	 * @param status      the {@link Status}
	 * @param activePower the measured power in [W]; null if unknown
	 * @param minPower    the minimum power in [W]
	 * @param maxPower    the maximum power in [W]
	 * @param step        the step width in [W]; zero for stepless control
	 * @param deviation   the distance to the target, e.g. in [0.1 K]; a positive
	 *                    value is below the target; null if unknown
	 */
	public static record Params(Status status, Integer activePower, int minPower, int maxPower, int step,
			Integer deviation) {
	}

	public enum Status implements OptionsEnum {
		/** Not able to use power, e.g. not connected or faulty. */
		NOT_AVAILABLE(0), //
		/** Able to use power. */
		AVAILABLE(1), //
		/** Target is reached, e.g. the buffer is hot or the car is full. */
		SATISFIED(2), //
		/** Controlled by something else; the power is treated as house load. */
		EXTERNALLY_CONTROLLED(3);

		private final int value;

		private Status(int value) {
			this.value = value;
		}

		@Override
		public int getValue() {
			return this.value;
		}

		@Override
		public String getName() {
			return this.name();
		}

		@Override
		public OptionsEnum getUndefined() {
			return NOT_AVAILABLE;
		}
	}
}
