import { ChangeDetectionStrategy, Component } from "@angular/core";
import { ReactiveFormsModule } from "@angular/forms";
import { IonicModule } from "@ionic/angular";
import { TranslateModule } from "@ngx-translate/core";
import { NgxSpinnerModule } from "ngx-spinner";
import { AbstractHistoryChartOverview } from "src/app/shared/components/chart/abstractHistoryChartOverview";
import { ChartComponentsModule } from "src/app/shared/components/chart/chart.module";
import { ComponentsBaseModule } from "src/app/shared/components/components.module";
import { HistoryDataErrorModule } from "src/app/shared/components/history-data-error/history-data-error.module";
import { PickdateComponentModule } from "src/app/shared/components/pickdate/pickdate.module";
import { ControllerHeatPumpCopChartComponent } from "./chart/cop-chart";
import { ControllerHeatPumpPowerEnergyChartComponent } from "./chart/power-energy-chart";
import { ControllerHeatPumpTemperaturesChartComponent } from "./chart/temperatures-chart";

type HeatPumpHistoryTab = "temperatures" | "powerEnergy" | "cop";

/**
 * New-navigation history page of a managed heat pump. Shows the temperature, power/energy and COP charts as tabs,
 * with a pickdate header for period selection.
 */
@Component({
    selector: "oe-controller-heatpump-history",
    templateUrl: "./heat-pump-history.html",
    standalone: true,
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [
        ReactiveFormsModule,
        IonicModule,
        TranslateModule,
        ChartComponentsModule,
        HistoryDataErrorModule,
        NgxSpinnerModule,
        ComponentsBaseModule,
        PickdateComponentModule,
        ControllerHeatPumpTemperaturesChartComponent,
        ControllerHeatPumpPowerEnergyChartComponent,
        ControllerHeatPumpCopChartComponent,
    ],
})
export class ControllerHeatPumpHistoryComponent extends AbstractHistoryChartOverview {
    /**
     * Height of the history chart, in percent of the available view height. 85 % leaves room for the tab bar and
     * the chart title, so the whole page fits on one screen without scrolling.
     */
    protected readonly CHART_HEIGHT_PERCENTAGE = 85;

    protected selectedTab: HeatPumpHistoryTab = "temperatures";

    protected setTab(event: CustomEvent): void {
        const value = event.detail?.value;
        if (value === "temperatures" || value === "powerEnergy" || value === "cop") {
            this.selectedTab = value;
        }
    }
}
