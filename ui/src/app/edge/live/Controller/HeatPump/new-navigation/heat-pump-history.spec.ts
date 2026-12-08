import { ControllerHeatPumpHistoryComponent } from "./heat-pump-history";

/** Access to the protected members of the component that are under test. */
type HistoryInternals = { selectedTab: string; CHART_HEIGHT_PERCENTAGE: number };

describe("ControllerHeatPumpHistoryComponent", () => {
    it("starts with the temperatures tab and leaves room for the tab bar", () => {
        const unused = {} as never;
        const history = new ControllerHeatPumpHistoryComponent(unused, unused, unused) as unknown as HistoryInternals;
        expect(history.selectedTab).toBe("temperatures");
        expect(history.CHART_HEIGHT_PERCENTAGE).toBe(85);
    });
});
