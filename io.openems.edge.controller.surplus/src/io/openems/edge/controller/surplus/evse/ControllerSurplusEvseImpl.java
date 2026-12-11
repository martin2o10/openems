package io.openems.edge.controller.surplus.evse;

import static io.openems.edge.common.channel.ChannelUtils.setValue;
import static io.openems.edge.evse.api.common.ApplySetPoint.convertAmpereToWatt;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;

import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.common.component.AbstractOpenemsComponent;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.controller.api.Controller;
import io.openems.edge.controller.evse.cluster.ControllerEvseCluster;
import io.openems.edge.controller.evse.cluster.ControllerEvseCluster.SingleState;
import io.openems.edge.controller.evse.single.EvseSingleState;
import io.openems.edge.controller.evse.single.Mode;
import io.openems.edge.controller.surplus.api.SurplusConsumer;
import io.openems.edge.controller.surplus.common.UsablePower;
import io.openems.edge.evse.api.common.ApplySetPoint;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Controller.Surplus.Evse", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
@GenerateTargetsFromReferences("cluster")
public class ControllerSurplusEvseImpl extends AbstractOpenemsComponent
		implements ControllerSurplusEvse, SurplusConsumer, Controller, OpenemsComponent {

	/** Minimum accepted difference between allowed and measured power in [W]. */
	private static final int MIN_POWER_TOLERANCE = 200;

	private final UsablePower usablePower = new UsablePower();

	@Reference
	private ComponentManager componentManager;

	@Reference(target = "(&(id=${config.cluster_id})(enabled=true))")
	private ControllerEvseCluster cluster;

	/** Allowed power of this Cycle; null if charging has to stop. */
	private Integer allowedPower = null;

	public ControllerSurplusEvseImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				Controller.ChannelId.values(), //
				SurplusConsumer.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) {
		super.activate(context, config.id(), config.alias(), config.enabled());
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	public synchronized Params getParams() {
		final var singles = this.cluster.getSingleStates();
		final var status = this.getStatus(singles);
		if (status != Status.AVAILABLE) {
			this.usablePower.reset();
			return new Params(status, getActivePower(singles), 0, 0, 0, null);
		}

		final var abilities = getAvailableAbilities(singles);
		final var minPower = abilities.stream() //
				.mapToInt(ApplySetPoint.Ability.Watt::min) //
				.min().orElse(0);
		final var maxPower = abilities.stream() //
				.mapToInt(ApplySetPoint.Ability.Watt::max) //
				.sum();
		return new Params(status, getActivePower(singles), minPower,
				// Never below the minimum, because a car needs some time to start
				Math.max(minPower, this.usablePower.get(maxPower)), getStep(singles), null);
	}

	@Override
	public synchronized void applyPower(int power) {
		this.allowedPower = power;
	}

	@Override
	public synchronized void applyFallback() {
		this.allowedPower = null;
	}

	@Override
	public synchronized void run() {
		final var power = this.allowedPower;
		this.allowedPower = null;
		if (power != null) {
			this.cluster.setPowerBudget(power);
		} // else: the Cluster stops charging without a budget

		final var params = this.getParams();
		this.updateUsablePower(power == null ? 0 : power, params);

		setValue(this, SurplusConsumer.ChannelId.CONSUMER_STATUS, params.status());
		setValue(this, SurplusConsumer.ChannelId.ALLOWED_POWER, power == null ? 0 : power);
		setValue(this, SurplusConsumer.ChannelId.USABLE_POWER, params.maxPower());
	}

	private void updateUsablePower(int power, Params params) {
		final var isPhaseSwitchPossible = this.cluster.getSingleStates().stream() //
				.filter(s -> getStatus(s) == Status.AVAILABLE) //
				.map(SingleState::params) //
				.anyMatch(p -> p.createApplySetPointForAllPhases().max() > p.combinedAbilities().applySetPoint().max());
		if (isPhaseSwitchPossible) {
			// The switch to three phases requires more power than can be used currently
			this.usablePower.reset();
			return;
		}
		this.usablePower.update(Instant.now(this.componentManager.getClock()), power, params.activePower(),
				Math.max(MIN_POWER_TOLERANCE, params.step()));
	}

	private Status getStatus(List<SingleState> singles) {
		if (!this.cluster.isExternalPowerBudget()) {
			return Status.EXTERNALLY_CONTROLLED; // Cluster uses its own calculation
		}
		final var statuses = singles.stream() //
				.map(ControllerSurplusEvseImpl::getStatus) //
				.toList();
		for (var status : List.of(Status.AVAILABLE, Status.EXTERNALLY_CONTROLLED, Status.SATISFIED)) {
			if (statuses.contains(status)) {
				return status;
			}
		}
		return Status.NOT_AVAILABLE;
	}

	private static Status getStatus(SingleState single) {
		final var params = single.params();
		if (single.mode() == Mode.FORCE || single.mode() == Mode.MINIMUM) {
			return Status.EXTERNALLY_CONTROLLED;
		}
		if (params.state() == EvseSingleState.FINISHED_ENERGY_SESSION_LIMIT) {
			return Status.SATISFIED;
		}
		if (single.mode() == Mode.ZERO || !params.combinedAbilities().isReadyForCharging()) {
			return Status.NOT_AVAILABLE;
		}
		if (params.state() == EvseSingleState.FINISHED_EV_STOP || params.history().getAppearsToBeFullyCharged()) {
			return Status.SATISFIED;
		}
		return Status.AVAILABLE;
	}

	private static List<ApplySetPoint.Ability.Watt> getAvailableAbilities(List<SingleState> singles) {
		return singles.stream() //
				.filter(s -> getStatus(s) == Status.AVAILABLE) //
				.map(s -> s.params().createApplySetPointForAllPhases()) //
				.toList();
	}

	/**
	 * Gets the measured power of all charge points that use the budget. Others are
	 * house load.
	 *
	 * @param singles the {@link SingleState}s
	 * @return the power in [W]; null if unknown
	 */
	private static Integer getActivePower(List<SingleState> singles) {
		final var powers = singles.stream() //
				.filter(s -> getStatus(s) != Status.EXTERNALLY_CONTROLLED) //
				.map(s -> s.params().activePower()) //
				.filter(Objects::nonNull) //
				.toList();
		return powers.isEmpty() //
				? null //
				: powers.stream().mapToInt(Integer::intValue).sum();
	}

	/**
	 * Gets the step width.
	 *
	 * <p>
	 * At least one Ampere, because charge points that accept a set-point in
	 * Milliampere may still round down to full Ampere.
	 *
	 * @param singles the {@link SingleState}s
	 * @return the step width in [W]; 0 if the charge points differ
	 */
	private static int getStep(List<SingleState> singles) {
		final var steps = singles.stream() //
				.filter(s -> getStatus(s) == Status.AVAILABLE) //
				.map(s -> s.params().combinedAbilities().applySetPoint()) //
				.mapToInt(a -> Math.max(a.step(), convertAmpereToWatt(a.phase(), 1))) //
				.distinct() //
				.toArray();
		return steps.length == 1 //
				? steps[0] //
				: 0; // the Cluster rounds down for each charge point
	}

	@Override
	public String debugLog() {
		return this.channel(SurplusConsumer.ChannelId.CONSUMER_STATUS).value().asOptionString() //
				+ "|Allowed:" + this.channel(SurplusConsumer.ChannelId.ALLOWED_POWER).value().asString();
	}
}
