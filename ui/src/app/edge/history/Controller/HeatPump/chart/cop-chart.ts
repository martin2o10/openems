import { ChangeDetectionStrategy, Component } from "@angular/core";
import { TranslateService } from "@ngx-translate/core";
import { ChronoUnit } from "src/app/edge/history/shared";
import { isHeatBroetjeNeo } from "src/app/edge/live/Controller/HeatPump/shared/shared";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { HistoryUtils } from "src/app/shared/utils/utils";
import { AbstractHeatPumpChart } from "./abstract-heat-pump-chart";
import { getCopChartData } from "./chart-data";

@Component({
    selector: "controller-heatpump-cop-chart",
    templateUrl: "../../../../../shared/components/chart/abstracthistorychart.html",
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class CopChartComponent extends AbstractHeatPumpChart {
    protected static getChartData(
        component: EdgeConfig.Component | undefined,
        translate: TranslateService,
    ): HistoryUtils.ChartData {
        AssertionUtils.assertIsDefined(component);
        return getCopChartData(component, translate);
    }

    protected override getChartData(): HistoryUtils.ChartData {
        const component = this.getHeatPumpComponent();

        return CopChartComponent.getChartData(component, this.translate);
    }

    /**
     * Month/year view, factory-dependent: HeatPump.Broetje.Neo has the thermal/electric energy channels, so the native
     * energy path (`super.loadBarChart`) is used and the COP bar is the per-bucket energy ratio. Generic heat pumps
     * have no thermal energy channel, so the timeline data path is used (daily/monthly averages of the COP channel,
     * rendered as bars).
     */
    protected override loadBarChart(unit: ChronoUnit.Type): Promise<void> {
        const component = this.getHeatPumpComponent();

        if (isHeatBroetjeNeo(component)) {
            return super.loadBarChart(unit);
        }
        return this.loadTimeLineChart(unit);
    }
}
