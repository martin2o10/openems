package io.openems.edge.controller.surplus.evse;

import static io.openems.common.test.TestUtils.createDummyClock;
import static io.openems.edge.common.type.Phase.SingleOrThreePhase.SINGLE_PHASE;
import static io.openems.edge.common.type.Phase.SingleOrThreePhase.THREE_PHASE;
import static java.time.temporal.ChronoUnit.SECONDS;
import static java.util.Arrays.stream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.openems.common.jscalendar.JSCalendar;
import io.openems.common.test.TimeLeapClock;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.common.type.Phase.SingleOrThreePhase;
import io.openems.edge.controller.evse.cluster.ControllerEvseCluster.SingleState;
import io.openems.edge.controller.evse.single.CombinedAbilities;
import io.openems.edge.controller.evse.single.EvseSingleState;
import io.openems.edge.controller.evse.single.Mode;
import io.openems.edge.controller.evse.single.PhaseSwitching;
import io.openems.edge.controller.evse.single.Types.History;
import io.openems.edge.controller.surplus.api.SurplusConsumer;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Params;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Status;
import io.openems.edge.controller.test.ControllerTest;
import io.openems.edge.evse.api.chargepoint.Profile.ChargePointAbilities;
import io.openems.edge.evse.api.common.ApplyPhaseSwitch.PhaseSwitchDirection;
import io.openems.edge.evse.api.common.ApplySetPoint;
import io.openems.edge.evse.api.electricvehicle.Profile.ElectricVehicleAbilities;

public class ControllerSurplusEvseImplTest {

	private static class Single {
		private Mode mode = Mode.SURPLUS;
		private Integer activePower = 0;
		private EvseSingleState state = EvseSingleState.CHARGING;
		private SingleOrThreePhase phase = THREE_PHASE;
		private PhaseSwitching phaseSwitching = PhaseSwitching.DISABLE;
		private boolean isReadyForCharging = true;
		private boolean isMilliAmpere = false;
		private final History history = new History();

		private Single mode(Mode mode) {
			this.mode = mode;
			return this;
		}

		private Single activePower(Integer activePower) {
			this.activePower = activePower;
			return this;
		}

		private Single state(EvseSingleState state) {
			this.state = state;
			return this;
		}

		private Single phase(SingleOrThreePhase phase, PhaseSwitching phaseSwitching) {
			this.phase = phase;
			this.phaseSwitching = phaseSwitching;
			return this;
		}

		private Single milliAmpere() {
			this.isMilliAmpere = true;
			return this;
		}

		private Single notReady() {
			this.isReadyForCharging = false;
			return this;
		}

		private Single fullyCharged() {
			for (var i = 0; i < 400; i++) {
				this.history.addEntry(Instant.ofEpochSecond(i), 0, 4140, 4140, true);
			}
			return this;
		}

		private SingleState build() {
			final var abilities = CombinedAbilities.createFrom(//
					ChargePointAbilities.create() //
							.setApplySetPoint(this.isMilliAmpere //
									? new ApplySetPoint.Ability.MilliAmpere(this.phase, 6000, 16000) //
									: new ApplySetPoint.Ability.Ampere(this.phase, 6, 16)) //
							.setPhaseSwitchManual(this.phase == THREE_PHASE //
									? PhaseSwitchDirection.TO_SINGLE_PHASE //
									: PhaseSwitchDirection.TO_THREE_PHASE) //
							.setIsEvConnected(this.isReadyForCharging) //
							.setIsReadyForCharging(this.isReadyForCharging) //
							.build(), //
					ElectricVehicleAbilities.create() //
							.setCanInterrupt(true) //
							.setSinglePhaseLimitInMilliAmpere(6000, 16000) //
							.setThreePhaseLimitInMilliAmpere(6000, 16000) //
							.build())
					.build();
			return new SingleState(//
					new io.openems.edge.controller.evse.single.Params("ctrlEvseSingle0", "evseChargePoint0", Mode.ZERO,
							this.activePower, 0, null, this.history, this.state, this.phaseSwitching, abilities,
							JSCalendar.Tasks.empty()),
					this.mode);
		}
	}

	private final TimeLeapClock clock = createDummyClock();
	private final DummyEvseCluster cluster = new DummyEvseCluster("ctrlEvseCluster0");
	private final ControllerSurplusEvseImpl sut = new ControllerSurplusEvseImpl();
	private ControllerTest test;

	@BeforeEach
	public void activate() throws Exception {
		this.test = new ControllerTest(this.sut) //
				.addReference("componentManager", new DummyComponentManager(this.clock)) //
				.addReference("cluster", this.cluster) //
				.activate(MyConfig.create() //
						.setId("surplusEvse0") //
						.setClusterId("ctrlEvseCluster0") //
						.build());
	}

	private void assertStatus(Status expected, Single... singles) {
		this.setSingles(singles);
		assertEquals(expected, this.sut.getParams().status());
	}

	private void setSingles(Single... singles) {
		this.cluster.withSingleStates(stream(singles) //
				.map(Single::build) //
				.toArray(SingleState[]::new));
	}

	private void run(int seconds, int power, Single single) throws Exception {
		this.setSingles(single);
		for (var i = 0; i < seconds; i++) {
			this.clock.leap(1, SECONDS);
			this.sut.applyPower(power);
			this.test.next(new TestCase());
		}
	}

	@Test
	public void testBudget() throws Exception {
		this.setSingles(new Single());
		this.sut.applyPower(5000);
		this.test.next(new TestCase() //
				.output(SurplusConsumer.ChannelId.ALLOWED_POWER, 5000) //
				.output(SurplusConsumer.ChannelId.USABLE_POWER, 11040) //
				.output(SurplusConsumer.ChannelId.CONSUMER_STATUS, Status.AVAILABLE));
		assertEquals(5000, this.cluster.takePowerBudget());

		this.sut.applyPower(0);
		this.test.next(new TestCase());
		assertEquals(0, this.cluster.takePowerBudget());

		// Fallback and missing power are not the same as zero -> Cluster stops
		this.sut.applyPower(5000);
		this.sut.applyFallback();
		this.test.next(new TestCase() //
				.output(SurplusConsumer.ChannelId.ALLOWED_POWER, 0));
		assertNull(this.cluster.takePowerBudget());
		this.test.next(new TestCase());
		assertNull(this.cluster.takePowerBudget());
	}

	@Test
	public void testParams() {
		this.setSingles(new Single().activePower(4100));
		assertEquals(new Params(Status.AVAILABLE, 4100, 4140, 11040, 690, null), this.sut.getParams());

		this.setSingles(new Single().phase(SINGLE_PHASE, PhaseSwitching.DISABLE));
		assertEquals(new Params(Status.AVAILABLE, 0, 1380, 3680, 230, null), this.sut.getParams());

		// Charge point may round down to full Ampere
		this.setSingles(new Single().milliAmpere());
		assertEquals(new Params(Status.AVAILABLE, 0, 4140, 11040, 690, null), this.sut.getParams());

		// Automatic phase switching: from one phase to three phases
		this.setSingles(new Single().phase(SINGLE_PHASE, PhaseSwitching.AUTOMATIC));
		assertEquals(new Params(Status.AVAILABLE, 0, 1380, 11040, 230, null), this.sut.getParams());

		// Two charge points
		this.setSingles(new Single().activePower(4100), new Single().activePower(5000));
		assertEquals(new Params(Status.AVAILABLE, 9100, 4140, 22080, 690, null), this.sut.getParams());
	}

	@Test
	public void testStatus() {
		this.assertStatus(Status.NOT_AVAILABLE);
		this.assertStatus(Status.AVAILABLE, new Single());
		this.assertStatus(Status.AVAILABLE, new Single().state(EvseSingleState.CHARGE_PAUSED));
		this.assertStatus(Status.NOT_AVAILABLE, new Single().notReady());
		this.assertStatus(Status.NOT_AVAILABLE, new Single().mode(Mode.ZERO));
		this.assertStatus(Status.EXTERNALLY_CONTROLLED, new Single().mode(Mode.FORCE));
		this.assertStatus(Status.EXTERNALLY_CONTROLLED, new Single().mode(Mode.MINIMUM));
		this.assertStatus(Status.SATISFIED, new Single().fullyCharged());
		this.assertStatus(Status.SATISFIED, new Single().state(EvseSingleState.FINISHED_EV_STOP));
		this.assertStatus(Status.SATISFIED,
				new Single().state(EvseSingleState.FINISHED_ENERGY_SESSION_LIMIT).notReady());

		this.cluster.withExternalPowerBudget(false);
		this.assertStatus(Status.EXTERNALLY_CONTROLLED, new Single());
	}

	@Test
	public void testForcedChargePointIsHouseLoad() {
		this.setSingles(new Single().activePower(5000), new Single().mode(Mode.FORCE).activePower(11000));
		assertEquals(new Params(Status.AVAILABLE, 5000, 4140, 11040, 690, null), this.sut.getParams());
	}

	@Test
	public void testReportsActualMaximumPower() throws Exception {
		this.run(61, 11040, new Single().activePower(7300));
		assertEquals(7990, this.sut.getParams().maxPower());

		// Never below minimum
		this.run(1, 11040, new Single().notReady());
		this.run(61, 11040, new Single().activePower(0));
		assertEquals(4140, this.sut.getParams().maxPower());
	}

	@Test
	public void testNoLimitWithAutomaticPhaseSwitching() throws Exception {
		this.run(120, 6000, new Single().phase(SINGLE_PHASE, PhaseSwitching.AUTOMATIC).activePower(3680));
		assertEquals(11040, this.sut.getParams().maxPower());
	}
}
