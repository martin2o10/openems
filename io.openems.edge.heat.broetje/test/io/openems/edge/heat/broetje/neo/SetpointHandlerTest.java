package io.openems.edge.heat.broetje.neo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heat.broetje.neo.SetpointHandler.Group;

class SetpointHandlerTest {

	private static final Instant START = Instant.parse("2026-11-06T12:00:00Z");

	private static SetpointHandler createHandler() {
		return new SetpointHandler(800, 3500, Duration.ofSeconds(10), Duration.ofSeconds(20));
	}

	@Test
	void powerIsWrittenToRegister125() {
		var result = createHandler().calculate(new HeatPumpAction.Power(2000, false));

		assertEquals(2000, result.powerSetpoint());
		// a Power action explicitly releases a previous lock: 149 = 1, 150 = 0
		assertEquals(1, result.gridOperatorReleaseValue());
		assertEquals(0, result.gridOperatorReleaseActivate());
		assertFalse(result.isLocked());
	}

	@Test
	void powerAfterLockReleasesTheLock() {
		var sut = createHandler();

		var lock = sut.calculate(HeatPumpAction.LOCK);
		assertTrue(lock.isLocked());

		var power = sut.calculate(new HeatPumpAction.Power(2000, false));
		assertEquals(2000, power.powerSetpoint());
		assertEquals(1, power.gridOperatorReleaseValue());
		assertEquals(0, power.gridOperatorReleaseActivate());
		assertFalse(power.isLocked());
	}

	@Test
	void powerIsClampedToMaxPower() {
		assertEquals(3500, createHandler().calculate(new HeatPumpAction.Power(9000, false)).powerSetpoint());
	}

	@Test
	void powerBelowMinPowerIsZero() {
		assertEquals(0, createHandler().calculate(new HeatPumpAction.Power(500, false)).powerSetpoint());
		assertEquals(0, createHandler().calculate(new HeatPumpAction.Power(-1000, false)).powerSetpoint());
	}

	@Test
	void forceHasNoRegisterEquivalent() {
		// 'force' is request semantics only (no register equivalent on the
		// Broetje), so both variants map to the same registers
		var forced = createHandler().calculate(new HeatPumpAction.Power(2000, true));
		var normal = createHandler().calculate(new HeatPumpAction.Power(2000, false));

		assertEquals(normal.powerSetpoint(), forced.powerSetpoint());
		assertEquals(normal.gridOperatorReleaseValue(), forced.gridOperatorReleaseValue());
		assertEquals(normal.gridOperatorReleaseActivate(), forced.gridOperatorReleaseActivate());
	}

	@Test
	void lockWritesRegisters149And150() {
		var result = createHandler().calculate(HeatPumpAction.LOCK);

		assertEquals(0, result.powerSetpoint());
		assertEquals(0, result.gridOperatorReleaseValue());
		assertEquals(1, result.gridOperatorReleaseActivate());
		assertTrue(result.isLocked());
	}

	@Test
	void ownControlDeactivatesExternalRequest() {
		var result = createHandler().calculate(HeatPumpAction.OWN_CONTROL);

		assertEquals(0, result.powerSetpoint());
		assertNull(result.gridOperatorReleaseValue());
		assertEquals(0, result.gridOperatorReleaseActivate());
		assertFalse(result.isLocked());
		assertTrue(result.isOwnControl());
	}

	@Test
	void powerAndLockAreNotOwnControl() {
		assertFalse(createHandler().calculate(new HeatPumpAction.Power(2000, false)).isOwnControl());
		assertFalse(createHandler().calculate(HeatPumpAction.LOCK).isOwnControl());
		// a power below the minimum is written as 0 and hands control back
		assertTrue(createHandler().calculate(new HeatPumpAction.Power(500, false)).isOwnControl());
	}

	@Test
	void nullActionFallsBackToOwnControl() {
		var result = createHandler().calculate(null);

		assertEquals(0, result.powerSetpoint());
		assertEquals(0, result.gridOperatorReleaseActivate());
		assertFalse(result.isLocked());
	}

	@Test
	void ownControlAfterPowerResetsRegister125() {
		var sut = createHandler();

		var power = sut.calculate(new HeatPumpAction.Power(2000, false));
		assertEquals(2000, power.powerSetpoint());

		var ownControl = sut.calculate(HeatPumpAction.OWN_CONTROL);
		assertEquals(0, ownControl.powerSetpoint());
		assertEquals(0, ownControl.gridOperatorReleaseActivate());
		assertFalse(ownControl.isLocked());
	}

	@Test
	void lockAfterPowerResetsRegister125() {
		var sut = createHandler();

		var power = sut.calculate(new HeatPumpAction.Power(2000, false));
		assertEquals(2000, power.powerSetpoint());

		var lock = sut.calculate(HeatPumpAction.LOCK);
		assertEquals(0, lock.powerSetpoint());
		assertEquals(0, lock.gridOperatorReleaseValue());
		assertEquals(1, lock.gridOperatorReleaseActivate());
		assertTrue(lock.isLocked());
	}

	@Test
	void slotsAreAtLeastMinWriteIntervalApart() {
		var sut = createHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		confirm(sut, START);
		assertNull(sut.apply(START.plusMillis(4999), HeatPumpAction.LOCK));
		assertTrue(sut.apply(START.plusSeconds(5), HeatPumpAction.LOCK).isLocked());
	}

	@Test
	void changedPowerIsWrittenAfterWriteInterval() {
		var sut = createHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		confirm(sut, START);
		assertNull(sut.apply(START.plusSeconds(5), new HeatPumpAction.Power(3000, false)));
		assertNull(sut.apply(START.plusSeconds(9), new HeatPumpAction.Power(3000, false)));
		assertEquals(3000, sut.apply(START.plusSeconds(10), new HeatPumpAction.Power(3000, false)).powerSetpoint());
	}

	@Test
	void writeIntervalIsAnchoredToConfirmedWrite() {
		var sut = createHandler();

		// calculated at 0 s, but the device confirms the write only at 30 s
		// (e.g. after a communication failure): nothing is recalculated meanwhile
		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		assertTrue(sut.isPending());
		assertNull(sut.apply(START.plusSeconds(10), new HeatPumpAction.Power(3000, false)));
		assertNull(sut.apply(START.plusSeconds(20), new HeatPumpAction.Power(3000, false)));
		confirm(sut, START.plusSeconds(30));
		assertFalse(sut.isPending());

		// no burst: the next write follows the full interval after the confirmation
		assertNull(sut.apply(START.plusSeconds(35), new HeatPumpAction.Power(3000, false)));
		assertNull(sut.apply(START.plusSeconds(39), new HeatPumpAction.Power(3000, false)));
		assertNotNull(sut.apply(START.plusSeconds(40), new HeatPumpAction.Power(3000, false)));
	}

	@Test
	void throttledPowerIsRepeatedAsKeepAlive() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		confirm(sut, START);

		// changed within the write interval: the keep-alive repeats the confirmed
		// value
		assertNull(sut.apply(START.plusSeconds(7), new HeatPumpAction.Power(3000, false)));
		assertEquals(2000, sut.apply(START.plusSeconds(8), new HeatPumpAction.Power(3000, false)).powerSetpoint());
		confirm(sut, START.plusSeconds(8));

		// the keep-alive does not restart the write interval; the next slot follows
		// 5 s after the keep-alive
		assertNull(sut.apply(START.plusSeconds(12), new HeatPumpAction.Power(3000, false)));
		assertEquals(3000, sut.apply(START.plusSeconds(13), new HeatPumpAction.Power(3000, false)).powerSetpoint());
	}

	@Test
	void writeIntervalHasLowerBound() {
		var sut = new SetpointHandler(800, 3500, Duration.ofSeconds(1), Duration.ofSeconds(8));

		assertEquals(SetpointHandler.MIN_WRITE_INTERVAL, sut.getWriteInterval());
	}

	@Test
	void keepAliveHasLowerBound() {
		var sut = new SetpointHandler(800, 3500, Duration.ofSeconds(10), Duration.ofSeconds(1));

		assertNotNull(sut.apply(START, HeatPumpAction.OWN_CONTROL));
		confirm(sut, START);
		assertNull(sut.apply(START.plusSeconds(4), HeatPumpAction.OWN_CONTROL));
		assertNotNull(sut.apply(START.plusSeconds(5), HeatPumpAction.OWN_CONTROL));
	}

	@Test
	void writeIntervalIsNotLimitedByKeepAlive() {
		var sut = new SetpointHandler(800, 3500, Duration.ofSeconds(10), Duration.ofSeconds(8));

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		confirm(sut, START);

		// the keep-alive after 8 s still repeats the old value
		assertEquals(2000, sut.apply(START.plusSeconds(8), new HeatPumpAction.Power(3000, false)).powerSetpoint());
	}

	@Test
	void unchangedResultIsWrittenOnlyAsKeepAlive() {
		var sut = createDefaultHandler();
		var power = new HeatPumpAction.Power(2000, false);

		assertNotNull(sut.apply(START, power));
		confirm(sut, START);

		// same action before the keep-alive interval: no write
		assertNull(sut.apply(START.plusSeconds(5), power));
		assertNull(sut.apply(START.plusSeconds(7), power));

		// keep-alive interval passed: the unchanged Result is written again
		var keepAlive = sut.apply(START.plusSeconds(8), power);
		assertEquals(new SetpointHandler.Result(2000, 1, 0), keepAlive);
		confirm(sut, START.plusSeconds(8));
		assertNull(sut.apply(START.plusSeconds(13), power));
		assertNotNull(sut.apply(START.plusSeconds(16), power));
	}

	@Test
	void ownControlIsWrittenOnlyAsKeepAlive() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, HeatPumpAction.OWN_CONTROL));
		confirm(sut, START);
		assertNull(sut.apply(START.plusSeconds(5), null));
		assertEquals(new SetpointHandler.Result(0, null, 0), sut.apply(START.plusSeconds(8), null));
	}

	@Test
	void idleSlotsAreExactlyKeepAliveApart() {
		for (var action : new HeatPumpAction[] { new HeatPumpAction.Power(2000, false), HeatPumpAction.OWN_CONTROL,
				HeatPumpAction.LOCK }) {
			var sut = createDefaultHandler();
			var slots = new ArrayList<Long>();
			for (var second = 0; second <= 40; second++) {
				var now = START.plusSeconds(second);
				var result = sut.apply(now, action);
				if (result != null) {
					// every slot contains all Groups
					assertNotNull(result.powerSetpoint());
					assertNotNull(result.gridOperatorReleaseActivate());
					slots.add((long) second);
					confirm(sut, now);
				}
			}
			assertEquals(List.of(0L, 8L, 16L, 24L, 32L, 40L), slots, action.toString());
		}
	}

	@Test
	void lockIsWrittenInNextSlotDespiteWriteInterval() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		confirm(sut, START);

		assertNull(sut.apply(START.plusSeconds(4), HeatPumpAction.LOCK));
		assertEquals(new SetpointHandler.Result(0, 0, 1), sut.apply(START.plusSeconds(5), HeatPumpAction.LOCK));
	}

	@Test
	void lockIsRetriedInNextSlotAfterFailedWrite() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, HeatPumpAction.LOCK));
		sut.onWriteConfirmed(Group.POWER, START);
		sut.discardPending(Group.RELEASE);

		assertNull(sut.apply(START.plusSeconds(4), HeatPumpAction.LOCK));
		assertEquals(new SetpointHandler.Result(0, 0, 1), sut.apply(START.plusSeconds(5), HeatPumpAction.LOCK));
	}

	@Test
	void lockIsRetriedAfterReleasePendingTimeout() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, HeatPumpAction.LOCK));
		sut.onWriteConfirmed(Group.POWER, START);

		// the bridge neither confirms nor reports a failure
		assertEquals(Set.of(), sut.discardTimedOutPending(START.plusSeconds(4)));
		assertNull(sut.apply(START.plusSeconds(4), HeatPumpAction.LOCK));
		var timeout = START.plus(SetpointHandler.RELEASE_PENDING_TIMEOUT);
		assertEquals(Set.of(Group.RELEASE), sut.discardTimedOutPending(timeout));
		assertTrue(sut.apply(timeout, HeatPumpAction.LOCK).isLocked());
	}

	@Test
	void lockEntryResetsWriteIntervalOfPower() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		confirm(sut, START);
		assertNotNull(sut.apply(START.plusSeconds(5), HeatPumpAction.LOCK));
		confirm(sut, START.plusSeconds(5));

		// release in the next slot: the power setpoint follows without waiting for
		// the write interval
		assertEquals(new SetpointHandler.Result(2500, 1, 0),
				sut.apply(START.plusSeconds(10), new HeatPumpAction.Power(2500, false)));
	}

	@Test
	void powerPendingTimesOut() {
		var sut = createDefaultHandler();
		var power = new HeatPumpAction.Power(2000, false);

		// the bridge neither confirms nor reports a failure for register 125
		assertNotNull(sut.apply(START, power));
		sut.onWriteConfirmed(Group.RELEASE, START);

		// keep-alive slots contain only the release while 125 is pending
		assertEquals(new SetpointHandler.Result(null, 1, 0), sut.apply(START.plusSeconds(8), power));
		sut.onWriteConfirmed(Group.RELEASE, START.plusSeconds(8));
		assertEquals(Set.of(), sut.discardTimedOutPending(START.plusSeconds(29)));

		// after the pending timeout the write is discarded and calculated again
		var timeout = START.plus(SetpointHandler.PENDING_TIMEOUT);
		assertEquals(Set.of(Group.POWER), sut.discardTimedOutPending(timeout));
		assertFalse(sut.isPending());
		assertEquals(2000, sut.apply(timeout, power).powerSetpoint());
	}

	@Test
	void ownControlAfterPowerWritesOnlyRegister150() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		confirm(sut, START);

		// register 149 is "any value" for OwnControl: the release is unchanged
		assertNull(sut.apply(START.plusSeconds(5), HeatPumpAction.OWN_CONTROL));
		assertEquals(new SetpointHandler.Result(0, null, 0),
				sut.apply(START.plusSeconds(10), HeatPumpAction.OWN_CONTROL));
	}

	@Test
	void forgetLastWriteForcesNextWrite() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, HeatPumpAction.OWN_CONTROL));
		confirm(sut, START);
		assertNull(sut.apply(START.plusSeconds(5), HeatPumpAction.OWN_CONTROL));

		sut.forgetLastWrite();
		assertNotNull(sut.apply(START.plusSeconds(5), HeatPumpAction.OWN_CONTROL));
	}

	@Test
	void failedWriteForcesNextWrite() {
		var sut = createDefaultHandler();
		var power = new HeatPumpAction.Power(2000, false);

		assertNotNull(sut.apply(START, power));
		confirm(sut, START);

		// a keep-alive write of register 125 fails: the device state is unknown, so
		// it is written again in the next slot
		assertNotNull(sut.apply(START.plusSeconds(8), power));
		sut.onWriteConfirmed(Group.RELEASE, START.plusSeconds(8));
		sut.discardPending(Group.POWER);
		assertNull(sut.apply(START.plusSeconds(12), power));
		assertEquals(2000, sut.apply(START.plusSeconds(13), power).powerSetpoint());
	}

	@Test
	void confirmationWithoutPendingWriteIsIgnored() {
		var sut = createDefaultHandler();

		sut.onWriteConfirmed(Group.POWER, START);
		sut.onWriteConfirmed(Group.RELEASE, START);
		assertNotNull(sut.apply(START, HeatPumpAction.OWN_CONTROL));
	}

	private static void confirm(SetpointHandler sut, Instant now) {
		for (var group : Group.values()) {
			sut.onWriteConfirmed(group, now);
		}
	}

	private static SetpointHandler createDefaultHandler() {
		return new SetpointHandler(800, 3500, Duration.ofSeconds(10), Duration.ofSeconds(8));
	}
}
