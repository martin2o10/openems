import { ChangeDetectorRef } from "@angular/core";
import { TranslateService } from "@ngx-translate/core";
import { DummyConfig } from "src/app/shared/components/edge/edgeconfig.spec";
import { Converter } from "src/app/shared/components/shared/converter";
import { TestingUtils } from "src/app/shared/components/shared/testing/utils.spec";
import { ChannelAddress, CurrentData, EdgeConfig } from "src/app/shared/shared";
import heatPumpEn from "../i18n/en.json";
import { ControllerHeatPumpModalComponent } from "./modal";

/** Minimal unit tests for {@link ControllerHeatPumpModalComponent}, exercising the pure logic via the prototype. */
describe("ControllerHeatPumpModalComponent", () => {
    function callGetChannelAddresses(component: EdgeConfig.Component | null): string[] {
        const stub = { component } as ControllerHeatPumpModalComponent;
        return (ControllerHeatPumpModalComponent.prototype as any).getChannelAddresses
            .call(stub)
            .map((c: ChannelAddress) => c.toString());
    }

    function callIsOptionalRegisterGroupEnabled(component: EdgeConfig.Component | null, property: string): boolean {
        const stub = { component } as ControllerHeatPumpModalComponent;
        return (ControllerHeatPumpModalComponent.prototype as any).isOptionalRegisterGroupEnabled.call(stub, property);
    }

    it("returns an empty list when component is null", () => {
        expect(callGetChannelAddresses(null)).toEqual([]);
    });

    it("subscribes the generic channels for any ManagedHeatPump", () => {
        const component = new EdgeConfig.Component("heatPump0", "HeatPump", true, false, "Heat.Generic", {});
        const channels = callGetChannelAddresses(component);
        expect(channels).toContain("heatPump0/OperatingState");
        expect(channels).toContain("heatPump0/ActiveConsumptionEnergy");
        expect(channels).toContain("heatPump0/TargetTemperature");
        expect(channels).not.toContain("heatPump0/DeviceFault");
    });

    it("subscribes the Broetje detail channels for HeatPump.Broetje.Neo", () => {
        const component = DummyConfig.from(DummyConfig.Component.HEAT_BROETJE_NEO("heatPump0")).components["heatPump0"];
        const channels = callGetChannelAddresses(component);
        expect(channels).toContain("heatPump0/DeviceFault");
        expect(channels).toContain("heatPump0/GridOperatorRelease");
        expect(channels).toContain("heatPump0/ThermalEnergyHeating");
        expect(channels).toContain("heatPump0/ElectricEnergyDhws");
    });

    it("includes optional registers only for enabled config switches", () => {
        const component = DummyConfig.from(
            DummyConfig.Component.HEAT_BROETJE_NEO("heatPump0", "Wärmepumpe", {
                readPressures: true,
                readSourceTemperatures: true,
            }),
        ).components["heatPump0"];
        const channels = callGetChannelAddresses(component);
        expect(channels).toContain("heatPump0/Pressure1");
        expect(channels).toContain("heatPump0/SourceFlowTemperature");
        expect(channels).not.toContain("heatPump0/OperatingHours1");
    });

    describe("#isOptionalRegisterGroupEnabled()", () => {
        const component = DummyConfig.from(
            DummyConfig.Component.HEAT_BROETJE_NEO("heatPump0", "Wärmepumpe", { readOperatingHours: true }),
        ).components["heatPump0"];

        it("is true only for explicitly enabled switches", () => {
            expect(callIsOptionalRegisterGroupEnabled(component, "readOperatingHours")).toBeTrue();
            expect(callIsOptionalRegisterGroupEnabled(component, "readPressures")).toBeFalse();
        });

        it("is false when component is null", () => {
            expect(callIsOptionalRegisterGroupEnabled(null, "readPressures")).toBeFalse();
        });
    });

    describe("instance", () => {
        /** Access to the protected members of the component that are under test. */
        type ModalInternals = {
            CONVERT_WATT_TO_KILOWATT: Converter;
            CONVERT_TO_KILO_WATTHOURS: Converter;
            CONVERT_TO_WATTHOURS: Converter;
            CONVERT_OPERATING_STATE_TO_LABEL: (value: number | null) => string;
            isBroetjeNeo(): boolean;
            hasRemainingHeatEnergy(): boolean;
            onCurrentData(currentData: CurrentData): void;
        };

        let translate: TranslateService;

        beforeEach(async () => {
            translate = (await TestingUtils.sharedSetup()).translate;
            translate.setTranslation("en", heatPumpEn, true);
            translate.use("en");
            // the base class triggers change detection in an interval
            jasmine.clock().install();
        });

        afterEach(() => {
            jasmine.clock().uninstall();
        });

        function createModal(component: EdgeConfig.Component | null): ModalInternals {
            const unused = {} as never;
            const ref = jasmine.createSpyObj<ChangeDetectorRef>("ChangeDetectorRef", ["detach", "detectChanges"]);
            const modal = new ControllerHeatPumpModalComponent(unused, unused, unused, unused, translate, unused, ref);
            modal.component = component;
            return modal as unknown as ModalInternals;
        }

        function dataWith(channels: Record<string, number | null>): CurrentData {
            return { allComponents: channels } as unknown as CurrentData;
        }

        it("formats power, energy and the operating state", () => {
            const modal = createModal(null);
            expect(modal.CONVERT_WATT_TO_KILOWATT(5200)).toBe("5,2 kW");
            expect(modal.CONVERT_TO_KILO_WATTHOURS(1_234_000)).toBe("1.234 kWh");
            expect(modal.CONVERT_TO_WATTHOURS(4500)).toBe("4.500 Wh");
            expect(modal.CONVERT_OPERATING_STATE_TO_LABEL(1)).toBe("Space heating");
        });

        it("shows the remaining heat energy only if the device delivers it", () => {
            const component = new EdgeConfig.Component("heatPump0", "HeatPump", true, false, "Heat.Generic", {});
            const modal = createModal(component);
            expect(modal.hasRemainingHeatEnergy()).toBeFalse();

            modal.onCurrentData(dataWith({ "heatPump0/RemainingHeatEnergy": 4500 }));
            expect(modal.hasRemainingHeatEnergy()).toBeTrue();

            modal.onCurrentData(dataWith({}));
            expect(modal.hasRemainingHeatEnergy()).toBeFalse();
        });

        it("ignores current data without a component", () => {
            const modal = createModal(null);
            modal.onCurrentData(dataWith({ "heatPump0/RemainingHeatEnergy": 4500 }));
            expect(modal.hasRemainingHeatEnergy()).toBeFalse();
        });

        it("detects the HeatPump.Broetje.Neo driver", () => {
            const broetje = DummyConfig.from(DummyConfig.Component.HEAT_BROETJE_NEO("heatPump0")).components[
                "heatPump0"
            ];
            const generic = new EdgeConfig.Component("heatPump0", "HeatPump", true, false, "Heat.Generic", {});
            expect(createModal(broetje).isBroetjeNeo()).toBeTrue();
            expect(createModal(generic).isBroetjeNeo()).toBeFalse();
        });
    });
});
