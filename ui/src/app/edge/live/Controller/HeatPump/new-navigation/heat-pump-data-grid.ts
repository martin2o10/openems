import { ChangeDetectionStrategy, Component, OnInit, inject, Input } from "@angular/core";
import { IonicModule } from "@ionic/angular";
import { TranslateService } from "@ngx-translate/core";
import { ComponentsBaseModule } from "src/app/shared/components/components.module";
import { Converter } from "src/app/shared/components/shared/converter";
import { Filter } from "src/app/shared/components/shared/filter";
import { OeFormlyField } from "src/app/shared/components/shared/oe-formly-component";
import { EdgeConfig } from "src/app/shared/shared";
import { CONVERT_BOOLEAN_TO_ON_OFF, CONVERT_COP, CONVERT_DEMAND_TO_LABEL, CONVERT_FAULT_TO_LABEL, CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS, CONVERT_HEAT_PUMP_POWER_TO_KILOWATT, CONVERT_OPERATING_MODE_TO_LABEL, CONVERT_THOUSANDTH_TO_PERCENT, isHeatBroetjeNeo, } from "../shared/shared";

export type HeatPumpValueConverter = NonNullable<OeFormlyField.ChannelLine["converter"]>;

export type HeatPumpDataField = {
    /** Translated label of the field */
    name: string;
    /** Full channel address, e.g. 'heatPump0/ThermalPower' */
    channel: string;
    /** Converts the raw channel value to a display string */
    converter: HeatPumpValueConverter;
    /** Optional: hides the field if the filter returns false */
    filter?: Filter;
};

export type HeatPumpDataSection = {
    /** Translated title of the card */
    title: string;
    /** Data fields shown inside the card */
    fields: HeatPumpDataField[];
};

/**
 * Shows all heat pump channel values as compact, thematic cards ('Power & energy', 'Temperatures', 'Operation'), so the
 * whole detail page (status, chart, all values) fits on one screen without scrolling.
 *
 * Each value is rendered by the common 'oe-modal-line' component, which subscribes to its channel itself - the same
 * mechanism the new-navigation pages use.
 */
@Component({
    selector: "oe-controller-heatpump-data-grid",
    templateUrl: "./heat-pump-data-grid.html",
    styles: [
        `
            :host {
                display: block;
            }
            /* Stretch cards to the height of the tallest card in the row */
            ion-col {
                display: flex;
            }
            .heatpump-data-card {
                flex: 1;
                width: 100%;
            }
        `,
    ],
    standalone: true,
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [IonicModule, ComponentsBaseModule],
})
export class ControllerHeatPumpDataGridComponent implements OnInit {
    @Input({ required: true }) public component!: EdgeConfig.Component;

    protected sections: HeatPumpDataSection[] = [];
    private readonly translate = inject(TranslateService);

    /**
     * Gets the data sections of the heat pump: common ManagedHeatPump values, the additional HeatPump.Broetje.Neo
     * values and its optional registers, if they are enabled in the config. Empty sections are omitted.
     *
     * @param translate The TranslateService
     * @param component The heat pump component
     */
    public static getSections(translate: TranslateService, component: EdgeConfig.Component): HeatPumpDataSection[] {
        const field = (
            label: string,
            channelId: string,
            converter: HeatPumpValueConverter,
            filter?: Filter,
        ): HeatPumpDataField => ({
            name: translate.instant(label),
            channel: component.id + "/" + channelId,
            converter: converter,
            ...(filter != null ? { filter: filter } : {}),
        });

        const powerAndEnergy: HeatPumpDataField[] = [
            field("HEAT_PUMP.THERMAL_POWER", "ThermalPower", CONVERT_HEAT_PUMP_POWER_TO_KILOWATT),
            field("HEAT_PUMP.ELECTRIC_POWER", "ActivePower", CONVERT_HEAT_PUMP_POWER_TO_KILOWATT),
            field("HEAT_PUMP.COP", "CoefficientOfPerformance", CONVERT_COP),
            field("HEAT_PUMP.CONSUMPTION_ENERGY", "ActiveConsumptionEnergy", CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS),
            field(
                "HEAT_PUMP.REMAINING_HEAT_ENERGY",
                "RemainingHeatEnergy",
                Converter.CONVERT_TO_WATTHOURS(),
                Filter.NOT_NULL_OR_UNDEFINED,
            ),
        ];

        const temperatures: HeatPumpDataField[] = [
            field("HEAT_PUMP.HEATING_WATER_TEMPERATURE", "Temperature", Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS),
            field("HEAT_PUMP.TARGET_TEMPERATURE", "TargetTemperature", Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS),
        ];

        let operation: HeatPumpDataField[] = [];

        if (isHeatBroetjeNeo(component)) {
            powerAndEnergy.push(
                field(
                    "HEAT_PUMP.ENERGY.THERMAL_HEATING",
                    "ThermalEnergyHeating",
                    CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS,
                ),
                field(
                    "HEAT_PUMP.ENERGY.ELECTRIC_HEATING",
                    "ElectricEnergyHeating",
                    CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS,
                ),
                field("HEAT_PUMP.ENERGY.THERMAL_DHWS", "ThermalEnergyDhws", CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS),
                field(
                    "HEAT_PUMP.ENERGY.ELECTRIC_DHWS",
                    "ElectricEnergyDhws",
                    CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS,
                ),
                field(
                    "HEAT_PUMP.ENERGY.THERMAL_TOTAL",
                    "ThermalEnergyTotal",
                    CONVERT_HEAT_PUMP_ENERGY_TO_KILOWATTHOURS,
                ),
            );

            temperatures.push(
                field("HEAT_PUMP.FLOW_TEMPERATURE", "FlowTemperature", Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS),
                field(
                    "HEAT_PUMP.RETURN_TEMPERATURE",
                    "ReturnTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
                field(
                    "HEAT_PUMP.DOMESTIC_HOT_WATER_TEMPERATURE",
                    "DomesticHotWaterTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
                field(
                    "HEAT_PUMP.OUTDOOR_TEMPERATURE",
                    "OutdoorTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
            );

            operation = [
                field("HEAT_PUMP.OPERATING_MODE", "OperatingMode", CONVERT_OPERATING_MODE_TO_LABEL(translate)),
                field("HEAT_PUMP.DEMAND", "Demand", CONVERT_DEMAND_TO_LABEL(translate)),
                field("HEAT_PUMP.COMPRESSOR_RUNNING", "CompressorRunning", CONVERT_BOOLEAN_TO_ON_OFF(translate)),
                field("HEAT_PUMP.COMPRESSOR_SPEED", "CompressorSpeed", CONVERT_THOUSANDTH_TO_PERCENT),
                field("HEAT_PUMP.GRID_OPERATOR_RELEASE", "GridOperatorRelease", CONVERT_BOOLEAN_TO_ON_OFF(translate)),
                field("HEAT_PUMP.DEVICE_FAULT", "DeviceFault", CONVERT_FAULT_TO_LABEL(translate)),
                field("HEAT_PUMP.DEFROST_VALVE_ACTIVE", "DefrostValveActive", CONVERT_BOOLEAN_TO_ON_OFF(translate)),
            ];
        }

        const properties = component.properties ?? {};
        if (properties.readPressures === true) {
            operation.push(
                field("HEAT_PUMP.OPTIONAL_REGISTERS.PRESSURE_1", "Pressure1", Converter.TO_STRING),
                field("HEAT_PUMP.OPTIONAL_REGISTERS.PRESSURE_2", "Pressure2", Converter.TO_STRING),
            );
        }
        if (properties.readSourceTemperatures === true) {
            temperatures.push(
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.SOURCE_FLOW_TEMPERATURE",
                    "SourceFlowTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.SOURCE_RETURN_TEMPERATURE",
                    "SourceReturnTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
            );
        }
        if (properties.readRefrigerantTemperatures === true) {
            temperatures.push(
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.SUCTION_GAS_TEMPERATURE",
                    "SuctionGasTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.EVAPORATION_TEMPERATURE",
                    "EvaporationTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.CONDENSATION_TEMPERATURE",
                    "CondensationTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.HOT_GAS_TEMPERATURE",
                    "HotGasTemperature",
                    Converter.DEZIDEGREE_CELSIUS_TO_DEGREE_CELSIUS,
                ),
            );
        }
        if (properties.readPumpFlags === true) {
            operation.push(
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.PUMP_1_ACTIVE",
                    "Pump1Active",
                    CONVERT_BOOLEAN_TO_ON_OFF(translate),
                ),
                field(
                    "HEAT_PUMP.OPTIONAL_REGISTERS.PUMP_2_ACTIVE",
                    "Pump2Active",
                    CONVERT_BOOLEAN_TO_ON_OFF(translate),
                ),
            );
        }
        if (properties.readFlowRate === true) {
            operation.push(field("HEAT_PUMP.OPTIONAL_REGISTERS.VOLUME_FLOW", "VolumeFlow", Converter.TO_STRING));
        }
        if (properties.readOperatingHours === true) {
            operation.push(
                field("HEAT_PUMP.OPTIONAL_REGISTERS.OPERATING_HOURS_1", "OperatingHours1", Converter.CONVERT_TO_HOUR),
                field("HEAT_PUMP.OPTIONAL_REGISTERS.OPERATING_HOURS_2", "OperatingHours2", Converter.CONVERT_TO_HOUR),
            );
        }

        return [
            {
                title: translate.instant("HEAT_PUMP.HISTORY.POWER_AND_ENERGY"),
                fields: powerAndEnergy,
            },
            {
                title: translate.instant("HEAT_PUMP.HISTORY.TEMPERATURES"),
                fields: temperatures,
            },
            {
                title: translate.instant("HEAT_PUMP.SECTIONS.OPERATION"),
                fields: operation,
            },
        ].filter((section) => section.fields.length > 0);
    }

    public ngOnInit(): void {
        this.sections = ControllerHeatPumpDataGridComponent.getSections(this.translate, this.component);
    }
}
