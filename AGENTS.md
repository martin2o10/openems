# AGENTS.md

## Project Overview

OpenEMS (FEMS) is a modular energy management system:

- **Edge** (`io.openems.edge.*`) runs on site, controls devices, executes energy logic and runs mostly on low-power computers (1gb ram, 2 cores, 4gb disk).
- **Backend** (`io.openems.backend.*`) aggregates, monitors, and supports remote control.
- **UI** (`ui/`) is the Angular/Ionic frontend for real-time monitoring.

Main stacks: Java 25, Gradle, OSGi/bnd workspace, JUnit 5 (Jupiter), Angular/Ionic.

## Working Style

- Prefer small, focused diffs. Formatting changes to files you touch are not considered unrelated churn: run the project's formatter on every file you change (see `ui/AGENTS.md` for the UI), even if it reformats pre-existing lines in those files.
- Java files must match Eclipse "Source > Format" + "Organize Imports" (JDT default profile). See `.github/skills/oe-java-format/SKILL.md`.
- Prefer self-explanatory code with clear names and simple structure. Add comments only when they explain non-obvious intent, constraints, or tradeoffs. Comments should be only in English.
- Preserve existing behavior unless a change is explicitly requested.
- Follow nearby code and existing FEMS/OpenEMS utilities, modules, helper APIs, and configuration patterns before adding abstractions.
- Use the existing Utils classes where possible (e.g. `io.openems.common.utils.*` like `JsonUtils`, `TextProvider`, `ReflectionUtils`, or `io.openems.edge.common.channel.ChannelUtils`) instead of hand-rolled helpers; this applies to production code and tests.
- Run the narrowest relevant validation for the changed area.
- Do not bump dependencies, wrappers, plugins, or introduce new frameworks unless explicitly requested.
- `cnf/pom.xml` must explicitly declare every Maven dependency that is actually used in compile or runtime, including transitive ones, so it acts as a complete and reliable SBOM of the packages in use. When adding a dependency, also add its compile- and runtime-scope transitive dependencies at the same version (skip `optional`, `provided`, and `test` scopes) and verify with the app resolve tasks (e.g. `.\gradlew.bat :io.openems.backend.application:resolve.BackendApp`).
- Never create a Git commit without asking the user first. Leave changes uncommitted for review; commit only after the user explicitly confirms (or asks you to commit).

## Java / Edge / Backend

- Bundles are top-level directories. Components use OSGi annotations such as `@Component`, `@Activate`, `@Reference`, `@Designate`, and config via `@ObjectClassDefinition`.
- Device capabilities are expressed through natures like `ManagedSymmetricEss`, `ElectricityMeter`, and `EssDcCharger`.
- Implementation classes must explicitly list all parent interfaces of child natures; otherwise OpenEMS nature detection does not work.
- Channels are the main runtime data exchange mechanism; prefer existing typed `ChannelId` patterns and static imports for channel IDs/constants.
- Prefer `ChannelUtils.setValue(component, ChannelId, value)` (and the matching `ChannelUtils` variants) over generated `_set...()` methods or direct `channel.setNextValue()` calls.
- Edge logic is cycle/event driven via `EdgeEventConstants` topics. For controller changes, consider scheduler order, channel interactions, ESS/grid/PV/load energy flow, and production debugging.
- Modbus devices should use the existing `io.openems.edge.bridge.modbus` protocol/register mapping patterns.
- Checkstyle is enforced via `cnf/checkstyle.xml` with zero warnings.
- Add new bundles/components only when explicitly required; follow the closest existing bundle structure.
- Useful Java entry point bundles: `io.openems.edge.controller.ess.balancing`, `io.openems.edge.evse.chargepoint.keba`, and `io.openems.edge.evse.chargepoint.mennekes`; for heat devices see the section below. Inspect matching `Config.java`, `*Impl.java`, and `*Test.java` files before copying patterns.

## Heat Pumps and Heating Elements

- Heat devices live in `io.openems.edge.heat.*`, one bundle per manufacturer (e.g. `io.openems.edge.heat.mypv`, `io.openems.edge.heat.askoma`); shared natures are in `io.openems.edge.heat.api`.
- Distinguish the two natures: power-controlled thermal loads like heating rods implement `ManagedHeatElement` with a `TARGET_ACTIVE_POWER` channel; heat pumps implement `ManagedHeatPump`.
- References: `io.openems.edge.heat.mypv` (AC THOR, AC ELWA) and `io.openems.edge.heat.askoma` (Askoheat+) are heating element drivers that implement `ManagedHeatElement`, not heat pumps; do not copy their nature pattern for a heat pump. Use `io.openems.edge.heat.broetje` (`Heat.Broetje.Neo`) as the reference `ManagedHeatPump` driver; follow `io.openems.edge.evse.chargepoint.*` drivers for the abilities/apply-per-Cycle profile, and take only the Modbus mechanics (`ModbusProtocol`, read/write tasks, `readOnly` default, tests) from heat.mypv/heat.askoma.
- `ManagedHeatPump` follows the EVSE Charge-Point profile: the driver only declares its abilities via `getHeatPumpAbilities()` (`ApplyPower.Continuous` for continuously controllable power, `ApplyPower.SgReady` for relay control, plus minimum run/off times) and applies exactly one `HeatPumpAction` (`OwnControl`, `Lock` or `Power`) per Cycle via `apply(...)`. All decisions are taken by Controllers (`io.openems.edge.controller.heatpump.*`); they must re-apply the action in every Cycle. The internal control of the heat pump (frost protection, comfort) always has precedence.
- `ManagedHeatPump` extends `ElectricityMeter`; implement `Heat` to publish temperatures.
- Safety rules for controllable heat drivers: `readOnly` defaults to `true`; device-specific minimum write intervals are enforced in code, not only via config; when control stops (no action applied in a Cycle, component deactivation, or communication loss), the device must fall back to its own control. The reference driver `io.openems.edge.heat.broetje` implements the per-Cycle fallback; a final write on deactivation is a documented open point there (see its `readme.adoc`).
- Modbus heat pump drivers should implement their own availability watchdog instead of relying on `ModbusCommunicationFailed`: the bridge sets this flag only after ten debounced failures in a row and pauses defective devices with increasing waiting times, so it can take minutes. Watch mandatory Channels (invalidated after the first failed read) with a clock-based timeout, return null abilities when unavailable, discard pending write values, anchor write intervals to confirmed writes (`FC6WriteRegisterTask` `onExecute` callback) and write the own-control fallback first after recovery; see `AvailabilityWatchdog` in `io.openems.edge.heat.broetje`.

## UI

- For Angular/Ionic work under `ui/`, also follow `ui/AGENTS.md`.

## Tests

Use JUnit 5 (Jupiter) for all Java tests; do not use JUnit 4. Use dedicated skills for detailed test-writing patterns:

- `.github/skills/oe-junit/SKILL.md` for Java Edge/Backend tests.
- `.github/skills/oe-ui-test/SKILL.md` for Angular/Ionic UI tests.

## Reviews

- Use `.github/skills/oe-review/SKILL.md` for code review tasks (base review process plus the language guides `JAVA.md` and `TYPESCRIPT.md`).

## Validation

- Java: use the Gradle wrapper and prefer single-bundle tasks, for example `.\gradlew.bat :bundle.name:test` and `.\gradlew.bat :bundle.name:checkstyleMain` on Windows PowerShell.
- Java pre-PR checks: `.\gradlew.bat checkstyleAll`; use `.\gradlew.bat buildEdge` or `.\gradlew.bat buildBackend` when app assembly/resolve behavior is affected.
- App `.bndrun` files (`EdgeApp`, `BackendApp`, `BackendEdgeApp`) must keep their `buildpath`-style lists (`-runrequires`, `-runbundles`) sorted (`LC_ALL=C`, by bundle name). `tools/prepare-commit.sh` re-sorts and re-resolves them; after running a `resolve.*` task directly, check `git diff` for entries appended out of order and re-sort them.
- Avoid blocking long-running/watch commands unless explicitly requested.
