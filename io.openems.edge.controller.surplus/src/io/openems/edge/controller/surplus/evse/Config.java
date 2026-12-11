package io.openems.edge.controller.surplus.evse;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(//
		name = "Controller Surplus EVSE", //
		description = "Makes an EVSE Cluster available as consumer for the Controller Surplus Priority.")
@interface Config {

	@AttributeDefinition(name = "Component-ID", description = "Unique ID of this Component")
	String id() default "surplusEvse0";

	@AttributeDefinition(name = "Alias", description = "Human-readable name of this Component; defaults to Component-ID")
	String alias() default "";

	@AttributeDefinition(name = "Is enabled?", description = "Is this Component enabled?")
	boolean enabled() default true;

	@AttributeDefinition(name = "Cluster-ID", description = "ID of the EVSE Cluster. Its external power budget has to be activated.")
	String cluster_id() default "ctrlEvseCluster0";

	String webconsole_configurationFactory_nameHint() default "Controller Surplus EVSE [{id}]";
}
