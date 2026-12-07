package io.openems.edge.controller.heatpump.cluster;

import static io.openems.edge.common.channel.ChannelUtils.setValue;
import static org.osgi.service.component.annotations.ReferenceCardinality.MULTIPLE;
import static org.osgi.service.component.annotations.ReferencePolicy.DYNAMIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;

import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.common.component.AbstractOpenemsComponent;
import io.openems.edge.common.component.ComponentManager;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.Sum;
import io.openems.edge.common.sum.SumOptions;
import io.openems.edge.controller.api.Controller;
import io.openems.edge.controller.heatpump.single.ControllerHeatPumpSingle;
import io.openems.edge.ess.api.SymmetricEss;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Controller.HeatPump.Cluster", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE //
)
@GenerateTargetsFromReferences("ctrls")
public class ControllerHeatPumpClusterImpl extends AbstractOpenemsComponent
		implements OpenemsComponent, ControllerHeatPumpCluster, Controller {

	@Reference
	private Sum sum;

	@Reference
	private ComponentManager componentManager;

	private Config config;

	/** Number of Cycles in a row without a complete power measurement. */
	private int missingMeasurementCycles = 0;
	/** The last complete power measurement; null if none yet. */
	private Measurement lastMeasurement = null;

	private record Measurement(int gridActivePower, int essDischargePower) {
	}

	private List<ControllerHeatPumpSingle> ctrls = new CopyOnWriteArrayList<>();

	@Reference(name = "ctrls", cardinality = MULTIPLE, policy = DYNAMIC, policyOption = GREEDY, //
			target = "(&(id=${config.ctrl_ids})(enabled=true))")
	private void bindController(ControllerHeatPumpSingle ctrl) {
		this.ctrls.add(ctrl);
	}

	@SuppressWarnings("unused")
	private void unbindController(ControllerHeatPumpSingle ctrl) {
		this.ctrls.remove(ctrl);
	}

	public ControllerHeatPumpClusterImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				Controller.ChannelId.values(), //
				ControllerHeatPumpCluster.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) {
		super.activate(context, config.id(), config.alias(), config.enabled());
		this.config = config;
	}

	@Modified
	private void modified(ComponentContext context, Config config) {
		super.modified(context, config.id(), config.alias(), config.enabled());
		this.config = config;
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	public void run() {
		var order = Arrays.asList(this.config.ctrl_ids());
		var ctrls = this.ctrls.stream() //
				.sorted(Comparator.comparingInt(c -> order.indexOf(c.id()))) //
				.toList();
		var params = ctrls.stream() //
				.map(ControllerHeatPumpSingle::getParams) //
				.filter(Objects::nonNull) //
				.toList();

		var measurement = this.getMeasurement();
		var distribution = measurement == null //
				? PowerDistribution.calculate(params, null, null) //
				: PowerDistribution.calculate(params, measurement.gridActivePower(), measurement.essDischargePower());

		setValue(this, ControllerHeatPumpCluster.ChannelId.SURPLUS_POWER, distribution.surplus());

		for (var p : params) {
			var ctrl = ctrls.stream().filter(c -> c.id().equals(p.ctrlSingleId())).findFirst().orElse(null);
			if (ctrl != null) {
				ctrl.apply(p.mode(), distribution.actions().get(p.ctrlSingleId()));
			}
		}
	}

	/**
	 * Gets the power measurement for the surplus calculation.
	 *
	 * <p>
	 * A measurement is missing if the grid power is not available, or if a storage
	 * exists and its discharge power is not available. Single missing Cycles are
	 * bridged with the last complete measurement; after
	 * {@link Config#missingMeasurementCycles()} Cycles in a row (or without any
	 * complete measurement yet) no measurement is returned, so no surplus is
	 * distributed.
	 *
	 * @return the {@link Measurement}; null if not available
	 */
	private Measurement getMeasurement() {
		var gridActivePower = this.sum.getGridActivePower().get();
		// without a storage the Sum value is always undefined: no discharge
		var essDischargePower = this.hasEss() //
				? this.sum.getEssDischargePower().get() //
				: Integer.valueOf(0);
		if (gridActivePower != null && essDischargePower != null) {
			this.missingMeasurementCycles = 0;
			this.lastMeasurement = new Measurement(gridActivePower, essDischargePower);
			setValue(this, ControllerHeatPumpCluster.ChannelId.MEASUREMENT_MISSING, false);
			return this.lastMeasurement;
		}

		if (this.missingMeasurementCycles < Integer.MAX_VALUE) {
			this.missingMeasurementCycles++;
		}
		var limitReached = this.missingMeasurementCycles >= this.config.missingMeasurementCycles();
		setValue(this, ControllerHeatPumpCluster.ChannelId.MEASUREMENT_MISSING, limitReached);
		return limitReached ? null : this.lastMeasurement;
	}

	/**
	 * Is a storage part of the {@link Sum}?.
	 *
	 * @return true if at least one enabled storage is added to the Sum
	 */
	private boolean hasEss() {
		return this.componentManager.getEnabledComponentsOfType(SymmetricEss.class).stream() //
				.anyMatch(ess -> !(ess instanceof SumOptions options) || options.addToSum());
	}
}
