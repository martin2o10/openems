package io.openems.edge.controller.surplus.heat;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(//
		name = "Controller Surplus Heat", //
		description = "Makes a heating element available as consumer for the Controller Surplus Priority.")
@interface Config {

	@AttributeDefinition(name = "Component-ID", description = "Unique ID of this Component")
	String id() default "surplusHeat0";

	@AttributeDefinition(name = "Alias", description = "Human-readable name of this Component; defaults to Component-ID")
	String alias() default "";

	@AttributeDefinition(name = "Is enabled?", description = "Is this Component enabled?")
	boolean enabled() default true;

	@AttributeDefinition(name = "Heat-ID", description = "ID of the heating element. It has to accept the set-point of a Controller, e.g. mode EXTERNAL.")
	String heat_id() default "heat0";

	@AttributeDefinition(name = "Target temperature [°C]", description = "Heats up to this temperature; zero takes the maximum temperature of the device, which is always the upper limit.", min = "0")
	int targetTemperature() default 0;

	@AttributeDefinition(name = "Temperature hysteresis [K]", description = "Heats again if the temperature falls below the target by this value.", min = "0")
	int temperatureHysteresis() default 3;

	@AttributeDefinition(name = "Maximum power [W]", description = "Nominal power of the heating element.", min = "0")
	int maxPower() default 9000;

	String webconsole_configurationFactory_nameHint() default "Controller Surplus Heat [{id}]";
}
