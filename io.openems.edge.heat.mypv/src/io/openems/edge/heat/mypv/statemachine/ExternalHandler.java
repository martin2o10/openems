package io.openems.edge.heat.mypv.statemachine;

import static io.openems.edge.heat.mypv.statemachine.MyPvConstants.OFF_ACTIVE_POWER;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.edge.common.statemachine.StateHandler;
import io.openems.edge.heat.mypv.statemachine.StateMachine.State;

/**
 * Takes the set-point that a different Controller wrote to the Channel
 * TARGET_ACTIVE_POWER in this Cycle. The power is zero if there was none.
 */
public class ExternalHandler extends StateHandler<State, Context> {

	@Override
	protected void onEntry(Context context) {
		// Drop the set-point of the previous mode
		context.takeRequestedTargetActivePower();
	}

	@Override
	public State runAndGetNextState(Context context) throws OpenemsNamedException {
		final var requestedPower = context.takeRequestedTargetActivePower();
		context.setTargetActivePowerForHeatElement(requestedPower.orElse(OFF_ACTIVE_POWER));

		// The write value of a Channel is kept after it was forwarded to Modbus. Reset
		// it, so that it is not taken for a new request in the next Cycle.
		context.takeRequestedTargetActivePower();
		return State.EXTERNAL;
	}
}
