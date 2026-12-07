import { CommonModule } from "@angular/common";
import { ChangeDetectionStrategy, Component } from "@angular/core";
import { ReactiveFormsModule } from "@angular/forms";
import { IonicModule } from "@ionic/angular";
import { TranslateModule, TranslateService } from "@ngx-translate/core";
import { BaseChartDirective } from "ng2-charts";
import { NgxSpinnerModule } from "ngx-spinner";
import { getCopChartData } from "src/app/edge/history/Controller/HeatPump/chart/chart-data";
import { ChronoUnit } from "src/app/edge/history/shared";
import { isHeatBroetjeNeo } from "src/app/edge/live/Controller/HeatPump/shared/shared";
import { AbstractHistoryChart } from "src/app/shared/components/chart/abstracthistorychart";
import { ChartComponentsModule } from "src/app/shared/components/chart/chart.module";
import { HistoryDataErrorModule } from "src/app/shared/components/history-data-error/history-data-error.module";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { HistoryUtils } from "src/app/shared/utils/utils";

/**
 * Standalone variant of the 'COP' heat pump chart, so it can be embedded in the new-navigation
 * pages via `ngComponentOutlet`.
 */
@Component({
    selector: "oe-controller-heatpump-cop-chart",
    templateUrl: "../../../../../../shared/components/chart/abstracthistorychart.html",
    standalone: true,
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [
        BaseChartDirective,
        ReactiveFormsModule,
        CommonModule,
        IonicModule,
        TranslateModule,
        ChartComponentsModule,
        HistoryDataErrorModule,
        NgxSpinnerModule,
    ],
})
export class ControllerHeatPumpCopChartComponent extends AbstractHistoryChart {
    public static getChartData(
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

        return ControllerHeatPumpCopChartComponent.getChartData(component, this.translate);
    }

    /**
     * Month/year view, factory-dependent: Heat.Broetje.Neo has the thermal/electric energy channels, so the native
     * energy path (`super.loadBarChart`) is used and the COP bar is the per-bucket energy ratio. Generic heat pumps
     * have no thermal energy channel, so the timeline data path is used (daily/monthly averages of the COP channel,
     * rendered as bars). Mirrors the module-based variant in `edge/history/Controller/HeatPump`.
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
