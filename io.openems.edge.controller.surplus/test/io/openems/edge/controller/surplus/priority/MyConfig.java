package io.openems.edge.controller.surplus.priority;

import io.openems.common.test.AbstractComponentConfig;

@SuppressWarnings("all")
public class MyConfig extends AbstractComponentConfig implements Config {

	protected static class Builder {
		private String id;
		private String priorities = "[]";
		private EssPriority essPriority = EssPriority.ESS_FIRST;
		private int essSocThreshold = 80;
		private int essSocHysteresis = 5;
		private int essReservedChargePower = 2000;
		private int reservePower = 250;
		private int filterTimeConstantDown = 25;
		private int filterTimeConstantUp = 45;
		private int maxIncreasePerSecond = 100;
		private int maxDecreasePerSecond = 500;
		private int fallbackDelay = 10;
		private int recoveryDelay = 30;
		private int frozenValuesTimeout = 60;

		private Builder() {
		}

		public Builder setId(String id) {
			this.id = id;
			return this;
		}

		public Builder setPriorities(String priorities) {
			this.priorities = priorities;
			return this;
		}

		public Builder setEssPriority(EssPriority essPriority) {
			this.essPriority = essPriority;
			return this;
		}

		public Builder setEssSocThreshold(int essSocThreshold) {
			this.essSocThreshold = essSocThreshold;
			return this;
		}

		public Builder setEssSocHysteresis(int essSocHysteresis) {
			this.essSocHysteresis = essSocHysteresis;
			return this;
		}

		public Builder setEssReservedChargePower(int essReservedChargePower) {
			this.essReservedChargePower = essReservedChargePower;
			return this;
		}

		public Builder setReservePower(int reservePower) {
			this.reservePower = reservePower;
			return this;
		}

		public Builder setFilterTimeConstantDown(int filterTimeConstantDown) {
			this.filterTimeConstantDown = filterTimeConstantDown;
			return this;
		}

		public Builder setFilterTimeConstantUp(int filterTimeConstantUp) {
			this.filterTimeConstantUp = filterTimeConstantUp;
			return this;
		}

		public Builder setMaxIncreasePerSecond(int maxIncreasePerSecond) {
			this.maxIncreasePerSecond = maxIncreasePerSecond;
			return this;
		}

		public Builder setMaxDecreasePerSecond(int maxDecreasePerSecond) {
			this.maxDecreasePerSecond = maxDecreasePerSecond;
			return this;
		}

		public Builder setFallbackDelay(int fallbackDelay) {
			this.fallbackDelay = fallbackDelay;
			return this;
		}

		public Builder setRecoveryDelay(int recoveryDelay) {
			this.recoveryDelay = recoveryDelay;
			return this;
		}

		public Builder setFrozenValuesTimeout(int frozenValuesTimeout) {
			this.frozenValuesTimeout = frozenValuesTimeout;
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
	public String priorities() {
		return this.builder.priorities;
	}

	@Override
	public EssPriority essPriority() {
		return this.builder.essPriority;
	}

	@Override
	public int essSocThreshold() {
		return this.builder.essSocThreshold;
	}

	@Override
	public int essSocHysteresis() {
		return this.builder.essSocHysteresis;
	}

	@Override
	public int essReservedChargePower() {
		return this.builder.essReservedChargePower;
	}

	@Override
	public int reservePower() {
		return this.builder.reservePower;
	}

	@Override
	public int filterTimeConstantDown() {
		return this.builder.filterTimeConstantDown;
	}

	@Override
	public int filterTimeConstantUp() {
		return this.builder.filterTimeConstantUp;
	}

	@Override
	public int maxIncreasePerSecond() {
		return this.builder.maxIncreasePerSecond;
	}

	@Override
	public int maxDecreasePerSecond() {
		return this.builder.maxDecreasePerSecond;
	}

	@Override
	public int fallbackDelay() {
		return this.builder.fallbackDelay;
	}

	@Override
	public int recoveryDelay() {
		return this.builder.recoveryDelay;
	}

	@Override
	public int frozenValuesTimeout() {
		return this.builder.frozenValuesTimeout;
	}
}
