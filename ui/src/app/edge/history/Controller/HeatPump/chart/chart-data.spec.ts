import { TranslateService } from "@ngx-translate/core";
import heatPumpEn from "src/app/edge/live/Controller/HeatPump/i18n/en.json";
import { ChartConstants } from "src/app/shared/components/chart/chart.constants";
import { DummyConfig } from "src/app/shared/components/edge/edgeconfig.spec";
import { TestingUtils } from "src/app/shared/components/shared/testing/utils.spec";
import { EdgeConfig } from "src/app/shared/shared";
import { HistoryUtils } from "src/app/shared/utils/utils";
import { getCopChartData, getPowerEnergyChartData, getTemperaturesChartData } from "./chart-data";

describe("HeatPump history chart data", () => {
    let translate: TranslateService;

    beforeEach(async () => {
        const testContext = await TestingUtils.sharedSetup();
        translate = testContext.translate;
        translate.setTranslation("en", heatPumpEn, true);
        translate.use("en");
    });

    const component = DummyConfig.from(DummyConfig.Component.HEAT_BROETJE_NEO("heatPump0", "Wärmepumpe")).components[
        "heatPump0"
    ];
    const genericComponent = new EdgeConfig.Component("heatPump0", "HeatPump", true, false, "Simulator.HeatPump", {});

    function outputNames(chartData: HistoryUtils.ChartData, data: HistoryUtils.ChannelData) {
        return chartData.output(data).map((d) => d.name);
    }

    describe("getTemperaturesChartData", () => {
        it("queries the five temperature channels", () => {
            const chartData = getTemperaturesChartData(component, translate);
            expect(chartData.input.map((c) => c.powerChannel?.toString() ?? c.energyChannel?.toString())).toEqual([
                "heatPump0/OutdoorTemperature",
                "heatPump0/FlowTemperature",
                "heatPump0/ReturnTemperature",
                "heatPump0/DomesticHotWaterTemperature",
                "heatPump0/Temperature",
            ]);
        });

        it("converts historic values (raw/1000) to degrees", () => {
            const chartData = getTemperaturesChartData(component, translate);
            const output = chartData.output({
                OutdoorTemperature: [0.05, null],
                FlowTemperature: [0.48, null],
                ReturnTemperature: [0.35, null],
                DomesticHotWaterTemperature: [0.42, null],
                Temperature: [0.3, null],
            });
            expect(output[0].converter()).toEqual([5, null]);
            expect(output[1].converter()).toEqual([48, null]);
            expect(outputNames(chartData, {})).toContain("Outdoor temperature");
            expect(chartData.yAxes[0].unit).toBeDefined();
        });

        it("uses a distinct stack per temperature series so month/year average bars are side by side", () => {
            const chartData = getTemperaturesChartData(component, translate);
            const output = chartData.output({});
            expect(output.map((d) => d.stack)).toEqual([0, 1, 2, 3, 4]);
        });

        it("scales the y-axis dynamically: highest measured value plus 10 % headroom instead of a fixed maximum", () => {
            const chartData = getTemperaturesChartData(component, translate);
            expect(chartData.yAxes[0].suggestedMax).toBeUndefined();
            expect(chartData.yAxes[0].scale?.maxHeadroom).toBe(0.1);
        });
    });

    describe("getPowerEnergyChartData", () => {
        it("passes the historic kW values through in the line chart", () => {
            const chartData = getPowerEnergyChartData(component, translate, "line");
            const output = chartData.output({ ActivePower: [1.5, null], ThermalPower: [5.2, null] });
            expect(output.map((d) => d.name)).toEqual(["Electric power", "Thermal power"]);
            expect(output[0].converter()).toEqual([1.5, null]);
            expect(output[1].converter()).toEqual([5.2, null]);
            expect(output[0].color).toBe(ChartConstants.Colors.BLUE);
            expect(output[1].color).toBe(ChartConstants.Colors.GREEN);
        });

        it("shows thermal and electric energy as separate bars in the bar chart", () => {
            const chartData = getPowerEnergyChartData(component, translate, "bar");
            const data: HistoryUtils.ChannelData = {
                ThermalEnergyHeating: [1000],
                ElectricEnergyHeating: [500],
                ThermalEnergyDhws: [200],
                ElectricEnergyDhws: [100],
            };
            const output = chartData.output(data);
            expect(output.map((d) => d.name)).toEqual([
                "Thermal energy - heating",
                "Electric energy - heating",
                "Thermal energy - hot water",
                "Electric energy - hot water",
            ]);
            expect(output.map((d) => d.converter())).toEqual([[1000], [500], [200], [100]]);
            // thermal (stack 0) and electric (stack 1) are separate bars, not summed into one
            expect(output.map((d) => d.stack)).toEqual([0, 1, 0, 1]);
        });
    });

    describe("generic components are gated by factory", () => {
        it("queries only the generic temperature for non-Broetje heat pumps", () => {
            const chartData = getTemperaturesChartData(genericComponent, translate);
            expect(chartData.input.map((c) => c.powerChannel?.toString())).toEqual(["heatPump0/Temperature"]);
            const output = chartData.output({ Temperature: [0.3, null] });
            expect(output.map((d) => d.name)).toEqual(["Heating water temperature"]);
            expect(output[0].converter()).toEqual([30, null]);
        });

        it("falls back to the total consumption energy in bar mode for non-Broetje heat pumps", () => {
            const chartData = getPowerEnergyChartData(genericComponent, translate, "bar");
            expect(chartData.input.map((c) => c.powerChannel?.toString() ?? c.energyChannel?.toString())).toEqual([
                "heatPump0/ActivePower",
                "heatPump0/ThermalPower",
                "heatPump0/ActiveConsumptionEnergy",
            ]);
            const output = chartData.output({ ActiveConsumptionEnergy: [1234] });
            expect(output.map((d) => d.name)).toEqual(["Consumption energy"]);
            expect(output[0].converter()).toEqual([1234]);
        });

        it("always queries the consumption energy channel for non-Broetje heat pumps, also in line mode", () => {
            // the channel list is built before the UI switches to bar mode, so the
            // fallback energy channel must be present for every chart type
            for (const chartType of ["line", "bar"] as const) {
                const chartData = getPowerEnergyChartData(genericComponent, translate, chartType);
                expect(
                    chartData.input.map((c) => c.energyChannel?.toString() ?? null).filter((c) => c != null),
                ).toEqual(["heatPump0/ActiveConsumptionEnergy"]);
                expect(chartData.input.map((c) => c.powerChannel?.toString() ?? null).filter((c) => c != null)).toEqual(
                    ["heatPump0/ActivePower", "heatPump0/ThermalPower"],
                );
            }
        });
    });

    describe("getCopChartData", () => {
        it("passes the COP values through in line mode (raw/1000 -> x1000)", () => {
            const chartData = getCopChartData(component, translate);
            expect(chartData.input[0].powerChannel?.toString()).toBe("heatPump0/CoefficientOfPerformance");
            const output = chartData.output({ CoefficientOfPerformance: [0.0035, null] });
            expect(output[0].name).toBe("Coefficient of performance (COP)");
            expect(output[0].converter()).toEqual([3.5, null]);
        });

        it("queries the thermal and electric energy channels additionally for Heat.Broetje.Neo only", () => {
            const broetjeChartData = getCopChartData(component, translate);
            expect(
                broetjeChartData.input.map((c) => c.energyChannel?.toString() ?? null).filter((c) => c != null),
            ).toEqual(["heatPump0/ThermalEnergyTotal", "heatPump0/ActiveConsumptionEnergy"]);
            const genericChartData = getCopChartData(genericComponent, translate);
            expect(genericChartData.input.map((c) => c.energyChannel ?? null).filter((c) => c != null)).toEqual([]);
            expect(genericChartData.input.map((c) => c.powerChannel?.toString())).toEqual([
                "heatPump0/CoefficientOfPerformance",
            ]);
        });

        it("computes the bar-mode COP as per-bucket energy ratio thermal/electric (no x1000)", () => {
            const chartData = getCopChartData(component, translate);
            const output = chartData.output({
                CoefficientOfPerformance: [0.0035, null],
                ThermalEnergyTotal: [7, 14, 9, 9],
                ActiveConsumptionEnergy: [2, 4, 0, null],
            });
            // energy ratio per bucket; null when the electric bucket is 0 or null (no wrong 0 bar)
            expect(output[0].converter()).toEqual([3.5, 3.5, null, null]);
        });
    });
});
