package io.openems.edge.edge2edge.sum.ess;

import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.Map;

import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;

import io.openems.common.exceptions.OpenemsException;
import io.openems.edge.bridge.modbus.api.BridgeModbus;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.edge2edge.common.Edge2Edge;
import io.openems.edge.edge2edge.sum.common.AbstractEdge2EdgeSum;
import io.openems.edge.ess.api.HybridEss;
import io.openems.edge.ess.api.SymmetricEss;

/**
 * Does not implement ManagedSymmetricEss by purpose: the remote Edge is the only
 * one to control the energy storage system.
 */
@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Edge2Edge.Sum.Ess", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
public class Edge2EdgeSumEssImpl extends AbstractEdge2EdgeSum
		implements Edge2EdgeSumEss, HybridEss, SymmetricEss, Edge2Edge, ModbusComponent, OpenemsComponent {

	private static final Map<Sum.ChannelId, io.openems.edge.common.channel.ChannelId> CHANNEL_IDS = Map.ofEntries(//
			Map.entry(Sum.ChannelId.ESS_SOC, SymmetricEss.ChannelId.SOC), //
			Map.entry(Sum.ChannelId.ESS_CAPACITY, SymmetricEss.ChannelId.CAPACITY), //
			Map.entry(Sum.ChannelId.GRID_MODE, SymmetricEss.ChannelId.GRID_MODE), //
			Map.entry(Sum.ChannelId.ESS_ACTIVE_POWER, SymmetricEss.ChannelId.ACTIVE_POWER), //
			Map.entry(Sum.ChannelId.ESS_REACTIVE_POWER, SymmetricEss.ChannelId.REACTIVE_POWER), //
			Map.entry(Sum.ChannelId.ESS_ACTIVE_CHARGE_ENERGY, SymmetricEss.ChannelId.ACTIVE_CHARGE_ENERGY), //
			Map.entry(Sum.ChannelId.ESS_ACTIVE_DISCHARGE_ENERGY, SymmetricEss.ChannelId.ACTIVE_DISCHARGE_ENERGY), //
			Map.entry(Sum.ChannelId.ESS_DISCHARGE_POWER, HybridEss.ChannelId.DC_DISCHARGE_POWER), //
			Map.entry(Sum.ChannelId.ESS_DC_CHARGE_ENERGY, HybridEss.ChannelId.DC_CHARGE_ENERGY), //
			Map.entry(Sum.ChannelId.ESS_DC_DISCHARGE_ENERGY, HybridEss.ChannelId.DC_DISCHARGE_ENERGY));

	@Reference
	private ConfigurationAdmin cm;

	@Override
	@Reference(policy = STATIC, policyOption = GREEDY, cardinality = MANDATORY)
	protected void setModbus(BridgeModbus modbus) {
		super.setModbus(modbus);
	}

	public Edge2EdgeSumEssImpl() {
		super(CHANNEL_IDS, //
				OpenemsComponent.ChannelId.values(), //
				ModbusComponent.ChannelId.values(), //
				Edge2Edge.ChannelId.values(), //
				SymmetricEss.ChannelId.values(), //
				HybridEss.ChannelId.values(), //
				Edge2EdgeSumEss.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) throws OpenemsException {
		super.activate(context, config.id(), config.alias(), config.enabled(), config.modbusUnitId(), this.cm, "Modbus",
				config.modbus_id());
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	public Integer getSurplusPower() {
		// Only relevant for a local controller of the energy storage system
		return null;
	}

	@Override
	public String debugLog() {
		return "SoC:" + this.getSoc().asString() //
				+ "|L:" + this.getActivePower().asString() //
				+ "|Battery:" + this.getDcDischargePower().asString() //
				+ "|" + this.getGridModeChannel().value().asOptionString();
	}
}
