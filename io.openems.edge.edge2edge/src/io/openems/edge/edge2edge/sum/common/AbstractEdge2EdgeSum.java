package io.openems.edge.edge2edge.sum.common;

import static io.openems.edge.bridge.modbus.api.ModbusUtils.readElementOnce;
import static io.openems.edge.bridge.modbus.api.ModbusUtils.readElementsOnce;
import static io.openems.edge.bridge.modbus.api.ModbusUtils.FunctionCode.FC3;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.ComponentContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.openems.common.channel.AccessMode;
import io.openems.common.exceptions.OpenemsException;
import io.openems.edge.bridge.modbus.api.ElementToChannelConverter;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.bridge.modbus.api.ModbusUtils;
import io.openems.edge.bridge.modbus.api.element.AbstractModbusElement.FillElementsPriority;
import io.openems.edge.bridge.modbus.api.element.DummyRegisterElement;
import io.openems.edge.bridge.modbus.api.element.ModbusElement;
import io.openems.edge.bridge.modbus.api.element.StringWordElement;
import io.openems.edge.bridge.modbus.api.element.UnsignedWordElement;
import io.openems.edge.bridge.modbus.api.task.FC3ReadRegistersTask;
import io.openems.edge.bridge.modbus.api.task.Task;
import io.openems.edge.bridge.modbus.api.task.Task.ExecuteState;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.modbusslave.ModbusRecord;
import io.openems.edge.common.modbusslave.ModbusRecordChannel;
import io.openems.edge.common.modbusslave.ModbusRecordUint16;
import io.openems.edge.common.modbusslave.ModbusSlaveNatureTable;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.taskmanager.Priority;
import io.openems.edge.edge2edge.common.AbstractEdge2Edge;
import io.openems.edge.edge2edge.common.Edge2Edge;

/**
 * Maps Channels of the remote {@link Sum} Component to local Channels. Strictly
 * read-only: it never creates a Write-Task.
 *
 * <p>
 * Hash and length of the remote {@link Sum} block are part of every read
 * request. Values are only accepted if both match. On any communication error
 * or mismatch all Channels are set to undefined and the address of the block is
 * determined again, because it changes with the list of remote Components.
 */
public abstract class AbstractEdge2EdgeSum extends AbstractEdge2Edge
		implements Edge2Edge, ModbusComponent, OpenemsComponent {

	/** Length of the header of each Component block: Component-ID and length. */
	private static final int COMPONENT_HEADER_LENGTH = 20;
	private static final int MAX_ADDRESS = 0xFFFF;

	private static final ModbusSlaveNatureTable SUM_TABLE = Sum.getModbusSlaveNatureTable(AccessMode.READ_ONLY);

	private final Logger log = LoggerFactory.getLogger(AbstractEdge2EdgeSum.class);
	private final Map<Sum.ChannelId, io.openems.edge.common.channel.ChannelId> channelIds;

	private volatile Task sumTask = null;
	private String lastMismatch = null;

	/**
	 * Builds an {@link AbstractEdge2EdgeSum}.
	 *
	 * @param channelIds               maps remote {@link Sum} Channel-IDs to local
	 *                                 Channel-IDs
	 * @param firstInitialChannelIds   the Channel-IDs to initialize
	 * @param furtherInitialChannelIds the Channel-IDs to initialize
	 */
	protected AbstractEdge2EdgeSum(Map<Sum.ChannelId, io.openems.edge.common.channel.ChannelId> channelIds,
			io.openems.edge.common.channel.ChannelId[] firstInitialChannelIds,
			io.openems.edge.common.channel.ChannelId[]... furtherInitialChannelIds) {
		super(List.of(Sum::getModbusSlaveNatureTable), firstInitialChannelIds, furtherInitialChannelIds);
		this.channelIds = channelIds;
	}

	@Override
	protected final boolean activate(ComponentContext context, String id, String alias, boolean enabled, int unitId,
			ConfigurationAdmin cm, String modbusReference, String modbusId) throws OpenemsException {
		return super.activate(context, id, alias, enabled, unitId, cm, modbusReference, modbusId,
				Sum.SINGLETON_COMPONENT_ID, AccessMode.READ_ONLY);
	}

	@Override
	protected final void readRemoteProtocol(String remoteComponentId) {
		this.readWords(0, 2) //
				.thenCompose(header -> {
					if (!isHashEqual(header.get(0), "OpenEMS")) {
						return failedFuture(new MismatchException(Edge2Edge.ChannelId.REMOTE_NO_OPENEMS,
								"Remote device is not OpenEMS"));
					}
					this._setRemoteNoOpenems(false);
					return this.findComponentBlock(remoteComponentId, 1 + header.get(1));
				}) //
				.thenCompose(this::findSumBlock) //
				.whenComplete((startAddress, e) -> {
					if (e == null) {
						this.lastMismatch = null;
						this._setMappingRemoteProtocolFault(false);
						this.logInfo(this.log, "Found remote Sum on address " + startAddress);
						this.addSumTask(startAddress);
						return;
					}
					if (e instanceof CompletionException ce && ce.getCause() instanceof MismatchException me) {
						this.handleMismatch(me);
					}
					this.readRemoteProtocol(remoteComponentId);
				});
	}

	/**
	 * Validates a known address after a communication error. This avoids the full
	 * search, and thereby several Cycles without values, after a single lost
	 * message.
	 *
	 * @param startAddress the last known start address of the {@link Sum} nature
	 */
	private void recheckSumBlock(int startAddress) {
		this.findSumBlock(new Block(startAddress, startAddress)) //
				.whenComplete((ignore, e) -> {
					if (e == null) {
						this.addSumTask(startAddress);
					} else {
						this.readRemoteProtocol(Sum.SINGLETON_COMPONENT_ID);
					}
				});
	}

	/**
	 * Finds the block of the given remote Component.
	 *
	 * @param componentId  the remote Component-ID
	 * @param startAddress the start address of a Component block
	 * @return the {@link Block} of natures of the Component
	 */
	private CompletableFuture<Block> findComponentBlock(String componentId, int startAddress) {
		return readElementOnce(FC3, this.getModbusProtocol(), ModbusUtils::doNotRetry,
				new StringWordElement(startAddress, 16)) //
				.thenCompose(id -> this.readWords(startAddress + 16, 1) //
						.thenCompose(header -> {
							int length = header.get(0);
							if (componentId.equals(id)) {
								return completedFuture(new Block(startAddress + COMPONENT_HEADER_LENGTH,
										startAddress + COMPONENT_HEADER_LENGTH + length));
							}
							var nextAddress = startAddress + length;
							if (isUndefined(length) || nextAddress + COMPONENT_HEADER_LENGTH > MAX_ADDRESS) {
								return failedFuture(new MismatchException(
										Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT,
										"Unable to find remote Component [" + componentId + "]"));
							}
							return this.findComponentBlock(componentId, nextAddress);
						}));
	}

	/**
	 * Finds the {@link Sum} nature and validates its length.
	 *
	 * @param block the remaining {@link Block} of natures
	 * @return the start address of the nature
	 */
	private CompletableFuture<Integer> findSumBlock(Block block) {
		return this.readWords(block.startAddress, 2) //
				.thenCompose(header -> {
					int length = header.get(1);
					if (header.get(0) == SUM_TABLE.getNatureHash()) {
						if (length != SUM_TABLE.getLength()) {
							return failedFuture(new MismatchException(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT,
									"Unexpected length of remote Sum. Expected [" + SUM_TABLE.getLength() + "] Got ["
											+ length + "]"));
						}
						return completedFuture(block.startAddress);
					}
					var next = new Block(block.startAddress + length, block.endAddress);
					if (isUndefined(length) || next.startAddress >= next.endAddress) {
						return failedFuture(new MismatchException(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT,
								"Unable to find remote Sum nature"));
					}
					return this.findSumBlock(next);
				});
	}

	/**
	 * Reads words once; fails on any communication error.
	 *
	 * @param startAddress the start address
	 * @param count        the number of words
	 * @return the values
	 */
	private CompletableFuture<List<Integer>> readWords(int startAddress, int count) {
		var elements = new UnsignedWordElement[count];
		for (var i = 0; i < count; i++) {
			elements[i] = new UnsignedWordElement(startAddress + i);
		}
		return readElementsOnce(FC3, this.getModbusProtocol(), ModbusUtils::doNotRetry, elements) //
				.thenCompose(result -> result.values().contains(null) //
						? failedFuture(new OpenemsException("Unable to read address " + startAddress)) //
						: completedFuture(result.values()));
	}

	private static boolean isUndefined(int length) {
		return length == 0 || length == ModbusRecordUint16.UNDEFINED_VALUE;
	}

	/**
	 * Adds the one and only Read-Task. It covers hash, length and all required
	 * Channels.
	 *
	 * @param startAddress the start address of the {@link Sum} nature
	 */
	private void addSumTask(int startAddress) {
		final var isValid = new AtomicBoolean(false);

		final var elements = new ArrayList<ModbusElement>();
		// Hash and length have to be evaluated before any value
		elements.add(new UnsignedWordElement(startAddress) //
				.fillElementsPriority(FillElementsPriority.HIGH) //
				.onUpdateCallback(hash -> isValid.set(hash != null && hash == SUM_TABLE.getNatureHash())));
		elements.add(new UnsignedWordElement(startAddress + 1) //
				.fillElementsPriority(FillElementsPriority.HIGH) //
				.onUpdateCallback(length -> {
					if (isValid.get() && length != null && length == SUM_TABLE.getLength()) {
						return;
					}
					isValid.set(false);
					if (length == null) {
						return; // Communication error; already handled by the Task
					}
					this.handleMismatch(new MismatchException(Edge2Edge.ChannelId.MAPPING_REMOTE_PROTOCOL_FAULT,
							"Remote Sum is not anymore on address " + startAddress));
					if (this.resetSumTask()) {
						this.readRemoteProtocol(Sum.SINGLETON_COMPONENT_ID);
					}
				}));

		var nextAddress = startAddress + 2;
		for (var record : SUM_TABLE.getModbusRecords()) {
			if (!(record instanceof ModbusRecordChannel r)) {
				continue;
			}
			var channelId = this.channelIds.get(r.getChannelId());
			if (channelId == null) {
				continue;
			}
			var address = startAddress + 2 + record.getOffset();
			if (address > nextAddress) {
				elements.add(new DummyRegisterElement(nextAddress, address - 1));
			}
			var element = generateModbusElement(record.getType(), address);
			var converter = getConverterForType(record.getType());
			elements.add(this.m(channelId, element, new ElementToChannelConverter(//
					value -> isValid.get() ? converter.elementToChannel(value) : null)));
			nextAddress = address + record.getType().getWords();
		}

		this.sumTask = new FC3ReadRegistersTask(executeState -> {
			if (executeState != ExecuteState.OK) {
				isValid.set(false);
				if (this.resetSumTask()) {
					this.recheckSumBlock(startAddress);
				}
			}
		}, startAddress, Priority.HIGH, elements.toArray(ModbusElement[]::new));
		this.getModbusProtocol().addTask(this.sumTask);
	}

	/**
	 * Removes the Read-Task and sets all Channels to undefined.
	 *
	 * @return false if there was no Read-Task
	 */
	private boolean resetSumTask() {
		var task = this.sumTask;
		if (task == null) {
			return false;
		}
		this.sumTask = null;
		this.getModbusProtocol().removeTask(task);
		for (var channelId : this.channelIds.values()) {
			var channel = this.channel(channelId);
			channel.setNextValue(null);
			channel.setMetaInfo(null); // allows to map the Channel to another address
		}
		return true;
	}

	private void handleMismatch(MismatchException e) {
		this.channel(e.faultChannelId).setNextValue(true);
		if (!e.getMessage().equals(this.lastMismatch)) {
			this.lastMismatch = e.getMessage();
			this.logWarn(this.log, e.getMessage());
		}
	}

	@Override
	protected final Consumer<Object> getOnUpdateCallback(ModbusSlaveNatureTable modbusSlaveNatureTable,
			ModbusRecord record) {
		return null;
	}

	@Override
	protected final io.openems.edge.common.channel.ChannelId getWriteChannelId(
			ModbusSlaveNatureTable modbusSlaveNatureTable, ModbusRecord record) {
		// No writable Channels
		return null;
	}

	private static record Block(int startAddress, int endAddress) {
	}

	/**
	 * The remote device answered, but not with the expected structure.
	 */
	private static class MismatchException extends OpenemsException {

		private static final long serialVersionUID = 1L;

		private final Edge2Edge.ChannelId faultChannelId;

		private MismatchException(Edge2Edge.ChannelId faultChannelId, String message) {
			super(message);
			this.faultChannelId = faultChannelId;
		}
	}
}
