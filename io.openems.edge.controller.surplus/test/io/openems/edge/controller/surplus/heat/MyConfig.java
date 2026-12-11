package io.openems.edge.controller.surplus.heat;

import io.openems.common.test.AbstractComponentConfig;

@SuppressWarnings("all")
public class MyConfig extends AbstractComponentConfig implements Config {

	protected static class Builder {
		private String id;
		private String heatId;
		private int targetTemperature = 0;
		private int temperatureHysteresis = 3;
		private int maxPower = 9000;

		private Builder() {
		}

		public Builder setId(String id) {
			this.id = id;
			return this;
		}

		public Builder setHeatId(String heatId) {
			this.heatId = heatId;
			return this;
		}

		public Builder setTargetTemperature(int targetTemperature) {
			this.targetTemperature = targetTemperature;
			return this;
		}

		public MyConfig build() {
			return new MyConfig(this);
		}
	}

	/**
	 * Create a Config builder.
	 *
	 * @return a {@link Builder}
	 */
	public static Builder create() {
		return new Builder();
	}

	private final Builder builder;

	private MyConfig(Builder builder) {
		super(Config.class, builder.id);
		this.builder = builder;
	}

	@Override
	public String heat_id() {
		return this.builder.heatId;
	}

	@Override
	public int targetTemperature() {
		return this.builder.targetTemperature;
	}

	@Override
	public int temperatureHysteresis() {
		return this.builder.temperatureHysteresis;
	}

	@Override
	public int maxPower() {
		return this.builder.maxPower;
	}
}
