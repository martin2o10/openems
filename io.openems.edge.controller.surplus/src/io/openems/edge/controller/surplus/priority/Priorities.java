package io.openems.edge.controller.surplus.priority;

import static io.openems.common.utils.JsonUtils.getAsJsonArray;
import static io.openems.common.utils.JsonUtils.getAsString;
import static io.openems.common.utils.JsonUtils.parseToJsonArray;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonElement;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.exceptions.OpenemsException;
import io.openems.common.utils.JsonUtils;

/**
 * The parsed list of stages. Faulty entries are skipped and reported as errors.
 *
 * @param stages the {@link Stage}s in order of their priority
 * @param errors the error messages
 */
record Priorities(ImmutableList<Stage> stages, ImmutableList<String> errors) {

	/** Consumers without own configuration start this much above zero. */
	private static final int DEFAULT_HYSTERESIS = 100;

	/** Distribution of power inside a {@link Stage}. */
	enum Strategy {
		/** Highest deviation from the target first. */
		LARGEST_DEVIATION_FIRST,
		/** Same power for every consumer. */
		EQUAL,
		/** Order of the configuration. */
		FIXED_ORDER
	}

	record Stage(Strategy strategy, ImmutableList<Consumer> consumers) {
	}

	/**
	 * Configuration of a consumer.
	 *
	 * @param id         the Component-ID
	 * @param minPower   the minimum power in [W]
	 * @param minRuntime the minimum runtime in [s]
	 * @param hysteresis additional power to start the consumer in [W]
	 */
	record Consumer(String id, int minPower, int minRuntime, int hysteresis) {
	}

	/**
	 * Gets all enabled consumers.
	 *
	 * @return a {@link Stream} of {@link Consumer}s in order of their priority
	 */
	Stream<Consumer> consumers() {
		return this.stages.stream() //
				.flatMap(s -> s.consumers.stream());
	}

	/**
	 * Parses the configuration.
	 *
	 * @param json the JSON-Array
	 * @return the {@link Priorities}
	 */
	static Priorities parse(String json) {
		final var stages = ImmutableList.<Stage>builder();
		final var errors = new ArrayList<String>();
		final var ids = new HashSet<String>();
		try {
			for (var stage : parseToJsonArray(json)) {
				try {
					stages.add(new Stage(//
							JsonUtils.getAsEnum(Strategy.class, stage, "strategy"), //
							parseConsumers(stage, ids, errors)));
				} catch (OpenemsNamedException e) {
					errors.add(e.getMessage());
				}
			}
		} catch (OpenemsNamedException e) {
			errors.add(e.getMessage());
		}
		return new Priorities(stages.build(), ImmutableList.copyOf(errors));
	}

	private static ImmutableList<Consumer> parseConsumers(JsonElement stage, Set<String> ids, List<String> errors)
			throws OpenemsNamedException {
		final var result = ImmutableList.<Consumer>builder();
		for (var consumer : getAsJsonArray(stage, "consumers")) {
			try {
				final var id = getAsString(consumer, "id");
				if (!ids.add(id)) {
					throw new OpenemsException("Duplicated consumer [" + id + "]");
				}
				final var parsed = new Consumer(id, //
						getPositiveInt(consumer, "minPower", 0), //
						getPositiveInt(consumer, "minRuntime", 0), //
						getPositiveInt(consumer, "hysteresis", DEFAULT_HYSTERESIS));
				if (getBoolean(consumer, "enabled", true)) {
					result.add(parsed);
				}
			} catch (OpenemsNamedException e) {
				errors.add(e.getMessage());
			}
		}
		return result.build();
	}

	private static int getPositiveInt(JsonElement j, String name, int defaultValue) throws OpenemsNamedException {
		if (!j.getAsJsonObject().has(name)) {
			return defaultValue;
		}
		final var result = JsonUtils.getAsInt(j, name);
		if (result < 0) {
			throw new OpenemsException("Value of [" + name + "] must not be negative");
		}
		return result;
	}

	private static boolean getBoolean(JsonElement j, String name, boolean defaultValue) throws OpenemsNamedException {
		return j.getAsJsonObject().has(name) //
				? JsonUtils.getAsBoolean(j, name) //
				: defaultValue;
	}
}
