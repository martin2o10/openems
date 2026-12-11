package io.openems.edge.controller.surplus.priority;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(//
		name = "Controller Surplus Priority", //
		description = "Distributes surplus power to consumers in a configurable order.")
@interface Config {

	@AttributeDefinition(name = "Component-ID", description = "Unique ID of this Component")
	String id() default "ctrlSurplusPriority0";

	@AttributeDefinition(name = "Alias", description = "Human-readable name of this Component; defaults to Component-ID")
	String alias() default "";

	@AttributeDefinition(name = "Is enabled?", description = "Is this Component enabled?")
	boolean enabled() default true;

	@AttributeDefinition(name = "Priorities", description = "JSON-Array of stages in order of their priority. See readme for the format.")
	String priorities() default "[]";

	@AttributeDefinition(name = "ESS Priority", description = "Is the energy storage system charged before the consumers are supplied?")
	EssPriority essPriority() default EssPriority.ESS_FIRST;

	@AttributeDefinition(name = "ESS SoC threshold [%]", description = "From this State-of-Charge on, charge power is surplus. Only for ESS_FIRST.", min = "0", max = "100")
	int essSocThreshold() default 80;

	@AttributeDefinition(name = "ESS SoC hysteresis [%]", description = "Charge power is not surplus anymore below threshold minus hysteresis.", min = "0", max = "100")
	int essSocHysteresis() default 5;

	@AttributeDefinition(name = "ESS reserved charge power [W]", description = "Charge power that is kept free between the SoC threshold and 100 %. Only for ESS_FIRST.", min = "0")
	int essReservedChargePower() default 2000;

	@AttributeDefinition(name = "Reserve power [W]", description = "This part of the surplus power is never distributed.", min = "0")
	int reservePower() default 250;

	@AttributeDefinition(name = "Filter time constant for falling surplus [s]", description = "Time constant of the PT1 filter while the surplus power falls; zero disables the filter.", min = "0")
	int filterTimeConstantDown() default 25;

	@AttributeDefinition(name = "Filter time constant for rising surplus [s]", description = "Time constant of the PT1 filter while the surplus power rises; zero disables the filter.", min = "0")
	int filterTimeConstantUp() default 45;

	@AttributeDefinition(name = "Maximum increase [W/s]", description = "Limits the increase of the surplus power.", min = "1")
	int maxIncreasePerSecond() default 100;

	@AttributeDefinition(name = "Maximum decrease [W/s]", description = "Limits the decrease of the surplus power.", min = "1")
	int maxDecreasePerSecond() default 500;

	@AttributeDefinition(name = "Fallback delay [s]", description = "The last powers are kept for this time if measurements are missing.", min = "0")
	int fallbackDelay() default 10;

	@AttributeDefinition(name = "Recovery delay [s]", description = "All measurements have to be valid without interruption for this time to leave the fallback.", min = "0")
	int recoveryDelay() default 30;

	@AttributeDefinition(name = "Frozen values timeout [s]", description = "Fallback if grid, battery and DC production power do not change for this time; zero disables the check.", min = "0")
	int frozenValuesTimeout() default 60;

	String webconsole_configurationFactory_nameHint() default "Controller Surplus Priority [{id}]";
}
