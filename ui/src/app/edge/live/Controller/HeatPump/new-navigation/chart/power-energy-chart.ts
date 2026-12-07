import { CommonModule } from "@angular/common";
import { ChangeDetectionStrategy, Component } from "@angular/core";
import { ReactiveFormsModule } from "@angular/forms";
import { IonicModule } from "@ionic/angular";
import { TranslateModule, TranslateService } from "@ngx-translate/core";
import { BaseChartDirective } from "ng2-charts";
import { NgxSpinnerModule } from "ngx-spinner";
import { getPowerEnergyChartData } from "src/app/edge/history/Controller/HeatPump/chart/chart-data";
import { AbstractHistoryChart } from "src/app/shared/components/chart/abstracthistorychart";
import { ChartComponentsModule } from "src/app/shared/components/chart/chart.module";
import { HistoryDataErrorModule } from "src/app/shared/components/history-data-error/history-data-error.module";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { HistoryUtils } from "src/app/shared/utils/utils";

/**
 * Standalone variant of the 'Power & energy' heat pump chart. The home page (`heat-pump-home.ts`) embeds it as a Formly
 * `component-line`, the history page (`heat-pump-history.html`) via its selector.
 */
@Component({
    selector: "oe-controller-heatpump-power-energy-chart",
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
export class ControllerHeatPumpPowerEnergyChartComponent extends AbstractHistoryChart {
    public static getChartData(
        component: EdgeConfig.Component | undefined,
        translate: TranslateService,
        chartType: "line" | "bar",
    ): HistoryUtils.ChartData {
        AssertionUtils.assertIsDefined(component);
        return getPowerEnergyChartData(component, translate, chartType);
    }

    protected override getChartData(): HistoryUtils.ChartData {
        const edge = this.edge ?? this.service.currentEdge();
        AssertionUtils.assertIsDefined(edge);

        const config = this.config ?? edge.getCurrentConfig();
        AssertionUtils.assertIsDefined(config);

        const component = this.component ?? config.getComponentSafely(this.route.snapshot.params.componentId);
        AssertionUtils.assertIsDefined(component);

        return ControllerHeatPumpPowerEnergyChartComponent.getChartData(component, this.translate, this.chartType);
    }
}
