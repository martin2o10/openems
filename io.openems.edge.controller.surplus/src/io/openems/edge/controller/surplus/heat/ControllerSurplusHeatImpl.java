package io.openems.edge.controller.surplus.heat;

import static io.openems.edge.common.channel.ChannelUtils.setValue;

import java.time.Instant;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.common.channel.BooleanReadChannel;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.component.AbstractOpenemsComponent;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.controller.api.Controller;
import io.openems.edge.controller.surplus.api.SurplusConsumer;
import io.openems.edge.controller.surplus.common.UsablePower;
import io.openems.edge.heat.api.Heat;
import io.openems.edge.heat.api.ManagedHeatElement;
import io.openems.edge.meter.api.ElectricityMeter;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Controller.Surplus.Heat", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
@GenerateTargetsFromReferences({ "heat", "heatElement", "meter" })
public class ControllerSurplusHeatImpl extends AbstractOpenemsComponent
		implements ControllerSurplusHeat, SurplusConsumer, Controller, OpenemsComponent {

	/** Accepted difference between allowed and measured power in [W]. */
	private static final int POWER_TOLERANCE = 200;

	private final UsablePower usablePower = new UsablePower();

	@Reference
	private ComponentManager componentManager;

	// The three Natures of the same Component
	@Reference(target = "(&(id=${config.heat_id})(enabled=true))")
	private Heat heat;

	@Reference(target = "(&(id=${config.heat_id})(enabled=true))")
	private ManagedHeatElement heatElement;

	@Reference(target = "(&(id=${config.heat_id})(enabled=true))")
	private ElectricityMeter meter;

	private Config config;

	/** Target was reached; kept until the temperature falls by the hysteresis. */
	private boolean isSatisfied = false;
	/** Allowed power of this Cycle; null if there was none. */
	private Integer allowedPower = null;

	public ControllerSurplusHeatImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				Controller.ChannelId.values(), //
				SurplusConsumer.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) {
		this.config = config;
		super.activate(context, config.id(), config.alias(), config.enabled());
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	public synchronized Params getParams() {
		final var temperature = this.heat.getTemperatureChannel().value().get();
		final var target = this.getTargetTemperature();
		final var status = this.updateStatus(temperature, target);
		if (status != Status.AVAILABLE) {
			this.usablePower.reset();
		}
		return new Params(status, this.meter.getActivePower().get(), //
				0, this.usablePower.get(this.config.maxPower()), 0, //
				temperature == null || target == null //
						? null //
						: target - temperature);
	}

	@Override
	public synchronized void applyPower(int power) {
		this.allowedPower = power;
	}

	@Override
	public void applyFallback() {
		this.applyPower(0);
	}

	@Override
	public synchronized void run() throws OpenemsNamedException {
		// Stop if the Controller that distributes the power did not run in this Cycle
		final var power = this.allowedPower == null ? 0 : this.allowedPower;
		this.allowedPower = null;

		final var params = this.getParams();
		this.usablePower.update(Instant.now(this.componentManager.getClock()), power, params.activePower(),
				POWER_TOLERANCE);

		setValue(this, SurplusConsumer.ChannelId.CONSUMER_STATUS, params.status());
		setValue(this, SurplusConsumer.ChannelId.ALLOWED_POWER, power);
		setValue(this, SurplusConsumer.ChannelId.USABLE_POWER, params.maxPower());

		if (params.status() == Status.EXTERNALLY_CONTROLLED) {
			return;
		}
		final IntegerWriteChannel channel = this.heatElement.channel(ManagedHeatElement.ChannelId.TARGET_ACTIVE_POWER);
		channel.setNextWriteValue(power);
	}

	/**
	 * Gets the target temperature. The device stops at its own maximum temperature
	 * in any case.
	 *
	 * @return the temperature in [0.1 °C]; null if unknown
	 */
	private Integer getTargetTemperature() {
		final var deviceMaximum = this.heat.getTargetTemperatureChannel().value().get();
		if (deviceMaximum == null || this.config.targetTemperature() <= 0) {
			return deviceMaximum;
		}
		return Math.min(deviceMaximum, this.config.targetTemperature() * 10);
	}

	private Status updateStatus(Integer temperature, Integer target) {
		final BooleanReadChannel controlNotAllowed = this.heatElement
				.channel(ManagedHeatElement.ChannelId.CONTROL_NOT_ALLOWED);
		final var heatStatus = this.heat.getStatus();
		if (controlNotAllowed.value().orElse(false) //
				|| heatStatus == io.openems.edge.heat.api.Status.CONTROL_NOT_ALLOWED) {
			return Status.EXTERNALLY_CONTROLLED;
		}
		if (temperature == null || target == null || heatStatus == io.openems.edge.heat.api.Status.ERROR) {
			return Status.NOT_AVAILABLE;
		}

		if (temperature >= target || heatStatus == io.openems.edge.heat.api.Status.TEMPERATURE_REACHED) {
			this.isSatisfied = true;
		} else if (temperature <= target - this.config.temperatureHysteresis() * 10) {
			this.isSatisfied = false;
		}
		return this.isSatisfied ? Status.SATISFIED : Status.AVAILABLE;
	}

	@Override
	public String debugLog() {
		return this.channel(SurplusConsumer.ChannelId.CONSUMER_STATUS).value().asOptionString() //
				+ "|Allowed:" + this.channel(SurplusConsumer.ChannelId.ALLOWED_POWER).value().asString();
	}
}
