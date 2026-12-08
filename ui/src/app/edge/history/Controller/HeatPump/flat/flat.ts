import { ChangeDetectionStrategy, Component, OnDestroy } from "@angular/core";
import { Subscription } from "rxjs";
import { CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS, CONVERT_HEAT_PUMP_POWER_TO_KILOWATT, } from "src/app/edge/live/Controller/HeatPump/shared/shared";
import { AbstractFlatWidget } from "src/app/shared/components/flat/abstract-flat-widget";
import { ChannelAddress } from "src/app/shared/shared";

@Component({
    selector: "controller-heatpump-history-widget",
    templateUrl: "./flat.html",
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class ControllerHeatPumpHistoryFlatComponent extends AbstractFlatWidget implements OnDestroy {
    protected consumptionEnergy: number | null = null;
    protected readonly CONVERT_WATT_TO_KILOWATT = CONVERT_HEAT_PUMP_POWER_TO_KILOWATT;
    protected readonly CONVERT_TO_KILO_WATTHOURS = CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS;
    private historyPeriodSubscription: Subscription | null = null;

    public override ngOnDestroy(): void {
        this.historyPeriodSubscription?.unsubscribe();
        super.ngOnDestroy();
    }

    protected override afterIsInitialized(): void {
        // historyPeriod is a BehaviorSubject and emits immediately on subscribe
        this.historyPeriodSubscription = this.service.historyPeriod.subscribe(() => this.updateConsumptionEnergy());
    }

    /** Queries the consumption energy of the selected period (instead of the live counter). */
    private updateConsumptionEnergy(): void {
        if (this.component == null) {
            return;
        }
        const componentId = this.component.id;
        const period = this.service.historyPeriod.value;
        this.service
            .queryEnergy(period.from, period.to, [new ChannelAddress(componentId, "ActiveConsumptionEnergy")])
            .then((response) => {
                this.consumptionEnergy = response.result.data[componentId + "/ActiveConsumptionEnergy"] ?? null;
            })
            .catch(() => {
                this.consumptionEnergy = null;
            });
    }
}
