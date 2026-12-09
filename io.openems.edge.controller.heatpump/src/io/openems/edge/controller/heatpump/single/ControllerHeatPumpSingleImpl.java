package io.openems.edge.controller.heatpump.single;

import static io.openems.common.utils.FunctionUtils.doNothing;
import static io.openems.edge.common.channel.ChannelUtils.setValue;

import java.time.Instant;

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
import io.openems.edge.controller.heatpump.single.Types.History;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;
import io.openems.edge.heatpump.api.ManagedHeatPump;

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
		implements Controller, ControllerHeatPumpSingle, OpenemsComponent, EventHandler {

	private final History history = new History();

	@Reference
	private ComponentManager componentManager;

	@Reference(target = "(&(id=${config.heatPump_id})(enabled=true))")
	private ManagedHeatPump heatPump;

	private Config config;
	/** Was {@link #getParams()} called by the Cluster in the current Cycle?. */
	private volatile boolean evaluatedByCluster = false;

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
	}

	@Modified
	private void modified(ComponentContext context, Config config) {
		super.modified(context, config.id(), config.alias(), config.enabled());
		this.config = config;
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
	 * an Edge start): clears the channels, so no stale values remain.
	 */
	private void resetWhileUnavailable() {
		setValue(this, ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE, null);
		setValue(this, ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER, null);
	}

	@Override
	public Params getParams() {
		this.evaluatedByCluster = true;
		var abilities = this.heatPump.getHeatPumpAbilities();
		if (abilities == null) {
			return null;
		}
		return new Params(this.id(), this.config.mode(), this.heatPump.getActivePower().get(), abilities,
				this.heatPump.isReadOnly(), this.history);
	}

	@Override
	public void apply(Mode mode, HeatPumpAction action, int idealPower) {
		final var setPoint = action instanceof HeatPumpAction.Power p ? p.power() : 0;
		setValue(this, ControllerHeatPumpSingle.ChannelId.ACTUAL_MODE, mode);
		setValue(this, ControllerHeatPumpSingle.ChannelId.REQUESTED_POWER, setPoint > 0 ? setPoint : null);
		if (this.heatPump.getHeatPumpAbilities() == null) {
			// heat pump not available
			return;
		}

		final var now = Instant.now(this.componentManager.getClock());
		if (mode != Mode.SURPLUS) {
			this.history.setLastStateChangeTriggeredBySurplus(null);
		} else {
			final var lastEntry = this.history.getLastEntry();
			final var wasRequested = lastEntry != null && lastEntry.setPoint() > 0;
			if (wasRequested != setPoint > 0) {
				this.history.setLastStateChangeTriggeredBySurplus(now);
			}
		}
		this.history.addEntry(now, this.heatPump.getActivePower().get(), setPoint, idealPower);

		if (this.heatPump.isReadOnly()) {
			return;
		}
		this.heatPump.apply(action);
	}
}
