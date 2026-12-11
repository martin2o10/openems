package io.openems.edge.controller.surplus.priority;

public enum EssPriority {
	/**
	 * Charge power of the energy storage system is surplus only from a configured
	 * State-of-Charge on.
	 */
	ESS_FIRST,
	/**
	 * Charge power of the energy storage system is always surplus.
	 */
	CONSUMERS_FIRST
}
