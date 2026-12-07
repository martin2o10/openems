package io.openems.edge.heat.broetje.neo;

import java.time.Duration;
import java.time.Instant;

import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAction;

/**
 * Translates {@link HeatPumpAction}s into NEO-RKM register values and limits
 * the write rate, as the NEO-RKM must not be written faster than every 5
 * seconds.
 *
 * <p>
 * Source of the timing: Broetje installation manual NEO-RKM, document 7734937,
 * section Modbus: "write cyclically, not faster than every 5 s, master timeout
 * &gt;= 10 s". The keep-alive therefore repeats unchanged values; it must stay
 * below the master timeout configured on the device.
 *
 * <ul>
 * <li>{@link HeatPumpAction.OwnControl} (or no action) deactivates the external
 * request (register 150 = 0) and resets the power setpoint (register 125 = 0).
 * <li>{@link HeatPumpAction.Lock} locks the heat pump via the grid operator
 * release (register 149 = 0, register 150 = 1) and resets the power setpoint
 * (register 125 = 0).
 * <li>{@link HeatPumpAction.Power} writes the clamped electric power setpoint
 * to register 125; a power below the minimum is written as 0.
 * </ul>
 *
 * <p>
 * Register 125 is therefore always reset when the external request ends, so no
 * stale power setpoint remains active on the device.
 *
 * <p>
 * Write timing ({@link #apply(Instant, HeatPumpAction)}):
 *
 * <ul>
 * <li>a changed Result is written at the earliest after the write interval
 * since the last confirmed write (at least {@link #MIN_WRITE_INTERVAL}); if the
 * device state is unknown (after a failed write or a communication loss), after
 * {@link #MIN_WRITE_INTERVAL};
 * <li>an unchanged Result is repeated only as keep-alive, at the latest after
 * the keep-alive interval since the last confirmed write;
 * <li>a write that is neither confirmed nor reported as failed within
 * {@link #PENDING_TIMEOUT} is discarded, so the handler never blocks.
 * </ul>
 */
public class SetpointHandler {

	/**
	 * Register values to write.
	 *
	 * @param powerSetpoint               register 125 [W]; null means "do not
	 *                                    write"
	 * @param gridOperatorReleaseValue    register 149; null means "do not write"
	 * @param gridOperatorReleaseActivate register 150; null means "do not write"
	 */
	public record Result(Integer powerSetpoint, Integer gridOperatorReleaseValue, Integer gridOperatorReleaseActivate) {

		/**
		 * Is the heat pump locked by this result?.
		 *
		 * @return true if locked
		 */
		public boolean isLocked() {
			return this.gridOperatorReleaseActivate != null && this.gridOperatorReleaseActivate == 1
					&& this.gridOperatorReleaseValue != null && this.gridOperatorReleaseValue == 0;
		}

		/**
		 * Does this result hand control back to the heat pump (no power setpoint, no
		 * lock)?.
		 *
		 * @return true for own control
		 */
		public boolean isOwnControl() {
			return this.powerSetpoint != null && this.powerSetpoint == 0 //
					&& this.gridOperatorReleaseActivate != null && this.gridOperatorReleaseActivate == 0;
		}
	}

	/** Minimum write interval required by the NEO-RKM. */
	public static final Duration MIN_WRITE_INTERVAL = Duration.ofSeconds(5);

	/**
	 * Time after which a write that was neither confirmed nor reported as failed by
	 * the Modbus bridge is discarded. Covers several bridge Cycles including
	 * retries; afterwards the Result is calculated and written again.
	 */
	public static final Duration PENDING_TIMEOUT = Duration.ofSeconds(30);

	private final int minPower;
	private final int maxPower;
	private final Duration writeInterval;
	private final Duration keepAlive;

	private Instant lastConfirmedWrite = null;
	private Result lastConfirmedResult = null;
	private Result pendingResult = null;
	private Instant pendingSince = null;

	/**
	 * Creates a {@link SetpointHandler}.
	 *
	 * @param minPower      the minimum electric power [W]
	 * @param maxPower      the maximum electric power [W]
	 * @param writeInterval the minimum interval for a changed Result; at least
	 *                      {@link #MIN_WRITE_INTERVAL}
	 * @param keepAlive     the maximum interval between two writes of an unchanged
	 *                      Result (cyclic writing, see class documentation); at
	 *                      least {@link #MIN_WRITE_INTERVAL}
	 */
	public SetpointHandler(int minPower, int maxPower, Duration writeInterval, Duration keepAlive) {
		this.minPower = minPower;
		this.maxPower = maxPower;
		this.keepAlive = max(keepAlive, MIN_WRITE_INTERVAL);
		this.writeInterval = max(writeInterval, MIN_WRITE_INTERVAL);
	}

	private static Duration max(Duration a, Duration b) {
		return a.compareTo(b) < 0 ? b : a;
	}

	/**
	 * Calculates the register values for the given action.
	 *
	 * @param action the {@link HeatPumpAction}; null is treated as
	 *               {@link HeatPumpAction.OwnControl}
	 * @return the {@link Result}
	 */
	public Result calculate(HeatPumpAction action) {
		if (action instanceof HeatPumpAction.Lock) {
			// EVU lock: register 149 = 0, register 150 = 1; reset register 125 so
			// no stale power setpoint remains active during the lock
			return new Result(0, 0, 1);
		}
		if (action instanceof HeatPumpAction.Power p) {
			// 'force' is request semantics ("please run at maximum power; whether it
			// does so remains up to its own control"); there is
			// no register equivalent on the Broetje - register 127 as a force mapping was
			// considered and rejected; force remains request semantics
			var clamped = Math.max(0, Math.min(p.power(), this.maxPower));
			var power = clamped < this.minPower ? 0 : clamped;
			// explicitly release a previous lock: 149 = 1 (grid operator release value),
			// 150 = 0 (lock inactive)
			return new Result(power, 1, 0);
		}
		// OwnControl or no action: deactivate the external request and reset the
		// power setpoint (register 125 = 0)
		return new Result(0, null, 0);
	}

	/**
	 * Calculates the register values, but only if they should be written now.
	 *
	 * <p>
	 * Nothing is written while a previous write is still pending. A changed Result
	 * is written after the write interval, an unchanged Result is only repeated
	 * after the keep-alive interval, and a Result for an unknown device state after
	 * {@link #MIN_WRITE_INTERVAL}. The intervals are anchored to the last write
	 * that was confirmed by the device ({@link #onWriteConfirmed(Instant)}), not to
	 * the time of the calculation. Values that could not be written (e.g. during a
	 * communication failure) therefore never pile up and are never sent in a burst.
	 *
	 * @param now    the current {@link Instant}
	 * @param action the {@link HeatPumpAction}; null is treated as
	 *               {@link HeatPumpAction.OwnControl}
	 * @return the {@link Result} or null if nothing should be written now
	 */
	public synchronized Result apply(Instant now, HeatPumpAction action) {
		if (this.pendingResult != null) {
			return null;
		}
		var result = this.calculate(action);
		if (this.lastConfirmedWrite != null) {
			// unknown device state: next permitted write; unchanged: keep-alive
			var interval = this.lastConfirmedResult == null ? MIN_WRITE_INTERVAL
					: result.equals(this.lastConfirmedResult) ? this.keepAlive : this.writeInterval;
			if (now.isBefore(this.lastConfirmedWrite.plus(interval))) {
				return null;
			}
		}
		this.pendingResult = result;
		this.pendingSince = now;
		return result;
	}

	/**
	 * Discards a pending write that was neither confirmed nor reported as failed
	 * within {@link #PENDING_TIMEOUT}.
	 *
	 * @param now the current {@link Instant}
	 * @return true if a pending write was discarded
	 */
	public synchronized boolean discardTimedOutPending(Instant now) {
		if (this.pendingResult == null || now.isBefore(this.pendingSince.plus(PENDING_TIMEOUT))) {
			return false;
		}
		this.discardPending();
		return true;
	}

	/**
	 * A write to the device was confirmed; the write interval starts now.
	 *
	 * @param now the current {@link Instant}
	 */
	public synchronized void onWriteConfirmed(Instant now) {
		this.lastConfirmedWrite = now;
		if (this.pendingResult != null) {
			this.lastConfirmedResult = this.pendingResult;
		}
		this.pendingResult = null;
		this.pendingSince = null;
	}

	/**
	 * The pending write failed or was discarded; a new {@link Result} may be
	 * calculated once the write interval since the last confirmed write has passed.
	 * It is written even if unchanged, as the device state is unknown.
	 */
	public synchronized void discardPending() {
		this.pendingResult = null;
		this.pendingSince = null;
		this.lastConfirmedResult = null;
	}

	/**
	 * Forgets the last confirmed {@link Result}, so the next {@link Result} is
	 * written even if unchanged (e.g. after a communication failure, when the
	 * device state is unknown).
	 */
	public synchronized void forgetLastWrite() {
		this.lastConfirmedResult = null;
	}

	/**
	 * Is a calculated {@link Result} still waiting for its confirmation?.
	 *
	 * @return true if pending
	 */
	public synchronized boolean isPending() {
		return this.pendingResult != null;
	}

	/**
	 * Gets the last {@link Result} that was confirmed by the device.
	 *
	 * @return the {@link Result}; null if unknown
	 */
	public synchronized Result getLastConfirmedResult() {
		return this.lastConfirmedResult;
	}

	public Duration getWriteInterval() {
		return this.writeInterval;
	}

	public Duration getKeepAlive() {
		return this.keepAlive;
	}
}
