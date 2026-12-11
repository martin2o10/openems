package io.openems.edge.controller.evse.cluster;

import static io.openems.edge.common.channel.ChannelUtils.setValue;
import static io.openems.edge.common.event.EdgeEventConstants.TOPIC_CYCLE_BEFORE_PROCESS_IMAGE;
import static io.openems.edge.controller.evse.cluster.EnergyScheduler.buildEnergyScheduleHandler;
import static io.openems.edge.energy.api.handler.RescheduleMode.OPTIMIZE_CURRENT_PERIOD;
import static org.osgi.service.component.annotations.ReferenceCardinality.MULTIPLE;
import static org.osgi.service.component.annotations.ReferencePolicy.DYNAMIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;
import org.osgi.service.event.propertytypes.EventTopics;
import org.osgi.service.metatype.annotations.Designate;

import com.google.common.collect.ImmutableMap;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.common.component.AbstractOpenemsComponent;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.jsonapi.ComponentJsonApi;
import io.openems.edge.common.jsonapi.JsonApiBuilder;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.controller.api.Controller;
import io.openems.edge.controller.evse.cluster.EnergyScheduler.ClusterScheduleContext;
import io.openems.edge.controller.evse.cluster.EnergyScheduler.OptimizationContext;
import io.openems.edge.controller.evse.cluster.jsonrpc.GetSchedule;
import io.openems.edge.controller.evse.cluster.powerdistribute.EvsePowerDistributionManager;
import io.openems.edge.controller.evse.cluster.powerdistribute.ramp.LimitIncreaseByPercentageRamp;
import io.openems.edge.controller.evse.cluster.powerdistribute.ramp.PowerDistributionRamp;
import io.openems.edge.controller.evse.single.ControllerEvseSingle;
import io.openems.edge.controller.evse.single.Mode;
import io.openems.edge.controller.evse.single.Params;
import io.openems.edge.energy.api.EnergySchedulable;
import io.openems.edge.energy.api.handler.DifferentModes.Modes.JointModes.JointMode;
import io.openems.edge.energy.api.handler.DifferentModes.Period;
import io.openems.edge.energy.api.handler.EnergyScheduleHandler;
import io.openems.edge.energy.api.handler.EshWithDifferentModes;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Evse.Controller.Cluster", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
@EventTopics({ //
		TOPIC_CYCLE_BEFORE_PROCESS_IMAGE //
})
@GenerateTargetsFromReferences("ctrls")
public class ControllerEvseClusterImpl extends AbstractOpenemsComponent
		implements OpenemsComponent, ControllerEvseCluster, Controller, ComponentJsonApi, EnergySchedulable, EventHandler {

	@Reference
	private ComponentManager componentManager;

	@Reference
	private Sum sum;

	private Config config;
	private EshWithDifferentModes<JointMode<Mode>, OptimizationContext, ClusterScheduleContext> energyScheduleHandler;
	private PowerDistributionRamp powerDistributionRamp;

	/** Power budget of the current Cycle in [W]; null if there is none. */
	private volatile Integer powerBudget = null;

	// TODO sort by configuration
	private List<ControllerEvseSingle> ctrls = new CopyOnWriteArrayList<ControllerEvseSingle>();

	@Reference(name = "ctrls", cardinality = MULTIPLE, policy = DYNAMIC, policyOption = GREEDY, //
			target = "(&(id=${config.ctrl_ids})(enabled=true))")
	private void bindController(ControllerEvseSingle ctrl) {
		this.ctrls.add(ctrl);
		Optional.ofNullable(this.energyScheduleHandler).ifPresent(
				esh -> esh.triggerReschedule("ControllerEvseClusterImpl::bindController()", OPTIMIZE_CURRENT_PERIOD));
	}

	@SuppressWarnings("unused")
	private void unbindController(ControllerEvseSingle ctrl) {
		this.ctrls.remove(ctrl);
		Optional.ofNullable(this.energyScheduleHandler).ifPresent(
				esh -> esh.triggerReschedule("ControllerEvseClusterImpl::unbindController()", OPTIMIZE_CURRENT_PERIOD));
	}

	@SuppressWarnings("unused")
	private void updatedController(ControllerEvseSingle ctrl) {
		this.energyScheduleHandler.triggerReschedule("ControllerEvseClusterImpl::modifiedController()",
				OPTIMIZE_CURRENT_PERIOD);
	}

	public ControllerEvseClusterImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				ControllerEvseCluster.ChannelId.values(), //
				Controller.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) throws OpenemsNamedException {
		super.activate(context, config.id(), config.alias(), config.enabled());
		this.config = config;
		this.powerDistributionRamp = new LimitIncreaseByPercentageRamp(
				EvsePowerDistributionManager.MAX_PERCENTAGE_CHANGE_PER_SECOND, this.componentManager.getClock());

		this.energyScheduleHandler = buildEnergyScheduleHandler(this, //
				() -> ControllerEvseClusterImpl.this.componentManager.getClock(), //
				() -> new EnergyScheduler.ClusterEshConfig(//
						this.config.distributionStrategy(), //
						this.config.enabled() //
								? this.ctrls.stream() //
										.collect(ImmutableMap.toImmutableMap(//
												OpenemsComponent::id, //
												ControllerEvseSingle::getParams))
								: ImmutableMap.of()));
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	public void handleEvent(Event event) {
		switch (event.getTopic()) {
		case TOPIC_CYCLE_BEFORE_PROCESS_IMAGE //
			-> this.powerBudget = null; // valid for one Cycle only
		}
	}

	@Override
	public boolean isExternalPowerBudget() {
		return this.config.externalPowerBudget();
	}

	@Override
	public void setPowerBudget(int power) {
		if (this.config.externalPowerBudget()) {
			this.powerBudget = power;
		}
	}

	@Override
	public List<SingleState> getSingleStates() {
		final var params = this.getParams();
		final var distributionManager = this.createDistributionManager(params, null);
		return params.stream() //
				.map(p -> new SingleState(p, distributionManager.calculateMode(p))) //
				.toList();
	}

	@Override
	public void run() {
		final var powerBudget = this.powerBudget;
		setValue(this, ControllerEvseCluster.ChannelId.POWER_BUDGET, powerBudget);

		if (this.config.externalPowerBudget() && powerBudget == null) {
			// A budget of zero is not sufficient here, because some states of
			// Evse.Controller.Single allow charging with minimum power
			this.powerDistributionRamp.clearLastSetPoints();
			this.ctrls.forEach(ControllerEvseSingle::stop);
			return;
		}

		this.createDistributionManager(this.getParams(), powerBudget).runAndApply(this.ctrls);
	}

	private List<Params> getParams() {
		return this.ctrls.stream() //
				.map(ControllerEvseSingle::getParams) //
				.filter(Objects::nonNull) //
				.toList();
	}

	private EvsePowerDistributionManager createDistributionManager(List<Params> params, Integer powerBudget) {
		final var eshPeriod = this.energyScheduleHandler.getCurrentPeriod();
		final var eshMode = Optional.ofNullable(eshPeriod) //
				.map(Period::mode) //
				.orElse(null);
		return new EvsePowerDistributionManager(params, this.config.distributionStrategy(), eshMode,
				this.powerDistributionRamp, this.config.logVerbosity(), this.sum, this.componentManager.getClock(),
				powerBudget);
	}

	@Override
	public EnergyScheduleHandler getEnergyScheduleHandler() {
		return this.energyScheduleHandler;
	}

	@Override
	public void buildJsonApiRoutes(JsonApiBuilder builder) {
		builder.handleRequest(new GetSchedule(), call -> {
			return GetSchedule.Response.create(call.getRequest(), this.energyScheduleHandler);
		});
	}
}
