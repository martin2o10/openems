import { ChangeDetectionStrategy, Component } from "@angular/core";
import { TranslateService } from "@ngx-translate/core";
import { ChronoUnit } from "src/app/edge/history/shared";
import { AbstractHistoryChart } from "src/app/shared/components/chart/abstracthistorychart";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { HistoryUtils } from "src/app/shared/utils/utils";
import { getTemperaturesChartData } from "./chart-data";

@Component({
    selector: "controller-heatpump-temperatures-chart",
    templateUrl: "../../../../../shared/components/chart/abstracthistorychart.html",
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class TemperaturesChartComponent extends AbstractHistoryChart {
    protected static getChartData(
        component: EdgeConfig.Component | undefined,
        translate: TranslateService,
    ): HistoryUtils.ChartData {
        AssertionUtils.assertIsDefined(component);
        return getTemperaturesChartData(component, translate);
    }

    protected override getChartData(): HistoryUtils.ChartData {
        const edge = this.edge ?? this.service.currentEdge();
        AssertionUtils.assertIsDefined(edge);

        const config = this.config ?? edge.getCurrentConfig();
        AssertionUtils.assertIsDefined(config);

        const component = this.component ?? config.getComponentSafely(this.route.snapshot.params.componentId);
        AssertionUtils.assertIsDefined(component);

        return TemperaturesChartComponent.getChartData(component, this.translate);
    }

    /**
     * Month/year view: temperatures have no energy channels, so the energy-per-period query of the base implementation
     * would stay empty. Delegate to the timeline data path instead, which delivers daily/monthly averages (rrd4j
     * AVERAGE consolidation) rendered as bars.
     */
    protected override loadBarChart(unit: ChronoUnit.Type): Promise<void> {
        return this.loadTimeLineChart(unit);
    }
}
