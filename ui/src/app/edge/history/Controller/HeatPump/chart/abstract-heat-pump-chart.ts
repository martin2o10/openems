import { Directive } from "@angular/core";
import { AbstractHistoryChart } from "src/app/shared/components/chart/abstracthistorychart";
import { EdgeConfig } from "src/app/shared/shared";
import { AssertionUtils } from "src/app/shared/utils/assertions/assertions.utils";

/** Base class of the heat pump history charts. */
@Directive()
export abstract class AbstractHeatPumpChart extends AbstractHistoryChart {
    /** Gets the heat pump component: the given input component or the one addressed by the current route. */
    protected getHeatPumpComponent(): EdgeConfig.Component {
        const edge = this.edge ?? this.service.currentEdge();
        AssertionUtils.assertIsDefined(edge);

        const config = this.config ?? edge.getCurrentConfig();
        AssertionUtils.assertIsDefined(config);

        const component = this.component ?? config.getComponentSafely(this.route.snapshot.params.componentId);
        AssertionUtils.assertIsDefined(component);
        return component;
    }
}
