package io.openems.edge.controller.surplus.priority;

import io.openems.common.types.OptionsEnum;

public enum State implements OptionsEnum {
	UNDEFINED(-1, "Undefined"), //
	/** Measurements are missing for a short time; the last powers are kept. */
	WAITING_FOR_DATA(0, "Waiting for data"), //
	RUNNING(1, "Running"), //
	/** Measurements are not reliable; all consumers are stopped. */
	FALLBACK(2, "Fallback") //
	;

	private final int value;
	private final String name;

	private State(int value, String name) {
		this.value = value;
		this.name = name;
	}

	@Override
	public int getValue() {
		return this.value;
	}

	@Override
	public String getName() {
		return this.name;
	}

	@Override
	public OptionsEnum getUndefined() {
		return UNDEFINED;
	}
}
