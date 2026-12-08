import { ChangeDetectionStrategy, Component } from "@angular/core";
import { TemperaturesChartComponent } from "src/app/edge/history/Controller/HeatPump/chart/temperatures-chart";
import { STANDALONE_HEAT_PUMP_CHART_IMPORTS } from "./standalone-chart-imports";

/**
 * Standalone variant of the 'Temperatures' heat pump chart, embedded by the history page (`heat-pump-history.html`) via
 * its selector. The chart logic is inherited from the module-based variant in `edge/history/Controller/HeatPump`.
 */
@Component({
    selector: "oe-controller-heatpump-temperatures-chart",
    templateUrl: "../../../../../../shared/components/chart/abstracthistorychart.html",
    standalone: true,
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: STANDALONE_HEAT_PUMP_CHART_IMPORTS,
})
export class ControllerHeatPumpTemperaturesChartComponent extends TemperaturesChartComponent {}
