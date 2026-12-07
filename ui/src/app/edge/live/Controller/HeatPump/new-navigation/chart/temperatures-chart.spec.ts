import { ChronoUnit } from "src/app/edge/history/shared";
import { ControllerHeatPumpTemperaturesChartComponent } from "./temperatures-chart";

/**
 * The component extends {@link AbstractHistoryChart} with a heavy DI graph, so the loadBarChart delegation is exercised
 * via the prototype with a stub `this` context.
 */
describe("ControllerHeatPumpTemperaturesChartComponent", () => {
    it("loadBarChart delegates to loadTimeLineChart so month/year view shows daily/monthly averages", async () => {
        const stub: any = Object.create(ControllerHeatPumpTemperaturesChartComponent.prototype);
        const spy = jasmine.createSpy("loadTimeLineChart").and.returnValue(Promise.resolve());
        stub.loadTimeLineChart = spy;
        await (ControllerHeatPumpTemperaturesChartComponent.prototype as any).loadBarChart.call(
            stub,
            ChronoUnit.Type.MONTHS,
        );
        expect(spy).toHaveBeenCalledOnceWith(ChronoUnit.Type.MONTHS);
    });
});
