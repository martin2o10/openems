import { ChangeDetectionStrategy, Component } from "@angular/core";
import { TranslateService } from "@ngx-translate/core";
import { ChronoUnit } from "src/app/edge/history/shared";
import { isHeatBroetjeNeo } from "src/app/edge/live/Controller/HeatPump/shared/shared";
import { AbstractHistoryChart } from "src/app/shared/components/chart/abstracthistorychart";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { HistoryUtils } from "src/app/shared/utils/utils";
import { getCopChartData } from "./chart-data";

@Component({
    selector: "controller-heatpump-cop-chart",
    templateUrl: "../../../../../shared/components/chart/abstracthistorychart.html",
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class CopChartComponent extends AbstractHistoryChart {
    protected static getChartData(
        component: EdgeConfig.Component | undefined,
        translate: TranslateService,
    ): HistoryUtils.ChartData {
        AssertionUtils.assertIsDefined(component);
        return getCopChartData(component, translate);
    }

    protected override getChartData(): HistoryUtils.ChartData {
        const edge = this.edge ?? this.service.currentEdge();
        AssertionUtils.assertIsDefined(edge);

        const config = this.config ?? edge.getCurrentConfig();
        AssertionUtils.assertIsDefined(config);

        const component = this.component ?? config.getComponentSafely(this.route.snapshot.params.componentId);
        AssertionUtils.assertIsDefined(component);

        return CopChartComponent.getChartData(component, this.translate);
    }

    /**
     * Month/year view, factory-dependent: Heat.Broetje.Neo has the thermal/electric energy channels, so the native
     * energy path (`super.loadBarChart`) is used and the COP bar is the per-bucket energy ratio. Generic heat pumps
     * have no thermal energy channel, so the timeline data path is used (daily/monthly averages of the COP channel,
     * rendered as bars).
     */
    protected override loadBarChart(unit: ChronoUnit.Type): Promise<void> {
        const edge = this.edge ?? this.service.currentEdge();
        AssertionUtils.assertIsDefined(edge);

        const config = this.config ?? edge.getCurrentConfig();
        AssertionUtils.assertIsDefined(config);

        const component = this.component ?? config.getComponentSafely(this.route.snapshot.params.componentId);
        AssertionUtils.assertIsDefined(component);

        if (isHeatBroetjeNeo(component)) {
            return super.loadBarChart(unit);
        }
        return this.loadTimeLineChart(unit);
    }
}
