import { TestContext, TestingUtils } from "src/app/shared/components/shared/testing/utils.spec";
import { EdgeConfig } from "src/app/shared/shared";
import heatPumpEn from "../i18n/en.json";
import { ControllerHeatPumpDataGridComponent, HeatPumpDataSection } from "./heat-pump-data-grid";

describe("ControllerHeatPumpDataGridComponent", () => {
    let testContext: TestContext;

    beforeEach(async () => {
        testContext = await TestingUtils.sharedSetup();
        testContext.translate.setTranslation("en", heatPumpEn, true);
        testContext.translate.use("en");
    });

    function getSections(component: EdgeConfig.Component): HeatPumpDataSection[] {
        return ControllerHeatPumpDataGridComponent.getSections(testContext.translate, component);
    }

    function toNameAndChannel(fields: { name: string; channel: string }[]) {
        return fields.map((field) => ({ name: field.name, channel: field.channel }));
    }

    describe("Broetje BLW NEO", () => {
        it("+getSections() returns the three thematic cards", () => {
            const component = new EdgeConfig.Component(
                "heatPump0",
                "Broetje BLW NEO",
                true,
                false,
                "HeatPump.Broetje.Neo",
                {},
            );
            const sections = getSections(component);

            expect(sections.map((section) => section.title)).toEqual(["Power & energy", "Temperatures", "Operation"]);

            expect(toNameAndChannel(sections[0].fields)).toEqual([
                { name: "Thermal power", channel: "heatPump0/ThermalPower" },
                { name: "Electric power", channel: "heatPump0/ActivePower" },
                { name: "Coefficient of performance (COP)", channel: "heatPump0/CoefficientOfPerformance" },
                { name: "Consumption energy", channel: "heatPump0/ActiveConsumptionEnergy" },
                { name: "Remaining heat energy", channel: "heatPump0/RemainingHeatEnergy" },
                { name: "Thermal energy - heating", channel: "heatPump0/ThermalEnergyHeating" },
                { name: "Electric energy - heating", channel: "heatPump0/ElectricEnergyHeating" },
                { name: "Thermal energy - hot water", channel: "heatPump0/ThermalEnergyDhws" },
                { name: "Electric energy - hot water", channel: "heatPump0/ElectricEnergyDhws" },
                { name: "Thermal energy - total", channel: "heatPump0/ThermalEnergyTotal" },
            ]);

            expect(toNameAndChannel(sections[1].fields)).toEqual([
                { name: "Heating water temperature", channel: "heatPump0/Temperature" },
                { name: "Target temperature", channel: "heatPump0/TargetTemperature" },
                { name: "Flow temperature", channel: "heatPump0/FlowTemperature" },
                { name: "Return temperature", channel: "heatPump0/ReturnTemperature" },
                { name: "Hot water temperature", channel: "heatPump0/DomesticHotWaterTemperature" },
                { name: "Outdoor temperature", channel: "heatPump0/OutdoorTemperature" },
            ]);

            expect(toNameAndChannel(sections[2].fields)).toEqual([
                { name: "Operating mode", channel: "heatPump0/OperatingMode" },
                { name: "Demand", channel: "heatPump0/Demand" },
                { name: "Compressor running", channel: "heatPump0/CompressorRunning" },
                { name: "Compressor speed", channel: "heatPump0/CompressorSpeed" },
                { name: "Grid operator release", channel: "heatPump0/GridOperatorRelease" },
                { name: "Device fault", channel: "heatPump0/DeviceFault" },
                { name: "Defrost valve active", channel: "heatPump0/DefrostValveActive" },
            ]);
        });

        it("+getSections() appends optional registers to the matching cards", () => {
            const component = new EdgeConfig.Component(
                "heatPump0",
                "Broetje BLW NEO",
                true,
                false,
                "HeatPump.Broetje.Neo",
                {
                    readPressures: true,
                    readSourceTemperatures: true,
                    readOperatingHours: true,
                },
            );
            const sections = getSections(component);

            expect(toNameAndChannel(sections[1].fields).slice(-2)).toEqual([
                { name: "Source flow temperature", channel: "heatPump0/SourceFlowTemperature" },
                { name: "Source return temperature", channel: "heatPump0/SourceReturnTemperature" },
            ]);
            expect(toNameAndChannel(sections[2].fields.slice(-4))).toEqual([
                { name: "Pressure 1", channel: "heatPump0/Pressure1" },
                { name: "Pressure 2", channel: "heatPump0/Pressure2" },
                { name: "Operating hours domestic hot water", channel: "heatPump0/OperatingHours1" },
                { name: "Operating hours heating", channel: "heatPump0/OperatingHours2" },
            ]);
            expect(sections.flatMap((section) => section.fields).length).toBe(29);
        });

        it("+getSections() uses converting field converters", () => {
            const component = new EdgeConfig.Component(
                "heatPump0",
                "Broetje BLW NEO",
                true,
                false,
                "HeatPump.Broetje.Neo",
                {},
            );
            const fields = getSections(component).flatMap((section) => section.fields);
            const byChannel = (channelId: string) =>
                fields.find((field) => field.channel === "heatPump0/" + channelId)!;

            expect(fields.every((field) => typeof field.converter === "function")).toBeTrue();
            // Formatting is locale-aware; tests run with the default language (German)
            expect(byChannel("ThermalPower").converter(4200)).toBe("4,2 kW");
            expect(byChannel("CoefficientOfPerformance").converter(3)).toBe("3");
            expect(byChannel("Temperature").converter(230)).toBe("23 °C");
            expect(byChannel("OperatingMode").converter(1)).toBe("Automatic");
            expect(byChannel("Demand").converter(20)).toBe("Space heating");
            expect(byChannel("CompressorRunning").converter(1)).toBe("On");
            expect(byChannel("CompressorSpeed").converter(600)).toBe("60 %");
            expect(byChannel("DeviceFault").converter(0)).toBe("Ok");
            expect(byChannel("ThermalEnergyHeating").converter(21000)).toBe("21 kWh");
        });

        it("+getSections() filters the remaining heat energy field to non-null values", () => {
            const component = new EdgeConfig.Component(
                "heatPump0",
                "Broetje BLW NEO",
                true,
                false,
                "HeatPump.Broetje.Neo",
                {},
            );
            const fields = getSections(component).flatMap((section) => section.fields);
            const remainingHeatEnergy = fields.find((field) => field.channel === "heatPump0/RemainingHeatEnergy")!;

            expect(remainingHeatEnergy.filter).toBeDefined();
            expect(remainingHeatEnergy.filter!(500)).toBeTrue();
            expect(remainingHeatEnergy.filter!(null)).toBeFalse();
        });
    });

    describe("Other ManagedHeatPump", () => {
        it("+getSections() returns only the common cards and omits the operation card", () => {
            const component = new EdgeConfig.Component("heatPump1", "Other Heat Pump", true, false, "Heat.Other", {});
            const sections = getSections(component);

            expect(sections.map((section) => section.title)).toEqual(["Power & energy", "Temperatures"]);

            expect(toNameAndChannel(sections[0].fields)).toEqual([
                { name: "Thermal power", channel: "heatPump1/ThermalPower" },
                { name: "Electric power", channel: "heatPump1/ActivePower" },
                { name: "Coefficient of performance (COP)", channel: "heatPump1/CoefficientOfPerformance" },
                { name: "Consumption energy", channel: "heatPump1/ActiveConsumptionEnergy" },
                { name: "Remaining heat energy", channel: "heatPump1/RemainingHeatEnergy" },
            ]);

            expect(toNameAndChannel(sections[1].fields)).toEqual([
                { name: "Heating water temperature", channel: "heatPump1/Temperature" },
                { name: "Target temperature", channel: "heatPump1/TargetTemperature" },
            ]);
        });
    });
});
