import { ChangeDetectionStrategy, Component } from "@angular/core";
import { PowerEnergyChartComponent } from "src/app/edge/history/Controller/HeatPump/chart/power-energy-chart";
import { STANDALONE_HEAT_PUMP_CHART_IMPORTS } from "./standalone-chart-imports";

/**
 * Standalone variant of the 'Power & energy' heat pump chart. The home page (`heat-pump-home.ts`) embeds it as a Formly
 * `component-line`, the history page (`heat-pump-history.html`) via its selector. The chart logic is inherited from the
 * module-based variant in `edge/history/Controller/HeatPump`.
 */
@Component({
    selector: "oe-controller-heatpump-power-energy-chart",
    templateUrl: "../../../../../../shared/components/chart/abstracthistorychart.html",
    standalone: true,
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: STANDALONE_HEAT_PUMP_CHART_IMPORTS,
})
export class ControllerHeatPumpPowerEnergyChartComponent extends PowerEnergyChartComponent {}
