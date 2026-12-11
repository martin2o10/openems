package io.openems.edge.edge2edge.common;

import static io.openems.edge.common.modbusslave.ModbusSlaveNatureTable.generateHash;

import java.util.ArrayList;
import java.util.List;

import com.ghgande.j2mod.modbus.io.ModbusTransaction;

import io.openems.common.exceptions.OpenemsException;
import io.openems.edge.bridge.modbus.api.ModbusProtocol;
import io.openems.edge.bridge.modbus.api.task.Task;
import io.openems.edge.bridge.modbus.test.DummyModbusBridge;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.modbusslave.ModbusRecordString16;
import io.openems.edge.common.modbusslave.ModbusRecordUint16;
import io.openems.edge.common.modbusslave.ModbusSlaveNatureTable;

/**
 * A {@link DummyModbusBridge} that is connected to the Modbus/TCP-Api of a
 * simulated remote OpenEMS Edge.
 */
public class DummyRemoteEdge extends DummyModbusBridge {

	/** Address of the first Component block. */
	public static final int FIRST_COMPONENT = 200;

	private static final int LAST_ADDRESS = 2000;

	private final List<ModbusProtocol> protocols = new ArrayList<>();

	private boolean isConnected = true;
	private int nextAddress;

	public DummyRemoteEdge(String id) {
		super(id);
		this.clear();
	}

	/**
	 * Removes all Component blocks.
	 *
	 * @return myself
	 */
	public DummyRemoteEdge clear() {
		for (var i = 0; i <= LAST_ADDRESS; i++) {
			this.withRegister(i, ModbusRecordUint16.UNDEFINED_VALUE);
		}
		this.withRegister(0, generateHash("OpenEMS"));
		this.withRegister(1, FIRST_COMPONENT - 1);
		this.nextAddress = FIRST_COMPONENT;
		return this;
	}

	/**
	 * Adds a Component block with the current Channel values of the Component.
	 *
	 * @param component the Component
	 * @param tables    the {@link ModbusSlaveNatureTable}s
	 * @return myself
	 */
	public DummyRemoteEdge addComponent(OpenemsComponent component, ModbusSlaveNatureTable... tables) {
		return this.addComponent(component.id(), component, tables);
	}

	/**
	 * Adds a Component block with the current Channel values of the Component.
	 *
	 * @param id        the Component-ID
	 * @param component the Component
	 * @param tables    the {@link ModbusSlaveNatureTable}s
	 * @return myself
	 */
	public DummyRemoteEdge addComponent(String id, OpenemsComponent component, ModbusSlaveNatureTable... tables) {
		final var startAddress = this.nextAddress;
		var address = startAddress + 20;
		for (var table : tables) {
			this.withRegister(address, table.getNatureHash());
			this.withRegister(address + 1, table.getLength());
			for (var record : table.getModbusRecords()) {
				this.withBytes(address + 2 + record.getOffset(), record.getValue(component));
			}
			address += table.getLength();
		}
		this.withBytes(startAddress, ModbusRecordString16.toByteArray(id));
		// The header is not part of the length
		this.withRegister(startAddress + 16, address - startAddress - 20);
		this.nextAddress = address - 20;
		return this;
	}

	private void withBytes(int address, byte[] bytes) {
		for (var i = 0; i < bytes.length; i += 2) {
			this.withRegister(address + i / 2, bytes[i], bytes[i + 1]);
		}
	}

	/**
	 * Simulates loss and return of the connection.
	 *
	 * @param isConnected true if connected
	 */
	public void setConnected(boolean isConnected) {
		this.isConnected = isConnected;
	}

	/**
	 * Gets all current {@link Task}s of all protocols.
	 *
	 * @return the {@link Task}s
	 */
	public List<Task> getTasks() {
		return this.protocols.stream() //
				.flatMap(p -> p.getTaskManager().getTasks().stream()) //
				.toList();
	}

	@Override
	public void addProtocol(String sourceId, ModbusProtocol protocol) {
		this.protocols.add(protocol);
		super.addProtocol(sourceId, protocol);
	}

	@Override
	public ModbusTransaction getNewModbusTransaction() throws OpenemsException {
		if (!this.isConnected) {
			throw new OpenemsException("Not connected");
		}
		return super.getNewModbusTransaction();
	}
}
