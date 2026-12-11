package io.openems.edge.controller.surplus.priority;

import static io.openems.edge.common.channel.ChannelUtils.setValue;
import static java.util.stream.Collectors.toMap;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.openems.edge.common.component.AbstractOpenemsComponent;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.controller.api.Controller;
import io.openems.edge.controller.surplus.api.SurplusConsumer;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Params;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Status;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Controller.Surplus.Priority", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
public class ControllerSurplusPriorityImpl extends AbstractOpenemsComponent
		implements ControllerSurplusPriority, Controller, OpenemsComponent {

	private static final Params NO_PARAMS = new Params(Status.NOT_AVAILABLE, null, 0, 0, 0, null);

	private final Logger log = LoggerFactory.getLogger(ControllerSurplusPriorityImpl.class);

	private final DataMonitor dataMonitor = new DataMonitor();
	private final SurplusCalculator surplusCalculator = new SurplusCalculator();
	private final PowerDistributor powerDistributor = new PowerDistributor();

	/** Consumers that were controlled in the last Cycle with their last power. */
	private final Map<SurplusConsumer, Integer> controlled = new HashMap<>();

	@Reference
	private ComponentManager componentManager;

	@Reference
	private Sum sum;

	@Reference(policy = ReferencePolicy.DYNAMIC, policyOption = ReferencePolicyOption.GREEDY, //
			cardinality = ReferenceCardinality.MULTIPLE, target = "(enabled=true)")
	private volatile List<SurplusConsumer> consumers = List.of();

	private SurplusFilter surplusFilter;
	private Priorities priorities;
	private DataMonitor.Settings dataMonitorSettings;
	private SurplusCalculator.Settings calculatorSettings;
	private SurplusFilter.Settings filterSettings;

	private State state = State.UNDEFINED;
	private Instant lastRun = null;

	public ControllerSurplusPriorityImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				Controller.ChannelId.values(), //
				ControllerSurplusPriority.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) {
		super.activate(context, config.id(), config.alias(), config.enabled());
		this.surplusFilter = new SurplusFilter(this.componentManager.getClock());
		this.applyConfig(config);
	}

	/**
	 * Applies a changed configuration without losing filter values and runtimes.
	 *
	 * @param context the {@link ComponentContext}
	 * @param config  the {@link Config}
	 */
	@Modified
	private synchronized void modified(ComponentContext context, Config config) {
		super.modified(context, config.id(), config.alias(), config.enabled());
		this.applyConfig(config);
		if (!config.enabled()) {
			this.stopAll();
		}
	}

	@Override
	@Deactivate
	protected synchronized void deactivate() {
		this.stopAll();
		super.deactivate();
	}

	private void applyConfig(Config config) {
		this.priorities = Priorities.parse(config.priorities());
		this.priorities.errors().forEach(e -> this.logWarn(this.log, "Invalid priorities: " + e));
		this.dataMonitorSettings = new DataMonitor.Settings(//
				Duration.ofSeconds(config.fallbackDelay()), //
				Duration.ofSeconds(config.recoveryDelay()), //
				Duration.ofSeconds(config.frozenValuesTimeout()));
		this.calculatorSettings = new SurplusCalculator.Settings(config.essPriority(), config.essSocThreshold(),
				config.essSocHysteresis(), config.essReservedChargePower(), config.reservePower());
		this.filterSettings = new SurplusFilter.Settings(config.filterTimeConstant(), config.maxIncreasePerSecond(),
				config.maxDecreasePerSecond());
	}

	@Override
	public synchronized void run() {
		final var now = Instant.now(this.componentManager.getClock());
		final var seconds = this.lastRun == null //
				? 0 //
				: Math.max(0, Duration.between(this.lastRun, now).toMillis() / 1000.);
		this.lastRun = now;

		final var consumers = this.getConfiguredConsumers();
		this.releaseRemovedConsumers(consumers);
		final var params = new LinkedHashMap<String, Params>();
		consumers.forEach((id, consumer) -> {
			final var p = consumer.getParams();
			params.put(id, p == null ? NO_PARAMS : p);
		});

		final var data = new DataMonitor.Data(//
				this.sum.getGridActivePower().get(), //
				this.sum.getEssDischargePower().get(), //
				this.sum.getEssSoc().get(), //
				this.sum.getProductionDcActualPower().get());
		this.updateState(this.dataMonitor.update(this.dataMonitorSettings, now, data));

		switch (this.state) {
		case RUNNING -> {
			final var consumerPower = params.values().stream() //
					.mapToInt(PowerDistributor::getControlledPower) //
					.sum();
			final var rawPower = this.surplusCalculator.calculate(this.calculatorSettings, consumerPower,
					data.gridPower(), data.essDischargePower(), data.essSoc(), seconds);
			final var power = this.surplusFilter.apply(this.filterSettings, rawPower, seconds);
			final var result = this.powerDistributor.distribute(this.priorities, params, power, now);
			consumers.forEach((id, consumer) -> this.applyPower(consumer, result.get(id)));
			this.setPowerChannels(rawPower, power);
		}
		case WAITING_FOR_DATA -> {
			consumers.forEach((id, consumer) -> this.applyPower(consumer, //
					params.get(id).status() == Status.AVAILABLE //
							? this.controlled.getOrDefault(consumer, 0) //
							: 0));
			this.setPowerChannels(null, null);
		}
		case FALLBACK, UNDEFINED -> {
			this.resetControl();
			consumers.values().forEach(consumer -> {
				consumer.applyFallback();
				this.controlled.put(consumer, 0);
			});
			this.setPowerChannels(null, null);
		}
		}

		setValue(this, ControllerSurplusPriority.ChannelId.DATA_UNAVAILABLE,
				this.state == State.FALLBACK && this.dataMonitor.isMissing());
		setValue(this, ControllerSurplusPriority.ChannelId.DATA_FROZEN, this.dataMonitor.isFrozen());
		setValue(this, ControllerSurplusPriority.ChannelId.CONFIG_INVALID, !this.priorities.errors().isEmpty()
				|| this.priorities.consumers().anyMatch(c -> !consumers.containsKey(c.id())));
	}

	/**
	 * Gets the enabled consumers of the configuration.
	 *
	 * @return the available {@link SurplusConsumer}s by Component-ID in order of
	 *         their priority
	 */
	private Map<String, SurplusConsumer> getConfiguredConsumers() {
		final var available = this.consumers.stream() //
				.collect(toMap(SurplusConsumer::id, c -> c, (first, second) -> first));
		final var result = new LinkedHashMap<String, SurplusConsumer>();
		this.priorities.consumers() //
				.filter(c -> available.containsKey(c.id())) //
				.forEach(c -> result.put(c.id(), available.get(c.id())));
		return result;
	}

	private void releaseRemovedConsumers(Map<String, SurplusConsumer> consumers) {
		this.controlled.keySet().removeIf(consumer -> {
			if (consumers.get(consumer.id()) == consumer) {
				return false;
			}
			consumer.applyPower(0);
			return true;
		});
	}

	private void applyPower(SurplusConsumer consumer, int power) {
		consumer.applyPower(power);
		this.controlled.put(consumer, power);
	}

	private void stopAll() {
		this.controlled.keySet().forEach(SurplusConsumer::applyFallback);
		this.controlled.clear();
		this.resetControl();
		this.lastRun = null;
	}

	private void resetControl() {
		this.surplusCalculator.resetReservedChargePower();
		this.surplusFilter.reset();
		this.powerDistributor.reset();
	}

	private void updateState(State state) {
		if (state != this.state) {
			this.logInfo(this.log, "Changing state from [" + this.state + "] to [" + state + "]");
		}
		this.state = state;
		setValue(this, ControllerSurplusPriority.ChannelId.STATE_MACHINE, state);
	}

	private void setPowerChannels(Integer rawPower, Integer power) {
		setValue(this, ControllerSurplusPriority.ChannelId.SURPLUS_POWER_RAW, rawPower);
		setValue(this, ControllerSurplusPriority.ChannelId.SURPLUS_POWER, power);
		setValue(this, ControllerSurplusPriority.ChannelId.DISTRIBUTED_POWER,
				this.controlled.values().stream().mapToInt(Integer::intValue).sum());
		setValue(this, ControllerSurplusPriority.ChannelId.ESS_RESERVED_CHARGE_POWER,
				this.surplusCalculator.getReservedChargePower());
		setValue(this, ControllerSurplusPriority.ChannelId.ESS_CHARGE_COUNTS_AS_SURPLUS,
				rawPower == null ? null : this.surplusCalculator.isChargeSurplus());
	}

	@Override
	public String debugLog() {
		return this.state.getName() //
				+ "|Surplus:"
				+ this.channel(ControllerSurplusPriority.ChannelId.SURPLUS_POWER).value().asString() //
				+ "|Distributed:"
				+ this.channel(ControllerSurplusPriority.ChannelId.DISTRIBUTED_POWER).value().asString();
	}
}
