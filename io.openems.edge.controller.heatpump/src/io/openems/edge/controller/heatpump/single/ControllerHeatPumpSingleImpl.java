package io.openems.edge.controller.heatpump.single;

import static io.openems.common.utils.FunctionUtils.doNothing;
import static io.openems.edge.common.channel.ChannelUtils.setValue;
import static io.openems.edge.energy.api.handler.RescheduleMode.OPTIMIZE_CURRENT_PERIOD;

import java.time.Instant;
import java.util.Optional;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;
import org.osgi.service.event.propertytypes.EventTopics;
import org.osgi.service.metatype.annotations.Designate;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.common.component.AbstractOpenemsComponent;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.event.EdgeEventConstants;
import io.openems.edge.controller.api.Controller;
import io.openems.edge.energy.api.EnergySchedulable;
import io.openems.edge.energy.api.handler.DifferentModes.Period;
import io.openems.edge.energy.api.handler.EnergyScheduleHandler;
import io.openems.edge.energy.api.handler.EshWithDifferentModes;
import io.openems.edge.heat.api.Heat;
import io.openems.edge.heat.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heat.api.ManagedHeatPump;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Controller.HeatPump.Single", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
@EventTopics({ //
		EdgeEventConstants.TOPIC_CYCLE_BEFORE_CONTROLLERS, //
		EdgeEventConstants.TOPIC_CYCLE_AFTER_CONTROLLERS //
})
@GenerateTargetsFromReferences({ "heatPump" })
public class ControllerHeatPumpSingleImpl extends AbstractOpenemsComponent
		implements Controller, ControllerHeatPumpSingle, OpenemsComponent, EnergySchedulable, EventHandler {

	private final AntiCycling antiCycling = new AntiCycling();

	@Reference
	private ComponentManager componentManager;

	@Reference(target = "(&(id=${config.heatPump_id})(enabled=true))")
	private ManagedHeatPump heatPump;

	private Config config;
	/** Was {@link #getParams()} called by the Cluster in the current Cycle?. */
	private volatile boolean evaluatedByCluster = false;
	private EshWithDifferentModes<Mode, EnergyScheduler.Config, EnergyScheduler.ScheduleContext> energyScheduleHandler;

	public ControllerHeatPumpSingleImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				Controller.ChannelId.values(), //
				ControllerHeatPumpSingle.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) {
		super.activate(context, config.id(), config.alias(), config.enabled());
		this.config = config;
		this.energyScheduleHandler = EnergyScheduler.buildEnergyScheduleHandler(this, config.heatPump_id(),
				this::createEnergySchedulerConfig);
	}

	@Modified
	private void modified(ComponentContext context, Config config) {
		super.modified(context, config.id(), config.alias(), config.enabled());
		this.config = config;
		this.energyScheduleHandler.triggerReschedule("ControllerHeatPumpSingleImpl::modified()",
				OPTIMIZE_CURRENT_PERIOD);
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	public void run() throws OpenemsNamedException {
		// Actual logic is carried out in the Controller.HeatPump.Cluster
	}

	@Override
	public void handleEvent(Event event) {
		if (!this.isEnabled()) {
			return;
		}
		switch (event.getTopic()) {
		case EdgeEventConstants.TOPIC_CYCLE_BEFORE_CONTROLLERS -> {
			this.evaluatedByCluster = false;
			if (this.heatPump.getHeatPumpAbilities() == null) {
				this.resetWhileUnavailable();
			}
		}
		case EdgeEventConstants.TOPIC_CYCLE_AFTER_CONTROLLERS ->
			setValue(this, ControllerHeatPumpSingle.ChannelId.NOT_EVALUATED_BY_CLUSTER, !this.evaluatedByCluster);
		default -> doNothing();
		}
	}

	/**
	 * Heat pump unavailable (e.g. communication failure or no valid data yet after
	 * an Edge start): resets the anti-cycling state in every Cycle of the
	 * unavailability, so that the minimum off time counts from its end and a
	 * reconnect does not apply power immediately; also clears the channels, so no
	 * stale values remain.
	 */
	private void resetWhileUnavailable() {
		this.antiCycling.reset(Instant.now(this.componentManager.getClock()));
		setValue(this, ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE, null);
		setValue(this, ControllerHeatPumpSingle.ChannelId.ANTI_CYCLING_STATE, AntiCyclingState.UNDEFINED);
		setValue(this, ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER, null);
	}

	@Override
	public Params getParams() {
		this.evaluatedByCluster = true;
		var abilities = this.heatPump.getHeatPumpAbilities();
		if (abilities == null) {
			return null;
		}
		return new Params(this.id(), this.getActualMode(), this.heatPump.getActivePower().get(), abilities,
				this.heatPump.isReadOnly(), this.antiCycling.isPowerApplied());
	}

	/**
	 * Gets the actual {@link Mode}; for {@link Mode#SMART} the Mode of the current
	 * Energy Scheduler period ({@link Mode#SURPLUS} as fallback).
	 *
	 * @return the actual {@link Mode}
	 */
	protected Mode getActualMode() {
		if (this.config.mode() != Mode.SMART) {
			return this.config.mode();
		}
		return Optional.ofNullable(this.energyScheduleHandler) //
				.map(EshWithDifferentModes::getCurrentPeriod) //
				.map(Period::mode) //
				.filter(m -> m != Mode.SMART) //
				.orElse(Mode.SURPLUS);
	}

	@Override
	public void apply(Mode mode, HeatPumpAction action) {
		setValue(this, ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE, mode);
		setValue(this, ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER,
				action instanceof HeatPumpAction.Power p ? p.power() : null);

		var abilities = this.heatPump.getHeatPumpAbilities();
		if (abilities == null) {
			setValue(this, ControllerHeatPumpSingle.ChannelId.ANTI_CYCLING_STATE, AntiCyclingState.UNDEFINED);
			return;
		}
		var result = this.antiCycling.apply(Instant.now(this.componentManager.getClock()), action,
				this.heatPump.getOperatingState().isRunning(), abilities);
		setValue(this, ControllerHeatPumpSingle.ChannelId.ANTI_CYCLING_STATE, result.state());

		if (this.heatPump.isReadOnly()) {
			return;
		}
		this.heatPump.apply(result.action());
	}

	@Override
	public EnergyScheduleHandler getEnergyScheduleHandler() {
		return this.energyScheduleHandler;
	}

	protected EnergyScheduler.Config createEnergySchedulerConfig() {
		if (this.config == null || this.heatPump == null) {
			return null;
		}
		if (this.heatPump.isReadOnly()) {
			// read-only heat pump ("shadow operation"): actions are never applied, so
			// only the own control is offered and no additional consumption is
			// simulated
			return this.createEnergySchedulerConfig(Mode.OWN_CONTROL, 0);
		}
		var abilities = this.heatPump.getHeatPumpAbilities();
		var maxPower = abilities != null && abilities.canApplyPower() ? abilities.applyPower().maxPower() : 0;
		return this.createEnergySchedulerConfig(this.config.mode(), maxPower);
	}

	private EnergyScheduler.Config createEnergySchedulerConfig(Mode mode, int maxPower) {
		var capacity = EnergyScheduler.calculateStorageCapacity(this.config.storageVolume(),
				this.config.minStorageTemperature(), this.config.maxStorageTemperature());
		var energy = EnergyScheduler.calculateStorageEnergy(this.config.storageVolume(),
				this.config.minStorageTemperature(), this.getStorageTemperature(), capacity);
		return new EnergyScheduler.Config(mode, maxPower, capacity, energy, this.config.averageHeatDemand(),
				EnergyScheduler.toCoefficientOfPerformance(this.config.estimatedCop()));
	}

	private Integer getStorageTemperature() {
		if (this.heatPump instanceof Heat heat) {
			return heat.getTemperatureChannel().value().get();
		}
		return null;
	}
}
