import { ChronoUnit } from "src/app/edge/history/shared";
import { AbstractHistoryChart } from "src/app/shared/components/chart/abstracthistorychart";
import { DummyConfig } from "src/app/shared/components/edge/edgeconfig.spec";
import { EdgeConfig } from "src/app/shared/shared";
import { ControllerHeatPumpCopChartComponent } from "./cop-chart";

/**
 * The component extends {@link AbstractHistoryChart} with a heavy DI graph, so the loadBarChart delegation is exercised
 * via the prototype with a stub `this` context.
 */
describe("ControllerHeatPumpCopChartComponent", () => {
    const broetje = DummyConfig.from(DummyConfig.Component.HEAT_BROETJE_NEO("heatPump0")).components["heatPump0"];
    const generic = new EdgeConfig.Component("heatPump0", "HeatPump", true, false, "Simulator.HeatPump", {});

    function stubWith(component: EdgeConfig.Component): any {
        const stub: any = Object.create(ControllerHeatPumpCopChartComponent.prototype);
        stub.component = component;
        stub.edge = undefined;
        stub.service = { currentEdge: () => ({ getCurrentConfig: () => ({ getComponentSafely: () => component }) }) };
        stub.config = undefined;
        stub.route = { snapshot: { params: { componentId: component.id } } };
        return stub;
    }

    it("loadBarChart uses the native energy path (super) for Heat.Broetje.Neo", async () => {
        const superSpy = spyOn(AbstractHistoryChart.prototype as any, "loadBarChart").and.returnValue(
            Promise.resolve(),
        );
        const timelineSpy = jasmine.createSpy("loadTimeLineChart").and.returnValue(Promise.resolve());
        const stub = stubWith(broetje);
        stub.loadTimeLineChart = timelineSpy;
        await (ControllerHeatPumpCopChartComponent.prototype as any).loadBarChart.call(stub, ChronoUnit.Type.MONTHS);
        expect(superSpy).toHaveBeenCalledOnceWith(ChronoUnit.Type.MONTHS);
        expect(timelineSpy).not.toHaveBeenCalled();
    });

    it("loadBarChart delegates to loadTimeLineChart for generic heat pumps (no thermal energy channel)", async () => {
        const superSpy = spyOn(AbstractHistoryChart.prototype as any, "loadBarChart").and.returnValue(
            Promise.resolve(),
        );
        const timelineSpy = jasmine.createSpy("loadTimeLineChart").and.returnValue(Promise.resolve());
        const stub = stubWith(generic);
        stub.loadTimeLineChart = timelineSpy;
        await (ControllerHeatPumpCopChartComponent.prototype as any).loadBarChart.call(stub, ChronoUnit.Type.MONTHS);
        expect(timelineSpy).toHaveBeenCalledOnceWith(ChronoUnit.Type.MONTHS);
        expect(superSpy).not.toHaveBeenCalled();
    });
});
