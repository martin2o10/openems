import { ChartDataset } from "chart.js";
import { History } from "src/app/edge/history/common/energy/chart/channels.spec";

import { ChartAxis, HistoryUtils, YAxisType } from "../../utils/utils";
import { ChartConstants } from "./chart.constants";

describe("Chart constants", () => {
    it("#calculateStepSize", () => {
        expect(ChartConstants.calculateStepSize(0, 10)).toEqual(2);
        // Deliberately bypass the input types to exercise the missing-value guards.
        expect(ChartConstants.calculateStepSize(0, null!)).toEqual(null);
        expect(ChartConstants.calculateStepSize(-10, 0)).toEqual(2);
        expect(ChartConstants.calculateStepSize(undefined!, 0)).toEqual(null);

        // min higher than max
        expect(ChartConstants.calculateStepSize(10, 0)).toEqual(null);
    });

    it("#getScaleOptions", () => {
        const yAxis: HistoryUtils.yAxes = { unit: YAxisType.ENERGY, position: "left", yAxisId: ChartAxis.LEFT };
        const datasets: ChartDataset[] = [
            {
                data: History.DAY.dataChannelWithValues!.result.data["_sum/ConsumptionActivePower"],
                label: "consumption",
                yAxisID: ChartAxis.LEFT,
            },
        ];

        // Empty datasets produce nullable fields despite the narrower production return type.
        type ScaleOptions = { min: number | null; max: number | null; stepSize: number | null } | null;

        expect<ScaleOptions>(ChartConstants.getScaleOptions([], yAxis, "line")).toEqual({
            min: null,
            max: null,
            stepSize: null,
        });
        expect(ChartConstants.getScaleOptions(datasets, yAxis, "line")).toEqual({ min: 0, max: 1892, stepSize: 378.4 });
        // Deliberately bypass the input types to exercise missing-dataset handling.
        expect<ScaleOptions>(ChartConstants.getScaleOptions(null!, yAxis, "line")).toEqual({
            min: null,
            max: null,
            stepSize: null,
        });
        expect<ScaleOptions>(ChartConstants.getScaleOptions(null!, null!, "line")).toEqual({
            min: null,
            max: null,
            stepSize: null,
        });
    });

    it("#getScaleOptions with maxHeadroom", () => {
        const yAxis: HistoryUtils.yAxes = {
            unit: YAxisType.TEMPERATURE,
            position: "left",
            yAxisId: ChartAxis.LEFT,
            scale: { maxHeadroom: 0.1 },
        };
        const datasets: ChartDataset[] = [{ data: [5, 30, 48], label: "temperatures", yAxisID: ChartAxis.LEFT }];

        // highest value 48 + 10 % headroom -> 52.8 -> rounded up to 53
        expect(ChartConstants.getScaleOptions(datasets, yAxis, "bar")?.max).toBe(53);
        expect(ChartConstants.getScaleOptions(datasets, yAxis, "bar")?.min).toBe(0);

        // without maxHeadroom the axis maximum stays the highest value (48)
        const plainYAxis: HistoryUtils.yAxes = { ...yAxis, scale: undefined };
        expect(ChartConstants.getScaleOptions(datasets, plainYAxis, "bar")?.max).toBe(48);
    });

    it("#getScaleOptions applies maxHeadroom once for several datasets", () => {
        const yAxis: HistoryUtils.yAxes = {
            unit: YAxisType.TEMPERATURE,
            position: "left",
            yAxisId: ChartAxis.LEFT,
            scale: { maxHeadroom: 0.1 },
        };
        // highest value first, so a headroom applied per dataset would accumulate
        const datasets: ChartDataset[] = [
            { data: [5, 30, 48], label: "flow", yAxisID: ChartAxis.LEFT },
            { data: [4, 20, 40], label: "return", yAxisID: ChartAxis.LEFT },
            { data: [3, 10, 20], label: "outdoor", yAxisID: ChartAxis.LEFT },
        ];

        // highest value 48 + 10 % headroom -> 52.8 -> rounded up to 53
        expect(ChartConstants.getScaleOptions(datasets, yAxis, "line")?.max).toBe(53);
    });
});
