"""Tests of the plant simulator. Run with: python -m unittest -v

Set the environment variable EMS_REGISTER_EXPORT to the path of a Modbus
register export (xlsx) of the real installation to compare the register map.
"""

import math
import os
import re
import socket
import struct
import threading
import unittest
import xml.etree.ElementTree as ElementTree
import zipfile

from plant import (
    COMPONENTS, HOST, LENGTH, SCENARIOS, EmsApi, Evse, Heater, ModbusError, ModbusServer, Plant, Scenario,
    SurplusReference)


def decode_float(registers):
    return struct.unpack(">f", struct.pack(">2H", *registers))[0]


def run(plant, seconds, dt=0.5, on_step=lambda: None):
    for _ in range(int(seconds / dt)):
        on_step()
        plant.step(dt)


def follow_surplus(plant, reference, time_constant=45.0, dt=0.5):
    """Minimal closed loop to check the formula: PT1 filter, first heater first."""
    state = {"filtered": 0.0}

    def on_step():
        surplus = reference.calculate(plant.consumers, plant.grid, plant.battery, round(plant.soc), dt)
        state["filtered"] += (surplus - state["filtered"]) * dt / time_constant
        remaining = max(0, round(state["filtered"]))
        for heater in plant.heaters:
            power = min(remaining, 9000)
            heater.write(6, 1000, [power])
            remaining -= power

    return on_step


class RegisterMapTest(unittest.TestCase):

    def setUp(self):
        self.plant = Plant(Scenario(soc=85))
        self.ems = EmsApi(self.plant)

    def test_addresses_of_sum(self):
        names = {address: value for address, (_, value, _) in self.ems.records.items()}
        for address, channel in ((302, "EssSoc"), (303, "EssActivePower"), (315, "GridActivePower"),
                                 (327, "ProductionActivePower"), (339, "ProductionDcActualPower"),
                                 (415, "EssDischargePower")):
            self.assertEqual(f"_sum/{channel}", names[address])

    def test_sum_only_keeps_addresses(self):
        reduced = EmsApi(self.plant, "sum")
        for address, record in reduced.records.items():
            self.assertEqual(self.ems.records[address], record)
        self.assertNotIn(500, reduced.records)

    def test_records_do_not_overlap(self):
        for (address, (type_, *_)), following in zip(sorted(self.ems.records.items()), sorted(self.ems.records)[1:]):
            self.assertLessEqual(address + LENGTH[type_], following)

    def test_values_and_undefined(self):
        run(self.plant, 60)
        self.assertEqual([85], self.ems.read(3, 302, 1))
        self.assertAlmostEqual(self.plant.battery, decode_float(self.ems.read(3, 415, 2)), delta=1)
        self.assertEqual([0x7FC0, 0], self.ems.read(3, 305, 2))
        # no AC-coupled PV
        self.assertTrue(math.isnan(decode_float(self.ems.read(3, 331, 2))))
        # outside of the map
        self.assertEqual([0xFFFF] * 3, self.ems.read(3, 9000, 3))

    def test_record_must_not_be_cut(self):
        with self.assertRaises(ModbusError):
            self.ems.read(3, 302, 2)

    def test_undefined_scenario(self):
        plant = Plant(Scenario(ems_undefined=(10, 20)))
        ems = EmsApi(plant)
        run(plant, 12)
        self.assertEqual([0xFFFF], ems.read(3, 302, 1))
        self.assertEqual([0x7FC0, 0], ems.read(3, 315, 2))
        run(plant, 10)
        self.assertEqual([50], ems.read(3, 302, 1))

    @unittest.skipUnless(os.environ.get("EMS_REGISTER_EXPORT"), "EMS_REGISTER_EXPORT is not set")
    def test_matches_export(self):
        compared = 0
        for address, name, type_, description in read_export(os.environ["EMS_REGISTER_EXPORT"]):
            with self.subTest(address=address, name=name):
                actual_type, value, channel = self.ems.records[address]
                self.assertEqual(type_, actual_type)
                if name.startswith(("Hash", "Length")):
                    self.assertEqual(int(description.strip('"'), 0), value)
                elif name == "Component-ID":
                    self.assertEqual(description.strip('"'), value)
                elif name == "Reserved":
                    self.assertIsNone(value)
                elif "/" in name:
                    self.assertTrue(channel)
                    self.assertEqual(name, value)
                compared += 1
        self.assertEqual(len(self.ems.records), compared)


def read_export(path):
    ns = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"
    with zipfile.ZipFile(path) as archive:
        strings = []
        if "xl/sharedStrings.xml" in archive.namelist():
            strings = ["".join(t.text or "" for t in item.iter(ns + "t"))
                       for item in ElementTree.fromstring(archive.read("xl/sharedStrings.xml"))]
        sheet = ElementTree.fromstring(archive.read("xl/worksheets/sheet1.xml"))
    for row in sheet.iter(ns + "row"):
        cells = {}
        for cell in row:
            column = re.match("[A-Z]+", cell.get("r")).group()
            value = cell.find(ns + "v")
            inline = cell.find(ns + "is")
            if value is not None:
                cells[column] = strings[int(value.text)] if cell.get("t") == "s" else value.text
            elif inline is not None:
                cells[column] = "".join(t.text or "" for t in inline.iter(ns + "t"))
        if cells.get("A", "").isdigit():
            yield int(cells["A"]), cells["B"], cells["C"], cells.get("D", "")


class PlantTest(unittest.TestCase):

    def test_energy_balance_in_all_scenarios(self):
        for name, scenario in SCENARIOS.items():
            with self.subTest(scenario=name):
                plant = Plant(scenario)
                plant.evse.write(16, 299, [16])
                for _ in range(1200):
                    plant.heaters[0].write(6, 1000, [3000])
                    plant.step(0.5)
                    self.assertAlmostEqual(plant.load, plant.pv + plant.battery + plant.grid, places=6)
                    self.assertTrue(0 <= plant.soc <= 100)

    def test_grid_is_balanced_to_zero(self):
        plant = Plant(Scenario(evse={"connected": False}))
        run(plant, 60)
        self.assertAlmostEqual(0, plant.grid, delta=30)
        self.assertAlmostEqual(-7500, plant.battery, delta=30)

    def test_hybrid_powers(self):
        plant = Plant(Scenario(evse={"connected": False}))
        run(plant, 60)
        # AC side of the hybrid inverter only supplies the house
        self.assertAlmostEqual(500, plant.published["_sum/EssActivePower"], delta=30)
        self.assertAlmostEqual(-7500, plant.published["_sum/EssDischargePower"], delta=30)
        self.assertEqual(8000, plant.published["_sum/ProductionDcActualPower"])

    def longest_unchanged_period(self, scenario, seconds=600):
        """Longest period without a change of grid, battery and PV power in whole watts."""
        plant = Plant(scenario)
        longest = unchanged = 0
        last = None
        for _ in range(seconds):
            run(plant, 1)
            values = [round(plant.published[f"_sum/{name}"]) for name in (
                "GridActivePower", "EssDischargePower", "ProductionDcActualPower")]
            unchanged = unchanged + 1 if values == last else 0
            longest = max(longest, unchanged)
            last = values
        return longest

    def test_house_noise_avoids_frozen_values(self):
        for soc in (50, 85, 100):
            with self.subTest(soc=soc):
                self.assertLess(self.longest_unchanged_period(Scenario(soc=soc)), 5)
        self.assertGreater(self.longest_unchanged_period(Scenario(house_noise=0)), 60)

    def test_house_noise_is_reproducible(self):
        plants = [Plant(Scenario()), Plant(Scenario())]
        for plant in plants:
            run(plant, 10)
            self.assertAlmostEqual(500, plant.house, delta=20)
        self.assertEqual(plants[0].house, plants[1].house)

    def test_frozen_scenario(self):
        self.assertGreaterEqual(self.longest_unchanged_period(SCENARIOS["ems-frozen"]), 179)

    def test_full_battery_exports(self):
        plant = Plant(Scenario(soc=99, evse={"connected": False}))
        run(plant, 60)
        self.assertLess(plant.grid, -5000)

    def test_measures_consumer_discharge(self):
        plant = Plant(Scenario(pv=lambda t: 0, evse={"connected": False}))
        run(plant, 60, on_step=lambda: plant.heaters[0].write(6, 1000, [3000]))
        self.assertGreater(plant.max_consumer_discharge, 50)


class HeaterTest(unittest.TestCase):

    def test_timeout(self):
        heater = Heater(timeout=60)
        heater.write(6, 1000, [6000])
        for _ in range(59):
            heater.step(1)
        self.assertEqual([6000], heater.read(3, 1000, 1))
        self.assertEqual([1], heater.read(3, 1077, 1))
        for _ in range(10):
            heater.step(1)
        self.assertEqual([0], heater.read(3, 1000, 1))
        self.assertEqual([4], heater.read(3, 1077, 1))
        self.assertEqual(1, heater.timeouts)

    def test_temperature_limit(self):
        heater = Heater(temperature=59.9, draw=0)
        for _ in range(600):
            heater.write(6, 1000, [9000])
            heater.step(1)
        self.assertEqual(0, heater.power)
        self.assertEqual([3], heater.read(3, 1077, 1))
        self.assertAlmostEqual(60, heater.temperature, delta=0.2)
        heater.temperature = 57
        heater.step(1)
        self.assertGreater(heater.power, 0)

    def test_limits_and_wear(self):
        heater = Heater()
        heater.write(6, 1000, [12000])
        for _ in range(20):
            heater.step(1)
        self.assertAlmostEqual(9000, heater.power, delta=1)
        self.assertEqual(0, heater.non_volatile_writes)
        heater.write(6, 1004, [120])
        self.assertEqual(1, heater.non_volatile_writes)
        with self.assertRaises(ModbusError):
            heater.read(3, 999, 2)


class EvseTest(unittest.TestCase):

    def charge(self, evse, seconds=30):
        for _ in range(seconds):
            evse.step(1)

    def test_set_points(self):
        evse = Evse()
        self.charge(evse)
        self.assertAlmostEqual(4140, evse.power, delta=2)
        evse.write(16, 299, [16])
        self.charge(evse)
        self.assertAlmostEqual(11040, evse.power, delta=2)
        self.assertEqual(divmod(round(evse.power * 100), 0x10000), tuple(evse.read(4, 120, 2)))
        evse.write(16, 332, [1])
        evse.step(1)
        self.assertEqual(0, evse.power)
        self.charge(evse)
        self.assertAlmostEqual(3680, evse.power, delta=2)
        evse.write(16, 337, [1])
        evse.step(1)
        self.assertEqual(0, evse.power)
        self.assertEqual([0], evse.read(3, 200, 1))

    def test_no_timeout(self):
        evse = Evse()
        evse.write(16, 299, [10])
        self.charge(evse, 3600)
        self.assertAlmostEqual(6900, evse.power, delta=2)

    def test_reboot_resets_volatile_current(self):
        evse = Evse()
        evse.write(16, 299, [16])
        evse.reboot()
        self.assertEqual([6], evse.read(3, 299, 1))
        self.assertEqual(0, evse.eeprom_writes)

    def test_car_full(self):
        evse = Evse(car_energy=59_990)
        self.charge(evse, 120)
        self.assertEqual(0, evse.power)
        self.assertEqual([4], evse.read(4, 100, 1))

    def test_serial_number(self):
        self.assertEqual(b"SIM000000000", struct.pack(">6H", *Evse().read(4, 304, 6)))

    def test_fc6_is_not_supported(self):
        with self.assertRaises(ModbusError):
            Evse().write(6, 299, [10])


class SurplusReferenceTest(unittest.TestCase):

    def test_below_threshold(self):
        reference = SurplusReference()
        # battery charge does not count
        self.assertEqual(-250, reference.calculate(0, 0, -5000, 50))
        # grid sell counts, grid buy and battery discharge reduce
        self.assertEqual(2750, reference.calculate(0, -3000, -5000, 50))
        self.assertEqual(1250, reference.calculate(3000, 1000, 500, 50))

    def test_above_threshold(self):
        reference = SurplusReference()
        self.assertEqual(5250, reference.calculate(0, 0, -7500, 80))
        self.assertEqual(5250, reference.calculate(5250, 0, -2250, 80))
        # discharge always reduces
        self.assertEqual(1750, reference.calculate(5000, 0, 1000, 80))

    def test_hysteresis(self):
        reference = SurplusReference()
        self.assertEqual(-250, reference.calculate(0, 0, -5000, 79))
        self.assertEqual(2750, reference.calculate(0, 0, -5000, 80))
        self.assertEqual(2750, reference.calculate(0, 0, -5000, 75))
        self.assertEqual(-250, reference.calculate(0, 0, -5000, 74))

    def test_reservation_ends_at_full_battery(self):
        reference = SurplusReference()
        self.assertEqual(750, reference.calculate(0, 0, -3000, 99))
        self.assertEqual(2750, reference.calculate(0, 0, -3000, 100))

    def test_no_reservation(self):
        self.assertEqual(4750, SurplusReference(reserved_charge_power=0).calculate(0, 0, -5000, 85))

    def test_battery_takes_less_than_reserved(self):
        reference = SurplusReference()
        for _ in range(59):
            self.assertEqual(4500, reference.calculate(4750, -1500, -500, 97))
        # reservation is reduced to the measured charge power
        self.assertEqual(4750 + 1500 - 250, reference.calculate(4750, -1500, -500, 97))
        # remaining export equals the reserve: stable
        for _ in range(600):
            self.assertEqual(6000, reference.calculate(6000, -250, -500, 97))
        # export ends: reservation returns by ramp
        self.assertEqual(5740, reference.calculate(6000, 0, -500, 97))

    def test_missing_values(self):
        for values in ((None, 0, 0, 50), (0, None, 0, 50), (0, 0, None, 50), (0, 0, 0, None)):
            self.assertIsNone(SurplusReference().calculate(*values))

    def test_closed_loop_keeps_reserved_charge_power(self):
        plant = Plant(Scenario(soc=85, evse={"connected": False}))
        run(plant, 600, on_step=follow_surplus(plant, SurplusReference()))
        self.assertAlmostEqual(5250, plant.consumers, delta=50)
        self.assertAlmostEqual(-2250, plant.battery, delta=50)

    def test_closed_loop_battery_first(self):
        plant = Plant(Scenario(soc=50, evse={"connected": False}))
        run(plant, 600, on_step=follow_surplus(plant, SurplusReference()))
        self.assertEqual(0, plant.consumers)
        self.assertAlmostEqual(-7500, plant.battery, delta=30)

    def test_closed_loop_battery_taper(self):
        plant = Plant(Scenario(soc=98.5, evse={"connected": False}))
        exported = []

        def on_step(follow=follow_surplus(plant, SurplusReference())):
            follow()
            if plant.time > 900:
                exported.append(-plant.grid)

        run(plant, 3600, on_step=on_step)
        self.assertLess(max(exported), 600)


class ServerTest(unittest.TestCase):

    def setUp(self):
        self.online = True
        self.plant = Plant(Scenario(soc=85))
        self.ems = EmsApi(self.plant)
        self.server = ModbusServer(0, self.ems, threading.Lock(), online=lambda: self.online).start()
        self.addCleanup(self.server.stop)

    def connect(self):
        client = socket.create_connection(self.server.server_address, timeout=2)
        self.addCleanup(client.close)
        return client

    def request(self, client, pdu):
        client.sendall(struct.pack(">HHHB", 7, 0, len(pdu) + 1, 1) + pdu)
        return client.recv(1024)[7:]

    def test_binds_to_localhost_only(self):
        self.assertEqual("127.0.0.1", HOST)
        self.assertEqual("127.0.0.1", self.server.server_address[0])

    def test_read_and_discarded_write(self):
        client = self.connect()
        self.assertEqual(b"\x03\x02\x62\x01", self.request(client, struct.pack(">BHH", 3, 0, 1)))
        before = self.ems.read(3, 1162, 2)
        write = struct.pack(">BHHBf", 16, 1162, 2, 4, 5000.0)
        self.assertEqual(write[:5], self.request(client, write))
        self.assertEqual(before, self.ems.read(3, 1162, 2))
        self.assertEqual(1, self.ems.write_attempts)

    def test_errors(self):
        client = self.connect()
        self.assertEqual(b"\x83\x02", self.request(client, struct.pack(">BHH", 3, 0, 127)))
        self.assertEqual(b"\x81\x01", self.request(client, struct.pack(">BHH", 1, 0, 1)))

    def test_outage(self):
        client = self.connect()
        self.request(client, struct.pack(">BHH", 3, 0, 1))
        self.online = False
        self.assertEqual(b"", client.recv(10))
        self.online = True
        self.assertEqual(b"\x03\x02\x62\x01", self.request(self.connect(), struct.pack(">BHH", 3, 0, 1)))


class ComponentsTest(unittest.TestCase):

    def test_sum_is_first(self):
        self.assertEqual("_sum", COMPONENTS[0][0])


if __name__ == "__main__":
    unittest.main()
