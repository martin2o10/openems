package io.openems.edge.evse.chargepoint.goe;

import io.openems.common.types.OptionsEnum;

/**
 * Force state of the go-e charge point in Modbus holding register 337
 * ("FORCE_STATE"), equivalent to the HTTP API key "frc".
 */
public enum ForceState implements OptionsEnum {
	UNDEFINED(-1, "Undefined"), //
	NEUTRAL(0, "Neutral"), //
	OFF(1, "Off"), //
	ON(2, "On") //
	;

	private final int value;
	private final String name;

	private ForceState(int value, String name) {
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
