package io.openems.edge.controller.heatpump.cluster;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.openems.edge.controller.heatpump.cluster.SurplusDistribution.OnOffDelay;
import io.openems.edge.controller.heatpump.single.Params;
import io.openems.edge.controller.heatpump.single.Types.History;
import io.openems.edge.heatpump.api.HeatPumpProfile.HeatPumpAction;

/**
 * Calculates the {@link HeatPumpAction} for every heat pump of a
 * Controller.HeatPump.Cluster.
 *
 * <ol>
 * <li>Base action per Mode: {@code OWN_CONTROL} → own control, {@code FORCE} →
 * maximum power
 * <li>{@link SurplusDistribution} without on/off delays: the ideal power of
 * heat pumps in {@code SURPLUS} mode
 * <li>On/off delays per heat pump from its {@link History}, like in the EVSE
 * Cluster, and the final {@link SurplusDistribution}
 * </ol>
 *
 * @param actions     the {@link HeatPumpAction} per Controller-ID
 * @param idealPowers the requested power without on/off delays [W] per
 *                    Controller-ID
 * @param surplus     the calculated surplus power [W]
 */
public record PowerDistribution(Map<String, HeatPumpAction> actions, Map<String, Integer> idealPowers, int surplus) {

	/** Lock for surplus-triggered state changes, like in the EVSE Cluster. */
	public static final Duration DELAY_BETWEEN_SURPLUS_STATE_CHANGE = Duration.ofMinutes(5);
	/** Duration with surplus before a start, like in the EVSE Cluster. */
	public static final Duration DELAY_BEFORE_START = Duration.ofSeconds(20);
	/** Duration without surplus before a stop, like in the EVSE Cluster. */
	public static final Duration DELAY_BEFORE_PAUSE = Duration.ofSeconds(60);

	private static final Duration RECENT_DURATION = Duration.ofSeconds(10);
	private static final Duration HISTORY_TOLERANCE = Duration.ofSeconds(3);
	private static final double THRESHOLD = 0.9;

	/**
	 * Calculates the {@link PowerDistribution}.
	 *
	 * @param params            the {@link Params} of all heat pumps, in order of
	 *                          priority
	 * @param gridActivePower   the grid power [W]; positive for buy from grid
	 * @param essDischargePower the storage discharge power [W]; positive for
	 *                          discharge
	 * @param now               the current {@link Instant}
	 * @return the {@link PowerDistribution}
	 */
	public static PowerDistribution calculate(List<Params> params, int gridActivePower, int essDischargePower,
			Instant now) {
		var actions = new LinkedHashMap<String, HeatPumpAction>();
		for (var p : params) {
			actions.put(p.ctrlSingleId(), switch (p.mode()) {
			case FORCE -> p.abilities().canApplyPower() //
					? new HeatPumpAction.Power(p.abilities().applyPower().maxPower(), true) //
					: HeatPumpAction.OWN_CONTROL;
			case OWN_CONTROL, SURPLUS -> HeatPumpAction.OWN_CONTROL;
			});
		}

		var surplus = SurplusDistribution.calculateSurplus(params, gridActivePower, essDischargePower);

		// Ideal distribution without on/off delays
		var idealActions = new HashMap<>(actions);
		SurplusDistribution.distribute(params, surplus, Map.of(), idealActions);
		var idealPowers = new LinkedHashMap<String, Integer>();
		for (var p : params) {
			idealPowers.put(p.ctrlSingleId(), idealActions.get(p.ctrlSingleId()) instanceof HeatPumpAction.Power power //
					? power.power() //
					: 0);
		}

		// Final distribution with on/off delays
		var delays = new HashMap<String, OnOffDelay>();
		for (var p : params) {
			if (p.takesSurplus()) {
				delays.put(p.ctrlSingleId(), getOnOffDelay(p, now));
			}
		}
		SurplusDistribution.distribute(params, surplus, delays, actions);

		return new PowerDistribution(actions, idealPowers, surplus);
	}

	/**
	 * Gets the {@link OnOffDelay} of a heat pump in {@code SURPLUS} mode, like
	 * {@code applyOnOffDelayToMode()} of the EVSE Cluster.
	 *
	 * @param params the {@link Params}
	 * @param now    the current {@link Instant}
	 * @return the {@link OnOffDelay}
	 */
	protected static OnOffDelay getOnOffDelay(Params params, Instant now) {
		if (params.powerRequested()) {
			return canPause(params.history(), now) ? OnOffDelay.NONE : OnOffDelay.KEEP_MINIMUM;
		}
		return canStart(params.history(), now) ? OnOffDelay.NONE : OnOffDelay.BLOCK_START;
	}

	/**
	 * Can a heat pump start with surplus power?.
	 *
	 * <p>
	 * Like {@code canStartSurplusCharging()} of the EVSE Cluster: no recent
	 * surplus-triggered state change, enough History, ideal power in all entries of
	 * the last 10 seconds and in at least 90 % of the entries of the last 20
	 * seconds.
	 *
	 * @param history the {@link History}
	 * @param now     the current {@link Instant}
	 * @return true if a start is allowed
	 */
	protected static boolean canStart(History history, Instant now) {
		return isAllowed(history, now, DELAY_BEFORE_START, true);
	}

	/**
	 * Can a heat pump stop, i.e. go back to its own control?.
	 *
	 * <p>
	 * Like {@code canPauseSurplusCharging()} of the EVSE Cluster: no recent
	 * surplus-triggered state change, enough History, no ideal power in all entries
	 * of the last 10 seconds and in at least 90 % of the entries of the last 60
	 * seconds.
	 *
	 * @param history the {@link History}
	 * @param now     the current {@link Instant}
	 * @return true if a stop is allowed
	 */
	protected static boolean canPause(History history, Instant now) {
		return isAllowed(history, now, DELAY_BEFORE_PAUSE, false);
	}

	private static boolean isAllowed(History history, Instant now, Duration checkDuration, boolean withSurplus) {
		if (isHysteresisActive(history, now)) {
			return false;
		}

		final var fromTime = now.minus(checkDuration);
		final var entries = history.getLastEntriesSince(fromTime);
		if (entries.isEmpty() || !entries.getLast().time().isBefore(fromTime.plus(HISTORY_TOLERANCE))) {
			// Not enough History entries
			return false;
		}

		final var recentTime = now.minus(RECENT_DURATION);
		var matching = 0;
		for (var entry : entries) {
			var match = (entry.idealSetPoint() != 0) == withSurplus;
			if (match) {
				matching++;
			} else if (entry.time().isAfter(recentTime)) {
				// Recent entry does not match
				return false;
			}
		}
		return matching >= entries.size() * THRESHOLD;
	}

	private static boolean isHysteresisActive(History history, Instant now) {
		var last = history.getLastStateChangeTriggeredBySurplus();
		return last != null && last.plus(DELAY_BETWEEN_SURPLUS_STATE_CHANGE).isAfter(now);
	}
}
