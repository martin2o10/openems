import { CommonModule } from "@angular/common";
import { NgModule } from "@angular/core";
import { BrowserModule } from "@angular/platform-browser";
import { IonicModule } from "@ionic/angular";
import { TranslateModule } from "@ngx-translate/core";
import { ControllerHeatPumpModule } from "src/app/edge/live/Controller/HeatPump/HeatPump";
import { SharedModule } from "src/app/shared/shared.module";
import { CopChartComponent } from "./chart/cop-chart";
import { PowerEnergyChartComponent } from "./chart/power-energy-chart";
import { TemperaturesChartComponent } from "./chart/temperatures-chart";
import { ControllerHeatPumpHistoryFlatComponent } from "./flat/flat";
import { ControllerHeatPumpOverviewComponent } from "./overview/overview";
import { ControllerHeatPumpHistoryTabsComponent } from "./tabs/history-tabs";

// NOTE: translations are registered by the imported ControllerHeatPumpModule

@NgModule({
    imports: [
        BrowserModule,
        CommonModule,
        IonicModule,
        SharedModule,
        TranslateModule,
        ControllerHeatPumpModule,
        ControllerHeatPumpHistoryTabsComponent,
    ],
    declarations: [
        TemperaturesChartComponent,
        PowerEnergyChartComponent,
        CopChartComponent,
        ControllerHeatPumpOverviewComponent,
        ControllerHeatPumpHistoryFlatComponent,
    ],
    exports: [
        TemperaturesChartComponent,
        PowerEnergyChartComponent,
        CopChartComponent,
        ControllerHeatPumpOverviewComponent,
        ControllerHeatPumpHistoryFlatComponent,
    ],
})
export class ControllerHeatPumpHistoryModule {}
