import { TranslateService } from "@ngx-translate/core";
import { isHeatBroetjeNeo } from "src/app/edge/live/Controller/HeatPump/shared/shared";
import { ChartConstants } from "src/app/shared/components/chart/chart.constants";
import { QueryHistoricTimeseriesEnergyResponse } from "src/app/shared/jsonrpc/response/queryHistoricTimeseriesEnergyResponse";
import { ChannelAddress, EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";
import { NumberUtils } from "src/app/shared/utils/number/number-utils";
import { ChartAxis, HistoryUtils, YAxisType } from "src/app/shared/utils/utils";

/**
 * Chart data for the 'Temperatures' tab: outdoor, flow, return, hot water and buffer temperature.
 *
 * @param component The heat pump component
 * @param translate The TranslateService
 */
export function getTemperaturesChartData(
    component: EdgeConfig.Component,
    translate: TranslateService,
): HistoryUtils.ChartData {
    AssertionUtils.assertIsDefined(component);

    // Outdoor/flow/return/hot water temperatures are HeatPump.Broetje.Neo-only channels;
    // the generic core is the Heat nature temperature
    const broetjeOnly: HistoryUtils.InputChannel[] = isHeatBroetjeNeo(component)
        ? [
              { name: "OutdoorTemperature", powerChannel: new ChannelAddress(component.id, "OutdoorTemperature") },
              { name: "FlowTemperature", powerChannel: new ChannelAddress(component.id, "FlowTemperature") },
              { name: "ReturnTemperature", powerChannel: new ChannelAddress(component.id, "ReturnTemperature") },
              {
                  name: "DomesticHotWaterTemperature",
                  powerChannel: new ChannelAddress(component.id, "DomesticHotWaterTemperature"),
              },
          ]
        : [];
    const input: HistoryUtils.InputChannel[] = [
        ...broetjeOnly,
        { name: "Temperature", powerChannel: new ChannelAddress(component.id, "Temperature") },
    ];

    return {
        input: input,
        output: (data: HistoryUtils.ChannelData) => {
            // Historic data is delivered divided by 1000; DEZIDEGREE_CELSIUS needs x100 to show °C
            const toDegrees = (values: (number | null)[] | undefined) =>
                values?.map((value) => (value == null ? null : NumberUtils.multiplySafely(value, 100)));

            // distinct stacks per series: in the bar chart (month/year view with daily/monthly
            // averages) the bars are shown side by side instead of stacked into one bar
            const series = [
                {
                    name: translate.instant("HEAT_PUMP.OUTDOOR_TEMPERATURE"),
                    converter: () => toDegrees(data["OutdoorTemperature"]),
                    color: ChartConstants.Colors.BLUE,
                    yAxisId: ChartAxis.LEFT,
                    stack: 0,
                    order: 1,
                },
                {
                    name: translate.instant("HEAT_PUMP.FLOW_TEMPERATURE"),
                    converter: () => toDegrees(data["FlowTemperature"]),
                    color: ChartConstants.Colors.RED,
                    yAxisId: ChartAxis.LEFT,
                    stack: 1,
                    order: 2,
                },
                {
                    name: translate.instant("HEAT_PUMP.RETURN_TEMPERATURE"),
                    converter: () => toDegrees(data["ReturnTemperature"]),
                    color: ChartConstants.Colors.ORANGE,
                    yAxisId: ChartAxis.LEFT,
                    stack: 2,
                    order: 3,
                },
                {
                    name: translate.instant("HEAT_PUMP.DOMESTIC_HOT_WATER_TEMPERATURE"),
                    converter: () => toDegrees(data["DomesticHotWaterTemperature"]),
                    color: ChartConstants.Colors.TURQUOISE,
                    yAxisId: ChartAxis.LEFT,
                    stack: 3,
                    order: 4,
                },
                {
                    name: translate.instant("HEAT_PUMP.HEATING_WATER_TEMPERATURE"),
                    converter: () => toDegrees(data["Temperature"]),
                    color: ChartConstants.Colors.GREEN,
                    yAxisId: ChartAxis.LEFT,
                    stack: 4,
                    order: 5,
                },
            ];
            // generic components only get the Heat nature temperature (the last series)
            const heatTemperature = series.at(-1);
            return isHeatBroetjeNeo(component) || heatTemperature == null ? series : [heatTemperature];
        },
        tooltip: {
            formatNumber: ChartConstants.NumberFormat.ZERO_TO_TWO,
        },
        yAxes: [
            {
                unit: YAxisType.TEMPERATURE,
                position: "left",
                yAxisId: ChartAxis.LEFT,
                // dynamic axis: the maximum is derived from the highest measured value plus 10 % headroom,
                // so the axis always fits the data and the topmost curve does not touch the top grid line
                scale: { maxHeadroom: 0.1 },
            },
        ],
    };
}

/**
 * Chart data for the 'Power & energy' tab: electric/thermal power (line) and the energy split (bar).
 *
 * @param component The heat pump component
 * @param translate The TranslateService
 * @param chartType The chart type
 */
export function getPowerEnergyChartData(
    component: EdgeConfig.Component,
    translate: TranslateService,
    chartType: "line" | "bar",
): HistoryUtils.ChartData {
    AssertionUtils.assertIsDefined(component);

    // the energy split is a HeatPump.Broetje.Neo-only register group; the generic
    // core shows electric and thermal power
    const broetjeOnly: HistoryUtils.InputChannel[] = isHeatBroetjeNeo(component)
        ? [
              {
                  name: "ThermalEnergyHeating",
                  energyChannel: new ChannelAddress(component.id, "ThermalEnergyHeating"),
              },
              {
                  name: "ElectricEnergyHeating",
                  energyChannel: new ChannelAddress(component.id, "ElectricEnergyHeating"),
              },
              {
                  name: "ThermalEnergyDhws",
                  energyChannel: new ChannelAddress(component.id, "ThermalEnergyDhws"),
              },
              {
                  name: "ElectricEnergyDhws",
                  energyChannel: new ChannelAddress(component.id, "ElectricEnergyDhws"),
              },
          ]
        : [];
    // generic components always expose the total consumption energy as energy
    // channel, independent of the chart type, so that the energy query is sent
    // even when the channel list is built before switching to bar mode
    const genericEnergy: HistoryUtils.InputChannel[] = !isHeatBroetjeNeo(component)
        ? [
              {
                  name: "ActiveConsumptionEnergy",
                  energyChannel: new ChannelAddress(component.id, "ActiveConsumptionEnergy"),
              },
          ]
        : [];
    const input: HistoryUtils.InputChannel[] = [
        { name: "ActivePower", powerChannel: new ChannelAddress(component.id, "ActivePower") },
        { name: "ThermalPower", powerChannel: new ChannelAddress(component.id, "ThermalPower") },
        ...broetjeOnly,
        ...genericEnergy,
    ];

    return {
        input: input,
        output: (data: HistoryUtils.ChannelData) => {
            if (chartType === "bar") {
                // the energy split exists only on HeatPump.Broetje.Neo; generic
                // components show the total consumption energy instead
                if (!isHeatBroetjeNeo(component)) {
                    return [
                        {
                            name: translate.instant("HEAT_PUMP.CONSUMPTION_ENERGY"),
                            nameSuffix: (energyValues: QueryHistoricTimeseriesEnergyResponse) =>
                                energyValues?.result.data[component.id + "/ActiveConsumptionEnergy"] ?? null,
                            converter: () => data["ActiveConsumptionEnergy"],
                            color: ChartConstants.Colors.BLUE,
                            yAxisId: ChartAxis.LEFT,
                            stack: 0,
                        },
                    ];
                }
                // thermal and electric energy are separate stacks, so they are
                // shown as separate bars instead of one summed bar
                return [
                    {
                        name: translate.instant("HEAT_PUMP.ENERGY.THERMAL_HEATING"),
                        nameSuffix: (energyValues: QueryHistoricTimeseriesEnergyResponse) =>
                            energyValues?.result.data[component.id + "/ThermalEnergyHeating"] ?? null,
                        converter: () => data["ThermalEnergyHeating"],
                        color: ChartConstants.Colors.RED,
                        yAxisId: ChartAxis.LEFT,
                        stack: 0,
                    },
                    {
                        name: translate.instant("HEAT_PUMP.ENERGY.ELECTRIC_HEATING"),
                        nameSuffix: (energyValues: QueryHistoricTimeseriesEnergyResponse) =>
                            energyValues?.result.data[component.id + "/ElectricEnergyHeating"] ?? null,
                        converter: () => data["ElectricEnergyHeating"],
                        color: ChartConstants.Colors.ORANGE,
                        yAxisId: ChartAxis.LEFT,
                        stack: 1,
                    },
                    {
                        name: translate.instant("HEAT_PUMP.ENERGY.THERMAL_DHWS"),
                        nameSuffix: (energyValues: QueryHistoricTimeseriesEnergyResponse) =>
                            energyValues?.result.data[component.id + "/ThermalEnergyDhws"] ?? null,
                        converter: () => data["ThermalEnergyDhws"],
                        color: ChartConstants.Colors.TURQUOISE,
                        yAxisId: ChartAxis.LEFT,
                        stack: 0,
                    },
                    {
                        name: translate.instant("HEAT_PUMP.ENERGY.ELECTRIC_DHWS"),
                        nameSuffix: (energyValues: QueryHistoricTimeseriesEnergyResponse) =>
                            energyValues?.result.data[component.id + "/ElectricEnergyDhws"] ?? null,
                        converter: () => data["ElectricEnergyDhws"],
                        color: ChartConstants.Colors.YELLOW,
                        yAxisId: ChartAxis.LEFT,
                        stack: 1,
                    },
                ];
            }

            return [
                {
                    // Historic data is delivered in kW already (raw W / 1000)
                    name: translate.instant("HEAT_PUMP.ELECTRIC_POWER"),
                    converter: () => data["ActivePower"]?.map((value) => value),
                    color: ChartConstants.Colors.BLUE,
                    yAxisId: ChartAxis.LEFT,
                    stack: 0,
                    order: 1,
                },
                {
                    name: translate.instant("HEAT_PUMP.THERMAL_POWER"),
                    converter: () => data["ThermalPower"]?.map((value) => value),
                    color: ChartConstants.Colors.GREEN,
                    yAxisId: ChartAxis.LEFT,
                    stack: 0,
                    order: 2,
                },
            ];
        },
        tooltip: {
            formatNumber: ChartConstants.NumberFormat.ZERO_TO_TWO,
        },
        yAxes: [
            {
                unit: chartType === "bar" ? YAxisType.ENERGY : YAxisType.POWER,
                position: "left",
                yAxisId: ChartAxis.LEFT,
            },
        ],
    };
}

/**
 * Chart data for the 'COP' tab.
 *
 * @param component The heat pump component
 * @param translate The TranslateService
 */
export function getCopChartData(component: EdgeConfig.Component, translate: TranslateService): HistoryUtils.ChartData {
    AssertionUtils.assertIsDefined(component);

    const input: HistoryUtils.InputChannel[] = [
        {
            name: "CoefficientOfPerformance",
            powerChannel: new ChannelAddress(component.id, "CoefficientOfPerformance"),
        },
        // energy channels only exist on HeatPump.Broetje.Neo; in bar mode (month/year view) the COP
        // bar is computed as the per-bucket energy ratio thermal/electric instead
        ...(isHeatBroetjeNeo(component)
            ? [
                  {
                      name: "ThermalEnergyTotal",
                      energyChannel: new ChannelAddress(component.id, "ThermalEnergyTotal"),
                  },
                  {
                      name: "ActiveConsumptionEnergy",
                      energyChannel: new ChannelAddress(component.id, "ActiveConsumptionEnergy"),
                  },
              ]
            : []),
    ];

    return {
        input: input,
        output: (data: HistoryUtils.ChannelData) => [
            {
                name: translate.instant("HEAT_PUMP.COP"),
                /**
                 * Bar mode (month/year, only HeatPump.Broetje.Neo): the bucket COP is the energy ratio thermal/electric
                 * of the bucket — the energetically weighted "COP in operation", without averaging in standstill zeros.
                 * Both channels are energy counters, so the ratio is dimensionless (no x1000). A bucket without
                 * electric energy (null/0, e.g. a fully blocked day) gets no bar instead of a wrong 0 bar. Line mode
                 * (day view): the raw COP channel (delivered divided by 1000) -> x1000.
                 */
                converter: () => {
                    const electric = data["ActiveConsumptionEnergy"];
                    if (electric != null) {
                        const thermal = data["ThermalEnergyTotal"];
                        return electric.map((el, i) => {
                            const th = thermal?.[i];
                            if (el == null || el === 0 || th == null) {
                                return null;
                            }
                            return th / el;
                        });
                    }
                    return data["CoefficientOfPerformance"]?.map((value) =>
                        value == null ? null : NumberUtils.multiplySafely(value, 1000),
                    );
                },
                color: ChartConstants.Colors.GREEN,
                yAxisId: ChartAxis.LEFT,
                stack: 0,
                order: 1,
            },
        ],
        tooltip: {
            formatNumber: ChartConstants.NumberFormat.ONE_TO_TWO,
        },
        yAxes: [
            {
                unit: YAxisType.NONE,
                position: "left",
                yAxisId: ChartAxis.LEFT,
            },
        ],
    };
}
