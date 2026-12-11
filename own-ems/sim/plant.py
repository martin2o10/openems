"""Closed-loop plant simulator for the surplus controller.

Simulates a house with a hybrid inverter (DC-coupled PV and battery), an
existing OpenEMS Edge that balances the grid to zero, two AC-THOR 9s and one
go-e charger. Every device speaks Modbus/TCP like the original.

The simulator uses the Python standard library only and always binds to
127.0.0.1. It never connects to anything.

Usage: python plant.py --help
"""

import argparse
import csv
import math
import random
import socketserver
import struct
import sys
import threading
import time
from dataclasses import dataclass, field

HOST = "127.0.0.1"
PORT_EMS = 15020
PORTS_HEATER = (15021, 15022)
PORT_EVSE = 15023

# --------------------------------------------------------------------------
# Modbus/TCP server
# --------------------------------------------------------------------------

ILLEGAL_FUNCTION = 1
ILLEGAL_ADDRESS = 2
MAX_READ_REGISTERS = 126


class ModbusError(Exception):
    def __init__(self, code):
        super().__init__(f"Modbus exception {code}")
        self.code = code


class _Handler(socketserver.BaseRequestHandler):
    def _receive(self, length):
        data = b""
        while len(data) < length:
            chunk = self.request.recv(length - len(data))
            if not chunk:
                raise ConnectionError
            data += chunk
        return data

    def handle(self):
        self.request.settimeout(0.5)
        while not self.server.stopping:
            if not self.server.online():
                return
            try:
                header = self._receive(7)
            except TimeoutError:
                continue
            except OSError:
                return
            try:
                transaction, _, length, unit = struct.unpack(">HHHB", header)
                pdu = self._receive(length - 1)
                if not self.server.online():
                    return
                response = self.server.process(pdu)
                self.request.sendall(struct.pack(">HHHB", transaction, 0, len(response) + 1, unit) + response)
            except OSError:
                return


class ModbusServer(socketserver.ThreadingTCPServer):
    """Serves one device. The device provides `read` and `write`."""

    daemon_threads = True
    allow_reuse_address = sys.platform != "win32"

    def __init__(self, port, device, lock, online=lambda: True):
        super().__init__((HOST, port), _Handler)
        self.device = device
        self.lock = lock
        self.online = online
        self.stopping = False

    def start(self):
        threading.Thread(target=self.serve_forever, kwargs={"poll_interval": 0.1}, daemon=True).start()
        return self

    def stop(self):
        self.stopping = True
        self.shutdown()
        self.server_close()

    def process(self, pdu):
        function = pdu[0]
        try:
            with self.lock:
                if function in (3, 4):
                    address, count = struct.unpack(">HH", pdu[1:5])
                    if not 1 <= count <= MAX_READ_REGISTERS:
                        raise ModbusError(ILLEGAL_ADDRESS)
                    registers = self.device.read(function, address, count)
                    return struct.pack(">BB", function, count * 2) + struct.pack(f">{count}H", *registers)
                if function == 6:
                    address, value = struct.unpack(">HH", pdu[1:5])
                    self.device.write(function, address, [value])
                    return pdu[:5]
                if function == 16:
                    address, count = struct.unpack(">HH", pdu[1:5])
                    values = list(struct.unpack(f">{count}H", pdu[6:6 + count * 2]))
                    self.device.write(function, address, values)
                    return pdu[:5]
                raise ModbusError(ILLEGAL_FUNCTION)
        except ModbusError as e:
            return struct.pack(">BB", function | 0x80, e.code)


# --------------------------------------------------------------------------
# Register map of the existing OpenEMS Edge
# --------------------------------------------------------------------------

UINT16, ENUM16 = "uint16", "enum16"
UINT32, UINT64 = "uint32", "uint64"
FLOAT32, FLOAT64 = "float32", "float64"
STRING16 = "string16"

LENGTH = {UINT16: 1, ENUM16: 1, UINT32: 2, UINT64: 4, FLOAT32: 2, FLOAT64: 4, STRING16: 16}
UNDEFINED = {
    UINT16: b"\xff" * 2,
    ENUM16: b"\xff" * 2,
    UINT32: b"\xff" * 4,
    UINT64: b"\xff" * 8,
    FLOAT32: struct.pack(">f", math.nan),
    FLOAT64: struct.pack(">d", math.nan),
    STRING16: bytes(32),
}


def encode(type_, value):
    """Encodes a value to a list of registers; `None` is 'undefined'."""
    if value is None:
        data = UNDEFINED[type_]
    elif type_ == STRING16:
        data = value.encode("ascii")[:32].ljust(32, b"\0")
    else:
        fmt = {UINT16: ">H", ENUM16: ">H", UINT32: ">I", UINT64: ">Q", FLOAT32: ">f", FLOAT64: ">d"}[type_]
        data = struct.pack(fmt, value if type_ in (FLOAT32, FLOAT64) else int(round(value)))
    return list(struct.unpack(f">{len(data) // 2}H", data))


SUM_RECORDS = [
    (0, UINT16, "EssSoc"),
    (1, FLOAT32, "EssActivePower"),
    (3, FLOAT32, None),
    (5, FLOAT32, None),
    (7, FLOAT32, "EssReactivePower"),
    (9, FLOAT32, None),
    (11, FLOAT32, None),
    (13, FLOAT32, "GridActivePower"),
    (15, FLOAT32, "GridMinActivePower"),
    (17, FLOAT32, "GridMaxActivePower"),
    (19, FLOAT32, None),
    (21, FLOAT32, None),
    (23, FLOAT32, None),
    (25, FLOAT32, "ProductionActivePower"),
    (27, FLOAT32, "ProductionMaxActivePower"),
    (29, FLOAT32, "ProductionAcActivePower"),
    (31, FLOAT32, None),
    (33, FLOAT32, None),
    (35, FLOAT32, None),
    (37, FLOAT32, "ProductionDcActualPower"),
    (39, FLOAT32, None),
    (41, FLOAT32, "ConsumptionActivePower"),
    (43, FLOAT32, "ConsumptionMaxActivePower"),
    (45, FLOAT32, None),
    (47, FLOAT32, None),
    (49, FLOAT64, "EssActiveChargeEnergy"),
    (53, FLOAT64, "EssActiveDischargeEnergy"),
    (57, FLOAT64, "GridBuyActiveEnergy"),
    (61, FLOAT64, "GridSellActiveEnergy"),
    (65, FLOAT64, "ProductionActiveEnergy"),
    (69, FLOAT64, "ProductionAcActiveEnergy"),
    (73, FLOAT64, "ProductionDcActiveEnergy"),
    (77, FLOAT64, "ConsumptionActiveEnergy"),
    (81, FLOAT64, "EssDcChargeEnergy"),
    (85, FLOAT64, "EssDcDischargeEnergy"),
    (89, FLOAT32, "EssActivePowerL1"),
    (91, FLOAT32, "EssActivePowerL2"),
    (93, FLOAT32, "EssActivePowerL3"),
    (95, FLOAT32, "GridActivePowerL1"),
    (97, FLOAT32, "GridActivePowerL2"),
    (99, FLOAT32, "GridActivePowerL3"),
    (101, FLOAT32, "ProductionAcActivePowerL1"),
    (103, FLOAT32, "ProductionAcActivePowerL2"),
    (105, FLOAT32, "ProductionAcActivePowerL3"),
    (107, FLOAT32, "ConsumptionActivePowerL1"),
    (109, FLOAT32, "ConsumptionActivePowerL2"),
    (111, FLOAT32, "ConsumptionActivePowerL3"),
    (113, FLOAT32, "EssDischargePower"),
    (115, ENUM16, "GridMode"),
    (116, FLOAT32, "GridModeOffGridTime"),
    (118, FLOAT32, "EssCapacity"),
]

METER_RECORDS = (
    [(0, FLOAT32, "Frequency"), (2, UINT32, None), (4, UINT32, None)]
    + [(6 + 2 * i, FLOAT32, name) for i, name in enumerate((
        "ActivePower", "ReactivePower", "ActiveProductionEnergy", "ActiveConsumptionEnergy", "Voltage", "Current"))]
    + [(offset, UINT32, None) for offset in range(18, 100, 2)]
    + [(100 + 2 * i, FLOAT32, name + phase) for i, (name, phase) in enumerate(
        (name, phase)
        for name in ("ActivePower", "ReactivePower", "Voltage", "Current", "ActiveProductionEnergy",
                     "ActiveConsumptionEnergy")
        for phase in ("L1", "L2", "L3"))]
)

BATTERY_RECORDS = [(0, UINT16, "Soc"), (1, UINT16, "Soh")] + [
    (2 + 2 * i, FLOAT32, name) for i, name in enumerate((
        "Voltage", "Current", "Capacity", "ChargeMaxVoltage", "ChargeMaxCurrent", "DischargeMinVoltage",
        "DischargeMaxCurrent", "MinCellTemperature", "MaxCellTemperature", "MinCellVoltage", "MaxCellVoltage",
        "InnerResistance"))]

CHARGER_RECORDS = [
    (0, FLOAT32, "ActualPower"),
    (2, FLOAT64, "ActualEnergy"),
    (6, FLOAT32, "Voltage"),
    (8, FLOAT32, "Current"),
]

ESS_RECORDS = [(0, UINT16, "Soc"), (1, UINT16, "GridMode")] + [
    (2 + 2 * i, FLOAT32, name) for i, name in enumerate((
        "ActivePower", "ReactivePower", "MinCellVoltage", "MaxCellVoltage", "MinCellTemperature",
        "MaxCellTemperature", "Capacity", "MaxApparentPower"))]

MANAGED_ESS_RECORDS = (
    [(0, FLOAT32, "MinimumPowerSetPoint"), (2, FLOAT32, "MaximumPowerSetPoint")]
    + [(offset, FLOAT32, None) for offset in range(4, 16, 2)]
    + [(16, FLOAT32, "AvailableChargeEnergy"), (18, FLOAT32, "AvailableDischargeEnergy")]
)

RELAY_RECORDS = [(i, UINT16, f"Relay{i + 1}") for i in range(8)]

COMPONENT_NATURE = (0xB3DC, 80, [(0, ENUM16, "State")])

# Component-ID -> list of natures (hash, length, records), in the order of the
# real installation. Implementation-specific natures without records are known
# by their hash only.
COMPONENTS = [
    ("_sum", [(0x462B, 220, SUM_RECORDS)]),
    ("meter0", [(0xEBB8, 200, METER_RECORDS), (0x1B98, 100, [])]),
    ("ctrlApiModbusTcp0", [(0x7527, 100, [])]),
    ("ctrlBalancing0", [(0xB8B0, 100, [(0, FLOAT32, "SetGridActivePower")])]),
    ("meter2", [(0xEBB8, 200, METER_RECORDS), (0x1F6A, 100, [])]),
    ("battery0", [(0x45ED, 100, BATTERY_RECORDS), (0xF5DE, 100, [])]),
    ("charger10", [(0x52DA, 100, CHARGER_RECORDS)]),
    ("charger11", [(0x52DA, 100, CHARGER_RECORDS)]),
    ("ess0", [(0x42EE, 100, ESS_RECORDS), (0xA3ED, 100, MANAGED_ESS_RECORDS)]),
    ("io0", [(0x4C47, 100, RELAY_RECORDS)]),
]


class EmsApi:
    """Read-only Modbus/TCP-Api of the existing Edge.

    Behaves like `Controller.Api.ModbusTcp.ReadOnly`: write requests are
    confirmed, but discarded. They are counted, because our own Edge must never
    send any.
    """

    FIRST_COMPONENT_ADDRESS = 200

    def __init__(self, plant, components="all"):
        self.plant = plant
        self.write_attempts = 0
        self.records = {}
        self._add(0, UINT16, 0x6201)
        self._add(1, UINT16, 199)
        for address, value in ((2, 2026), (3, 12), (4, 1)):
            self._add(address, UINT16, value)
        for address, value in ((5, "Simulator"), (21, "Simulator"), (37, ""), (53, ""), (69, ""), (85, "sim0")):
            self._add(address, STRING16, value)
        self._add(101, UINT64, "_meta/SystemTimeUtc", channel=True)

        address = self.FIRST_COMPONENT_ADDRESS
        for component_id, natures in COMPONENTS:
            if components == "sum" and component_id != "_sum":
                continue
            address = self._add_component(address, component_id, [COMPONENT_NATURE, *natures])

    def _add(self, address, type_, value, channel=False):
        self.records[address] = (type_, value, channel)

    def _add_component(self, start, component_id, natures):
        # The first nature starts 20 registers after the component
        self._add(start, STRING16, component_id)
        address = start + 20
        for hash_, length, records in natures:
            self._add(address, UINT16, hash_)
            self._add(address + 1, UINT16, length)
            for offset, type_, name in records:
                self._add(address + 2 + offset, type_, f"{component_id}/{name}" if name else None, channel=True)
            address += length
        # The original does not count the 20 header registers: the next component
        # starts inside the unused end of the last nature block
        length = address - start - 20
        self._add(start + 16, UINT16, length)
        return start + length

    def read(self, _function, address, count):
        result = []
        while len(result) < count:
            type_, value, channel = self.records.get(address + len(result), (UINT16, None, False))
            result += encode(type_, self.plant.published.get(value) if channel else value)
        if len(result) > count:
            # A record must not be cut
            raise ModbusError(ILLEGAL_ADDRESS)
        return result

    def write(self, _function, _address, _values):
        self.write_attempts += 1


# --------------------------------------------------------------------------
# AC-THOR 9s
# --------------------------------------------------------------------------

@dataclass
class Heater:
    """my-PV AC-THOR 9s with one buffer tank on Temp 1.

    ASSUMPTION: after the power timeout (register 1004) the device turns off.
    The manufacturer documentation does not specify this.
    """

    temperature: float = 45.0
    max_temperature: float = 60.0
    volume: float = 800.0  # [l]
    draw: float = 400.0  # constant heat demand [W]
    timeout: float = 60.0
    switch_on_difference: float = 3.0
    max_power: int = 9000
    setpoint: int = 0
    power: float = 0.0
    since_write: float = math.inf
    satisfied: bool = False
    timeouts: int = 0
    non_volatile_writes: int = 0

    FIRST, LAST = 1000, 1084
    VOLATILE = frozenset((1000, 1009, 1010, 1011, 1012, 1078, 1079, 1080))
    WRITABLE = {1002: "max_temperature", 1004: "timeout", 1014: "max_power"}

    def step(self, dt):
        was_timed_out = self.since_write > self.timeout
        self.since_write += dt
        if self.timed_out and not was_timed_out:
            self.timeouts += 1
        if self.temperature >= self.max_temperature:
            self.satisfied = True
        elif self.temperature <= self.max_temperature - self.switch_on_difference:
            self.satisfied = False
        target = 0 if self.timed_out or self.satisfied else max(0, min(self.setpoint, self.max_power))
        self.power += (target - self.power) * min(1.0, dt / 1.0)
        if abs(self.power) < 1:
            self.power = 0.0
        # 1.163 Wh per litre and Kelvin
        self.temperature += (self.power - self.draw) * dt / 3600 / (self.volume * 1.163)

    @property
    def timed_out(self):
        return self.since_write > self.timeout

    @property
    def operation_state(self):
        if self.satisfied:
            return 3
        if self.timed_out:
            return 4
        return 1 if self.power > 0 else 0

    def read(self, _function, address, count):
        if address < self.FIRST or address + count - 1 > self.LAST:
            raise ModbusError(ILLEGAL_ADDRESS)
        phase = round(self.power / 3)
        values = {
            1000: round(self.power),
            1001: round(self.temperature * 10),
            1002: round(self.max_temperature * 10),
            1003: 9 if self.power > 0 else 0,
            1004: round(self.timeout),
            1014: self.max_power,
            1061: 230, 1067: 230, 1072: 230,
            1062: round(phase / 23), 1068: round(phase / 23), 1073: round(phase / 23),
            1074: phase, 1075: phase, 1076: phase,
            1077: self.operation_state,
            1082: round(self.power),
        }
        return [values.get(a, 0) & 0xFFFF for a in range(address, address + count)]

    def write(self, _function, address, values):
        for a, value in enumerate(values, address):
            if not self.FIRST <= a <= self.LAST:
                raise ModbusError(ILLEGAL_ADDRESS)
            if a not in self.VOLATILE:
                self.non_volatile_writes += 1
            if a == 1000:
                self.setpoint = value
                self.since_write = 0.0
            elif a in self.WRITABLE:
                setattr(self, self.WRITABLE[a], value / 10 if a == 1002 else value)


# --------------------------------------------------------------------------
# go-e
# --------------------------------------------------------------------------

@dataclass
class Evse:
    """go-e Gemini with one car.

    There is no timeout: the last set-point stays active, because the
    manufacturer documents none. ASSUMPTION: the car state is 'complete' (4)
    while a connected car is stopped or full.
    """

    connected: bool = True
    car_capacity: float = 60_000.0  # [Wh]
    car_energy: float = 20_000.0  # [Wh]
    hardware_max: int = 16
    current: int = 6  # register 299, volatile
    current_eeprom: int = 6  # register 300
    phase_mode: int = 2  # 0 auto, 1 single-phase, 2 three-phase
    force_state: int = 0  # 0 neutral, 1 off, 2 on
    power: float = 0.0
    total_energy: float = 0.0
    phase_switch_pause: float = 0.0
    eeprom_writes: int = 0

    @property
    def phases(self):
        return 1 if self.phase_mode == 1 else 3

    @property
    def allow(self):
        return self.force_state != 1

    @property
    def full(self):
        return self.car_energy >= self.car_capacity

    def step(self, dt):
        self.phase_switch_pause = max(0.0, self.phase_switch_pause - dt)
        charging = self.connected and self.allow and not self.full and self.phase_switch_pause == 0
        target = min(self.current, self.hardware_max) * 230 * self.phases if charging else 0
        # Cars follow within a few seconds, but stop immediately
        self.power = target if target < self.power else self.power + (target - self.power) * min(1.0, dt / 3.0)
        energy = self.power * dt / 3600
        self.car_energy += energy
        self.total_energy += energy

    def reboot(self):
        self.current = self.current_eeprom

    def read(self, function, address, count):
        values = self._input_registers() if function == 4 else self._holding_registers()
        if any(a not in values for a in (address, address + count - 1)):
            raise ModbusError(ILLEGAL_ADDRESS)
        return [values.get(a, 0) for a in range(address, address + count)]

    def _input_registers(self):
        car_state = 1 if not self.connected else 2 if self.power > 0 else 4
        active = [i < self.phases and self.power > 0 for i in range(3)]
        result = {100: car_state, 107: 0, 205: 0b111000 | sum(1 << i for i, a in enumerate(active) if a)}
        result.update(zip(range(105, 107), struct.unpack(">2H", b"59.4")))
        result.update(zip(range(304, 310), struct.unpack(">6H", b"SIM000000000")))

        def add(address, value):
            # 32-bit values: high word first
            result[address], result[address + 1] = divmod(round(value), 0x10000)

        phase_power = self.power / self.phases
        for i in range(3):
            add(108 + 2 * i, 230)
            add(114 + 2 * i, phase_power / 23 if active[i] else 0)  # 0.1 A
            add(146 + 2 * i, phase_power / 100 if active[i] else 0)  # 0.1 kW
            add(152 + 2 * i, 100 if active[i] else 0)
        add(120, self.power * 100)  # 0.01 W
        add(128, self.total_energy / 100)  # 0.1 kWh
        add(144, 0)
        return result

    def _holding_registers(self):
        return {
            200: int(self.allow),
            211: self.hardware_max,
            299: self.current,
            300: self.current_eeprom,
            332: self.phase_mode,
            337: self.force_state,
        }

    def write(self, function, address, values):
        if function == 6:
            raise ModbusError(ILLEGAL_FUNCTION)
        for a, value in enumerate(values, address):
            if a == 299 and 6 <= value <= 32:
                self.current = value
            elif a == 300 and 6 <= value <= 32:
                self.current = self.current_eeprom = value
                self.eeprom_writes += 1
            elif a == 332 and value in (0, 1, 2):
                if value != self.phase_mode:
                    self.phase_switch_pause = 5.0
                self.phase_mode = value
            elif a == 337 and value in (0, 1, 2):
                self.force_state = value
            else:
                raise ModbusError(ILLEGAL_ADDRESS)


# --------------------------------------------------------------------------
# Plant
# --------------------------------------------------------------------------

@dataclass
class Scenario:
    """Environment of the plant. Times are seconds since start."""

    pv: callable = lambda t: 8000.0
    house: callable = lambda t: 500.0
    # Amplitude of the noise on the house load [W]. Without noise all values are
    # constant and look like a frozen Edge.
    house_noise: float = 20.0
    soc: float = 50.0
    ems_offline: tuple = ()  # (from, to)
    ems_undefined: tuple = ()  # (from, to)
    ems_frozen: tuple = ()  # (from, to); answers with old values
    heater: dict = field(default_factory=dict)
    evse: dict = field(default_factory=dict)


def _day(t):
    """PV power of a sunny day; starts at 06:00 and ends at 20:00."""
    return max(0.0, 12_000 * math.sin(math.pi * t / (14 * 3600)))


def _clouds(t):
    return 9000.0 if t % 600 < 420 else 2000.0


def _rising(t):
    """The surplus is not sufficient for the charger in the beginning."""
    return 5000.0 if t < 300 else 8000.0


SCENARIOS = {
    "sunny": Scenario(pv=_day, soc=30),
    "clouds": Scenario(pv=_clouds, soc=85),
    "ems-outage": Scenario(soc=85, ems_offline=(240, 420)),
    "ems-undefined": Scenario(soc=85, ems_undefined=(240, 420)),
    "ems-frozen": Scenario(soc=85, ems_frozen=(300, 480)),
    "car-full": Scenario(soc=85, evse={"car_energy": 59_950.0}),
    "buffer-warm": Scenario(soc=85, heater={"temperature": 59.95}, evse={"connected": False}),
    "evse-below-minimum": Scenario(pv=_rising, soc=85),
    "reserved-charge": Scenario(soc=85),
    "battery-taper": Scenario(soc=98.5),
}


class Plant:
    """Energy balance of the house. Signs follow OpenEMS.

    Grid: positive = buy. Battery: positive = discharge.
    """

    INVERTER_MAX = 15_000.0
    CHARGE_MAX = 10_000.0
    DISCHARGE_MAX = 10_000.0
    CAPACITY = 22_000.0
    EMS_CYCLE = 1.0
    MIN_SOC = 5.0
    # Discharge below this power is a control deviation, not a real discharge
    DISCHARGE_TOLERANCE = 100.0

    def __init__(self, scenario):
        self.scenario = scenario
        self.time = 0.0
        self._random = random.Random(0)  # reproducible noise
        self.soc = float(scenario.soc)
        self.heaters = [Heater(**scenario.heater), Heater(**scenario.heater)]
        self.evse = Evse(**scenario.evse)
        self.pv = scenario.pv(0)
        self.house = self._house_load()
        self.battery = 0.0
        self.grid = 0.0
        self.energy = dict.fromkeys(
            ("buy", "sell", "pv", "consumption", "charge", "discharge", "ac_charge", "ac_discharge"), 0.0)
        self.max_consumer_discharge = 0.0  # longest period with consumers fed by the battery [s]
        self._consumer_discharge = 0.0
        self._since_publish = math.inf
        self.published = {}
        self.step(0.0)

    @property
    def consumers(self):
        return self.evse.power + sum(h.power for h in self.heaters)

    @property
    def load(self):
        return self.house + self.consumers

    def _active(self, period):
        return bool(period) and period[0] <= self.time < period[1]

    @property
    def ems_online(self):
        return not self._active(self.scenario.ems_offline)

    @property
    def charge_limit(self):
        """Full power up to 95 %, then linear down to zero at 100 %."""
        return self.CHARGE_MAX * max(0.0, min(1.0, (100 - self.soc) / 5))

    def _house_load(self):
        noise = self.scenario.house_noise
        return max(0.0, self.scenario.house(self.time) + self._random.uniform(-noise, noise))

    def step(self, dt):
        self.time += dt
        available_pv = self.scenario.pv(self.time)
        self.house = self._house_load()
        for device in (*self.heaters, self.evse):
            device.step(dt)

        # The existing Edge balances the grid to zero within a few seconds
        target = self.load - available_pv
        battery = self.battery + (target - self.battery) * min(1.0, dt / 2.0)
        discharge_limit = self.DISCHARGE_MAX if self.soc > self.MIN_SOC else 0.0
        battery = max(-self.charge_limit, min(discharge_limit, battery))
        # AC side of the hybrid inverter is limited; excess PV is curtailed
        self.battery = max(-self.charge_limit, min(battery, self.INVERTER_MAX - available_pv))
        self.pv = min(available_pv, self.INVERTER_MAX - self.battery)
        self.grid = self.load - self.pv - self.battery

        self.soc = max(0.0, min(100.0, self.soc - self.battery * dt / 3600 / self.CAPACITY * 100))
        self._count_energy(dt)
        self._measure_discharge(dt)

        self._since_publish += dt
        if self._since_publish >= self.EMS_CYCLE:
            self._since_publish = 0.0
            if not self._active(self.scenario.ems_frozen):
                self.published = self._publish()

    def _count_energy(self, dt):
        ac = self.pv + self.battery
        for name, power in (
                ("buy", self.grid), ("sell", -self.grid), ("pv", self.pv), ("consumption", self.load),
                ("charge", -self.battery), ("discharge", self.battery), ("ac_charge", -ac), ("ac_discharge", ac)):
            self.energy[name] += max(0.0, power) * dt / 3600

    def _measure_discharge(self, dt):
        if self.battery > self.DISCHARGE_TOLERANCE and self.consumers > self.DISCHARGE_TOLERANCE:
            self._consumer_discharge += dt
            self.max_consumer_discharge = max(self.max_consumer_discharge, self._consumer_discharge)
        else:
            self._consumer_discharge = 0.0

    def _publish(self):
        """Values of the process image of the existing Edge."""
        result = {"_meta/SystemTimeUtc": int(time.time())}
        if self._active(self.scenario.ems_undefined):
            return result
        ess_ac = self.pv + self.battery
        energy = self.energy
        components = {
            "_sum": {
                "State": 0,
                "EssSoc": self.soc,
                "EssActivePower": ess_ac,
                "EssReactivePower": 0,
                "GridActivePower": self.grid,
                "ProductionActivePower": self.pv,
                "ProductionDcActualPower": self.pv,
                "ConsumptionActivePower": self.load,
                "EssActiveChargeEnergy": energy["ac_charge"],
                "EssActiveDischargeEnergy": energy["ac_discharge"],
                "GridBuyActiveEnergy": energy["buy"],
                "GridSellActiveEnergy": energy["sell"],
                "ProductionActiveEnergy": energy["pv"],
                "ProductionDcActiveEnergy": energy["pv"],
                "ConsumptionActiveEnergy": energy["consumption"],
                "EssDcChargeEnergy": energy["charge"],
                "EssDcDischargeEnergy": energy["discharge"],
                **_phases("EssActivePower", ess_ac / 3),
                **_phases("GridActivePower", self.grid / 3),
                **_phases("ConsumptionActivePower", self.load / 3),
                "EssDischargePower": self.battery,
                "GridMode": 1,
                "GridModeOffGridTime": 0,
                "EssCapacity": self.CAPACITY,
            },
            "meter0": {
                "State": 0,
                "Frequency": 50_000,
                "ActivePower": self.grid,
                "ReactivePower": 0,
                "ActiveProductionEnergy": energy["buy"],
                "ActiveConsumptionEnergy": energy["sell"],
                "Voltage": 230_000,
                "Current": self.grid / 0.69,
                **_phases("ActivePower", self.grid / 3),
                **_phases("Voltage", 230_000),
                **_phases("Current", self.grid / 0.69),
            },
            "battery0": {"State": 0, "Soc": self.soc, "Capacity": self.CAPACITY},
            "charger10": {"State": 0, "ActualPower": self.pv / 2, "ActualEnergy": energy["pv"] / 2},
            "charger11": {"State": 0, "ActualPower": self.pv / 2, "ActualEnergy": energy["pv"] / 2},
            "ess0": {
                "State": 0,
                "Soc": self.soc,
                "GridMode": 1,
                "ActivePower": ess_ac,
                "ReactivePower": 0,
                "Capacity": self.CAPACITY,
                "MaxApparentPower": self.INVERTER_MAX,
            },
            "ctrlApiModbusTcp0": {"State": 0},
            "ctrlBalancing0": {"State": 0},
            "meter2": {"State": 0},
            "io0": {"State": 0},
        }
        for component, channels in components.items():
            result.update({f"{component}/{name}": value for name, value in channels.items()})
        return result


def _phases(name, value):
    return {f"{name}L{i}": value for i in (1, 2, 3)}


# --------------------------------------------------------------------------
# Reference of the surplus formula, see DESIGN.md. It controls nothing.
# --------------------------------------------------------------------------

@dataclass
class SurplusReference:
    """Reference calculation of the raw surplus power (before damping)."""

    soc_threshold: int = 80
    soc_hysteresis: int = 5
    reserved_charge_power: int = 2000
    reserve_power: int = 250
    export_delay: float = 60.0
    release_ramp: float = 10.0  # [W/s]

    charge_counts: bool = False
    _exporting: float = 0.0
    _reserved: float = None

    def calculate(self, consumers, grid, battery, soc, dt=1.0):
        """Returns the surplus power; `None` if any value is missing."""
        if None in (consumers, grid, battery, soc):
            self._exporting = 0.0
            return None
        if soc >= self.soc_threshold:
            self.charge_counts = True
        elif soc < self.soc_threshold - self.soc_hysteresis:
            self.charge_counts = False
        if not self.charge_counts:
            self._exporting = 0.0
            self._reserved = None
            return consumers - grid - max(0, battery) - self.reserve_power
        reserved = self._update_reserved(grid, battery, soc, dt)
        return consumers - grid - battery - reserved - self.reserve_power

    def _update_reserved(self, grid, battery, soc, dt):
        if self._reserved is None:
            self._reserved = self.reserved_charge_power
        if soc >= 100:
            self._reserved = 0
        elif grid < -max(50, self.reserve_power / 2):
            # Grid is only fed if the battery does not take more power
            self._exporting += dt
            if self._exporting >= self.export_delay:
                self._reserved = min(self._reserved, max(0, -battery))
        else:
            self._exporting = 0.0
            self._reserved = min(self.reserved_charge_power, self._reserved + self.release_ramp * dt)
        return self._reserved


# --------------------------------------------------------------------------
# Main
# --------------------------------------------------------------------------

CSV_FIELDS = (
    "time", "pv", "house", "grid", "battery", "soc", "evse", "heater0", "heater1", "temperature0", "temperature1",
    "surplus_reference", "ems_write_attempts", "max_consumer_discharge")


def main():
    parser = argparse.ArgumentParser(description="Plant simulator; binds to 127.0.0.1 only")
    parser.add_argument("--scenario", choices=SCENARIOS, default="reserved-charge")
    parser.add_argument("--components", choices=("all", "sum"), default="all",
                        help="components offered by the existing Edge")
    parser.add_argument("--speed", type=float, default=1.0,
                        help="time lapse factor; above 10 the heaters may time out between two set-points")
    parser.add_argument("--duration", type=float, help="simulated seconds; default: endless")
    parser.add_argument("--csv", help="write one line per simulated second to this file")
    parser.add_argument("--start-delay", type=float, default=0.0,
                        help="real seconds before the scenario starts, e.g. to start the Edge")
    args = parser.parse_args()
    if args.speed <= 0:
        parser.error("--speed must be positive")

    plant = Plant(SCENARIOS[args.scenario])
    ems = EmsApi(plant, args.components)
    reference = SurplusReference()
    lock = threading.Lock()
    servers = [
        ModbusServer(PORT_EMS, ems, lock, online=lambda: plant.ems_online),
        *(ModbusServer(port, heater, lock) for port, heater in zip(PORTS_HEATER, plant.heaters)),
        ModbusServer(PORT_EVSE, plant.evse, lock),
    ]
    for server in servers:
        server.start()
    print(f"Scenario '{args.scenario}' on {HOST}, ports {[s.server_address[1] for s in servers]}", flush=True)

    file = open(args.csv, "w", newline="", encoding="utf-8") if args.csv else None
    writer = csv.writer(file) if file else None
    if writer:
        writer.writerow(CSV_FIELDS)

    dt = 0.5
    next_step = time.monotonic() + args.start_delay
    next_second = 1.0
    try:
        while args.duration is None or plant.time < args.duration:
            time.sleep(max(0.0, next_step - time.monotonic()))
            next_step += dt / args.speed
            with lock:
                plant.step(dt)
                if plant.time < next_second:
                    continue
                next_second += 1.0
                surplus = reference.calculate(plant.consumers, plant.grid, plant.battery, round(plant.soc))
                row = [
                    plant.time, plant.pv, plant.house, plant.grid, plant.battery, plant.soc, plant.evse.power,
                    *(h.power for h in plant.heaters), *(h.temperature for h in plant.heaters), surplus,
                    ems.write_attempts, plant.max_consumer_discharge]
            if writer:
                writer.writerow([round(v, 2) for v in row])
                file.flush()
            if int(plant.time) % 10 == 0:
                print(" ".join(f"{k}={v:.0f}" for k, v in zip(CSV_FIELDS, row)), flush=True)
    except KeyboardInterrupt:
        pass
    finally:
        for server in servers:
            server.stop()
        if file:
            file.close()
        print(f"Write attempts to the existing Edge: {ems.write_attempts}; "
              f"go-e EEPROM writes: {plant.evse.eeprom_writes}; "
              f"AC-THOR non-volatile writes: {[h.non_volatile_writes for h in plant.heaters]}; "
              f"AC-THOR timeouts: {[h.timeouts for h in plant.heaters]}; "
              f"longest consumer supply from battery: {plant.max_consumer_discharge:.0f} s", flush=True)


if __name__ == "__main__":
    main()
