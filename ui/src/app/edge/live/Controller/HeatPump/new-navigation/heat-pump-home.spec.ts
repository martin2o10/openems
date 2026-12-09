import { CHANNEL_LINE, CHART_LINE, DummyConfig } from "src/app/shared/components/edge/edgeconfig.spec";
import { OeFormlyViewTester } from "src/app/shared/components/shared/testing/tester";
import { TestContext, TestingUtils } from "src/app/shared/components/shared/testing/utils.spec";
import { ChannelAddress, EdgeConfig } from "src/app/shared/shared";
import globalEn from "src/assets/i18n/en.json";
import heatPumpEn from "../i18n/en.json";
import { ControllerHeatPumpPowerEnergyChartComponent } from "./chart/power-energy-chart";
import { ControllerHeatPumpDataGridComponent } from "./heat-pump-data-grid";
import { ControllerHeatPumpHomeComponent } from "./heat-pump-home";

const VIEW_CONTEXT = (properties?: {}): OeFormlyViewTester.Context => ({
    "heatPump0/OperatingState": 1, // HeatPumpOperatingState.SPACE_HEATING
    ...properties,
});

describe("ControllerHeatPumpHomeComponent", () => {
    let testContext: TestContext;

    beforeEach(async () => {
        testContext = await TestingUtils.sharedSetup();
        const mergedEn = { ...globalEn, ...heatPumpEn };
        testContext.translate.setTranslation("en", mergedEn, true);
        testContext.translate.use("en");
    });

    it("+generateView() shows status, a compact chart and the data grid", () => {
        const component = new EdgeConfig.Component(
            "heatPump0",
            "Broetje BLW NEO",
            true,
            false,
            "HeatPump.Broetje.Neo",
            {},
        );
        const edge = DummyConfig.dummyEdge({});

        expect(
            OeFormlyViewTester.apply(
                ControllerHeatPumpHomeComponent.generateView(testContext.translate, component, edge),
                VIEW_CONTEXT(),
            ),
        ).toEqual({
            title: "Broetje BLW NEO",
            lines: [
                CHANNEL_LINE("Status", "Space heating"),
                CHART_LINE(ControllerHeatPumpPowerEnergyChartComponent),
                CHART_LINE(ControllerHeatPumpDataGridComponent),
            ],
        });
    });

    it("+generateView() uses the alias as title for other ManagedHeatPump components", () => {
        const component = new EdgeConfig.Component("heatPump1", "Other Heat Pump", true, false, "Heat.Other", {});
        const edge = DummyConfig.dummyEdge({});

        expect(
            OeFormlyViewTester.apply(
                ControllerHeatPumpHomeComponent.generateView(testContext.translate, component, edge),
                VIEW_CONTEXT({ "heatPump1/OperatingState": 1 }),
            ),
        ).toEqual({
            title: "Other Heat Pump",
            lines: [
                CHANNEL_LINE("Status", "Space heating"),
                CHART_LINE(ControllerHeatPumpPowerEnergyChartComponent),
                CHART_LINE(ControllerHeatPumpDataGridComponent),
            ],
        });
    });

    it("#getChannelAddresses() subscribes only the status channel of the routed component", async () => {
        const component = new EdgeConfig.Component(
            "heatPump0",
            "Broetje BLW NEO",
            true,
            false,
            "HeatPump.Broetje.Neo",
            {},
        );

        const channelAddresses = await createChannelAddresses(testContext, component);

        expect(channelAddresses).toEqual([new ChannelAddress("heatPump0", "OperatingState")]);
    });
});

function createChannelAddresses(testContext: TestContext, component: EdgeConfig.Component): Promise<ChannelAddress[]> {
    const edge = DummyConfig.dummyEdge({});
    const config = {
        getComponentSafely: () => component,
    };

    edge.getCurrentConfig = () => config as any;

    const instance = Object.create(ControllerHeatPumpHomeComponent.prototype);
    instance.translate = testContext.translate;
    instance.routeService = {
        getRouteParam: () => component.id,
    };
    instance.service = {
        currentEdge: () => edge,
    };

    return instance["getChannelAddresses"]();
}
