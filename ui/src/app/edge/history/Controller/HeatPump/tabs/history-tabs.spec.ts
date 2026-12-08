import { ComponentFixture, TestBed } from "@angular/core/testing";
import { TranslateService } from "@ngx-translate/core";
import heatPumpEn from "src/app/edge/live/Controller/HeatPump/i18n/en.json";
import { BASE_TEST_BED } from "src/app/shared/components/shared/testing/utils.spec";
import { ControllerHeatPumpHistoryTabsComponent, HeatPumpHistoryTab } from "./history-tabs";

/** Access to the protected tab handler. */
type WithSetTab = { setTab(event: CustomEvent): void };

describe("ControllerHeatPumpHistoryTabsComponent", () => {
    let fixture: ComponentFixture<ControllerHeatPumpHistoryTabsComponent>;
    let component: ControllerHeatPumpHistoryTabsComponent;

    beforeEach(async () => {
        TestBed.resetTestingModule();
        await TestBed.configureTestingModule({
            ...BASE_TEST_BED,
            imports: [...(BASE_TEST_BED.imports ?? []), ControllerHeatPumpHistoryTabsComponent],
        }).compileComponents();
        const translate = TestBed.inject(TranslateService);
        translate.setTranslation("en", heatPumpEn, true);
        translate.use("en");

        fixture = TestBed.createComponent(ControllerHeatPumpHistoryTabsComponent);
        component = fixture.componentInstance;
        fixture.detectChanges();
    });

    function selectTab(value: unknown): void {
        (component as unknown as WithSetTab).setTab(new CustomEvent("ionChange", { detail: { value } }));
    }

    it("shows the temperatures, power/energy and COP tabs", () => {
        const element: HTMLElement = fixture.nativeElement;
        const buttons = Array.from(element.querySelectorAll("ion-segment-button"));
        expect(buttons.map((button) => button.getAttribute("value"))).toEqual(["temperatures", "powerEnergy", "cop"]);
        expect(buttons.map((button) => button.textContent?.trim())).toEqual(["Temperatures", "Power & energy", "COP"]);
    });

    it("starts with the temperatures tab", () => {
        expect(component.selectedTab()).toBe("temperatures");
    });

    it("emits the selected tab", () => {
        const emitted: HeatPumpHistoryTab[] = [];
        component.selectedTab.subscribe((tab) => emitted.push(tab));

        selectTab("cop");
        selectTab("powerEnergy");

        expect(component.selectedTab()).toBe("powerEnergy");
        expect(emitted).toEqual(["cop", "powerEnergy"]);
    });

    it("ignores unknown tab values", () => {
        selectTab("cop");
        selectTab("unknown");
        selectTab(undefined);
        expect(component.selectedTab()).toBe("cop");
    });
});
