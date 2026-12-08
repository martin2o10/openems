import { signal } from "@angular/core";
import { TestBed } from "@angular/core/testing";
import { TranslateService } from "@ngx-translate/core";
import { BehaviorSubject } from "rxjs";
import { Converter } from "src/app/shared/components/shared/converter";
import { DataService } from "src/app/shared/components/shared/dataservice";
import { TestingUtils } from "src/app/shared/components/shared/testing/utils.spec";
import { UserService } from "src/app/shared/service/user.service";
import { ChannelAddress, EdgeConfig, Service } from "src/app/shared/shared";
import { DefaultTypes } from "src/app/shared/type/defaulttypes";
import { ControllerHeatPumpHistoryFlatComponent } from "./flat";

/** Lets pending promise callbacks run. */
function flushPromises(): Promise<void> {
    return new Promise((resolve) => setTimeout(resolve));
}

/** Access to the protected members of the component that are under test. */
type FlatInternals = {
    consumptionEnergy: number | null;
    CONVERT_WATT_TO_KILOWATT: Converter;
    CONVERT_TO_KILO_WATTHOURS: Converter;
    afterIsInitialized(): void;
};

describe("ControllerHeatPumpHistoryFlatComponent", () => {
    const component = new EdgeConfig.Component("heatPump0", "HeatPump", true, false, "Heat.Generic", {});
    const january = new DefaultTypes.HistoryPeriod(new Date(2026, 0, 1), new Date(2026, 0, 31));
    const february = new DefaultTypes.HistoryPeriod(new Date(2026, 1, 1), new Date(2026, 1, 28));

    let historyPeriod: BehaviorSubject<DefaultTypes.HistoryPeriod>;
    let queryEnergy: jasmine.Spy;

    beforeEach(async () => {
        await TestingUtils.sharedSetup();
        historyPeriod = new BehaviorSubject(january);
        queryEnergy = jasmine.createSpy("queryEnergy");
    });

    function createWidget(): ControllerHeatPumpHistoryFlatComponent {
        const unused = {} as never;
        const service = { historyPeriod, queryEnergy } as unknown as Service;
        const dataService = jasmine.createSpyObj<DataService>("DataService", ["unsubscribeFromChannels"]);
        const userService = { isNewNavigation: signal(false) } as unknown as UserService;
        const widget = TestBed.runInInjectionContext(
            () =>
                new ControllerHeatPumpHistoryFlatComponent(
                    unused,
                    unused,
                    service,
                    unused,
                    TestBed.inject(TranslateService),
                    dataService,
                    unused,
                    unused,
                    userService,
                ),
        );
        widget.component = component;
        return widget;
    }

    function energyResponse(value: number | null) {
        return Promise.resolve({ result: { data: { "heatPump0/ActiveConsumptionEnergy": value } } });
    }

    it("queries the consumption energy of the selected period", async () => {
        queryEnergy.and.returnValues(energyResponse(12_300), energyResponse(4_500));
        const widget = createWidget();
        const internals = widget as unknown as FlatInternals;

        internals.afterIsInitialized();
        await flushPromises();
        expect(queryEnergy).toHaveBeenCalledWith(january.from, january.to, [
            new ChannelAddress("heatPump0", "ActiveConsumptionEnergy"),
        ]);
        expect(internals.consumptionEnergy).toBe(12_300);
        expect(internals.CONVERT_TO_KILO_WATTHOURS(internals.consumptionEnergy)).toBe("12,3 kWh");

        historyPeriod.next(february);
        await flushPromises();
        expect(queryEnergy).toHaveBeenCalledWith(february.from, february.to, jasmine.any(Array));
        expect(internals.consumptionEnergy).toBe(4_500);

        widget.ngOnDestroy();
    });

    it("shows no consumption energy if the query fails", async () => {
        let calls = 0;
        queryEnergy.and.callFake(() => (calls++ === 0 ? energyResponse(12_300) : Promise.reject(new Error("timeout"))));
        const widget = createWidget();
        const internals = widget as unknown as FlatInternals;

        internals.afterIsInitialized();
        await flushPromises();
        historyPeriod.next(february);
        await flushPromises();

        expect(internals.consumptionEnergy).toBeNull();
        expect(internals.CONVERT_TO_KILO_WATTHOURS(internals.consumptionEnergy)).toBe("-");
        widget.ngOnDestroy();
    });

    it("stops querying after destroy", async () => {
        queryEnergy.and.callFake(() => energyResponse(1_000));
        const widget = createWidget();

        (widget as unknown as FlatInternals).afterIsInitialized();
        await flushPromises();
        widget.ngOnDestroy();
        historyPeriod.next(february);
        await flushPromises();

        expect(queryEnergy).toHaveBeenCalledTimes(1);
    });

    it("does not query without a component", async () => {
        const widget = createWidget();
        widget.component = null;

        (widget as unknown as FlatInternals).afterIsInitialized();
        await flushPromises();

        expect(queryEnergy).not.toHaveBeenCalled();
        widget.ngOnDestroy();
    });

    it("formats the thermal power in kW", () => {
        const internals = createWidget() as unknown as FlatInternals;
        expect(internals.CONVERT_WATT_TO_KILOWATT(5_200)).toBe("5,2 kW");
        expect(internals.CONVERT_WATT_TO_KILOWATT(null)).toBe("-");
    });
});
