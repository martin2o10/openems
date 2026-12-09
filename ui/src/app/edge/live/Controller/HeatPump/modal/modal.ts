import { ChangeDetectionStrategy, Component } from "@angular/core";
import { AbstractModal } from "src/app/shared/components/modal/abstractModal";
import { Converter } from "src/app/shared/components/shared/converter";
import { ChannelAddress, CurrentData } from "src/app/shared/shared";
import { CONVERT_BOOLEAN_TO_ON_OFF, CONVERT_COP, CONVERT_DEMAND_TO_LABEL, CONVERT_FAULT_TO_LABEL, CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS, CONVERT_HEAT_PUMP_POWER_TO_KILOWATT, CONVERT_OPERATING_MODE_TO_LABEL, CONVERT_OPERATING_STATE_TO_LABEL, CONVERT_THOUSANDTH_TO_PERCENT, FACTORY_ID_HEAT_BROETJE_NEO, getModalChannelAddresses, isHeatBroetjeNeo, } from "../shared/shared";

@Component({
    selector: "oe-controller-heatpump-modal",
    templateUrl: "./modal.html",
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class ControllerHeatPumpModalComponent extends AbstractModal {
    protected readonly FACTORY_ID_HEAT_BROETJE_NEO = FACTORY_ID_HEAT_BROETJE_NEO;
    protected readonly CONVERT_WATT_TO_KILOWATT = CONVERT_HEAT_PUMP_POWER_TO_KILOWATT;
    protected readonly CONVERT_TO_KILO_WATTHOURS = CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS;
    protected readonly CONVERT_TO_WATTHOURS = Converter.CONVERT_TO_WATTHOURS();
    protected readonly CONVERT_OPERATING_STATE_TO_LABEL = CONVERT_OPERATING_STATE_TO_LABEL(this.translate);
    protected readonly CONVERT_OPERATING_MODE_TO_LABEL = CONVERT_OPERATING_MODE_TO_LABEL(this.translate);
    protected readonly CONVERT_DEMAND_TO_LABEL = CONVERT_DEMAND_TO_LABEL(this.translate);
    protected readonly CONVERT_FAULT_TO_LABEL = CONVERT_FAULT_TO_LABEL(this.translate);
    protected readonly CONVERT_BOOLEAN_TO_ON_OFF = CONVERT_BOOLEAN_TO_ON_OFF(this.translate);
    protected readonly CONVERT_THOUSANDTH_TO_PERCENT = CONVERT_THOUSANDTH_TO_PERCENT;
    protected readonly CONVERT_COP = CONVERT_COP;
    protected remainingHeatEnergy: number | null = null;

    protected isBroetjeNeo(): boolean {
        return isHeatBroetjeNeo(this.component);
    }

    protected override onCurrentData(currentData: CurrentData): void {
        if (this.component == null) {
            return;
        }
        this.remainingHeatEnergy = currentData.allComponents[this.component.id + "/RemainingHeatEnergy"] ?? null;
    }

    /** Whether the device delivers the RemainingHeatEnergy channel (nature-generic). */
    protected hasRemainingHeatEnergy(): boolean {
        return this.remainingHeatEnergy != null;
    }

    /** Whether the given config switch for optional registers of HeatPump.Broetje.Neo is enabled. */
    protected isOptionalRegisterGroupEnabled(property: string): boolean {
        return this.component?.properties?.[property] === true;
    }

    protected override getChannelAddresses(): ChannelAddress[] {
        if (this.component == null) {
            return [];
        }
        return getModalChannelAddresses(this.component);
    }
}
