package io.openems.backend.timedata.aggregatedinflux;

import static io.openems.backend.timedata.aggregatedinflux.AllowedChannels.getChannelType;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import io.openems.backend.timedata.aggregatedinflux.AllowedChannels.ChannelType;

class AllowedChannelsHeatPumpTest {

	@Test
	void testAverageChannels() {
		assertEquals(ChannelType.AVG, getChannelType("heatPump0/ThermalPower"));
		assertEquals(ChannelType.AVG, getChannelType("heatPump9/CoefficientOfPerformance"));
	}

	@Test
	void testCumulatedChannels() {
		assertEquals(ChannelType.MAX, getChannelType("heatPump0/ThermalEnergyHeating"));
	}

	@Test
	void testUndefinedChannels() {
		// outside of the heatPump namespace range
		assertEquals(ChannelType.UNDEFINED, getChannelType("heatPump10/ThermalPower"));
		// not queried by the UI, so not allowed
		assertEquals(ChannelType.UNDEFINED, getChannelType("heatPump0/OperatingHours1"));
	}
}
