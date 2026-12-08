import { ChangeDetectionStrategy, Component } from "@angular/core";
import { TranslateService } from "@ngx-translate/core";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { HistoryUtils } from "src/app/shared/utils/utils";
import { AbstractHeatPumpChart } from "./abstract-heat-pump-chart";
import { getPowerEnergyChartData } from "./chart-data";

@Component({
    selector: "controller-heatpump-power-energy-chart",
    templateUrl: "../../../../../shared/components/chart/abstracthistorychart.html",
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class PowerEnergyChartComponent extends AbstractHeatPumpChart {
    protected static getChartData(
        component: EdgeConfig.Component | undefined,
        translate: TranslateService,
        chartType: "line" | "bar",
    ): HistoryUtils.ChartData {
        AssertionUtils.assertIsDefined(component);
        return getPowerEnergyChartData(component, translate, chartType);
    }

    protected override getChartData(): HistoryUtils.ChartData {
        const component = this.getHeatPumpComponent();

        return PowerEnergyChartComponent.getChartData(component, this.translate, this.chartType);
    }
}
