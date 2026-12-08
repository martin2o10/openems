import { ChangeDetectionStrategy, Component } from "@angular/core";
import { AbstractHistoryChartOverview } from "src/app/shared/components/chart/abstractHistoryChartOverview";
import { HeatPumpHistoryTab } from "../tabs/history-tabs";

@Component({
    selector: "controller-heatpump-overview",
    templateUrl: "./overview.html",
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class ControllerHeatPumpOverviewComponent extends AbstractHistoryChartOverview {
    protected selectedTab: HeatPumpHistoryTab = "temperatures";
}
