import { CommonModule } from "@angular/common";
import { Component } from "@angular/core";
import { ReactiveFormsModule } from "@angular/forms";
import { IonicModule } from "@ionic/angular";
import { FormlyModule } from "@ngx-formly/core";
import { TranslateModule, TranslateService } from "@ngx-translate/core";
import { DataService } from "src/app/shared/components/shared/dataservice";
import { AbstractFormlyComponent, OeFormlyField, OeFormlyView, } from "src/app/shared/components/shared/oe-formly-component";
import { ChannelAddress, Edge, EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { LiveDataService } from "../../../livedataservice";
import { CONVERT_OPERATING_STATE_TO_LABEL } from "../shared/shared";
import { ControllerHeatPumpPowerEnergyChartComponent } from "./chart/power-energy-chart";
import { ControllerHeatPumpDataGridComponent } from "./heat-pump-data-grid";

/** Height of the embedded chart, in percent of the available view height */
const CHART_HEIGHT_PERCENTAGE = 35;

@Component({
    selector: "oe-controller-heatpump-new-navigation",
    templateUrl: "../../../../../shared/components/formly/formly-field-modal/template.html",
    standalone: true,
    providers: [{ provide: DataService, useClass: LiveDataService }],
    imports: [CommonModule, IonicModule, ReactiveFormsModule, FormlyModule, TranslateModule],
})
export class ControllerHeatPumpHomeComponent extends AbstractFormlyComponent {
    protected override formlyWrapper: "formly-field-modal" | "formly-field-navigation" = "formly-field-navigation";

    public static generateView(translate: TranslateService, component: EdgeConfig.Component, edge: Edge): OeFormlyView {
        return {
            title: component.alias,
            icon: { name: "oe-heatpump", color: "dark", size: "normal" },
            lines: ControllerHeatPumpHomeComponent.getLines(translate, component),
            component: component,
            edge: edge,
        };
    }

    private static getLines(translate: TranslateService, component: EdgeConfig.Component): OeFormlyField[] {
        return [
            {
                type: "channel-line",
                name: translate.instant("GENERAL.STATUS"),
                channel: component.id + "/OperatingState",
                converter: CONVERT_OPERATING_STATE_TO_LABEL(translate),
                style: {
                    name: { fontSize: "large" },
                    value: { fontSize: "large" },
                },
            },
            {
                type: "component-line",
                component: ControllerHeatPumpPowerEnergyChartComponent,
                inputs: {
                    component: component,
                    isOnlyChart: true,
                    customChartHeightPercentage: CHART_HEIGHT_PERCENTAGE,
                },
            },
            {
                type: "component-line",
                component: ControllerHeatPumpDataGridComponent,
                inputs: {
                    component: component,
                },
            },
        ];
    }

    protected override async generateView(): Promise<OeFormlyView> {
        const edge = this.service.currentEdge();
        const config = edge.getCurrentConfig();
        AssertionUtils.assertIsDefined(config);
        const component = config.getComponentSafely(this.routeService.getRouteParam("componentId"));
        AssertionUtils.assertIsDefined(component);

        return ControllerHeatPumpHomeComponent.generateView(this.translate, component, edge);
    }

    protected override async getChannelAddresses(): Promise<ChannelAddress[]> {
        const edge = this.service.currentEdge();
        const config = edge.getCurrentConfig();
        AssertionUtils.assertIsDefined(config);
        const component = config.getComponentSafely(this.routeService.getRouteParam("componentId"));
        AssertionUtils.assertIsDefined(component);

        // Only the status line is subscribed here: the embedded chart queries its history data
        // itself and every data grid line subscribes its own channel.
        return [new ChannelAddress(component.id, "OperatingState")];
    }
}
