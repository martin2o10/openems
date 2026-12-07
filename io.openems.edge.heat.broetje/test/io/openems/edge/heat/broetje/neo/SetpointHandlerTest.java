package io.openems.edge.heat.broetje.neo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAction;

class SetpointHandlerTest {

	private static final Instant START = Instant.parse("2026-11-06T12:00:00Z");

	private static SetpointHandler createHandler() {
		return new SetpointHandler(800, 3500, Duration.ofSeconds(10), Duration.ofSeconds(20));
	}

	private static SetpointHandler createDefaultHandler() {
		return new SetpointHandler(800, 3500, Duration.ofSeconds(10), Duration.ofSeconds(8));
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
	void writesAreRateLimited() {
		var sut = createHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		sut.onWriteConfirmed(START);
		assertNull(sut.apply(START.plusSeconds(5), new HeatPumpAction.Power(3000, false)));
		assertNull(sut.apply(START.plusSeconds(9), HeatPumpAction.LOCK));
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
		sut.onWriteConfirmed(START.plusSeconds(30));
		assertFalse(sut.isPending());

		// no burst: the next write follows the full interval after the confirmation
		assertNull(sut.apply(START.plusSeconds(31), new HeatPumpAction.Power(3000, false)));
		assertNull(sut.apply(START.plusSeconds(39), new HeatPumpAction.Power(3000, false)));
		assertNotNull(sut.apply(START.plusSeconds(40), new HeatPumpAction.Power(3000, false)));
	}

	@Test
	void discardedWriteAllowsRecalculationAfterInterval() {
		var sut = createHandler();

		assertNotNull(sut.apply(START, HeatPumpAction.OWN_CONTROL));
		sut.onWriteConfirmed(START);
		assertNotNull(sut.apply(START.plusSeconds(10), new HeatPumpAction.Power(2000, false)));

		// the pending write is discarded (communication failure): a fresh
		// Result is calculated, still respecting the interval of the last
		// confirmed write
		sut.discardPending();
		assertFalse(sut.isPending());
		var ownControl = sut.apply(START.plusSeconds(11), HeatPumpAction.OWN_CONTROL);
		assertEquals(0, ownControl.powerSetpoint());
		assertNull(ownControl.gridOperatorReleaseValue());
	}

	@Test
	void writeIntervalHasLowerBound() {
		var sut = new SetpointHandler(800, 3500, Duration.ofSeconds(1), Duration.ofSeconds(8));

		assertEquals(SetpointHandler.MIN_WRITE_INTERVAL, sut.getWriteInterval());
	}

	@Test
	void keepAliveHasLowerBound() {
		var sut = new SetpointHandler(800, 3500, Duration.ofSeconds(5), Duration.ofSeconds(1));

		assertEquals(SetpointHandler.MIN_WRITE_INTERVAL, sut.getKeepAlive());
	}

	@Test
	void writeIntervalIsNotLimitedByKeepAlive() {
		var sut = new SetpointHandler(800, 3500, Duration.ofSeconds(10), Duration.ofSeconds(8));
		var power = new HeatPumpAction.Power(2000, false);

		assertEquals(Duration.ofSeconds(10), sut.getWriteInterval());
		assertNotNull(sut.apply(START, power));
		sut.onWriteConfirmed(START);

		// unchanged: keep-alive after 8 s
		assertNotNull(sut.apply(START.plusSeconds(8), power));
		sut.onWriteConfirmed(START.plusSeconds(8));

		// changed: only after the write interval of 10 s
		assertNull(sut.apply(START.plusSeconds(17), new HeatPumpAction.Power(3000, false)));
		assertEquals(3000, sut.apply(START.plusSeconds(18), new HeatPumpAction.Power(3000, false)).powerSetpoint());
	}

	@Test
	void unchangedResultIsWrittenOnlyAsKeepAlive() {
		var sut = createDefaultHandler();
		var power = new HeatPumpAction.Power(2000, false);

		assertNotNull(sut.apply(START, power));
		sut.onWriteConfirmed(START);

		// same action before the keep-alive interval: no write
		assertNull(sut.apply(START.plusSeconds(5), power));
		assertNull(sut.apply(START.plusSeconds(7), power));

		// keep-alive interval passed: the unchanged Result is written again
		assertEquals(2000, sut.apply(START.plusSeconds(8), power).powerSetpoint());
		sut.onWriteConfirmed(START.plusSeconds(8));
		assertNull(sut.apply(START.plusSeconds(13), power));
		assertNotNull(sut.apply(START.plusSeconds(16), power));
	}

	@Test
	void ownControlIsWrittenOnlyAsKeepAlive() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, HeatPumpAction.OWN_CONTROL));
		sut.onWriteConfirmed(START);
		assertNull(sut.apply(START.plusSeconds(5), null));
		assertNotNull(sut.apply(START.plusSeconds(8), null));
	}

	@Test
	void changedResultIsWrittenAfterWriteInterval() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, new HeatPumpAction.Power(2000, false)));
		sut.onWriteConfirmed(START);

		assertNull(sut.apply(START.plusSeconds(9), new HeatPumpAction.Power(3000, false)));
		assertEquals(3000, sut.apply(START.plusSeconds(10), new HeatPumpAction.Power(3000, false)).powerSetpoint());
		assertEquals(2000, sut.getLastConfirmedResult().powerSetpoint());
		sut.onWriteConfirmed(START.plusSeconds(10));
		assertEquals(3000, sut.getLastConfirmedResult().powerSetpoint());
	}

	@Test
	void pendingWriteTimesOut() {
		var sut = createDefaultHandler();
		var power = new HeatPumpAction.Power(2000, false);

		// the bridge neither confirms nor reports a failure
		assertNotNull(sut.apply(START, power));
		assertFalse(sut.discardTimedOutPending(START.plusSeconds(29)));
		assertNull(sut.apply(START.plusSeconds(29), power));
		assertTrue(sut.isPending());

		// after the pending timeout the write is discarded and calculated again
		assertTrue(sut.discardTimedOutPending(START.plus(SetpointHandler.PENDING_TIMEOUT)));
		assertFalse(sut.isPending());
		assertEquals(2000, sut.apply(START.plus(SetpointHandler.PENDING_TIMEOUT), power).powerSetpoint());
	}

	@Test
	void forgetLastWriteForcesNextWrite() {
		var sut = createDefaultHandler();

		assertNotNull(sut.apply(START, HeatPumpAction.OWN_CONTROL));
		sut.onWriteConfirmed(START);
		assertNull(sut.apply(START.plusSeconds(5), HeatPumpAction.OWN_CONTROL));

		sut.forgetLastWrite();
		assertNull(sut.getLastConfirmedResult());
		assertNotNull(sut.apply(START.plusSeconds(5), HeatPumpAction.OWN_CONTROL));
	}

	@Test
	void failedWriteForcesNextWrite() {
		var sut = createDefaultHandler();
		var power = new HeatPumpAction.Power(2000, false);

		assertNotNull(sut.apply(START, power));
		sut.onWriteConfirmed(START);

		// a write of the same value fails: the device state is unknown, so the next
		// Result is written without waiting for the keep-alive interval
		sut.forgetLastWrite();
		assertNotNull(sut.apply(START.plusSeconds(5), power));
		sut.discardPending();
		assertNotNull(sut.apply(START.plusSeconds(6), power));
	}
}
