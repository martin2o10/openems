import { TranslateService } from "@ngx-translate/core";
import heatPumpEn from "src/app/edge/live/Controller/HeatPump/i18n/en.json";
import { DummyConfig } from "src/app/shared/components/edge/edgeconfig.spec";
import { TestingUtils } from "src/app/shared/components/shared/testing/utils.spec";
import { ChannelAddress, EdgeConfig } from "src/app/shared/shared";
import { HistoryUtils } from "src/app/shared/utils/utils";
import { CopChartComponent } from "./cop-chart";
import { PowerEnergyChartComponent } from "./power-energy-chart";
import { TemperaturesChartComponent } from "./temperatures-chart";

/** Access to the protected getChartData of the chart components. */
type WithGetChartData = { getChartData(): HistoryUtils.ChartData };

/** The members of the stub `this` context read by getChartData. */
type ChartStub = {
    component: EdgeConfig.Component | undefined;
    edge: undefined;
    config: undefined;
    service: { currentEdge: () => { getCurrentConfig: () => { getComponentSafely: (id: string) => unknown } } };
    route: { snapshot: { params: { componentId: string } } };
    translate: TranslateService;
    chartType: "line" | "bar";
};

/**
 * The chart components extend {@link AbstractHistoryChart} with a heavy DI graph, so getChartData is exercised via the
 * prototype with a stub `this` context.
 */
describe("HeatPump history chart components", () => {
    let translate: TranslateService;

    const broetje = DummyConfig.from(DummyConfig.Component.HEAT_BROETJE_NEO("heatPump0")).components["heatPump0"];
    const generic = new EdgeConfig.Component("heatPump1", "HeatPump", true, false, "Simulator.HeatPump", {});

    beforeEach(async () => {
        const testContext = await TestingUtils.sharedSetup();
        translate = testContext.translate;
        translate.setTranslation("en", heatPumpEn, true);
        translate.use("en");
    });

    function createStub(
        prototype: object,
        component: EdgeConfig.Component | undefined,
        routed: EdgeConfig.Component | null,
        chartType: "line" | "bar" = "line",
    ): ChartStub {
        const stub = Object.create(prototype) as ChartStub;
        stub.component = component;
        stub.edge = undefined;
        stub.config = undefined;
        stub.service = { currentEdge: () => ({ getCurrentConfig: () => ({ getComponentSafely: () => routed }) }) };
        stub.route = { snapshot: { params: { componentId: routed?.id ?? "unknown0" } } };
        stub.translate = translate;
        stub.chartType = chartType;
        return stub;
    }

    function getChartData(prototype: object, stub: ChartStub): HistoryUtils.ChartData {
        return (prototype as WithGetChartData).getChartData.call(stub);
    }

    function addresses(chartData: HistoryUtils.ChartData): ChannelAddress[] {
        return chartData.input
            .flatMap((channel) => [channel.powerChannel, channel.energyChannel])
            .filter((a) => a != null);
    }

    function channelIds(chartData: HistoryUtils.ChartData): string[] {
        return addresses(chartData).map((address) => address.channelId);
    }

    it("TemperaturesChartComponent shows all temperatures of a HeatPump.Broetje.Neo", () => {
        const prototype = TemperaturesChartComponent.prototype;
        const chartData = getChartData(prototype, createStub(prototype, broetje, null));
        expect(channelIds(chartData)).toContain("OutdoorTemperature");
        expect(addresses(chartData).every((address) => address.componentId === "heatPump0")).toBeTrue();
    });

    it("TemperaturesChartComponent resolves the routed component if no component is given", () => {
        const prototype = TemperaturesChartComponent.prototype;
        const chartData = getChartData(prototype, createStub(prototype, undefined, generic));
        expect(addresses(chartData).every((address) => address.componentId === "heatPump1")).toBeTrue();
        expect(channelIds(chartData)).not.toContain("OutdoorTemperature");
    });

    it("TemperaturesChartComponent fails without a component", () => {
        const prototype = TemperaturesChartComponent.prototype;
        expect(() => getChartData(prototype, createStub(prototype, undefined, null))).toThrowError();
    });

    it("PowerEnergyChartComponent shows power in the line chart and energy in the bar chart", () => {
        const prototype = PowerEnergyChartComponent.prototype;
        const line = getChartData(prototype, createStub(prototype, broetje, null, "line"));
        const bar = getChartData(prototype, createStub(prototype, broetje, null, "bar"));
        expect(line.output({ ActivePower: [1.5], ThermalPower: [5.2] }).map((d) => d.name)).toEqual([
            "Electric power",
            "Thermal power",
        ]);
        expect(bar.output({}).map((d) => d.name)).toContain("Thermal energy - heating");
    });

    it("CopChartComponent queries the COP channel of the routed component", () => {
        const prototype = CopChartComponent.prototype;
        const chartData = getChartData(prototype, createStub(prototype, undefined, broetje));
        expect(channelIds(chartData)).toContain("CoefficientOfPerformance");
    });
});
