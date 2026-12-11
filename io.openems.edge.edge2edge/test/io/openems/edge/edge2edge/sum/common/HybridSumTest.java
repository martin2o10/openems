package io.openems.edge.edge2edge.sum.common;

import static io.openems.common.channel.AccessMode.READ_ONLY;
import static io.openems.common.types.MeterType.GRID;
import static io.openems.edge.common.test.TestUtils.withValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.openems.common.test.DummyConfigurationAdmin;
import io.openems.common.test.TestUtils;
import io.openems.common.utils.ReflectionUtils;
import io.openems.edge.common.channel.Channel;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.GridMode;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.core.sum.SumImpl;
import io.openems.edge.core.sum.handler.ChargerHandlerImpl;
import io.openems.edge.core.sum.handler.EssHandlerImpl;
import io.openems.edge.core.sum.handler.MeterHandlerImpl;
import io.openems.edge.edge2edge.common.DummyRemoteEdge;
import io.openems.edge.edge2edge.sum.charger.Edge2EdgeSumChargerImpl;
import io.openems.edge.edge2edge.sum.ess.Edge2EdgeSumEssImpl;
import io.openems.edge.edge2edge.sum.meter.Edge2EdgeSumMeterImpl;
import io.openems.edge.ess.api.SymmetricEss;
import io.openems.edge.ess.dccharger.api.EssDcCharger;
import io.openems.edge.ess.test.DummyHybridEss;
import io.openems.edge.meter.api.ElectricityMeter;
import io.openems.edge.meter.test.DummyElectricityMeter;
import io.openems.edge.timeofusetariff.test.DummyTariffManager;

/**
 * Compares the real {@link Sum} of a remote Edge with a hybrid inverter to the
 * real {@link Sum} of the local Edge, that only knows the Edge2Edge.Sum
 * Components.
 */
public class HybridSumTest {

	private static final Sum.ChannelId[] COMPARED_CHANNELS = { //
			Sum.ChannelId.ESS_SOC, //
			Sum.ChannelId.ESS_CAPACITY, //
			Sum.ChannelId.ESS_ACTIVE_POWER, //
			Sum.ChannelId.ESS_ACTIVE_POWER_L1, //
			Sum.ChannelId.ESS_ACTIVE_POWER_L2, //
			Sum.ChannelId.ESS_ACTIVE_POWER_L3, //
			Sum.ChannelId.ESS_REACTIVE_POWER, //
			Sum.ChannelId.ESS_DISCHARGE_POWER, //
			Sum.ChannelId.GRID_MODE, //
			Sum.ChannelId.GRID_ACTIVE_POWER, //
			Sum.ChannelId.GRID_ACTIVE_POWER_L1, //
			Sum.ChannelId.GRID_ACTIVE_POWER_L2, //
			Sum.ChannelId.GRID_ACTIVE_POWER_L3, //
			Sum.ChannelId.PRODUCTION_ACTIVE_POWER, //
			Sum.ChannelId.PRODUCTION_AC_ACTIVE_POWER, //
			Sum.ChannelId.PRODUCTION_DC_ACTUAL_POWER, //
			Sum.ChannelId.CONSUMPTION_ACTIVE_POWER, //
			Sum.ChannelId.CONSUMPTION_ACTIVE_POWER_L1, //
			Sum.ChannelId.CONSUMPTION_ACTIVE_POWER_L2, //
			Sum.ChannelId.CONSUMPTION_ACTIVE_POWER_L3, //
			Sum.ChannelId.PRODUCTION_TO_CONSUMPTION_POWER, //
			Sum.ChannelId.PRODUCTION_TO_GRID_POWER, //
			Sum.ChannelId.PRODUCTION_TO_ESS_POWER, //
			Sum.ChannelId.GRID_TO_CONSUMPTION_POWER, //
			Sum.ChannelId.GRID_TO_ESS_POWER, //
			Sum.ChannelId.ESS_TO_CONSUMPTION_POWER, //
	};

	@ParameterizedTest(name = "{0}")
	@CsvSource({ //
			// name, DC-PV, battery (+ discharge), grid (+ buy), expected consumption
			"Charging and feed-in, 9000, -7500, -1000, 500", //
			"Full battery, 8000, 0, -7400, 600", //
			"Night with discharge, 0, 800, 0, 800", //
			"Discharge and grid buy, 300, 5000, 2700, 8000", //
			"Charging from grid, 0, -3000, 3500, 500", //
	})
	public void test(String name, int pv, int battery, int grid, int expectedConsumption) throws Exception {
		// Remote Edge
		final var remoteMeter = new DummyElectricityMeter("meter0") //
				.withMeterType(GRID) //
				.withActivePower(grid);
		withValue(remoteMeter, ElectricityMeter.ChannelId.ACTIVE_POWER_L1, grid - 200);
		withValue(remoteMeter, ElectricityMeter.ChannelId.ACTIVE_POWER_L2, 50);
		withValue(remoteMeter, ElectricityMeter.ChannelId.ACTIVE_POWER_L3, 150);
		final var remoteCharger = new Edge2EdgeSumChargerImpl();
		withValue(remoteCharger, EssDcCharger.ChannelId.ACTUAL_POWER, pv);
		final var remoteEss = new DummyHybridEss("ess0") //
				.withDcDischargePower(battery);
		withValue(remoteEss, SymmetricEss.ChannelId.ACTIVE_POWER, pv + battery);
		withValue(remoteEss, SymmetricEss.ChannelId.REACTIVE_POWER, 0);
		withValue(remoteEss, SymmetricEss.ChannelId.SOC, 85);
		withValue(remoteEss, SymmetricEss.ChannelId.CAPACITY, 22_000);
		withValue(remoteEss, SymmetricEss.ChannelId.GRID_MODE, GridMode.ON_GRID);
		final var remoteSum = createSum(remoteMeter, remoteCharger, remoteEss);
		updateSum(remoteSum);
		assertEquals(expectedConsumption, remoteSum.getConsumptionActivePower().get());

		// Local Edge
		final var remoteEdge = new DummyRemoteEdge("modbus0") //
				.addComponent(Sum.SINGLETON_COMPONENT_ID, remoteSum, //
						OpenemsComponent.getModbusSlaveNatureTable(READ_ONLY), //
						Sum.getModbusSlaveNatureTable(READ_ONLY));
		final var meter = new Edge2EdgeSumMeterImpl();
		final var meterTest = new ComponentTest(meter) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", remoteEdge) //
				.activate(io.openems.edge.edge2edge.sum.meter.MyConfig.create() //
						.setId("meter0").setModbusId("modbus0").build());
		final var charger = new Edge2EdgeSumChargerImpl();
		final var chargerTest = new ComponentTest(charger) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", remoteEdge) //
				.activate(io.openems.edge.edge2edge.sum.charger.MyConfig.create() //
						.setId("charger0").setModbusId("modbus0").build());
		final var ess = new Edge2EdgeSumEssImpl();
		final var essTest = new ComponentTest(ess) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("setModbus", remoteEdge) //
				.activate(io.openems.edge.edge2edge.sum.ess.MyConfig.create() //
						.setId("ess0").setModbusId("modbus0").build());
		final var localSum = createSum(meter, charger, ess);

		for (var i = 0; i < 10; i++) {
			meterTest.next(new TestCase());
			chargerTest.next(new TestCase());
			essTest.next(new TestCase());
		}
		updateSum(localSum);
		assertEquals(grid, localSum.getGridActivePower().get());
		assertEquals(battery, localSum.getEssDischargePower().get());
		assertEquals(pv, localSum.getProductionDcActualPower().get());
		assertEquals(expectedConsumption, localSum.getConsumptionActivePower().get());
		for (var channelId : COMPARED_CHANNELS) {
			assertEquals(remoteSum.channel(channelId).value().get(), localSum.channel(channelId).value().get(),
					channelId.id());
		}

		// Connection loss: undefined, not zero
		remoteEdge.setConnected(false);
		meterTest.next(new TestCase());
		chargerTest.next(new TestCase());
		essTest.next(new TestCase());
		updateSum(localSum);
		assertNull(localSum.getGridActivePower().get());
		assertNull(localSum.getEssDischargePower().get());
		assertNull(localSum.getEssSoc().get());
		assertNull(localSum.getProductionActivePower().get());
		assertNull(localSum.getConsumptionActivePower().get());
	}

	private static SumImpl createSum(ElectricityMeter meter, EssDcCharger charger, SymmetricEss ess) throws Exception {
		final var meterHandler = new MeterHandlerImpl();
		meterHandler.addMeter(meter);
		final var chargerHandler = new ChargerHandlerImpl();
		ReflectionUtils.<List<EssDcCharger>>getValueViaReflection(chargerHandler, "chargers").add(charger);
		final var essHandler = new EssHandlerImpl();
		ReflectionUtils.<List<SymmetricEss>>getValueViaReflection(essHandler, "esss").add(ess);
		final var sum = new SumImpl();
		new ComponentTest(sum) //
				.addReference("cm", new DummyConfigurationAdmin()) //
				.addReference("componentManager", new DummyComponentManager(TestUtils.createDummyClock())) //
				.addReference("meterHandler", meterHandler) //
				.addReference("chargerHandler", chargerHandler) //
				.addReference("essHandler", essHandler) //
				.addReference("tariffManager", new DummyTariffManager());
		return sum;
	}

	private static void updateSum(SumImpl sum) {
		// Two Cycles, because SumImpl provides the DC production one Cycle later
		for (var i = 0; i < 2; i++) {
			sum.updateChannelsBeforeProcessImage();
			sum.channels().forEach(Channel::nextProcessImage);
		}
	}
}
