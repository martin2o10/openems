package io.openems.edge.controller.heatpump.single;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(//
		name = "Controller Heat Pump Single", //
		description = "Controls a single heat pump; power is distributed by Controller.HeatPump.Cluster")
@interface Config {

	@AttributeDefinition(name = "Component-ID", description = "Unique ID of this Component")
	String id() default "ctrlHeatPumpSingle0";

	@AttributeDefinition(name = "Alias", description = "Human-readable name of this Component; defaults to Component-ID")
	String alias() default "";

	@AttributeDefinition(name = "Is enabled?", description = "Is this Component enabled?")
	boolean enabled() default true;

	@AttributeDefinition(name = "Mode", description = "Set the default mode")
	Mode mode() default Mode.OWN_CONTROL;

	@AttributeDefinition(name = "Heat-Pump-ID", description = "ID of ManagedHeatPump", required = true)
	String heatPump_id() default "heatPump0";

	String webconsole_configurationFactory_nameHint() default "Controller Heat Pump Single [{id}]";
}
