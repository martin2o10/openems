import { ChangeDetectionStrategy, Component, model } from "@angular/core";
import { IonicModule } from "@ionic/angular";
import { TranslateModule } from "@ngx-translate/core";

export type HeatPumpHistoryTab = "temperatures" | "powerEnergy" | "cop";

/** Tab bar of the heat pump history views, used by the module-based overview and the new-navigation history page. */
@Component({
    selector: "oe-controller-heatpump-history-tabs",
    templateUrl: "./history-tabs.html",
    standalone: true,
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [IonicModule, TranslateModule],
})
export class ControllerHeatPumpHistoryTabsComponent {
    public readonly selectedTab = model<HeatPumpHistoryTab>("temperatures");

    protected setTab(event: CustomEvent): void {
        const value = event.detail?.value;
        if (value === "temperatures" || value === "powerEnergy" || value === "cop") {
            this.selectedTab.set(value);
        }
    }
}
