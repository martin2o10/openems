package io.openems.edge.controller.surplus.priority;

import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.Comparator.nullsFirst;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.openems.edge.controller.surplus.api.SurplusConsumer.Params;
import io.openems.edge.controller.surplus.api.SurplusConsumer.Status;
import io.openems.edge.controller.surplus.priority.Priorities.Consumer;

/**
 * Distributes the surplus power to the consumers stage by stage.
 */
class PowerDistributor {

	/** Minimum difference to change the order inside a stage, e.g. 1 K. */
	private static final int MIN_DEVIATION_DIFFERENCE = 10;

	/** Start time of running consumers by Component-ID. */
	private final Map<String, Instant> runningSince = new HashMap<>();
	/** Last position inside a stage by Component-ID. */
	private final Map<String, Integer> positions = new HashMap<>();

	/**
	 * Distributes the surplus power.
	 *
	 * @param priorities   the {@link Priorities}
	 * @param params       the {@link Params} by Component-ID; consumers without
	 *                     params are ignored
	 * @param surplusPower the surplus power in [W]
	 * @param now          the current time
	 * @return the allowed power in [W] for each entry of params
	 */
	public Map<String, Integer> distribute(Priorities priorities, Map<String, Params> params, int surplusPower,
			Instant now) {
		final var result = new LinkedHashMap<String, Integer>();
		params.keySet().forEach(id -> result.put(id, 0));
		this.runningSince.keySet().removeIf(id -> !isAvailable(params.get(id)));

		// Consumers that are not able to use power possibly need some time to stop
		var available = surplusPower - params.values().stream() //
				.filter(p -> !isAvailable(p)) //
				.mapToInt(PowerDistributor::getControlledPower) //
				.sum();

		for (var stage : priorities.stages()) {
			final var candidates = stage.consumers().stream() //
					.filter(c -> isAvailable(params.get(c.id()))) //
					.map(c -> new Candidate(c, params.get(c.id()))) //
					.toList();
			available = switch (stage.strategy()) {
			case FIXED_ORDER -> this.distributeInOrder(candidates, available, now, result);
			case LARGEST_DEVIATION_FIRST ->
				this.distributeInOrder(this.sortByDeviation(candidates), available, now, result);
			case EQUAL -> this.distributeEqually(candidates, available, now, result);
			};
		}
		return result;
	}

	/**
	 * Forgets runtimes and order, because all consumers were stopped.
	 */
	public void reset() {
		this.runningSince.clear();
		this.positions.clear();
	}

	/**
	 * Gets the measured power of a consumer that is under control.
	 *
	 * <p>
	 * An unknown power is treated as zero. This reduces the surplus power and is
	 * therefore the safe side.
	 *
	 * @param params the {@link Params}
	 * @return the power in [W]
	 */
	public static int getControlledPower(Params params) {
		return params.status() == Status.EXTERNALLY_CONTROLLED || params.activePower() == null //
				? 0 //
				: Math.max(0, params.activePower());
	}

	private static boolean isAvailable(Params params) {
		return params != null && params.status() == Status.AVAILABLE;
	}

	private int distributeInOrder(List<Candidate> candidates, int available, Instant now,
			Map<String, Integer> result) {
		for (var c : candidates) {
			available -= this.assign(c, this.getPower(c, available, now), now, result);
		}
		return available;
	}

	private int distributeEqually(List<Candidate> candidates, int available, Instant now,
			Map<String, Integer> result) {
		final var open = new ArrayList<>(candidates);
		var remaining = available;
		while (!open.isEmpty()) {
			final var share = getEqualShare(open, remaining);
			final var failed = open.stream() //
					.filter(c -> !this.isSufficient(c, share)) //
					.toList();
			if (failed.isEmpty()) {
				for (var c : open) {
					available -= this.assign(c, c.limit(share), now, result);
				}
				return available;
			}

			// Share is not sufficient for everyone. Omit the last one, preferably one that
			// is not running yet. Consumers continue within their minimum runtime.
			final var next = failed.stream() //
					.filter(c -> !this.isRunning(c)) //
					.reduce((first, second) -> second) //
					.or(() -> failed.stream() //
							.filter(c -> this.isWithinMinRuntime(c, now)) //
							.findFirst()) //
					.orElse(failed.getLast());
			final var power = this.isWithinMinRuntime(next, now) ? next.getHoldPower() : 0;
			open.remove(next);
			remaining -= power;
			available -= this.assign(next, power, now, result);
		}
		return available;
	}

	/**
	 * Gets the same share for every candidate. What a candidate is not able to use
	 * is divided between the others.
	 *
	 * @param candidates the {@link Candidate}s
	 * @param available  the available power in [W]
	 * @return the share in [W]; not limited by the maximum power of a candidate
	 */
	private static int getEqualShare(List<Candidate> candidates, int available) {
		final var maxPowers = candidates.stream() //
				.mapToInt(c -> c.params.maxPower()) //
				.sorted() //
				.toArray();
		var remaining = available;
		for (var i = 0; i < maxPowers.length; i++) {
			final var share = remaining / (maxPowers.length - i);
			if (share < maxPowers[i] || i == maxPowers.length - 1) {
				return share;
			}
			remaining -= maxPowers[i];
		}
		return remaining;
	}

	/**
	 * Sorts by deviation, but keeps the last order for small differences.
	 *
	 * @param candidates the {@link Candidate}s
	 * @return the sorted list
	 */
	private List<Candidate> sortByDeviation(List<Candidate> candidates) {
		final var open = new ArrayList<>(candidates);
		if (open.stream().allMatch(c -> this.positions.containsKey(c.id()))) {
			open.sort(comparingInt(c -> this.positions.get(c.id())));
		} else {
			open.sort(comparing(c -> c.params.deviation(), nullsFirst(Integer::compare).reversed()));
		}

		final var result = new ArrayList<Candidate>();
		while (!open.isEmpty()) {
			final var first = open.getFirst();
			final var largest = open.stream() //
					.filter(c -> c.params.deviation() != null) //
					.max(comparingInt(c -> c.params.deviation())) //
					.orElse(first);
			final var next = first.params.deviation() == null
					|| largest.params.deviation() - first.params.deviation() >= MIN_DEVIATION_DIFFERENCE //
							? largest //
							: first;
			open.remove(next);
			this.positions.put(next.id(), result.size());
			result.add(next);
		}
		return result;
	}

	private int getPower(Candidate c, int available, Instant now) {
		if (this.isSufficient(c, available)) {
			return c.limit(available);
		}
		return this.isWithinMinRuntime(c, now) //
				? c.getHoldPower() //
				: 0;
	}

	private boolean isSufficient(Candidate c, int available) {
		return c.limit(available) >= Math.max(1, c.getMinPower()) //
				&& (this.isRunning(c) || available >= c.getMinPower() + c.config.hysteresis());
	}

	private boolean isRunning(Candidate c) {
		return this.runningSince.containsKey(c.id());
	}

	private boolean isWithinMinRuntime(Candidate c, Instant now) {
		final var since = this.runningSince.get(c.id());
		return since != null && Duration.between(since, now).toSeconds() < c.config.minRuntime();
	}

	/**
	 * Assigns the power.
	 *
	 * @param c      the {@link Candidate}
	 * @param power  the allowed power in [W]
	 * @param now    the current time
	 * @param result the result to be updated
	 * @return the power that is not available for others; includes power the
	 *         consumer still uses, e.g. because of a switch-off delay
	 */
	private int assign(Candidate c, int power, Instant now, Map<String, Integer> result) {
		if (power > 0) {
			this.runningSince.putIfAbsent(c.id(), now);
		} else if (!this.isWithinMinRuntime(c, now)) {
			this.runningSince.remove(c.id());
		}
		result.put(c.id(), power);
		return Math.max(power, getControlledPower(c.params));
	}

	private record Candidate(Consumer config, Params params) {

		private Candidate {
			Objects.requireNonNull(config);
			Objects.requireNonNull(params);
		}

		private String id() {
			return this.config.id();
		}

		private int getMinPower() {
			return Math.max(this.config.minPower(), this.params.minPower());
		}

		/**
		 * Limits to the maximum power and rounds down to the step width.
		 *
		 * @param power the power in [W]
		 * @return the limited power in [W]
		 */
		private int limit(int power) {
			final var limited = Math.max(0, Math.min(power, this.params.maxPower()));
			return this.params.step() > 0 //
					? limited - limited % this.params.step() //
					: limited;
		}

		/**
		 * Gets the power during the minimum runtime if there is not enough surplus.
		 *
		 * @return the power in [W]
		 */
		private int getHoldPower() {
			final var step = Math.max(1, this.params.step());
			return this.limit(Math.ceilDiv(this.getMinPower(), step) * step);
		}
	}
}
