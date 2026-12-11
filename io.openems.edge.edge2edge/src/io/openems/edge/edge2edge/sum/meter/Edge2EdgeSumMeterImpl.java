package io.openems.edge.edge2edge.sum.meter;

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
import io.openems.common.types.MeterType;
import io.openems.edge.bridge.modbus.api.BridgeModbus;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.edge2edge.common.Edge2Edge;
import io.openems.edge.edge2edge.sum.common.AbstractEdge2EdgeSum;
import io.openems.edge.meter.api.ElectricityMeter;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Edge2Edge.Sum.Meter", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
public class Edge2EdgeSumMeterImpl extends AbstractEdge2EdgeSum
		implements Edge2EdgeSumMeter, ElectricityMeter, Edge2Edge, ModbusComponent, OpenemsComponent {

	private static final Map<Sum.ChannelId, io.openems.edge.common.channel.ChannelId> CHANNEL_IDS = Map.of(//
			Sum.ChannelId.GRID_ACTIVE_POWER, ElectricityMeter.ChannelId.ACTIVE_POWER, //
			Sum.ChannelId.GRID_ACTIVE_POWER_L1, ElectricityMeter.ChannelId.ACTIVE_POWER_L1, //
			Sum.ChannelId.GRID_ACTIVE_POWER_L2, ElectricityMeter.ChannelId.ACTIVE_POWER_L2, //
			Sum.ChannelId.GRID_ACTIVE_POWER_L3, ElectricityMeter.ChannelId.ACTIVE_POWER_L3, //
			Sum.ChannelId.GRID_BUY_ACTIVE_ENERGY, ElectricityMeter.ChannelId.ACTIVE_PRODUCTION_ENERGY, //
			Sum.ChannelId.GRID_SELL_ACTIVE_ENERGY, ElectricityMeter.ChannelId.ACTIVE_CONSUMPTION_ENERGY);

	@Reference
	private ConfigurationAdmin cm;

	@Override
	@Reference(policy = STATIC, policyOption = GREEDY, cardinality = MANDATORY)
	protected void setModbus(BridgeModbus modbus) {
		super.setModbus(modbus);
	}

	public Edge2EdgeSumMeterImpl() {
		super(CHANNEL_IDS, //
				OpenemsComponent.ChannelId.values(), //
				ModbusComponent.ChannelId.values(), //
				Edge2Edge.ChannelId.values(), //
				ElectricityMeter.ChannelId.values(), //
				Edge2EdgeSumMeter.ChannelId.values() //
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
	public MeterType getMeterType() {
		return MeterType.GRID;
	}

	@Override
	public String debugLog() {
		return "L:" + this.getActivePower().asString();
	}
}
