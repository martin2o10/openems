import { ChronoUnit } from "src/app/edge/history/shared";
import { TemperaturesChartComponent } from "./temperatures-chart";

/**
 * The component extends {@link AbstractHistoryChart} with a heavy DI graph, so the loadBarChart delegation is exercised
 * via the prototype with a stub `this` context.
 */
describe("TemperaturesChartComponent", () => {
    it("loadBarChart delegates to loadTimeLineChart so month/year view shows daily/monthly averages", async () => {
        const stub: any = Object.create(TemperaturesChartComponent.prototype);
        const spy = jasmine.createSpy("loadTimeLineChart").and.returnValue(Promise.resolve());
        stub.loadTimeLineChart = spy;
        await (TemperaturesChartComponent.prototype as any).loadBarChart.call(stub, ChronoUnit.Type.MONTHS);
        expect(spy).toHaveBeenCalledOnceWith(ChronoUnit.Type.MONTHS);
    });
});
