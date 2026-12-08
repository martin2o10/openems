package io.openems.edge.heat.broetje.neo;

import java.time.Duration;
import java.time.Instant;

/**
 * Detects whether the heat pump is available, based on the validity of its
 * mandatory Channels.
 *
 * <p>
 * The Modbus bridge invalidates the Channels of a read task right after the
 * first failed read, but sets 'ModbusCommunicationFailed' only after ten
 * debounced failures in a row; as the bridge additionally pauses a defective
 * Component with increasing waiting times, this takes about two minutes after a
 * refused connection and even longer if the device silently disappears. The
 * driver therefore watches its mandatory Channels itself.
 *
 * <p>
 * The heat pump is available as long as the last valid read is not older than
 * {@link #TIMEOUT}. Before the first valid read it is not available.
 */
public class AvailabilityWatchdog {

	/**
	 * Time after the last valid read until the heat pump is not available anymore.
	 * Channels are invalidated 5 to 20 seconds after a communication loss, the
	 * bridge flag follows after about two minutes; 30 seconds tolerate a briefly
	 * stalling NEO-RKM without resetting the anti-cycling protection of the
	 * Controller, but stop the control long before the bridge flag.
	 */
	public static final Duration TIMEOUT = Duration.ofSeconds(30);

	private final Duration validityTimeout;

	private Instant lastValid = null;

	public AvailabilityWatchdog() {
		this(TIMEOUT);
	}

	protected AvailabilityWatchdog(Duration timeout) {
		this.validityTimeout = timeout;
	}

	/**
	 * Updates the watchdog with the result of the current Cycle.
	 *
	 * @param now   the current {@link Instant}
	 * @param valid true if all mandatory Channels are valid in this Cycle
	 */
	public void update(Instant now, boolean valid) {
		if (valid) {
			this.lastValid = now;
		}
	}

	/**
	 * Is the heat pump available?.
	 *
	 * @param now the current {@link Instant}
	 * @return true if the last valid read is not older than the timeout
	 */
	public boolean isAvailable(Instant now) {
		return this.lastValid != null && !now.isAfter(this.lastValid.plus(this.validityTimeout));
	}
}
