import { TestBed } from "@angular/core/testing";
import { TranslateService } from "@ngx-translate/core";
import { BASE_TEST_BED, TestingUtils } from "src/app/shared/components/shared/testing/utils.spec";
import { ControllerHeatPumpModule } from "./HeatPump";
import heatPumpDe from "./i18n/de.json";
import heatPumpEn from "./i18n/en.json";

/** Lets pending promise callbacks run. */
function flushPromises(): Promise<void> {
    return new Promise((resolve) => setTimeout(resolve));
}

describe("ControllerHeatPumpModule", () => {
    let translate: TranslateService;

    beforeEach(async () => {
        const testContext = await TestingUtils.sharedSetup();
        translate = testContext.translate;
    });

    it("should define the module", () => {
        expect(ControllerHeatPumpModule).toBeDefined();
    });

    it("should support translation initialization", async () => {
        await expect(() => {
            translate.setTranslation("de", heatPumpDe, true);
            translate.setTranslation("en", heatPumpEn, true);
        }).not.toThrow();
    });

    it("should translate the operating states", () => {
        translate.setTranslation("en", heatPumpEn, true);
        translate.use("en");
        expect(translate.instant("HEAT_PUMP.OPERATING_STATE.SPACE_HEATING")).toBe("Space heating");
        expect(translate.instant("HEAT_PUMP.HISTORY.POWER_AND_ENERGY")).toBe("Power & energy");
    });

    it("registers the heat pump translations when the module is loaded", async () => {
        TestBed.resetTestingModule();
        TestBed.configureTestingModule({
            ...BASE_TEST_BED,
            imports: [...(BASE_TEST_BED.imports ?? []), ControllerHeatPumpModule],
        });
        const moduleTranslate = TestBed.inject(TranslateService);
        await flushPromises();

        moduleTranslate.use("en");
        await flushPromises();
        expect(moduleTranslate.instant("HEAT_PUMP.HISTORY.POWER_AND_ENERGY")).toBe("Power & energy");

        moduleTranslate.use("de");
        await flushPromises();
        expect(moduleTranslate.instant("HEAT_PUMP.HISTORY.POWER_AND_ENERGY")).not.toBe(
            "HEAT_PUMP.HISTORY.POWER_AND_ENERGY",
        );
    });
});
