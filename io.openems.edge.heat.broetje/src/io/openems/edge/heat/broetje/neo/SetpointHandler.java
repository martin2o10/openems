package io.openems.edge.heat.broetje.neo;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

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
 * Write timing ({@link #apply(Instant, HeatPumpAction)}): the registers form
 * two {@link Group}s, the power setpoint (125) and the grid operator release
 * (149/150). All writes of one Cycle form a slot; two slots are at least
 * {@link #MIN_WRITE_INTERVAL} apart, whichever registers they contain. A slot
 * contains every Group without a pending write.
 *
 * <ul>
 * <li>a changed or unknown grid operator release (lock or release) is written
 * in the next slot; it is not delayed by the write interval of the power
 * setpoint. Entering the lock resets the write interval of the power setpoint,
 * so the power setpoint is written in the next slot after the release;
 * <li>a changed power setpoint is written at the earliest after the write
 * interval since its last confirmed change outside a lock; until then a slot
 * repeats the confirmed power setpoint; an unknown power setpoint (after a
 * failed write or a communication loss) in the next slot;
 * <li>keep-alive: if no slot was written for the keep-alive interval, all
 * Groups are written again in one slot;
 * <li>a write that is neither confirmed nor reported as failed within the
 * pending timeout of its Group ({@link #PENDING_TIMEOUT},
 * {@link #RELEASE_PENDING_TIMEOUT}) is discarded and written again in the next
 * slot.
 * </ul>
 */
public class SetpointHandler {

	/** Register groups that are written and confirmed together. */
	public enum Group {
		/** Power setpoint, register 125. */
		POWER,
		/** Grid operator release, registers 149 and 150. */
		RELEASE;
	}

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

	/** Minimum interval between two slots required by the NEO-RKM. */
	public static final Duration MIN_WRITE_INTERVAL = Duration.ofSeconds(5);

	/**
	 * Time after which a write of the power setpoint that was neither confirmed nor
	 * reported as failed by the Modbus bridge is discarded. Covers several bridge
	 * Cycles including retries; afterwards it is written again.
	 */
	public static final Duration PENDING_TIMEOUT = Duration.ofSeconds(30);

	/**
	 * Pending timeout of the grid operator release. The Modbus bridge confirms or
	 * fails a write within about 1.5 s (Modbus/TCP timeout 500 ms, 2 retries), so a
	 * missing confirmation after 5 s means a lost write; it is repeated in the next
	 * slot and still well below the master timeout of the device (at least 10 s).
	 * If a write hangs even longer (e.g. while the connection is established), it
	 * may be sent twice; this is accepted, as the slot interval is kept and the
	 * repeated write is idempotent.
	 */
	public static final Duration RELEASE_PENDING_TIMEOUT = Duration.ofSeconds(5);

	private static final class GroupState {
		private Result confirmed = null;
		private Result pending = null;
		private Instant pendingSince = null;
	}

	private final int minPower;
	private final int maxPower;
	private final Duration writeInterval;
	private final Duration keepAlive;
	private final EnumMap<Group, GroupState> states = new EnumMap<>(Group.class);

	/** The last slot; anchor of the slot interval and of the keep-alive. */
	private Instant lastSlot = null;
	/**
	 * The last confirmed change of the power setpoint outside a lock; null after
	 * entering a lock.
	 */
	private Instant lastPowerWrite = null;

	/**
	 * Creates a {@link SetpointHandler}.
	 *
	 * @param minPower      the minimum electric power [W]
	 * @param maxPower      the maximum electric power [W]
	 * @param writeInterval the minimum interval for a changed power setpoint; at
	 *                      least {@link #MIN_WRITE_INTERVAL}
	 * @param keepAlive     the maximum interval between two slots (cyclic writing,
	 *                      see class documentation); at least
	 *                      {@link #MIN_WRITE_INTERVAL}
	 */
	public SetpointHandler(int minPower, int maxPower, Duration writeInterval, Duration keepAlive) {
		this.minPower = minPower;
		this.maxPower = maxPower;
		this.keepAlive = max(keepAlive, MIN_WRITE_INTERVAL);
		this.writeInterval = max(writeInterval, MIN_WRITE_INTERVAL);
		for (var group : Group.values()) {
			this.states.put(group, new GroupState());
		}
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
	 * Calculates the register values of the next slot, but only if a slot is due
	 * now (see class documentation).
	 *
	 * @param now    the current {@link Instant}
	 * @param action the {@link HeatPumpAction}; null is treated as
	 *               {@link HeatPumpAction.OwnControl}
	 * @return the {@link Result} with the registers of this slot (registers of
	 *         Groups with a pending write are null) or null if nothing should be
	 *         written now
	 */
	public synchronized Result apply(Instant now, HeatPumpAction action) {
		if (this.lastSlot != null && now.isBefore(this.lastSlot.plus(MIN_WRITE_INTERVAL))) {
			return null;
		}
		var target = this.calculate(action);
		var keepAliveDue = this.lastSlot == null || !now.isBefore(this.lastSlot.plus(this.keepAlive));

		var release = this.states.get(Group.RELEASE);
		var releaseTarget = new Result(null, target.gridOperatorReleaseValue(), target.gridOperatorReleaseActivate());
		var releaseDue = release.pending == null && !matchesRelease(releaseTarget, release.confirmed);
		var lockEntry = releaseDue && releaseTarget.isLocked();

		var power = this.states.get(Group.POWER);
		var powerTarget = new Result(target.powerSetpoint(), null, null);
		var powerWrite = powerTarget;
		var powerDue = false;
		if (power.pending == null) {
			if (power.confirmed == null) {
				powerDue = true;
			} else if (!powerTarget.equals(power.confirmed)) {
				powerDue = lockEntry || this.lastPowerWrite == null
						|| !now.isBefore(this.lastPowerWrite.plus(this.writeInterval));
				if (!powerDue) {
					// throttled: a slot repeats the confirmed power setpoint
					powerWrite = power.confirmed;
				}
			}
		}
		var writePower = power.pending == null;
		var writeRelease = release.pending == null;
		if (!writePower && !writeRelease || !keepAliveDue && !releaseDue && !powerDue) {
			return null;
		}

		if (lockEntry) {
			this.lastPowerWrite = null;
		}
		this.lastSlot = now;
		if (writePower) {
			power.pending = powerWrite;
			power.pendingSince = now;
		}
		if (writeRelease) {
			release.pending = releaseTarget;
			release.pendingSince = now;
		}
		return new Result(//
				writePower ? powerWrite.powerSetpoint() : null, //
				writeRelease ? releaseTarget.gridOperatorReleaseValue() : null, //
				writeRelease ? releaseTarget.gridOperatorReleaseActivate() : null);
	}

	/**
	 * Discards pending writes that were neither confirmed nor reported as failed
	 * within the pending timeout of their {@link Group}.
	 *
	 * @param now the current {@link Instant}
	 * @return the {@link Group}s whose pending write was discarded
	 */
	public synchronized Set<Group> discardTimedOutPending(Instant now) {
		var discarded = EnumSet.noneOf(Group.class);
		for (var group : Group.values()) {
			var state = this.states.get(group);
			var timeout = group == Group.RELEASE ? RELEASE_PENDING_TIMEOUT : PENDING_TIMEOUT;
			if (state.pending != null && !now.isBefore(state.pendingSince.plus(timeout))) {
				this.discardPending(group);
				discarded.add(group);
			}
		}
		return discarded;
	}

	/**
	 * A write of the {@link Group} was confirmed by the device. Ignored if no write
	 * of the Group is pending.
	 *
	 * @param group the {@link Group}
	 * @param now   the current {@link Instant}
	 */
	public synchronized void onWriteConfirmed(Group group, Instant now) {
		var state = this.states.get(group);
		if (state.pending == null) {
			return;
		}
		final var previous = state.confirmed;
		if (group == Group.RELEASE && state.pending.gridOperatorReleaseValue() == null) {
			// register 149 was not written: keep its last known value
			var value = state.confirmed == null ? null : state.confirmed.gridOperatorReleaseValue();
			state.confirmed = new Result(null, value, state.pending.gridOperatorReleaseActivate());
		} else {
			state.confirmed = state.pending;
		}
		state.pending = null;
		state.pendingSince = null;
		// intervals are anchored to confirmed writes, so a delayed write never
		// leads to a burst
		this.lastSlot = this.lastSlot == null || this.lastSlot.isBefore(now) ? now : this.lastSlot;
		if (group == Group.POWER && !this.isLocked() && !state.confirmed.equals(previous)) {
			// a keep-alive of an unchanged value does not restart the write interval
			this.lastPowerWrite = now;
		}
	}

	/**
	 * The pending write of the {@link Group} failed or was discarded; the device
	 * state of the Group is unknown, so it is written again in the next slot.
	 *
	 * @param group the {@link Group}
	 */
	public synchronized void discardPending(Group group) {
		var state = this.states.get(group);
		state.pending = null;
		state.pendingSince = null;
		state.confirmed = null;
	}

	/**
	 * Forgets the confirmed values of all {@link Group}s, so they are written in
	 * the next slot even if unchanged (e.g. after a communication failure, when the
	 * device state is unknown).
	 */
	public synchronized void forgetLastWrite() {
		for (var state : this.states.values()) {
			state.confirmed = null;
		}
	}

	/**
	 * Is a write of any {@link Group} still waiting for its confirmation?.
	 *
	 * @return true if pending
	 */
	public synchronized boolean isPending() {
		return this.states.values().stream().anyMatch(s -> s.pending != null);
	}

	public Duration getWriteInterval() {
		return this.writeInterval;
	}

	public Duration getKeepAlive() {
		return this.keepAlive;
	}

	private boolean isLocked() {
		var release = this.states.get(Group.RELEASE);
		var value = release.pending != null ? release.pending : release.confirmed;
		return value != null && value.isLocked();
	}

	// register 149 = null means "any value"
	private static boolean matchesRelease(Result target, Result confirmed) {
		return confirmed != null //
				&& Objects.equals(target.gridOperatorReleaseActivate(), confirmed.gridOperatorReleaseActivate()) //
				&& (target.gridOperatorReleaseValue() == null
						|| target.gridOperatorReleaseValue().equals(confirmed.gridOperatorReleaseValue()));
	}

	private static Duration max(Duration a, Duration b) {
		return a.compareTo(b) < 0 ? b : a;
	}
}
