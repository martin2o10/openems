import { ControllerHeatPumpOverviewComponent } from "./overview";

/** Access to the protected tab state. */
type OverviewInternals = { selectedTab: string };

describe("ControllerHeatPumpOverviewComponent", () => {
    it("starts with the temperatures tab", () => {
        const unused = {} as never;
        const overview = new ControllerHeatPumpOverviewComponent(unused, unused, unused);
        expect((overview as unknown as OverviewInternals).selectedTab).toBe("temperatures");
    });
});
