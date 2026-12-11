package io.openems.edge.controller.surplus.heat;

import static io.openems.edge.common.test.TestUtils.withValue;

import io.openems.common.types.MeterType;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.heat.api.Heat;
import io.openems.edge.heat.api.ManagedHeatElement;
import io.openems.edge.heat.api.Status;
import io.openems.edge.meter.api.ElectricityMeter;
import io.openems.edge.meter.test.AbstractDummyElectricityMeter;

public class DummyHeatElement extends AbstractDummyElectricityMeter<DummyHeatElement>
		implements Heat, ManagedHeatElement, ElectricityMeter, OpenemsComponent {

	public DummyHeatElement(String id) {
		super(id, //
				OpenemsComponent.ChannelId.values(), //
				ElectricityMeter.ChannelId.values(), //
				Heat.ChannelId.values(), //
				ManagedHeatElement.ChannelId.values() //
		);
		this.withMeterType(MeterType.CONSUMPTION_METERED);
	}

	@Override
	protected DummyHeatElement self() {
		return this;
	}

	/**
	 * Sets current and maximum temperature.
	 *
	 * @param temperature        the temperature in [0.1 °C]
	 * @param maximumTemperature the maximum temperature in [0.1 °C]
	 * @return myself
	 */
	public DummyHeatElement withTemperatures(Integer temperature, Integer maximumTemperature) {
		withValue(this, Heat.ChannelId.TEMPERATURE, temperature);
		withValue(this, Heat.ChannelId.TARGET_TEMPERATURE, maximumTemperature);
		return this;
	}

	/**
	 * Sets the {@link Status} of the device.
	 *
	 * @param status the status
	 * @return myself
	 */
	public DummyHeatElement withStatus(Status status) {
		withValue(this, Heat.ChannelId.STATUS, status);
		return this;
	}

	/**
	 * Sets {@link ManagedHeatElement.ChannelId#CONTROL_NOT_ALLOWED}.
	 *
	 * @param value the value
	 * @return myself
	 */
	public DummyHeatElement withControlNotAllowed(boolean value) {
		withValue(this, ManagedHeatElement.ChannelId.CONTROL_NOT_ALLOWED, value);
		return this;
	}

	/**
	 * Gets and resets the set-point.
	 *
	 * @return the power in [W]; null if there was none
	 */
	public Integer takeTargetActivePower() {
		final IntegerWriteChannel channel = this.channel(ManagedHeatElement.ChannelId.TARGET_ACTIVE_POWER);
		return channel.getNextWriteValueAndReset().orElse(null);
	}
}
