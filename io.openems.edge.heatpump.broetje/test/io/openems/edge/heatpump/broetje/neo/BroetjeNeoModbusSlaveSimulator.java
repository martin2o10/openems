package io.openems.edge.heatpump.broetje.neo;

import com.ghgande.j2mod.modbus.ModbusException;
import com.ghgande.j2mod.modbus.procimg.ProcessImage;
import com.ghgande.j2mod.modbus.procimg.Register;
import com.ghgande.j2mod.modbus.procimg.SimpleProcessImage;
import com.ghgande.j2mod.modbus.procimg.SimpleRegister;
import com.ghgande.j2mod.modbus.slave.ModbusSlaveFactory;

/**
 * Simulates the NEO-RKM Modbus register map of a Broetje BLW NEO heat pump, for
 * dry tests of {@code HeatPump.Broetje.Neo} against a local Edge.
 *
 * <p>
 * Serves the complete NEO register map on TCP port 1502, Unit-ID 1: input
 * registers (FC4) 10-75 with temperatures, status flags, energies and power;
 * holding registers (FC3 read / FC6 write with readback) 100 (operating mode),
 * 125 (power setpoint), 149/150 (grid operator lock).
 *
 * <p>
 * Start via {@link #main(String[])}; see
 * https://openems.github.io/openems.io/openems/latest/edge/implement.html
 *
 * <p>
 * In {@link #main(String[])} the operating hours and energy counters are
 * incremented continuously, consistent with the simulated power and COP;
 * {@link #createProcessImage()} keeps static start values for tests.
 */
public class BroetjeNeoModbusSlaveSimulator {

	public static final int PORT = 1502;
	private static final int UNIT_ID = 1;
	private static final int CONCURRENT_CONNECTIONS = 5;
	private static final int COUNTER_UPDATE_INTERVAL_MS = 5000;
	/** Simulated electric power [W] (input registers 70/71). */
	private static final int ELECTRIC_POWER_W = 1500;
	/**
	 * Simulated COP (input register 30 = 35, i.e. 3.5); thermal energy = COP x
	 * electric energy.
	 */
	private static final double COP = 3.5;
	/**
	 * Share of the electric energy going to space heating; the rest is DHWS
	 * (matches the start values 10/6 kWh).
	 */
	private static final double ELECTRIC_HEATING_SHARE = 10.0 / 16.0;

	/**
	 * Start the {@link BroetjeNeoModbusSlaveSimulator}.
	 *
	 * @param args the command line arguments
	 * @throws ModbusException on error
	 */
	public static void main(String[] args) throws ModbusException {
		// Start Modbus/TCP slave
		var image = createProcessImage();
		var slave = ModbusSlaveFactory.createTCPSlave(PORT, CONCURRENT_CONNECTIONS);
		slave.addProcessImage(UNIT_ID, image);
		slave.open();

		System.out.println("Broetje NEO Modbus slave simulator started. Port [" + PORT + "] Unit-ID [" + UNIT_ID + "]");

		// Continuously advance operating hours and energy counters
		startCounterUpdater(image);

		// Stop Modbus/TCP slave on shutdown
		Runtime.getRuntime().addShutdownHook(new Thread() {
			@Override
			public void run() {
				ModbusSlaveFactory.close();
				System.out.println("Broetje NEO Modbus slave simulator stopped.");
			}
		});

		// Wait forever
		while (true) {
			try {
				Thread.sleep(1000);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
		}
	}

	/**
	 * Creates the NEO-RKM register map as a {@link ProcessImage}.
	 *
	 * @return the {@link ProcessImage}
	 */
	public static ProcessImage createProcessImage() {
		var image = new SimpleProcessImage(UNIT_ID);

		// Input registers (FC4), temperatures in 0.1 °C - registers 10-14
		image.addInputRegister(10, new SimpleRegister(50)); // outdoor temperature
		image.addInputRegister(11, new SimpleRegister(480)); // domestic hot water temperature
		image.addInputRegister(12, new SimpleRegister(350)); // flow temperature
		image.addInputRegister(13, new SimpleRegister(300)); // return temperature
		image.addInputRegister(14, new SimpleRegister(420)); // buffer/storage temperature

		// Input registers 15-24: optional values, plausible here
		image.addInputRegister(15, new SimpleRegister(280)); // source flow temperature
		image.addInputRegister(16, new SimpleRegister(255)); // source return temperature
		image.addInputRegister(17, new SimpleRegister(85)); // suction gas temperature
		image.addInputRegister(18, new SimpleRegister(40)); // evaporation temperature
		image.addInputRegister(19, new SimpleRegister(460)); // condensation temperature
		image.addInputRegister(20, new SimpleRegister(650)); // hot gas temperature
		image.addInputRegister(21, new SimpleRegister(28)); // pressure 1
		image.addInputRegister(22, new SimpleRegister(190)); // pressure 2
		image.addInputRegister(23, new SimpleRegister(1)); // pump 1 active
		image.addInputRegister(24, new SimpleRegister(0)); // pump 2 inactive

		// Input registers 25/26/27: running, no fault, no defrost
		image.addInputRegister(25, new SimpleRegister(1)); // compressor running
		image.addInputRegister(26, new SimpleRegister(0)); // no device fault
		image.addInputRegister(27, new SimpleRegister(0)); // no defrost (4-way valve)

		// Input registers 28-41, like the HeatPumpBroetjeNeoImplTest scenario
		image.addInputRegister(28, new SimpleRegister(0)); // volume flow
		image.addInputRegister(29, new SimpleRegister(450)); // compressor speed [‰]
		image.addInputRegister(30, new SimpleRegister(35)); // COP [0.1] = 3.5, consistent with 1500 W / 5.2 kW
		image.addInputRegister(31, new SimpleRegister(0)); // fresh water temperature
		image.addInputRegister(32, new SimpleRegister(1)); // grid operator release
		image.addInputRegister(33, new SimpleRegister(0)); // delayed outdoor temperature
		image.addInputRegister(34, new SimpleRegister(450)); // return/storage setpoint [0.1 °C]
		image.addInputRegister(35, new SimpleRegister(0)); // mixer circuit setpoint 1
		image.addInputRegister(36, new SimpleRegister(0)); // mixer circuit setpoint 2
		image.addInputRegister(37, new SimpleRegister(0));
		image.addInputRegister(38, new SimpleRegister(0));
		image.addInputRegister(39, new SimpleRegister(0));
		image.addInputRegister(40, new SimpleRegister(0)); // expansion valve
		image.addInputRegister(41, new SimpleRegister(20)); // demand: space heating

		// Input registers 42-45: operating hours as UINT32 doublewords
		image.addInputRegister(42, new SimpleRegister(0)); // operating hours 1 high word
		image.addInputRegister(43, new SimpleRegister(1234)); // ... low word [h]
		image.addInputRegister(44, new SimpleRegister(0)); // operating hours 2 high word
		image.addInputRegister(45, new SimpleRegister(56)); // ... low word [h]

		// Input registers 60-75: energies as UINT32 doublewords, power, thermal power.
		// Start values are consistent: thermal = COP 3.5 x electric and totals = sum of
		// the splits
		// (electric 10 + 6 = 16 kWh, thermal 35 + 21 = 56 kWh)
		image.addInputRegister(60, new SimpleRegister(0)); // thermal energy heating [kWh] high word
		image.addInputRegister(61, new SimpleRegister(35)); // ... low word
		image.addInputRegister(62, new SimpleRegister(0)); // electric energy heating high word
		image.addInputRegister(63, new SimpleRegister(10)); // ... low word
		image.addInputRegister(64, new SimpleRegister(0)); // thermal energy DHWS high word
		image.addInputRegister(65, new SimpleRegister(21)); // ... low word
		image.addInputRegister(66, new SimpleRegister(0)); // electric energy DHWS high word
		image.addInputRegister(67, new SimpleRegister(6)); // ... low word
		image.addInputRegister(68, new SimpleRegister(0)); // total electric energy high word
		image.addInputRegister(69, new SimpleRegister(16)); // ... low word [kWh]
		image.addInputRegister(70, new SimpleRegister(0)); // electric power [W] high word
		image.addInputRegister(71, new SimpleRegister(ELECTRIC_POWER_W)); // ... low word
		image.addInputRegister(72, new SimpleRegister(0)); // total thermal energy high word
		image.addInputRegister(73, new SimpleRegister(56)); // ... low word [kWh]
		image.addInputRegister(74, new SimpleRegister(0)); // thermal power [0.1 kW] high word
		image.addInputRegister(75, new SimpleRegister(52)); // ... low word = 5.2 kW

		// Holding registers (FC3 read / FC6 write with readback)
		image.addRegister(100, new SimpleRegister(1)); // operating mode: automatic
		image.addRegister(125, new SimpleRegister(0)); // power setpoint [W], writable
		image.addRegister(149, new SimpleRegister(0)); // grid operator release value, writable
		image.addRegister(150, new SimpleRegister(0)); // grid operator release activate, writable

		// Holding registers 101-106: holding values
		for (int address = 101; address <= 106; address++) {
			image.addRegister(address, new SimpleRegister(address * 10));
		}
		// Holding register 117/127: external request
		image.addRegister(117, new SimpleRegister(0));
		image.addRegister(127, new SimpleRegister(0));
		// Holding register 126: compressor speed setpoint [‰]
		image.addRegister(126, new SimpleRegister(450));
		// Holding registers 129-134: external sensor overrides
		for (int address = 129; address <= 134; address++) {
			image.addRegister(address, new SimpleRegister(0));
		}
		// Holding registers 147/148: second stage
		image.addRegister(147, new SimpleRegister(0));
		image.addRegister(148, new SimpleRegister(0));
		return image;
	}

	/**
	 * Starts a daemon thread that continuously increments the operating hours and
	 * the energy counters of the given image: every
	 * {@link #COUNTER_UPDATE_INTERVAL_MS} ms the energies advance by
	 * {@code E += P x dt} with the simulated electric power, thermal energy =
	 * {@link #COP} x electric energy and totals = sum of the splits. Only used in
	 * {@link #main(String[])}; {@link #createProcessImage()} keeps static start
	 * values for tests.
	 *
	 * @param image the {@link ProcessImage} to update
	 */
	private static void startCounterUpdater(ProcessImage image) {
		// held references to the UINT32 doubleword registers
		var hours1High = (SimpleRegister) image.getInputRegister(42);
		var hours1Low = (SimpleRegister) image.getInputRegister(43);
		var hours2High = (SimpleRegister) image.getInputRegister(44);
		var hours2Low = (SimpleRegister) image.getInputRegister(45);
		var thermalHeatingHigh = (SimpleRegister) image.getInputRegister(60);
		var thermalHeatingLow = (SimpleRegister) image.getInputRegister(61);
		var electricHeatingHigh = (SimpleRegister) image.getInputRegister(62);
		var electricHeatingLow = (SimpleRegister) image.getInputRegister(63);
		var thermalDhwsHigh = (SimpleRegister) image.getInputRegister(64);
		var thermalDhwsLow = (SimpleRegister) image.getInputRegister(65);
		var electricDhwsHigh = (SimpleRegister) image.getInputRegister(66);
		var electricDhwsLow = (SimpleRegister) image.getInputRegister(67);
		var electricTotalHigh = (SimpleRegister) image.getInputRegister(68);
		var electricTotalLow = (SimpleRegister) image.getInputRegister(69);
		var thermalTotalHigh = (SimpleRegister) image.getInputRegister(72);
		var thermalTotalLow = (SimpleRegister) image.getInputRegister(73);

		var updater = new Thread(() -> {
			var hours1 = readUint32(hours1High, hours1Low);
			var hours2 = readUint32(hours2High, hours2Low);
			var electricHeatingKwh = readUint32(electricHeatingHigh, electricHeatingLow);
			var electricDhwsKwh = readUint32(electricDhwsHigh, electricDhwsLow);
			long lastNanos = System.nanoTime();
			while (!Thread.currentThread().isInterrupted()) {
				try {
					Thread.sleep(COUNTER_UPDATE_INTERVAL_MS);
				} catch (InterruptedException _) {
					Thread.currentThread().interrupt();
					break;
				}
				var now = System.nanoTime();
				var dtSeconds = (now - lastNanos) / 1_000_000_000.0;
				lastNanos = now;

				// operating hours [h] advance with the runtime
				hours1 += dtSeconds / 3600.0;
				hours2 += dtSeconds / 3600.0;

				// energies [kWh] advance with the simulated power; thermal = COP x electric
				var deltaElectricKwh = ELECTRIC_POWER_W * dtSeconds / 3_600_000.0;
				electricHeatingKwh += deltaElectricKwh * ELECTRIC_HEATING_SHARE;
				electricDhwsKwh += deltaElectricKwh * (1.0 - ELECTRIC_HEATING_SHARE);

				writeUint32(hours1High, hours1Low, hours1);
				writeUint32(hours2High, hours2Low, hours2);
				var thermalHeatingKwh = COP * electricHeatingKwh;
				writeUint32(thermalHeatingHigh, thermalHeatingLow, thermalHeatingKwh);
				writeUint32(electricHeatingHigh, electricHeatingLow, electricHeatingKwh);
				var thermalDhwsKwh = COP * electricDhwsKwh;
				writeUint32(thermalDhwsHigh, thermalDhwsLow, thermalDhwsKwh);
				writeUint32(electricDhwsHigh, electricDhwsLow, electricDhwsKwh);
				writeUint32(electricTotalHigh, electricTotalLow, electricHeatingKwh + electricDhwsKwh);
				writeUint32(thermalTotalHigh, thermalTotalLow, thermalHeatingKwh + thermalDhwsKwh);
			}
		}, "broetje-neo-simulator-counters");
		updater.setDaemon(true);
		updater.start();
	}

	/**
	 * Reads a UINT32 doubleword (high word, low word) as an unsigned value.
	 *
	 * @param high the high word register
	 * @param low  the low word register
	 * @return the unsigned 32 bit value
	 */
	private static double readUint32(Register high, Register low) {
		return ((high.getValue() & 0xFFFFL) << 16) | (low.getValue() & 0xFFFFL);
	}

	/**
	 * Writes a value as a UINT32 doubleword (high word, low word), with wraparound
	 * at 2^32.
	 *
	 * @param high  the high word register
	 * @param low   the low word register
	 * @param value the value to write
	 */
	private static void writeUint32(Register high, Register low, double value) {
		var v = (long) value & 0xFFFFFFFFL;
		high.setValue((int) ((v >>> 16) & 0xFFFF));
		low.setValue((int) (v & 0xFFFF));
	}

	private BroetjeNeoModbusSlaveSimulator() {
	}
}
