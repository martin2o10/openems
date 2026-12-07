import { CommonModule } from "@angular/common";
import { ChangeDetectionStrategy, Component } from "@angular/core";
import { ReactiveFormsModule } from "@angular/forms";
import { IonicModule } from "@ionic/angular";
import { TranslateModule, TranslateService } from "@ngx-translate/core";
import { BaseChartDirective } from "ng2-charts";
import { NgxSpinnerModule } from "ngx-spinner";
import { getTemperaturesChartData } from "src/app/edge/history/Controller/HeatPump/chart/chart-data";
import { ChronoUnit } from "src/app/edge/history/shared";
import { AbstractHistoryChart } from "src/app/shared/components/chart/abstracthistorychart";
import { ChartComponentsModule } from "src/app/shared/components/chart/chart.module";
import { HistoryDataErrorModule } from "src/app/shared/components/history-data-error/history-data-error.module";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { HistoryUtils } from "src/app/shared/utils/utils";

/**
 * Standalone variant of the 'Temperatures' heat pump chart, so it can be embedded in the
 * new-navigation pages via `ngComponentOutlet`.
 */
@Component({
    selector: "oe-controller-heatpump-temperatures-chart",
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
export class ControllerHeatPumpTemperaturesChartComponent extends AbstractHistoryChart {
    public static getChartData(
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

        return ControllerHeatPumpTemperaturesChartComponent.getChartData(component, this.translate);
    }

    /**
     * Month/year view: temperatures have no energy channels, so the energy-per-period query of the base implementation
     * would stay empty. Delegate to the timeline data path instead, which delivers daily/monthly averages (rrd4j
     * AVERAGE consolidation) rendered as bars. Mirrors the module-based variant in
     * `edge/history/Controller/HeatPump`.
     */
    protected override loadBarChart(unit: ChronoUnit.Type): Promise<void> {
        return this.loadTimeLineChart(unit);
    }
}
