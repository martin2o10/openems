# DOKUMENTATION_PROJEKT.md

**Technische Projektdokumentation: Wärmepumpen-Integration für OpenEMS**

Projekt: Wärmepumpen-Ökosystem für OpenEMS (Nature `ManagedHeatPump`, Simulator, Controller, Brötje BLW NEO-Treiber via NEO-RKM, Angular-UI). Repository: Fork `martin2o10/openems`.

**Quellenbasis:** Codebestand und Git-Historie des Forks, Stand vom 2026-12-07 nach Abschluss des Merges: die komplette Integration liegt auf `develop` (Merge-Commits `57cf21181f` und Nachmerge `ea47c6f6b3`; Fix-Batch 3 über PR #11, Merge-Commit `1788d7322`; UI-Batch mi4/mi5 als Merge `ecb441869b` auf `develop`, Docs-Commits `1b8d6e21ea`, `8b7bae43c9`, `a9a6f2cd0b`), inklusive PR-Metadaten (#6, #7, #9, #10, #11). Die Ketten-Branches `pr/heatpump-nature` (6312e53ad0), `pr/heatpump-controller` (51542a980a), `pr/heatpump-driver` (e8a3687a2a), `feature/heatpump-ui` (c56b919be0) und `ci-base-develop` wurden am 07.12. nach erfolgtem Merge auf origin gelöscht; die Backups (`backup/2026-12-03/*`) und `ci-base-heatpump` (Basis der offenen AltpRs #2/#3/#5) bleiben bestehen. Darüber hinaus existieren auf origin weitere ältere Fork-Branches mit Vor-Rebase-Ständen außerhalb der Projekt-Kette (u. a. `feature/heatpump`, `feature/heatpump-nature`, `feature/heatpump-nature-extended`, `feature/heatpump-powercontrol`, `feature/heatpump-broetje-neo`, `feature/broetje-blw-neo`, `tmp/rebase-check`, `ci-debug`, `mistral-docs`), teils Köpfe der AltpRs #2/#3/#5. Nicht in Git belegbare Angaben sind als `[TODO / In Git nicht eindeutig belegt]` markiert. Ergänzendes, nicht in Git befindliches Projekt-Wissen (ECHTTEST-Protokolle, Vibe-Code-Auftragsberichte in `.vibe-reports/`, lokal uncommittet) ist ausdrücklich als solches gekennzeichnet. Diese Datei wurde außerhalb des Repositories erstellt, am 2026-12-05 in das Repository-Wurzelverzeichnis kopiert (Frontmatter entfernt) und am 2026-12-06 um die danach liegenden Ereignisse ergänzt (Batch-5-Verifikation, Detailseite in der neuen Navigation, geparkter Status-/Bedarf-Chart, Kommunikation); diese Fassung wurde als Commit `2194016a45` übernommen. Die nach dem Vibe-Code-Review (06.12. abends, Bericht `.vibe-reports/review-broetje-2026-12-06.md`) ergänzte Fassung (Review-Korrekturen, drei UI-Commits, M1-Zwischenfall und Behebung) wurde als Commit `aea625027e` übernommen und am 06.12. abends nach `origin/feature/heatpump-ui` gepusht (`c160645746..aea625027e`). Die um die Analyse des Deaktivierungs-Verhaltens ergänzte Fassung (06.12. abends, siehe 4.6) wurde als Commit `c56b919be0` übernommen und gemergt. Die vorliegende Fassung (07.12.) ergänzt die Merge-Abschluss-Einträge (PR-Kette auf `develop`, Lückenfund und Nachmerge von PR #9) und wurde als Commit `1b8d6e21ea` direkt auf `develop` committet; die Korrektur von Quellenbasis und Merge-Strategie-Vermerk folgt als separater Docs-Commit auf `develop`.

---

## 1. Systemübersicht & Architektur

### 1.1 Repository, Branches und Pull Requests

Das Projekt ist als gestapelter Branch-Stack im Fork `martin2o10/openems` organisiert. Basis ist der Upstream-`develop`-Stand: der Branch `ci-base-develop` (b68bde5f93, "DateTimeUtils: strict mode plus safer timestamp handling (#4018)", Stand 2026-11-07) und als Fork-Basis der Commit 591a1eb0a5 ("FEMS Backports 2026-11-26 (#4146)").

| Branch | Head (finaler Stand bis zum Merge am 2026-12-07) | Inhalt | PR | Base |
|---|---|---|---|---|
| `pr/heatpump-nature` | 6312e53ad0 | Nature `heat.api` + `Simulator.HeatPump` | #6 `[CI] PR (a) Nature + Simulator` | `ci-base-develop` |
| `pr/heatpump-controller` | 51542a980a | `Controller.HeatPump.Single` + `.Cluster` | #7 `[CI] PR (b) Controller` | `pr/heatpump-nature` |
| `pr/heatpump-driver` | e8a3687a2a | `Heat.Broetje.Neo` Treiber | #9 `[CI] PR (c) Driver` | `pr/heatpump-controller` |
| `feature/heatpump-ui` | c56b919be0 | UI Live-Widget + History-Modul | #10 `[CI] PR (d) UI` | `pr/heatpump-driver` |

PR-Größen laut GitHub: #6 +17257/−6774, #7 +1766, #9 +3037/−3 (27 Dateien), #10 +2645/−4. PR #8 (`[Edge] EVSE Charge-Point ABL eM4 (CI only)`) gehört nicht zu diesem Projekt. Tags existieren im Fork keine. Zusätzlich existieren Sicherungsbranches `backup/2026-12-03/*`. Ein Merge in den Upstream hat noch nicht stattgefunden; die Übergabe ist zunächst intern (FEMS-Gitea) geplant (Projekt-Wissen, nicht in Git belegt). Die Commits werden ausschließlich als Appends gepusht (kein Force-Push, Projekt-Konvention).

### 1.2 Komponentenübersicht

Die Integration folgt dem OpenEMS-IPO-Modell (Input, Process, Output) auf dem Edge. Datenfluss und Zuständigkeiten:

```
Brötje BLW NEO (NEO-RKM, Modbus TCP)
        │  FC4/FC3 liest, FC6 schreibt (nur readOnly=false)
        ▼
Heat.Broetje.Neo (Treiber, io.openems.edge.heat.broetje)
        │  implementiert Nature ManagedHeatPump (+ Heat, ElectricityMeter)
        │  Channels: Temperaturen, Zustände, Leistungen, Energien, COP
        ▼
Controller.HeatPump.Single (je Wärmepumpe)
        │  Mode: OWN_CONTROL / SURPLUS / FORCE / SMART
        │  Params + AntiCycling-Guard, EnergyScheduler (SMART)
        ▼
Controller.HeatPump.Cluster (einzelner Cluster-Controller)
        │  Sum(GridActivePower, EssDischargePower)
        │  PowerDistribution / SurplusDistribution
        │  HeatPumpAction je Single-Controller in Prioritätsreihenfolge
        ▼
HeatPumpAction → Heat.Broetje.Neo.apply()
        │  Power(power, force) → Register 125 (Leistungssollwert, FC6)
        │  Lock → abgelehnt bis zur Geräteverifikation (stattdessen Eigenregelung)
        │  OwnControl → Register 125=0, 150=0
        ▼
OpenEMS-UI: Live-Widget (Kanalkarte), History-Modul (3 Chart-Tabs)
```

### 1.3 Erstellte bzw. geänderte OpenEMS-Komponenten

**Neue Bundles:**

| Bundle | Zweck | Key-Dateien |
|---|---|---|
| `io.openems.edge.controller.heatpump` | Single- und Cluster-Controller | `src/.../single/{ControllerHeatPumpSingleImpl,Config,Mode,Params,EnergyScheduler,AntiCycling,AntiCyclingState}.java`, `src/.../cluster/{ControllerHeatPumpClusterImpl,Config,PowerDistribution,SurplusDistribution}.java` |
| `io.openems.edge.heat.broetje` | Gerätemodul für Brötje BLW NEO via NEO-RKM (Modbus TCP) | `src/io/openems/edge/heat/broetje/neo/{HeatBroetjeNeo,HeatBroetjeNeoImpl,Config,Demand,OperatingMode,OperatingStateMapper,SetpointHandler,AvailabilityWatchdog,package-info}.java` |

**Geänderte Bestandsmodule:**

| Modul | Änderung |
|---|---|
| `io.openems.edge.heat.api` | Bestehendes Bundle erweitert (d3f00c5f08): `ManagedHeatPump`, `HeatPumpProfile`, `HeatPumpOperatingState`, `HeatPumpActionType`, `DummyManagedHeatPump`; die generische `Heat`-Nature war bereits upstream vorhanden und blieb unverändert |
| `io.openems.edge.simulator` | Neues Unterpaket `simulator/heatpump`: `SimulatorHeatPumpImpl.java`, `HeatPumpModel.java`, `Config.java` |
| `io.openems.edge.application` | `EdgeApp.bndrun`: Registrierung des Bundles `io.openems.edge.heat.broetje` (Commit 6fa2dd6eb5) |
| `ui/src/app/edge/live/Controller/HeatPump/` | Neues Live-Modul: `HeatPump.ts`, `flat/` (flat.html, flat.ts), `shared/` (shared.ts), `modal/` (modal.html, modal.ts), `i18n/` in 9 Sprachen (cz, de, en, es, fr, ja, lt, nl, sv) |
| `ui/src/app/edge/history/Controller/HeatPump/` | Neues History-Modul: `overview/`, `flat/`, `chart/` (chart-data.ts, temperatures-chart.ts, cop-chart.ts, power-energy-chart.ts + Specs), `heatpump.module.ts` |
| `ui/src/app/shared/components/navigation/service/navigation.service.ts` | `hasWritableHeatComponents` um `Heat.Broetje.Neo` erweitert: erzwingt die neue Navigation, sobald eine schreibbare (readOnly=false) Brötje-Komponente existiert (4a644d4cec); Javadoc nennt "Askoma, Heat.MyPv or Heat.Broetje.Neo" |
| `ui/src/app/shared/type/widget.ts` | Neue `WidgetNature` `io.openems.edge.heat.api.ManagedHeatPump` |
| `ui/src/app/shared/utils/utils.ts` | `suggestedMax` in `HistoryUtils.yAxes` |
| `ui/src/app/shared/components/chart/chart.constants.ts` | Chart-Konstanten für Achskopf (80 °C) |
| `ui/src/app/app-routing.module.ts`, `edge/history/Controller/controller.module.ts`, `edge/history/history.component.html`, `edge/live/live.component.html`, `edge/live/live.module.ts` | Routing- und Modulregistrierung des neuen HeatPump-Moduls |
| `AGENTS.md` (Repo-Wurzel) | Integrationsleitfaden Wärmepumpe/Heizstab (4a160e5d17, 7594c6b3db, aa21ed095f, 8c2b38d416) |

**Protokolle:** Modbus TCP (FC3 Read Holding Registers, FC4 Read Input Registers, FC6 Write Single Register). Keine HTTP-, MQTT- oder CAN-Integration in diesem Projekt.

### 1.4 Abhängigkeiten und Build

- Java/OSGi-Bundles im bnd-Layout des OpenEMS-Main-Repo (Gradle-Build des Upstream, im Projektverlauf genutzt: `gradlew` mit `build` und Bündel-Tests).
- Angular-UI im Verzeichnis `ui/` (TypeScript, Karma-Testrunner, Prettier, ESLint, `tsc`).
- Abhängige Framework-Klassen: `io.openems.edge.common.component.OpenemsComponent`, `io.openems.edge.bridge.modbus.api.task.{FC3ReadRegistersTask,FC4ReadInputRegistersTask,FC6WriteRegisterTask}`, `io.openems.edge.common.sum.Sum`, `io.openems.edge.controller.api.Controller`, `io.openems.edge.ess.api.*` (indirekt über Sum), `io.openems.edge.meter.api.ElectricityMeter`.
- Externe Dokumentation: NEO-RKM-Installationshandbuch 7734937, Kapitel 7.1, Tabellen 4+5; referenziert wird außerdem die externe Home-Assistant-Integration `ha-broetje-neo` (readme.adoc).

---

## 2. Umsetzung im Detail

### 2.1 Nature `heat.api` (ManagedHeatPump)

`ManagedHeatPump` (Interface, erbt `ElectricityMeter` + `OpenemsComponent`) definiert die geräteunabhängige Schnittstelle:

- **Channels** (PersistencePriority überwiegend HIGH):
  - `OPERATING_STATE` (`HeatPumpOperatingState`): Betriebszustand.
  - `THERMAL_POWER` (W): thermische Leistung.
  - `ACTION` (`HeatPumpActionType`): aktuell angewandte Aktion.
  - `ACTION_POWER` (W): aktuell angeforderte elektrische Leistung.
- **Methoden:**
  - `getHeatPumpAbilities()`: liefert `ApplyPower`-Profil und Mindestlauf-/Sperrzeiten oder `null`, wenn das Gerät nicht verfügbar ist (Controller stellen die Steuerung daraufhin ein).
  - `apply(HeatPumpAction)`: Aktion ausführen.
  - `isReadOnly()`: Schreibschutz-Flag des Treibers.

`HeatPumpProfile` enthält:

- `ApplyPower` (sealed interface) mit den Profilen `Continuous(minPower, maxPower, fit)` und `SgReady(recommendationPower, forcePower)`. Damit unterstützt die Nature sowohl stufenlos geregelte Verdichter (Brötje NEO) als auch SG-Ready-artige Geräte.
- `HeatPumpAbilities(applyPower, minRunTime, minOffTime, canApplyPower())`.
- `HeatPumpAction` (sealed): `OWN_CONTROL` (Gerät eigene Regelung), `LOCK` (EVU-Sperre), `Power(power, force)` mit den Aktionstypen `POWER` bzw. `FORCE_POWER`.

`HeatPumpOperatingState`: `UNDEFINED`, `OFF`, `SPACE_HEATING`, `DOMESTIC_HOT_WATER`, `COOLING`, `DEFROST`, `BLOCKED`, `FAULT`, mit `isRunning()`.

Das Bundle enthält seit jeher die generische `Heat`-Nature (`STATUS` mit Status-Enum, `TEMPERATURE`, `TARGET_TEMPERATURE`, `REMAINING_HEAT_ENERGY` mit `RemainingHeatEnergyCalculator`); sie blieb unverändert. Neu sind `HeatPumpActionType` und das Test-Dummy `DummyManagedHeatPump`.

### 2.2 Simulator.HeatPump

Unterpaket in `io.openems.edge.simulator`:

- `SimulatorHeatPumpImpl` (Factory-PID `Simulator.HeatPump`): implementiert `ManagedHeatPump`; akzeptiert `HeatPumpAction`s und setzt sie im Modell um.
- `SimulatorHeatPump` (Interface): definiert die Kanäle der Simulator-Komponente (`COEFFICIENT_OF_PERFORMANCE`, `STARTS`).
- `HeatPumpModel`: Speichermodell mit Gebäudelast, Carnot-basiertem COP (Konfiguration `carnotEfficiency` in Prozent, intern /100), Hysterese um Soll-Speichertemperatur (in Zehntel-K), Mindestlauf- und Mindestsperrzeiten.
- Verhalten: `LOCK` führt zu `BLOCKED` (Meldebild, Commit c1ec93f57e); nicht erzwungene Leistungsvorgaben (`force=false`) werden bei fehlender Freigabe nicht umgesetzt ("honor non-forced power requests", c1ec93f57e).
- Tests: `HeatPumpModelTest`, `SimulatorHeatPumpImplTest`, `MyConfig`.

### 2.3 Controller.HeatPump.Single

OSGi-Factory `Controller.HeatPump.Single`, eine Instanz je Wärmepumpe. **Konfiguration** (`single/Config.java`):

| Parameter | Typ | Default | Bedeutung |
|---|---|---|---|
| `id`, `alias`, `enabled` | Standard | `heatPump0` bzw. leer/true | Component-Kennung |
| `mode` | Enum `Mode` | `OWN_CONTROL` (Config.java:21; im Review 06.12. verifiziert) | `OWN_CONTROL`, `SURPLUS`, `FORCE`, `SMART` |
| `heatPump_id` | String | `heatPump0` (Config.java:24; im Review 06.12. verifiziert) | ID der Wärmepumpe (ManagedHeatPump) |
| `storageVolume` | int | 500 l | Speichervolumen für das Energieplanungsmodell |
| `minStorageTemperature` | int | 35 °C | untere Hysterese-Grenze |
| `maxStorageTemperature` | int | 55 °C | obere Hysterese-Grenze |
| `averageHeatDemand` | int | 2000 W | mittlerer Wärmebedarf |
| `estimatedCop` | int | 35 (→ 3,5) | geschätzter COP in Zehnteln, Minimum 10 (= COP 1,0), Commit f1e17cc337 |

**Implementierung** (`ControllerHeatPumpSingleImpl`):

- `run()` ist leer. Die eigentliche Steuerlogik liegt bewusst im Cluster-Controller (siehe ADR-5); der Single-Controller liefert nur seine Parameter und führt die Aktion aus.
- `getParams()`: liefert `Params` (Mode, Abilities, ctrlSingleId); wenn die Wärmepumpe nicht verfügbar ist (Abilities = null), wird der AntiCycling-Zustand zurückgesetzt und die Controller-Channels werden auf null gesetzt, seit Fix-Batch 3 auch `ACTUAL_MODE` (Commits 1990fde87f, 7e4f222cd5, bd4e27776d).
- `apply(mode, action)`: führt die Cluster-Entscheidung aus, mit `AntiCycling`-Guard. Bei `readOnly`-Wärmepumpen wird die Aktion nur "im Schatten" angezeigt, nicht an das Gerät gegeben (Schattenbetrieb; dokumentiert in 0e1d17b653).
- `AntiCycling`: Schutzkurve gegen Kurzzyklen, States `IDLE`, `POWER`, `START_DELAY` (60 s), `MIN_OFF_TIME`. Nach Wiederkehr der Verfügbarkeit (auch nach jedem Edge-Start) wird zusätzlich zur Startverzögerung die Mindestsperrzeit neu aufgezählt: `reset(Instant now)` setzt den Stoppzeitpunkt auf das Ende der Lücke, sodass die `minOffTime` vollständig verstreicht, bevor wieder Leistung angefordert wird (Fix-Batch 3, MA1; 061a03c65c). Läuft der Verdichter nach der Lücke eigengeregelt, greift die Min-Off-Prüfung unverändert nicht.
- `EnergyScheduler`: Nur im Mode `SMART` aktiv. Liefert je Planungsperiode (Framework-Typ `EshWithDifferentModes`) ein einfaches Speichermodell für den Energy-Scheduler des Frameworks; die Kostenbewertung (SURPLUS vs. FORCE) übernimmt der Optimizer mit seinen Time-of-Use-Preisen, ohne aktiven ToU-Optimizer fällt SMART auf `SURPLUS` zurück (Review 07.12., D7): Kapazität = `storageVolume` × ΔT × `WATER_HEAT_CAPACITY` (1,163 Wh/(l·K)). Der geschätzte COP wird auf mindestens `MIN_COEFFICIENT_OF_PERFORMANCE` 1.0 begrenzt (f1e17cc337). Der Channelname des Energy Schedulers leitet sich von der `heatPump_id` ab (34c846510f). Im Read-only-Betrieb bietet der Single-Controller dem Energy Scheduler nur Eigenregelung mit 0 W an (01c2da7bf); eine SMART-Planung würde sonst nicht steuerbare Leistung einplanen.

### 2.4 Controller.HeatPump.Cluster

OSGi-Factory `Controller.HeatPump.Cluster`, genau ein Cluster-Controller pro System. **Konfiguration** (`cluster/Config.java`): `ctrl_ids` (String[], Reihenfolge definiert die Priorität der Surplus-Zuteilung) und `missingMeasurementCycles` (int, Default 3: Anzahl fehlender Messungen in Folge, bevor auf fail-safe umgeschaltet wird).

**Implementierung** (`ControllerHeatPumpClusterImpl`):

- Referenzen: `Sum` (für `GridActivePower`, `EssDischargePower`) und dynamische `@Reference(name="ctrls", cardinality=MULTIPLE, policy=DYNAMIC, policyOption=GREEDY, target="(&(id=${config.ctrl_ids})(enabled=true))")` auf alle Single-Controller; die Reihenfolge von `ctrl_ids` wird per `Comparator` wiederhergestellt.
- Messwert-Absicherung (Fix-Batch 3, MA4, b72c67eec0): Fehlt `Sum.GridActivePower`, oder bei vorhandenem Speicher `Sum.EssDischargePower`, gilt nach `missingMeasurementCycles` fehlenden Cycles in Folge `surplus = 0`, und alle SURPLUS-Wärmepumpen erhalten `OWN_CONTROL` (fail-safe statt fail-open); der Warnkanal `MEASUREMENT_MISSING` (Level WARNING) wird gesetzt, FORCE bleibt unberührt. Ohne bisherige vollständige Messung gilt sofort `surplus = 0`.
- Warnkanal `NOT_EVALUATED_BY_CLUSTER` (a2acd8372): wird gesetzt, wenn ein Single-Controller im Zyklus nicht vom Cluster ausgewertet wird; das Zurücksetzen der Controller-Warnungen läuft seit a2acd8372 im Zyklus vor der Controller-Auswertung statt in `getParams()`.
- `run()` (jeder Cycle): 1. `getParams()` aller Controller einsammeln (null-Einträge herausgefiltert), 2. `PowerDistribution.calculate(params, gridActivePower, essDischargePower)`, 3. Ergebnis-Surplus in den Channel `SURPLUS_POWER` schreiben, 4. je Controller `apply(mode, action)` aufrufen.
- `PowerDistribution` (record `actions`, `surplus`): Basiseinordnung je Mode: `FORCE` → `Power(maxPower, force=true)`, falls `canApplyPower()`, sonst `OWN_CONTROL`; `OWN_CONTROL`, `SURPLUS`, `SMART` → `OWN_CONTROL`. Danach Surplus-Verteilung über `SurplusDistribution`. Kein Mode erzeugt `LOCK`: Die Lock-Aktion ist in Nature und Treiber vorbereitet (z. B. für künftige Netzbetreiber-Signale), hat aber derzeit keinen Erzeuger (Review 07.12., MA5). Der Treiber lehnt `Lock` zudem ab, solange das Schreiben der Sperrregister am Gerät nicht verifiziert ist (351ec96c2): `apply()` setzt stattdessen eigenständig die Eigenregelung; `150 = 1` wird nie geschrieben. Eine `Power`-Aktion schreibt weiter 149 = 1 / 150 = 0, um eine noch am Gerät stehende Sperre freizugeben.
- `SurplusDistribution`:
  - `calculateSurplus`: Summe der Leistungsfähigkeiten der SURPLUS-Wärmepumpen minus `gridActivePower` (Zukauf positiv) minus `essDischargePower` (Entladung positiv; negatives Vorzeichen = Batterieladung konsumiert Überschuss), untere Grenze 0. Das entspricht bewusst der EVSE-Surplus-Logik; die Konkurrenz mit der Batterieladung ist in 0159f2601c dokumentiert. Seit f82c17554 zählt der Verbrauch einer Wärmepumpe nur dann in die Überschuss-Berechnung, wenn ihr Controller im vorherigen Zyklus selbst Leistung angefordert hat.
  - `distribute`: Zuteilung des Surplus per `fit()` in der Prioritätsreihenfolge von `ctrl_ids`.
  - Read-only-Wärmepumpen erhalten nie Surplus (230732b43d), ihre theoretische Entscheidung ("Schatten-Entscheidung") wird aber angezeigt (ce87ae9c84).

### 2.5 Treiber Heat.Broetje.Neo

Bundle `io.openems.edge.heat.broetje`, Factory-PID `Heat.Broetje.Neo`. Implementiert `HeatBroetjeNeo`, `ManagedHeatPump`, `Heat`, `ElectricityMeter`, `ModbusComponent`, `OpenemsComponent`, `TimedataProvider`, `EventHandler`.

**Konfiguration** (`neo/Config.java`):

| Parameter | Typ | Default | Bedeutung |
|---|---|---|---|
| `id`, `alias`, `enabled` | Standard | `heatPump0` | Component-Kennung |
| `modbus_id` | String | `modbus0` | Modbus-Bridge |
| `modbusUnitId` | int | 1 | Unit-ID des NEO-RKM |
| `readOnly` | boolean | **true** | Nur-Lesen-Modus: es existiert dann überhaupt kein FC6-Task (kein Schreibzugriff) |
| `minPower` / `maxPower` | int | 800 / 3500 W | elektrischer Verdichterbereich, als Abilities gemeldet |
| `minRunTimeSeconds` / `minOffTimeSeconds` | int | 1200 / 600 s | Mindestlauf-/sperrzeit, als Abilities gemeldet |
| `writeIntervalSeconds` | int | 10 | Schreibintervall für geänderte Werte von Register 125, Code-Minimum 5 s (NEO-RKM-Anforderung) |
| `keepAliveSeconds` | int | 8 | gerätebezogener Keep-Alive: unveränderte Werte werden zyklisch geschrieben (Dok. 7734937: zyklisch schreiben, Master-Timeout ≥ 10 s); muss unter dem am Gerät eingestellten Master-Timeout liegen |
| `writeOwnControlOnDisable` | boolean | **false** | Opt-in: bei `readOnly = true` per FC3-Readback von 125/149/150 prüfen, ob dort noch ein Sollwert steht, und ihn einmalig durch Eigenregelung ersetzen |
| 15 × `read*`-Schalter | boolean | false | Optionale Registergruppen (siehe unten); der weitere boolean `readOnly` steuert unabhängig davon den Schreibschutz |

**Modbus-Protokoll** (`HeatBroetjeNeoImpl.defineModbusProtocol()`):

| Task | FC | Startregister | Priority | Umfang |
|---|---|---|---|---|
| Temperaturen + Zustände | FC4 | 10 | HIGH | Pflichtkanäle u. a. Reg 10-14 (14 = `Heat.TEMPERATURE`), 25-34 (34 = `Heat.TARGET_TEMPERATURE`), 41; die optionalen Register 15-40 liegen bei aktivem Schalter im selben Task, deaktivierte als Dummy-Elemente |
| Energie + Leistung | FC4 | 60 | HIGH | Pflichtgruppe (Reg 60-75: Energien, ActivePower 70/71, ThermalPower 74/75, Reg 68 gesamt el. Energie) |
| Betriebsart | FC3 | 100 | LOW | Reg 100 OperatingMode |
| Betriebsstunden (optional) | FC4 | 42 | LOW | Reg 42-45 (WW 42-43, HZG 44-45) |
| Holding (optional) | FC3 | 101 | LOW | Reg 101-106 |
| Externe Anforderung (optional) | FC3 | 117, 127 | LOW | Flags |
| Drehzahlsollwert (optional) | FC3 | 126 | LOW | Reg 126 |
| Sensor-Overrides (optional) | FC3 | 129 | LOW | Reg 129-134 |
| Zweite Stufe (optional) | FC3 | 147 | LOW | Reg 147-148 |
| Schreiben | FC6 | 125, 149, 150 | (nur readOnly=false) | Leistungssollwert, EVU-Sperre Wert/Aktivierung; bei aktivem `writeOwnControlOnDisable` temporär auch in readOnly zur Wiederherstellung der Eigenregelung |
| Readback der Schreibregister | FC3 | 125, 149-150 | LOW (nur bei aktivem Schreibpfad oder Opt-in) | Kanäle `POWER_SETPOINT_READBACK`, `GRID_OPERATOR_RELEASE_VALUE_READBACK`, `GRID_OPERATOR_RELEASE_ACTIVATE_READBACK` (Persistence LOW) |

**Kanal-Register-Mapping** (`HeatBroetjeNeo.ChannelId`, Auszug der Pflichtkanäle):

| Channel | Register | Typ/Skalierung |
|---|---|---|
| `OUTDOOR_TEMPERATURE` | 10 | INT16 × 0,1 °C |
| `DOMESTIC_HOT_WATER_TEMPERATURE` | 11 | INT16 × 0,1 °C |
| `FLOW_TEMPERATURE` | 12 | INT16 × 0,1 °C |
| `RETURN_TEMPERATURE` | 13 | INT16 × 0,1 °C |
| `TEMPERATURE` (aus `Heat`) | 14 | INT16 × 0,1 °C; Puffer-/Speichertemperatur, Grundlage des SMART-Speichermodells |
| `TARGET_TEMPERATURE` (aus `Heat`) | 34 | INT16 × 0,1 °C |
| `COMPRESSOR_RUNNING` | 25 | Flag (>0) |
| `DEVICE_FAULT` | 26 | Flag (>0), Level FAULT |
| `DEFROST_VALVE_ACTIVE` | 27 | Flag (>0) |
| `COMPRESSOR_SPEED` | 29 | Promille |
| `COEFFICIENT_OF_PERFORMANCE` | 30 | × 0,1 |
| `GRID_OPERATOR_RELEASE` | 32 | Flag (>0) |
| `DEMAND` | 41 | Enum `Demand`: NONE(0), COOLING(10), SPACE_HEATING(20), DOMESTIC_HOT_WATER(30) |
| `OPERATING_MODE` | 100 (FC3) | Enum `OperatingMode`: OFF(0), AUTOMATIC(1), COOLING(2), SUMMER(3), CONTINUOUS(4), SETBACK(5), HOLIDAY(6), PARTY(7), SCREED_DRYING(8), GRID_OPERATOR_LOCK(9), MAIN_SWITCH_OFF(10) |
| `THERMAL_ENERGY_HEATING` | 60 | UINT32 kWh → Wh via SCALE_FACTOR_3 |
| `ELECTRIC_ENERGY_HEATING` | 62 | UINT32 kWh → Wh via SCALE_FACTOR_3 |
| `THERMAL_ENERGY_DHWS` | 64 | UINT32 kWh → Wh via SCALE_FACTOR_3 |
| `ELECTRIC_ENERGY_DHWS` | 66 | UINT32 kWh → Wh via SCALE_FACTOR_3 |
| `THERMAL_ENERGY_TOTAL` | 72 | UINT32 kWh → Wh via SCALE_FACTOR_3 |
| `ACTIVE_POWER` (aus ElectricityMeter) | 70/71 | Gesamtelektrische Leistung (nicht nur Verdichter, geräteverifiziert) |
| `THERMAL_POWER` (aus ManagedHeatPump) | 74/75 | Doubleword, thermische Leistung |
| `POWER_SETPOINT` (WRITE_ONLY) | 125 | W, Bedarfsprofil 3 |
| `GRID_OPERATOR_RELEASE_VALUE` (WRITE_ONLY) | 149 | 0 = Sperre |
| `GRID_OPERATOR_RELEASE_ACTIVATE` (WRITE_ONLY) | 150 | Aktiviert 149 |
| `POWER_SETPOINT_READBACK` (nur bei aktivem Schreibpfad oder Opt-in) | 125 (FC3) | W, Readback des Leistungssollwerts |
| `GRID_OPERATOR_RELEASE_VALUE_READBACK` / `GRID_OPERATOR_RELEASE_ACTIVATE_READBACK` (nur bei aktivem Schreibpfad oder Opt-in) | 149 / 150 (FC3) | Readback der EVU-Sperre |

**Optionale Registergruppen** (je ein `read*`-Konfigurationsschalter; Register 15-40 werden bei aktivem Schalter im HIGH-Task ab Register 10 mitgepollt, deaktivierte als Dummy-Elemente ohne Geräteabfrage; die übrigen Gruppen sind eigene FC4-Tasks mit Priorität LOW): Drücke 21/22 (`readPressures`; Bezeichnung/Einheit am Gerät offen), Quellentemperaturen 15/16 (`readSourceTemperatures`), Kältekreistemperaturen 17-20 Ansaug/Verdampfung/Kondensation/Heißgas (`readRefrigerantTemperatures`), Pumpen 23/24 (`readPumpFlags`), Volumenstrom 28 (`readFlowRate`; Einheit offen), Frischwassertemperatur 31 (`readFreshWaterTemperature`), verzögerte Außentemperatur 33 (`readDelayedOutdoorTemperature`), Mischer-Sollwerte 35/36 (`readMixerCircuitSetpoints`), Expansionsventil 40 (`readExpansionValve`), Betriebsstunden 42-45 (`readOperatingHours`, Reg 42-43 = WW-Betrieb, SP 171; Reg 44-45 = HZG-Betrieb, SP 172; NEO-RKM-Handbuch 7734937 Tab. 4), Holding 101-106 (`readHoldingRegisters`), Drehzahlsollwert 126 (`readSpeedSetpoint`), externe Anforderung 117/127 (`readExternalRequest`), Sensor-Simulationen 129-134 (`readExternalSensorOverrides`), zweite Stufe 147/148 (`readSecondStage`).

**Steuer- und Robustheitslogik:**

- **Read-only-Modus (Default):** Ohne FC6-Task finden keinerlei Modbus-Schreibzugriffe statt. `getHeatPumpAbilities()` meldet das Profil trotzdem ("Schattenbetrieb", fb81d6757e), Controller-Entscheidungen bleiben in den Controller-Channels sichtbar; `apply()` ignoriert Aktionen; nie werden Aktionen gemeldet, die nicht angewandt wurden. Mit `writeOwnControlOnDisable = true` (Opt-in, Default false) prüft der Treiber per FC3-Readback, ob auf 125/149/150 noch ein Sollwert steht, und schreibt in dem Fall einmalig die Eigenregelung zurück; nach bestätigtem Release werden die FC6-Tasks wieder entfernt (Fix-Batch 3, MA3).
- **Fallback:** Wenn in einem Cycle kein Controller handelt, fällt der Treiber auf die Geräte-Eigenregelung zurück (Register 125 = 0, Register 150 = 0), ebenso bei `OwnControl` und `Lock` (4036f7d783). Damit ist auch das Deaktivieren der Controller abgesichert: ohne Controller-Aktion schreibt der Treiber im nächsten Cycle eigenständig die Eigenregelung; der Write geht im nächsten zulässigen Slot heraus (Fix-Batch 3; Analyse 06.12. abends, siehe 4.6). Ein angefordertes `Lock` wird vom Treiber abgelehnt und wie `OwnControl` behandelt (351ec96c2).
- **SetpointHandler (Fix-Batch 3, Slot-Modell):** Zwei Registergruppen: `POWER` (125) und `RELEASE` (149/150). Alle Writes eines Cycles bilden einen Slot; zwischen zwei Slots liegen gerätebezogen mindestens 5 s. Geänderte Werte von 125 gehen frühestens nach `writeIntervalSeconds` (Default 10 s) seit der letzten bestätigten Änderung heraus; eine geänderte oder unbekannte Freigabe geht im nächsten zulässigen Slot raus und hat Vorrang vor 125 (spätestens 5 s nach Fälligkeit); eine Sperre wird seit 351ec96c2 nicht mehr geschrieben: `Lock` wird abgelehnt und in Eigenregelung übersetzt. Keep-Alive `keepAliveSeconds` (Default 8 s, Dok. 7734937: zyklisch schreiben, Master-Timeout ≥ 10 s): gab es im Intervall keinen Slot, gehen alle Gruppen gemeinsam. Verlorene Writes (Bridge-Fehler oder ausbleibende Bestätigung) werden verworfen und im nächsten zulässigen Slot wiederholt (gemeinsamer Pending-Timeout 5 s für beide Registergruppen, d133b3db4; zuvor 30 s für 125). Nicht schreibbare Sollwerte werden verworfen (kein Burst nach Kommunikationsrückkehr). Eine `Power`-Aktion hebt eine vorherige Sperre explizit auf (80c5fac1b0).
- **AvailabilityWatchdog:** Die Modbus-Bridge meldet `ModbusCommunicationFailed` erst nach zehn entprellten Fehlern mit wachsenden Pausen (im Simulatorversuch ca. 2 Minuten nach Verbindungsverweigerung, über 3 Minuten bei stiller Nicht-Erreichbarkeit). Der Treiber beobachtet daher selbst seine Pflichtkanäle (Register 25 `COMPRESSOR_RUNNING` und Register 70 `ACTIVE_POWER`): Solange sie ungültig sind, werden keine Sollwerte berechnet und anstehende Werte verworfen; nach 30 s ohne gültige Messwerte gilt die Wärmepumpe als nicht verfügbar (`getHeatPumpAbilities()` = null). Nach Wiederkehr (und nach Edge-Start) wird als erster Schreibvorgang der Eigenregelungs-Fallback gesetzt; Controller-Aktionen folgen erst nach dessen Bestätigung (`recoveryPending`-Mechanismus). Der Recovery endet erst, wenn beide Registergruppen (Leistung und Freigabe) die Eigenregelung bestätigt haben (51cd6d6c6).
- **OperatingStateMapper:** Abbildung der Geräte-Signale auf `HeatPumpOperatingState`: Register 26 > 0 → FAULT; gesperrt (Reg 32/100) → BLOCKED; `Demand`-Auswertung mit `DEFROST_VALVE_ACTIVE` (nur wenn nicht Kühlen) → DEFROST; `Demand` SPACE_HEATING/DOMESTIC_HOT_WATER/COOLING direkt; NONE/UNDEFINED mit laufendem Verdichter → SPACE_HEATING, sonst OFF; fehlende Signale → UNDEFINED.
- **Status-Ableitung (`mapStatus`):** Der Heat-Nature-Status EXCESS wird nur gemeldet, wenn eine Power-Aktion angewandt wurde und der Verdichter läuft (8dd8dea149, c0ecc0994f); sonst RUNNING/OFF je Zustand (748903c19a).
- **Sentinel-Werte:** Temperaturrohwerte ≤ −500 (0,1 °C) bedeuten "kein Sensor" und werden unterdrückt (ca08352598; am Gerät wurde −1000 auf Register 31 beobachtet).

**Verifizierte Gerätefakten** (readme.adoc, gemessen an BLW NEO 12 B mit NEO-RKM, Messfenster 10 Minuten; diese Messung ist als lokal dokumentiertes Projekt-Wissen im Repo eingecheckt):

- Modbus TCP ist ab Werk deaktiviert und muss am NEO-RKM aktiviert werden.
- 13 Polls über 69 Channels mit 0 Modbus-Fehlern und 0 FC6-Requests im Read-only-Betrieb.
- Energieregister in kWh, Kanäle in Wh via SCALE_FACTOR_3 (Register 68 = 1221 kWh, Geräte-Web-UI 1221,9 kWh).
- Register 70 ist die gesamte elektrische Leistung (3,62 kW gemessen, Web-UI 3,63 kW), nicht nur der Verdichter.
- Thermische Leistung (74/75) blockfehlerfrei als Doubleword lesbar (7,8 bis 8,1 kW).
- Betriebsstunden: Reg 42-43 WW (SP 171), Reg 44-45 HZG (SP 172), Einheit h.
- Die Geräte-Web-UI blieb während der Edge-Verbindung stabil.
- Das NEO-RKM verlangt ein Schreibintervall von mindestens 5 s.

**Bekannte Grenzen** (readme.adoc "Known Limitations"):

- Beim Deaktivieren der Komponente wird kein finaler Eigenregelungs-Sollwert geschrieben (Deaktivierung ist synchron; ein Write über `setNextWriteValue` liefe ohnehin erst in der nächsten WRITE-Phase, brächte also keinen zeitlichen Gewinn). Das Deaktivieren der Controller (Cluster oder Single) ist davon nicht betroffen: es ist über den pro-Cycle-Fallback des Treibers abgesichert (Analyse 06.12. abends, siehe 4.6).
- Der Schreibpfad (Leistungssollwert, EVU-Sperre) wurde noch nicht am echten Gerät verifiziert.
- Bedeutung und Einheit von Register 125 am Gerät sowie das Rückfallverhalten ohne Writes sind nur im Labortest klärbar; ebenso ob der Sollwert nach dem Deaktivieren der Komponente am Gerät stehen bleibt (siehe 6).
- Die readme des Treiber-Bundles enthält einen Abschnitt „Before using write mode“ mit den Vorbedingungen für den Schreibbetrieb (d64334ad7).

### 2.6 UI

**Live-Modul** (`ui/src/app/edge/live/Controller/HeatPump/`):

- `shared/shared.ts`: `FACTORY_ID_HEAT_BROETJE_NEO = "Heat.Broetje.Neo"`, `isHeatBroetjeNeo(component)` (Factory-Gate für alle Broetje-spezifischen UI-Elemente), UI-Enums `HeatPumpOperatingState`, `OperatingMode`, `Demand`, Label- und Farb-Konverter (`CONVERT_OPERATING_STATE_TO_LABEL`, `getOperatingStateColor`, `CONVERT_OPERATING_MODE_TO_LABEL`, `CONVERT_DEMAND_TO_LABEL`, `CONVERT_FAULT_TO_LABEL`, `CONVERT_BOOLEAN_TO_ON_OFF`, `CONVERT_THOUSANDTH_TO_PERCENT`), locale-bewusster `CONVERT_COP` (formatiert mit 1 Dezimalstelle, `"1.0-1"`, deutsch "3,5"), `getFlatChannelAddresses` (Reihenfolge: OperatingState, ActivePower, ThermalPower, Temperature, bei Brötje zusätzlich OperatingMode, COP, WW-Temperatur, Außentemperatur, Vorlauf, Rücklauf) und `getModalChannelAddresses` (inkl. aller aktivierten optionalen Registergruppen). Nicht verfügbare Kanäle werden auf der Karte ausgeblendet (3a0315ba08, 76aed5f09a, `hasChannelValue`).
- `HeatPump.ts` (+ flat/, modal/): Live-Karten-Logik; Widget-Registrierung über `WidgetNature io.openems.edge.heat.api.ManagedHeatPump` (widget.ts), damit taucht jede ManagedHeatPump-Komponente automatisch auf.
- `i18n/` in 9 Sprachen: Labels für Betriebszustände, Betriebsarten, Bedarf, Energie (Heizen/Warmwasser thermisch/elektrisch/gesamt), COP ("Leistungszahl (COP)"), Betriebsstunden ("Betriebsstunden Warmwasser/Heizen", ab16eff56c), optionale Register (Namespace OPTIONALE_REGISTERS, 57f6a23feb), Fehlerzustände.

**History-Modul** (`ui/src/app/edge/history/Controller/HeatPump/`), drei Tabs:

1. **Temperaturen** (`chart-data.ts: getTemperaturesChartData`, `temperatures-chart.ts`): 5 Serien (Außentemp BLAU, Vorlauf ROT, Rücklauf ORANGE, WW TÜRKIS, Heißwasser GREEN; Brötje-gated, sonst nur die generische Heat-Nature-Temperatur). Zehntel-°C-Historiedaten werden ×100 zu °C. Separate Stacks 0-4, sodass die Tages-/Monatsbalken im Balkenmodus nebeneinander stehen; seit dem 06.12. dynamische Achse über `scale: { maxHeadroom: 0.1 }` (ersetzt das frühere feste `suggestedMax: 80`, siehe „Globale UI-Erweiterungen“ unten; seit dem 08.12. wird `maxHeadroom` einmal auf das Gesamtmaximum aller Serien angewendet statt pro Datensatz kumuliert, 1675df256, und `suggestedMax` ist vollständig entfernt, 38a0e24f5). `temperatures-chart.ts` delegiert `loadBarChart` an `loadTimeLineChart`: Monatsansicht = Tagesmittel, Jahresansicht = Monatsmittel (236026bfb3, Konsolidierung mit ConsolFun.AVERAGE in rrd4j).
2. **Leistung & Energie** (`getPowerEnergyChartData`, `power-energy-chart.ts`): Tagesansicht als Linie (ActivePower BLAU, ThermalPower GREEN). Balkenmodus (Monat/Jahr): Brötje zeigt den Energiesplit (ThermalEnergyHeating ROT, ElectricEnergyHeating ORANGE, ThermalEnergyDhws TÜRKIS, ElectricEnergyDhws GELB; thermische und elektrische Energie in getrennten Stacks 0/1); generische Komponenten zeigen stattdessen ActiveConsumptionEnergy als einzigen Balken. Der generische Fallback-Energiekanal wird immer mitabgefragt, auch im Linienmodus, damit die Energie-Anfrage beim Umschalten nicht fehlt (16231ae32b).
3. **COP** (`getCopChartData`, `cop-chart.ts`, Stand c160645746): Eingänge: `CoefficientOfPerformance` als Power-Kanal, bei Brötje zusätzlich `ThermalEnergyTotal` und `ActiveConsumptionEnergy` als Energiekanäle. Der Output-Converter zweigt: In der Tagesansicht (Linie) wird der COP-Kanal ×1000 dargestellt; im Balkenmodus (Monat/Jahr) wird das Energieverhältnis ΔThermal/ΔElectric berechnet (dimensionslos, kein ×1000); fachlich eine Tages-/Monatsarbeitszahl (die elektrische Energie aus Reg 68 zählt Standby mit), in der Tagesansicht durch die ganzzahligen kWh-Zähler auf etwa ±1 kWh je Zähler quantisiert (Monats-/Jahreswerte belastbar); ein Bucket ohne elektrische Energie (null oder 0, z. B. komplett gesperrter Tag) erhält keinen Balken statt eines falschen 0-Balkens. `cop-chart.ts` ist seit c160645746 factory-abhängig: Brötje nutzt den nativen Energiepfad `super.loadBarChart` (Abfrage `queryHistoricTimeseriesEnergyPerPeriod`), generische Komponenten den Timeline-Pfad (Kanal-Durchschnitt, als Balken gerendert).

**Navigation:** `navigation.service.ts` erweitert `hasWritableHeatComponents` um `Heat.Broetje.Neo` (4a644d4cec): existiert eine schreibbare Brötje-Komponente (readOnly=false), schaltet die UI auf die neue Navigation um. Voraussetzung ist die neue Navigation im jeweiligen FEMS-Build (`User.getUseNewUIFromSettings()`, `shared/jsonrpc/shared.ts`; kein separates Feature-Flag, im Review 06.12. verifiziert).

**Detailseite in der neuen Navigation** (`ui/src/app/edge/live/Controller/HeatPump/new-navigation/`; nach dem UI-Entwurf vom 2026-12-05 gebaut; committet am 06.12. als `3e786abcc2`):

- `heat-pump-home.ts` (`ControllerHeatPumpHomeComponent`, Standalone): rendert je Wärmepumpe eine eigene Detailseite: groß dargestellte Statuszeile (`OperatingState` mit `CONVERT_OPERATING_STATE_TO_LABEL`), darunter ein eingebetteter Tages-Chart über die Standalone-Komponente `ControllerHeatPumpPowerEnergyChartComponent` (Eingebettung als Formly-`component-line` über `AbstractFormlyComponent` mit `customChartHeightPercentage: 35`, 35 % der Ansichtshöhe; im Review 06.12. korrigiert: kein `ngComponentOutlet`) sowie ein Datenraster (`heat-pump-data-grid.ts`, Sektionen inkl. `SECTIONS.OPERATION`-Labels, i18n in 9 Sprachen). Das Datenraster ist strict-konform (null-sicherer kWh-Konverter, 20144cce4) und importiert `IonicModule` selbst (598e8fbc1).
- `heat-pump-history.ts`: eigene Historie-Seite mit den drei bekannten Charts (Temperaturen, Leistung & Energie, COP).
- Die Standalone-Chart-Komponenten in `new-navigation/chart/` (`power-energy-chart.ts`, `temperatures-chart.ts`, `cop-chart.ts`) kapseln dieselben Chart-Daten-Funktionen des History-Moduls (`getPowerEnergyChartData`, `getTemperaturesChartData`, `getCopChartData`), damit Detailseite, Historie-Seite und klassisches Historiemodul identische Kurven zeigen. Seit dem 07.12. haben die eigenständigen COP- und Temperatur-Charts eigene Specs (03a219ed0c), und die Chart-Kommentare nennen die Formly-`component-line`-Einbettung korrekt statt `ngComponentOutlet` (451fb8e603); damit sind die Review-Mindepunkte mi4 und mi5 erledigt.
- Entworfen als reine Neu-Anordnung bestehender Kanäle und Labels (keine neuen Kanäle); Vorlage war der HTML-Entwurf vom 2026-12-05.

**Globale UI-Erweiterungen (Commits `fd7ca66457` und `94350a7ff9`, 06.12.):** optionale dynamische Achsenskalierung `HistoryUtils.yAxes.scale.maxHeadroom` (utils.ts, Typ; chart.constants.ts, `getScaleOptions` mit `max = ceil(max × (1 + maxHeadroom))`, einmal angewendet auf das Gesamtmaximum aller Serien statt pro Datensatz kumuliert, 1675df256), die in `getTemperaturesChartData` das feste `suggestedMax: 80` (`ca383735eb`) durch `scale: { maxHeadroom: 0.1 }` ersetzt (Achse folgt dem höchsten Messwert plus 10 % Rand); die Phase-Accurate-Wärmekarte (`phase-accurate/chart/heat.ts`) zählt ManagedHeatPump-Energie jetzt als Consumption (`ActiveConsumptionEnergy`) statt Production, da die Wärmepumpe Verbraucher ist. Registrierung des Moduls in `controller.module.ts`, `app-routing.module.ts`, `live.module.ts`, `history.component.html`, `live.component.html`, `edgeconfig.spec.ts`, `navigation.service.spec.ts`; Navigation (`navigation-routing.module.ts`, `widgets.ts`) mit den Routen `controller/heat-pump/:componentId` und `.../history` sowie dem Nature-Case `io.openems.edge.heat.api.ManagedHeatPump` auf `SharedControllerHeatPump.getNavigationTree`.

---

## 3. Architektur- und Designentscheidungen (ADRs)

**ADR-1: Generische Nature `ManagedHeatPump` nach EVSE-Vorbild.** Statt ein Gerätemodul mit eigener Steuerlogik zu bauen, wurde eine geräteunabhängige Nature mit Profil (`ApplyPower`: Continuous vs. SgReady), Aktionen (`HeatPumpAction`: OWN_CONTROL/LOCK/Power) und Abilities (min/max, Mindestzeiten) geschaffen, strukturell angelehnt an `EvcsProfile`/`Evcs` des EVSE-Stacks. Alternative: ein monolithischer Wärmepumpen-Controller je Gerät. Abgelehnt, weil mehrere Wärmepumpen, gemischte Geräte (Continuous und SG-Ready) und Schattenbetrieb andernfalls nicht abbildbar wären. Belegt: d3f00c5f08, Struktur von `HeatPumpProfile`.

**ADR-2: `readOnly = true` als Default; Schreibschutz ohne Modbus-Task.** Im Read-only-Modus existiert der FC6-Task gar nicht, es gibt also keine Schreibzugriffe "per Konvention", sondern technisch keine. Gleichzeitig meldet der Treiber seine Abilities weiter (Schattenbetrieb), sodass Controller-Entscheidungen sichtbar und simulierbar bleiben, ohne das Gerät zu beeinflussen (fb81d6757e, 230732b43d). Trade-off: die UI kann Schatten-Entscheidungen nicht vom realen Betrieb unterscheiden; gelöst durch Anzeige nur tatsächlich angewandter Aktionen. Seit Fix-Batch 3: mit `writeOwnControlOnDisable = true` (Opt-in, Default false) kann der Treiber in readOnly einmalig die Eigenregelung zurückschreiben, wenn der FC3-Readback auf 125/149/150 noch einen Sollwert zeigt (MA3).

**ADR-3: Eigener AvailabilityWatchdog statt `ModbusCommunicationFailed`.** Die Modbus-Bridge entprellt (10 Fehler in Serie, wachsende Pausen; gemessene Latenz 2 bis über 3 Minuten bis zur Meldung). Für eine steuerbare Wärmepumpe ist das zu träge. Der Treiber überwacht daher selbst zwei Pflichtkanäle (Register 25 und 70) mit 30-s-Timeout und meldet über `getHeatPumpAbilities() = null` die Nichtverfügbarkeit an die Controller. Belegt: 8dd8dea149, 223ef291de, 8c2b38d416 (AGENTS.md-Empfehlung für künftige Modbus-Wärmepumpen-Treiber).

**ADR-4: Bestätigtes Schreibintervall, Slot-Modell und Keep-Alive.** Das NEO-RKM verlangt mindestens 5 s zwischen Schreibvorgängen und zyklisches Schreiben unterhalb des Master-Timeouts (Dok. 7734937). Seit Fix-Batch 3: Write-on-Change je Registergruppe, Slot-Modell (alle Writes eines Cycles = ein Slot, gerätebezogen ≥ 5 s Abstand), Vorrang für Sperre/Freigabe, gerätebezogener Keep-Alive `keepAliveSeconds` (Default 8 s) und Wiederholung verlorener Writes; verworfene Werte werden nie nachgeholt. Nach Wiederkehr der Kommunikation wird zuerst der Eigenregelungs-Fallback geschrieben, bevor Controller-Eingriffe folgen (recoveryPending). Belegt: 8dd8dea149, f3493969bd-Tests, Fix-Batch 3 (a903fcd21, 75bf7ed2b7).

**ADR-5: Steuerlogik im Cluster, Single nur als Param- und Guard-Lieferant.** `ControllerHeatPumpSingleImpl.run()` ist leer; der Cluster sammelt Params und entscheidet zentral. Grund: Surplus-Verteilung ist ein systemweites Problem (Grid/ESS), eine Einzelentscheidung wäre inkonsistent. Die dynamische GREEDY-Referenz mit `ctrl_ids`-Priorität erlaubt Nachrüsten von Wärmepumpen ohne Cluster-Rekonfiguration.

**ADR-6: Surplus-Modell analog EVSE.** Surplus = Σ(fähige SURPLUS-WP-Leistung) − GridActivePower − EssDischargePower, untere Grenze 0; Batterieladen konsumiert Überschuss zuerst. Belegt: 0159f2601c. Alternative (Surplus ohne ESS-Berücksichtigung) wurde verworfen, da sie Doppelverbrauch erzeugen würde.

**ADR-7: SMART-Modus mit einfachem Speichermodell statt Preis-API.** Der EnergyScheduler liefert das Speichermodell (Kapazität = Volumen × ΔT × 1,163 Wh/(l·K), geschätzter COP, min 1,0) als Simulator an den Energy-Scheduler/Optimizer des Frameworks (`EshWithDifferentModes`); die Kostenbewertung stammt aus dessen Time-of-Use-Preisen. Ohne aktiven ToU-Optimizer fällt SMART auf SURPLUS zurück (Review 07.12., D7). Belegt: f1e17cc337, 0e1d17b653.

**ADR-8: Optionale Registergruppen als read*-Schalter.** 15 Konfigurationsschalter je Registergruppe (im Review 06.12. korrigiert; `readOnly` ist keiner davon), um die Modbus-Pollinglast und die Datenmenge (rrd4j-Persistenz) an den Bedarf anzupassen; unbekannte Einheiten (Reg 21/22, 28, 40) sind im Channel-Doc als "to be verified on the device" markiert statt geraten zu werden.

**ADR-9: COP im Balkenmodus als Energieverhältnis, nicht als Kanal-Durchschnitt.** Der Kanal-Durchschnitt über Stillstands-Nullen würde den COP künstlich drücken. Seit c160645746 wird bei Brötje der Bucket-COP als ΔThermalEnergyTotal/ΔActiveConsumptionEnergy berechnet und der native `loadBarChart`-Energiepfad genutzt; die Vorgängervariante (reine loadTimeLineChart-Delegation, 236026bfb3) blieb für generische Komponenten erhalten. Temperaturen bleiben Kanal-Durchschnitte (keine Energie-Aggregation möglich).

**ADR-10: Gestapelter Branch-Stack mit Draft-PRs, Append-only.** Vier Branches mit PR-Kette (#6 → #7 → #9 → #10) auf einem CI-Basisbranch (`ci-base-develop`), damit jedes Modul isoliert review- und testbar ist, ohne den develop-Zweig zu belasten. Commits werden nur angehängt, nie umgeschrieben (Vier-Augen-Verifikation auf Byte-Ebene setzt stabile Hashes voraus). Hinweis: Die GitHub-Check-Runs auf den Fork-PRs erschienen am 04.12. leer (total_count 0); am 03.12. waren build-java/build-ui auf #6/#7/#9/#10 vorhanden und erfolgreich. Der Zustand ist vermutlich transient (Bewertung im Review 06.12.); die Gates werden deshalb vollständig lokal ausgeführt.

**ADR-11: Formatter-Politik.** Der Edge-Code wurde vollständig mit dem Eclipse-Formatter überarbeitet (0e3e375e58, 09b73566d4, 642a2e6c6d "unnamed patterns"), Nachbesserungen in separaten "fix formatter deviations"-Commits (f84003e102, 6312e53ad0, 51542a980a, 95ce82dc1c). Ziel: Upstream-fähige, checkstyle-konforme Formatierung ohne inhaltliche Änderung.

**ADR-12: Neutralisierung für späteren Upstream-Beitrag.** Interne Projektnamen/Referenzen wurden aus Kommentaren und Doku entfernt (1ffa13fc4f, c0ecc0994f, 642a2e6c6d, 57f6a23feb), die AGENTS.md um Wärmepumpen-Leitfäden ergänzt. Strategie: erst interne Fertigung (FEMS-Gitea), Upstream-Diskussion später (Projekt-Wissen).

---

## 4. Vollständige Chronologie der Entwicklung

Autorenangaben wie in Git (darunter KI-Assistenten-Sessions als Committer: "Claude", "Vibe Nuage Agent"; die fachliche Freigabe und Nachbearbeitung erfolgte jeweils durch Martin Wagner, Projekt-Wissen). Hinweis zu den SHAs: Alle hier zitierten SHAs liegen auf `develop`. Das einmalige Aufräumen vom 03.12. (Fix-Batch 2 mit Force-Pushes) hat nur die damaligen Stack-Heads ersetzt; die Vor-Rebase-Stände sind auf origin über `backup/2026-12-03/*` gesichert (z. B. `6236bff4d6` als Vor-Rebase-Pendant der EdgeApp.bndrun-Registrierung). Seit der Attribution-Entscheidung vom 06.12. (OpenEMS-üblich) entstehen Commits ohne KI-Trailer.

### 4.1 Vorphase

- Basis: Upstream `develop` (b68bde5f93, 2026-11-07) bzw. Fork-Basis 591a1eb0a5 "FEMS Backports 2026-11-26 (#4146)".

### 4.2 Nature + Simulator (`pr/heatpump-nature`, PR #6)

| Datum | Commit | Beschreibung |
|---|---|---|
| 2026-11-09 | d3f00c5f08 | [Edge] Heat: new ManagedHeatPump nature and Simulator.HeatPump. Grundlage: Nature, Profile, Aktionen, Betriebsumgebung, Simulator-Modell. |
| 2026-12-01 | c1ec93f57e | [Edge] Simulator.HeatPump: report BLOCKED on lock and honor non-forced power requests. Der Simulator bildet Sperr- und Nicht-Erzwingen-Verhalten realistischer ab. |
| 2026-12-01 | aa55a1ade9 | [Docs] heat.api: fix readme formatting. |
| 2026-12-03 | 0e3e375e58 | [Edge] Heat: apply Eclipse formatter, use unnamed patterns. Formatierungspolitik (ADR-11). |
| 2026-12-03 | f84003e102 | [Edge] Heat: fix formatter deviations in heat.api. |
| 2026-12-03 | 6312e53ad0 | [Edge] Heat: fix formatter deviations in simulator (Branch-Head). |

### 4.3 Controller (`pr/heatpump-controller`, PR #7)

| Datum | Commit | Beschreibung |
|---|---|---|
| 2026-11-09 | b7be2d484d | [Edge] Heat pump: new Controller.HeatPump.Single and Controller.HeatPump.Cluster. Erste Version des Cluster-Konzepts (ADR-5). |
| 2026-12-01 | 34c846510f | [Edge] HeatPump.Single: use heat pump id for energy scheduler channel. |
| 2026-12-01 | 1990fde87f | [Edge] HeatPump: reset anti-cycling state when heat pump becomes unavailable. |
| 2026-12-01 | 0159f2601c | [Docs] HeatPump: document surplus competition with ESS charging. |
| 2026-12-02 | 7e4f222cd5 | [Edge] HeatPump.Single: clear channels when heat pump becomes unavailable. |
| 2026-12-02 | 230732b43d | [Edge] HeatPump.Cluster: do not allocate surplus to read-only heat pumps. Kern des Schattenbetriebs (ADR-2). |
| 2026-12-02 | ce87ae9c84 | [Edge] HeatPump.Cluster: show shadow decision of read-only heat pumps in SURPLUS mode. |
| 2026-12-02 | f1e17cc337 | [Edge] HeatPump.Single: limit estimated COP to at least 1.0, test Energy Scheduler channels. |
| 2026-12-02 | 0e1d17b653 | [Docs] HeatPump: document shadow operation and COP limit. |
| 2026-12-02 | 09b73566d4 | [Edge] HeatPump: apply Eclipse formatter, use unnamed patterns. |
| 2026-12-03 | b56f5ee249 | [Edge] HeatPump.Single: arm the start delay after unavailability, even for force. Schutzkurve greift auch nach Verfügbarkeitslücken. |
| 2026-12-03 | 51542a980a | [Edge] Heat: fix formatter deviations in controller.heatpump (Branch-Head). |

### 4.4 Brötje-Treiber (`pr/heatpump-driver`, PR #9)

| Datum | Commit | Beschreibung |
|---|---|---|
| 2026-11-27 | 4a160e5d17 | [Docs] AGENTS.md: add heat pump and heating element integration guidance. |
| 2026-11-27 | 7594c6b3db | [Docs] AGENTS.md: clarify heating element vs heat pump references. |
| 2026-11-27 | 3528a48d9d | [Edge] Heat.Broetje.Neo: port to new ManagedHeatPump nature. Treiber-Umbau auf die neue Nature. |
| 2026-11-27 | 80c5fac1b0 | [Edge] Heat.Broetje.Neo: Power action explicitly releases a previous lock. |
| 2026-11-27 | 6132b03747 | [Edge] Heat.Broetje.Neo: add NEO-RKM Modbus slave simulator for dry tests. Modbus-Test-Slave (TCP 1502, Unit-ID 1, komplette NEO-Registerkarte). |
| 2026-11-27 | d887226449 | [Edge] Heat.Broetje.Neo: extend simulator with optional NEO registers. |
| 2026-11-28 | 5ccc0e0a28 | [Edge] Heat.Broetje.Neo: add test/.gitignore per repo convention. |
| 2026-11-28 | 6fa2dd6eb5 | [Edge] Heat.Broetje.Neo: register bundle in EdgeApp.bndrun. |
| 2026-11-28 | ce8a329762 | [Edge] Heat.Broetje.Neo: add persistence priorities. |
| 2026-11-30 | ca08352598 | [Edge] Heat.Broetje.Neo: suppress temperature sentinel values <= -500. |
| 2026-12-01 | 4036f7d783 | [Edge] Heat.Broetje.Neo: reset power setpoint on own control and lock. |
| 2026-12-01 | fb81d6757e | [Edge] Heat.Broetje.Neo: report abilities in read-only and never report unapplied actions. |
| 2026-12-01 | 748903c19a | [Edge] Heat.Broetje.Neo: derive Heat status from operating state. |
| 2026-12-01 | fead0efb23 | [Edge] Heat.Broetje.Neo: add fallback and communication failure tests. |
| 2026-12-01 | 1ffa13fc4f | [Edge] Heat.Broetje.Neo: neutralize comments for upstream contribution. |
| 2026-12-01 | aa21ed095f | [Docs] AGENTS.md: update heat pump guidance. |
| 2026-12-01 | 64f3f987b1 | [Edge] Heat.Broetje.Neo: replace outdated open points with verified register facts. Erste geräteverifizierten Registerfakten. |
| 2026-12-02 | c0ecc0994f | [Edge] Heat.Broetje.Neo: remove internal references; report fallback action and EXCESS status only on applied power. |
| 2026-12-02 | 8dd8dea149 | [Edge] Heat.Broetje.Neo: availability watchdog, confirmed write interval, EXCESS only on power. Kern-ADRs 3 und 4. |
| 2026-12-02 | 642a2e6c6d | [Edge] Heat.Broetje.Neo: neutralize internal references, apply Eclipse formatter. |
| 2026-12-02 | 223ef291de | [Docs] Heat.Broetje.Neo: document verified device behavior and availability watchdog. |
| 2026-12-02 | 8c2b38d416 | [Docs] AGENTS.md: recommend availability watchdog for Modbus heat pump drivers. |
| 2026-12-03 | 95ce82dc1c | [Edge] Heat: fix formatter deviations in heat.broetje. |
| 2026-12-04 | f3493969bd | [Edge] Heat.Broetje.Neo: make simulator counters dynamic and consistent with COP. Zähler-Updates über Daemon-Thread (5 s), COP 3,5 konsistent. |
| 2026-12-04 | e8a3687a2a | [Edge] Heat.Broetje.Neo: document operating hours registers as WW/HZG per NEO-RKM manual (Branch-Head). Betriebsstundenkanäle als WW (Reg 42-43, SP 171) bzw. HZG (Reg 44-45, SP 172) dokumentiert; Javadoc, Config-Beschreibung, readme mit erhaltenem CRLF. |

### 4.5 UI (`feature/heatpump-ui`, PR #10)

| Datum | Commit | Beschreibung |
|---|---|---|
| 2026-11-28 | bd2f5248af | [UI] Add live widget for ManagedHeatPump (Heat.Broetje.Neo). |
| 2026-11-28 | 4a24931b6d | [UI] Add history module for ManagedHeatPump with three tabs. |
| 2026-11-28 | 7ddc438dc1 | [UI] HeatPump: fix i18n keys for operating mode / demand labels. |
| 2026-11-28 | 35a58748c6 | [UI] HeatPump history: fix chart scaling for historic data. |
| 2026-12-01 | 9002f2cdce | [UI] HeatPump: show device fault state correctly. |
| 2026-12-01 | 3a0315ba08 | [UI] HeatPump: hide unavailable channel values. |
| 2026-12-01 | e5453322aa | [UI] HeatPump history: gate channels by factory and show period energy. Brötje-Gating eingeführt. |
| 2026-12-01 | f54cb6c5a5 | [UI] HeatPump: remove dead widget factory entry and duplicate translations. |
| 2026-12-02 | b0f297d0ad | [UI] HeatPump: rename Kuer/FAULT_LEVEL i18n namespaces, avoid duplicate energy query, bar-mode fallback. |
| 2026-12-03 | 57f6a23feb | [UI] HeatPump: replace remaining internal terms with optional-registers terminology. |
| 2026-12-03 | 76aed5f09a | [UI] HeatPump: hide unavailable values on the flat widget, locale-aware COP. |
| 2026-12-03 | 16231ae32b | [UI] HeatPump history: always query fallback energy channel, separate thermal/electric bars. |
| 2026-12-04 | ca383735eb | [UI] HeatPump: polish live card order, labels and chart scale. |
| 2026-12-04 | 4a644d4cec | [UI] force new navigation for writable Heat.Broetje.Neo components. ADR zur Navigation. |
| 2026-12-04 | ab16eff56c | [UI] HeatPump: label operating hours as domestic hot water / heating. i18n in 9 Sprachen + Navigations-Javadoc. |
| 2026-12-04 | 236026bfb3 | [UI] HeatPump: show daily/monthly averages for temperatures and COP in month and year view. Balkenmodus-Delegation an loadTimeLineChart, separate Stacks, 3 neue Specs. |
| 2026-12-05 | c160645746 | [UI] HeatPump history: COP in month/year view as energy ratio thermal/electric (Branch-Head). ADR-9 umgesetzt: COP-Balken als Energieverhältnis, Brötje auf nativem Energiepfad (+113/−12 in 4 Dateien: chart-data.ts, chart-data.spec.ts, cop-chart.ts, cop-chart.spec.ts). |
| 2026-12-06 | 2194016a45 | [Docs] Add project documentation and user guide for heat pump integration. Beide Doku-Dateien im Repo-Root (+691 Zeilen). |
| 2026-12-06 | fd7ca66457 | [UI] Chart: optional y-axis max-headroom. `HistoryUtils.yAxes.scale.maxHeadroom` (utils.ts), `getScaleOptions` (chart.constants.ts), Temperatur-Achse dynamisch statt `suggestedMax: 80` (5 Dateien, +40/−4). |
| 2026-12-06 | 94350a7ff9 | [UI] Heat: count ManagedHeatPump energy as consumption. Phase-Accurate-Wärmekarte auf `ActiveConsumptionEnergy` (heat.ts, +9/−2). |
| 2026-12-06 | 3e786abcc2 | [UI] HeatPump: detail page in the new navigation. Detailseite, Datenraster, Historie-Seite, 3 Standalone-Charts, NavigationTree, i18n in 9 Sprachen (23 Dateien, +985/−1; siehe 2.6). |
| 2026-12-06 | aea625027e | [Docs] Update documentation after code review. Review-Korrekturen in beiden Doku-Dateien (+33/−29). Push `c160645746..aea625027e` nach `origin/feature/heatpump-ui` mit allen fünf neuen Commits; PR #10 damit 22 Commits. |
| 2026-12-06 | c56b919be0 | [Docs] Clarify deactivation behavior. Analyse Deaktivierungs-Verhalten (Review-Prio 2) in beiden Doku-Dateien (+18/−14). |
| 2026-12-07 | 57cf21181f | Merge PR #10 (Variante A): komplette gestapelte PR-Kette in `develop`, Merge-Commit ohne KI-Trailer (+26304/−6781); #6/#7/#9 zunächst mit „included via #10" geschlossen. |
| 2026-12-07 | ea47c6f6b3 | Merge PR #9 (Nachmerge): Vier-Augen-Check fand, dass die Treiber-Commits `f3493969bd` (Simulator-Zähler dynamisch) und `e8a3687a2a` (Betriebsstunden-Register als WW/HZG dokumentiert, readme + Config + Channel-Doc) nach dem Abzweigungspunkt von `feature/heatpump-ui` (Merge-Base `95ce82dc1c`) lagen und nicht über #10 in `develop` gelangt waren; PR #9 daraufhin auf Basis `develop` umgestellt und nachgemergt. Damit sind alle Ketten-Branches vollständig in `develop`. |
| 2026-12-07 | 1b8d6e21ea, 8b7bae43c9, a9a6f2cd0b | [Docs] Drei Docs-Commits auf `develop`: Merge-Nachtrag, Korrekturen nach Branch-Aufräumung, Review-Korrekturen (D1-D16, MA5-Doku, Notbremse §4.5). |
| 2026-12-07 | 061a03c65c .. 266185d823 | [Edge] Fix-Batch 3 auf `w/fix-batch3` (11 Commits, nachträglich auf Martin als Autor umgeschrieben): MA1 Min-Off nach Lücke, MA2 Write-on-Change + Keep-Alive/Slot-Modell, MA3 Opt-in-Release per FC3-Readback, MA4 fail-safe Surplus, mi9. Gates grün (heat.api 12, controller.heatpump 38, heat.broetje 89, checkstyleAll). |
| 2026-12-07 | 1788d7322 | Merge PR #11 (Fix-Batch 3) nach `develop` (Merge-Commit, kein Squash). Zuvor lokal `buildEdge` auf `266185d823` OK; Read-only-Echttest am Gerät bestanden (0 FC6, 0 FC16, 0 Reads auf 125/149/150, 0 fehlgeschlagene Requests). |
| 2026-12-07 | 451fb8e603, 03a219ed0c | [UI] HeatPump: UI-Batch mi4/mi5 (Review 07.12., aus Fix-Batch 3 ausgelagert) auf `w/ui-batch-mi4-mi5`, lokal nach `develop` gemergt (`ecb441869b`, kein PR): Chart-Kommentare/Javadocs an die tatsächliche Formly-`component-line`-Einbettung angeglichen (mi4) und Specs für die eigenständigen COP- und Temperatur-Charts ergänzt, damit die Standalone-Factory-Weiche regressionssicher getestet ist (mi5; die bewusste Duplizierung Modul/Standalone bleibt bestehen). |
| 2026-12-08 | 1675df256 .. 598e8fbc1 | [Edge]/[UI] Review-Korrekturen (11 Commits): `Lock` wird abgelehnt, bis es am Gerät verifiziert ist (nie `150 = 1`; eine Leistungsvorgabe schreibt 149 = 1 / 150 = 0, um eine stehende Sperre freizugeben); Recovery endet erst nach Bestätigung beider Registergruppen; gemeinsamer 5-s-Pending-Timeout statt 30 s für Register 125; Energy Scheduler bietet im Read-only nur Eigenregelung 0 W an; WP-Verbrauch zählt nur bei eigener Leistungsanforderung (vorheriger Zyklus) als Überschuss; neue Warnung `NOT_EVALUATED_BY_CLUSTER`; readme-Abschnitt „Before using write mode“; UI: `maxHeadroom` einmal auf das Gesamtmaximum, `suggestedMax` entfernt, Datenansicht strict-konform mit selbst-importiertem `IonicModule`. |

### 4.6 Nicht in Git befindliche Projekt-Ereignisse (als Projekt-Wissen gekennzeichnet)

Diese Ereignisse sind nicht Gegenstand der Git-Historie, aber für das Verständnis des Projekts relevant (Quelle: lokale Projekt-Wissen-Datei und uncommittete `.vibe-reports`-Notizen; Aussagen daher nicht aus Git verifizierbar):

- ECHTTEST am echten Gerät (read-only) mit Messfenstern, u. a. Sperrtest über SG-Ready am 04.12. (Registerreaktionen, keine Energie-Inkremente im Sperrfenster, saubere Wiederaufnahme) sowie Klärung des Monatsansichtsverhaltens (Balkenmodus fragt nur Energiekanäle ab).
- Vier-Augen-Verifikation der Fork-Pushes auf Byte-Ebene. Seit Batch 5 (c160645746, Verifikation am 05.12.: BESTANDEN) als Blob-SHA-Vergleich zwischen Fork-Head und lokalem Worktree (4/4 Git-Blob-SHAs identisch); ersetzt den früheren MD5-Vergleich, da byte-exakte Dateiabrufe über die GitHub-API in der Verifikationsumgebung nicht mehr möglich sind. Gates laut Bericht: lint/tsc/build RC=0, Karma 631/631 (628 + 3), Prettier clean. Bericht: `.vibe-reports/politur-batch5-verifikation-2026-12-05.md`.
- Batch-5-Auftragsdatei `.vibe-reports/politur-auftrag-batch5-cop-energieverhaeltnis-2026-12-05.md` (uncommittet).
- Doku-Dateien ins Repository übernommen: `DOKUMENTATION_PROJEKT.md` und `ANLEITUNG_NUTZER.md` wurden am 05.12. abends (Frontmatter entfernt) nach `C:\git\openems` kopiert; die ergänzte Fassung vom 06.12. wurde als Commit `2194016a45` übernommen. Die nach dem Review erneut ergänzte Fassung (Review-Korrekturen, UI-Commits, M1-Zwischenfall) wurde als Commit `aea625027e` übernommen und gemeinsam mit den drei UI-Commits am 06.12. abends nach `origin/feature/heatpump-ui` gepusht; Vier-Augen-Verifikation des Pushs bestanden (Branch-Head `aea625027e`, Commits ohne KI-Trailer, PR #10 = 22 Commits, +4369/−6, 58 Dateien).
- Vibe-Code-Review (06.12. abends, Bericht `.vibe-reports/review-broetje-2026-12-06.md`): Gesamtbewertung **Freigabe mit Auflagen**. Kernbefund M1 (Major): Der uncommittete Working Tree revertierte Batch 5 stillschweigend (chart-data.ts, chart-data.spec.ts, cop-chart.ts auf Batch-4-Stand; Ursache: serverseitig erzeugte Feature-Dateien auf Pre-Batch-5-Baseline, die per Kopie über den Working Tree gelegt wurden, Projekt-Wissen). Behebung am selben Abend: `git restore` der drei Dateien, Neu-Auftragen der echten maxHeadroom-Änderungen, Spiegelung der Batch-5-Factory-Verzweigung in der Standalone-COP-Chart, danach 5 Lint-Fehler behoben (4× Import-Reihenfolge per eslint --fix, 1× member-ordering). Gates danach grün: lint RC=0, tsc RC=0, Karma 643/643 inklusive der Batch-5-Spec. Vier-Augen-Nachlauf der drei Commits durch den zweiten Assistenten (Reflog-Kette, keine KI-Trailer). M2 (thematische Trennung) wurde durch die drei getrennten Commits umgesetzt.
- Kommunikation (05./06.12.): LinkedIn-Update-Beitrag finalisiert (Kern: lesender Modbus-Zugriff fertig und validiert, elektrische Leistungsvorgabe bewusst nicht aktiviert, thermische statt elektrischer Steuerung, SG-Ready-Empfehlungen als Ergänzung) sowie ein Screenshot des neuen UI-Designs mit dem tatsächlich gemessenen Tagesverlauf (elektrische und thermische Leistung) auf Basis eines echten FEMS-Screenshots erstellt.
- Geparktes Feature (06.12., Projekt-Wissen): Status-/Bedarfanzeige im „Leistung & Energie"-Chart (Detailseite und Historie) als getreppte Linie auf einer zweiten Y-Achse. Framework-seitig direkt unterstützt (`DisplayValue.stepped` ist im `AbstractHistoryChart` durchgeschleift, `ChartAxis.RIGHT` vorhanden; die Kanäle `OperatingState` und `Demand` sind INTEGER-Enum-Kanäle mit PersistencePriority HIGH). Blocker: Register 41 (Bedarf) liefert am BLW Neo keine Werte, der `OperatingStateMapper` mappt laufende Geräte pauschal auf SPACE_HEATING; Warmwasser wäre nie sichtbar. Voraussetzung wäre Register 38 (WW-Vorrang) als neuer Kanal plus Mapper-Erweiterung und Geräteverifikation. Von Projektseite bewusst zurückgestellt.
- Projektabschluss (07.12., Vibe Work per GitHub-API): PR-Kette per Variante A nach `develop` gemergt. PR #10 (Draft aufgehoben, Basis auf `develop` umgestellt) als Merge-Commit `57cf21181f` gemergt (+26304/−6781, Body listet die vier Schichten, kein KI-Trailer); #6/#7/#9 mit „included via PR #10" geschlossen. Sicherheitscheck vor der Branch-Löschung fand die Lücke: Die Treiber-Commits `f3493969bd` (Simulator-Zähler, 04.12.) und `e8a3687a2a` (Betriebsstunden WW/HZG, 04.12. 22:38) lagen nach dem Abzweigungspunkt der UI-Branches und fehlten in `develop` (Gegencheck am Dateiinhalt bestätigt). Behebung: PR #9 wieder geöffnet, auf Basis `develop` umgestellt und nachgemergt (`ea47c6f6b3`, Merge-Commit dokumentiert den Fund im Body). Verifikation danach: WW/HZG-Doku in `develop` vorhanden, alle vier Ketten-Branch-Heads (c56b919be0, e8a3687a2a, 51542a980a, 6312e53ad0) sowie ci-base-develop (erster Parent) vollständig in `develop`. LESSON: Gestapelte Branches können nachträglich Commits erhalten, die der abgezweigte Folgezweig nicht enthält (hier: zwei Treiber-Commits nach UI-Abzweigung); vor jedem Branch-Löschen Branch-Head gegen Ziel-Historie prüfen, nicht nur den PR-Inhalt.
- Stufe 5b (07.12. morgens, Projekt-Wissen): kurze Trockentest-Session mit Martin (Simulator + Edge headless mit der `openems.d-ui`-Konfiguration), nach UI-Zugriffsschwierigkeiten bewusst abgebrochen: Projekt bleibt Read-Only, Schreibpfad-Verifikation mit fertigem Testplan (`.vibe-reports/stufe-5b-testplan-2026-12-06.md`) im Backlog. Echtes Gerät unberührt.
- Analyse Deaktivierungs-Verhalten (06.12. abends; löst Review-Prio 2 auf): Geprüft wurde ein finaler Eigenregelungs-Sollwert in `deactivate()` der Controller (Cluster und Single). Ergebnis: nicht nötig und ohne Nutzen. `ManagedHeatPump.apply()` schreibt nur `setNextWriteValue`; der Write läuft erst in der nächsten WRITE-Phase, ein Final-Apply im synchronen `deactivate()` erreichte also genau dasselbe wie der bestehende pro-Cycle-Fallback im Treiber (`onBeforeWrite`, `TOPIC_CYCLE_BEFORE_WRITE`): ohne Controller-Aktion wird eigenständig OWN_CONTROL geschrieben (Register 125 = 0, 150 = 0), im nächsten zulässigen Slot; unveränderte Werte werden danach als Keep-Alive alle `keepAliveSeconds` (Default 8 s) erneut geschrieben (Fix-Batch 3). Keine Code-Änderung. Restrisiko bleibt das Verhalten des Geräts nach Write-Silence (Gerätemodul deaktiviert oder Edge stillgesetzt; dann ist kein finaler Write möglich, das Gerät verharrt im zuletzt geschriebenen Zustand); wird als eigener Testfall in Stufe 5b geprüft (siehe 6, Punkt 1).

---

## 5. Testing, Qualitätssicherung & Debugging

### 5.1 Unit- und Komponententests (Edge)

| Bundle | Testklassen | Umfang (zuletzt berichtet) |
|---|---|---|
| `io.openems.edge.heat.api` | `ManagedHeatPumpTest`, `RemainingHeatEnergyCalculatorTest` | 12/12 |
| `io.openems.edge.simulator` (HeatPump) | `HeatPumpModelTest`, `SimulatorHeatPumpImplTest`, `MyConfig` | 50/50 gesamt, davon HeatPump 17/17 |
| `io.openems.edge.controller.heatpump` | `single`: `AntiCyclingTest`, `ControllerHeatPumpSingleImplTest`, `EnergySchedulerTest`; `cluster`: `ControllerHeatPumpClusterImplTest`, `PowerDistributionTest`; je `MyConfig` | 38/38 (Fix-Batch 3: u. a. Min-Off nach Lücke, ACTUAL_MODE, Messwert-Absicherung) |
| `io.openems.edge.heat.broetje` | `AvailabilityWatchdogTest`, `BroetjeNeoModbusSlaveSimulatorTest`, `ConfigTest`, `HeatBroetjeNeoImplTest`, `HeatBroetjeNeoModbusProtocolTest`, `OperatingStateMapperTest`, `SetpointHandlerTest`, `MyConfig` | 89/89 (Fix-Batch 3: u. a. Slot-Modell, Vorrang Sperre/Freigabe, verlorene Writes, Readback-Opt-in) |

Quelle der Zähler: Vibe-Code-Ausführungsberichte in `.vibe-reports/` (lokal, uncommittet) sowie die Vier-Augen-Verifikation; die Testzahlen selbst sind nicht in Git gespeichert.

**BroetjeNeoModbusSlaveSimulator** (im Test-Baum des Treiber-Bundles): ein vollständiger Modbus-TCP-Slave (Port 1502, Unit-ID 1) mit der NEO-Registerkarte (FC4-Register 10-75, FC3/FC6 ab 100), COP 3,5, dynamischen Energiezählern (Daemon-Thread, 5-s-Takt, f3493969bd), statischer `createProcessImage()` für In-Memory-Tests (Testwerte 1234/56), `main()`-Einstieg mit Shutdown-Hook für manuelle Trockentests. Damit sind alle Treiberpfade ohne echtes Gerät testbar.

### 5.2 UI-Tests

- Karma-Specs: `HeatPump.spec.ts`, `flat.spec.ts`, `shared.spec.ts`, `modal.spec.ts` (Live), `chart-data.spec.ts`, `temperatures-chart.spec.ts`, `cop-chart.spec.ts` (History; die COP-Spec deckt seit c160645746 das Energieverhältnis ab), seit dem new-navigation-Feature zusätzlich `heat-pump-home.spec.ts`, `heat-pump-data-grid.spec.ts` sowie erweiterte `shared.spec.ts` (NavigationTree) und `chart.constants.spec.ts` (maxHeadroom), außerdem angepasste globale Specs (`edgeconfig.spec.ts`, `navigation.service.spec.ts`).
- Berichtet (Stand Batch 3+4): lint, tsc, build jeweils RC=0; Karma 628/628 (625 + 3 neu); Prettier clean. Berichtet (Stand Batch 5, Verifikation 05.12.): lint, tsc, build RC=0; Karma 631/631 (628 + 3); Prettier clean. Berichtet (Stand 06.12. abends, nach Review, Lint-Fixes und den drei Commits): lint (ng lint + i18n) RC=0, tsc RC=0, Karma **643/643** (inkl. Batch-5-Spec "loadBarChart uses the native energy path (super) for Heat.Broetje.Neo"; zuvor auf dem revertierten Working Tree 641/642 mit genau diesem Failed).

### 5.3 Build- und Formatgates (Edge)

Berichtet je Batch (Quelle: `.vibe-reports`, uncommittet): Gradle-Build RC=0, Checkstyle 0 Abweichungen, Eclipse-JDT-Formatter-Recheck über 178 Dateien mit 0 Abweichungen. Der Formatter-Recheck ist Teil des Arbeitsablaufs, nicht des CI.

### 5.4 Hardware- und Systemtests (Projekt-Wissen, nicht in Git)

- ECHTTEST read-only gegen ein reales BLW NEO 12 B mit NEO-RKM über Modbus TCP: Messfenster 10 Minuten mit 13 Polls/69 Channels ohne Fehler (im readme.adoc eingecheckt), erweiterter Sperrtest am 04.12. über SG-Ready (Registerreaktionen und Energie-Inkremente protokolliert; Details in der lokalen Projekt-Wissen-Datei, nicht im Repo).
- Debugging-Erkenntnisse, die zu Designentscheidungen führten: Bridge-Debounce-Verhalten (ADR-3), Temperatur-Sentinel −500/−1000 (ca08352598), Register-68-Konsistenz mit der Geräte-Web-UI, Monatsansichts-Balkenmodus fragt nur Energiekanäle ab (Grund für ADR-9).

### 5.5 Verifikations- und Releaseprozess

- Arbeitsablauf: fachliche Auftragsdateien in `.vibe-reports/` (uncommittet), Umsetzung durch KI-Code-Agenten (Vibe Code/Claude), anschließend Vier-Augen-Verifikation: Branch-Heads per GitHub-API gegen Auftragsziel prüfen, geänderte Dateien per Blob-SHA-Vergleich Fork vs. lokalen Worktree abgleichen (seit Batch 5; der frühere MD5-Vergleich wurde ersetzt, weil die GitHub-API in der Verifikationsumgebung keine byte-exakten Dateiinhalte mehr liefert), Gates (5.1 bis 5.3) prüfen, Ergebnisprotokoll.
- CI: Die GitHub-Check-Runs auf den Fork-PRs #9/#10 erschienen am 04.12. leer (total_count 0), am 03.12. waren sie vorhanden und erfolgreich; der Zustand ist vermutlich transient (Review 06.12.). Die Gates wurden deshalb vollständig lokal ausgeführt.
- Offene Punkte: Schreibpfad am realen Gerät unverifiziert (Stufe 5b und Phase-2-UI bewusst zurückgestellt, Projekt-Wissen). Die Squash-/Merge-Strategie der PR-Kette wurde am 07.12. entschieden und umgesetzt: Merge-Commit, kein Squash (Variante A), siehe 4.5 und 4.6.

---

## 6. Offene Punkte und bekannte Grenzen (Zusammenfassung)

1. Schreibpfad (Register 125/149/150): seit Fix-Batch 3 durch Unit- und Komponententests abgesichert (Slot-Modell, Vorrang der Freigabe, verlorene Writes, Readback-Opt-in), aber **nicht hardware-verifiziert**; das Projekt läuft bewusst read-only, die reale Wärmepumpe wird nur lesend betrieben (`readOnly = true` bleibt Default). Der Read-only-Betrieb ist am echten Gerät verifiziert (Echttest 07.12. auf `266185d823`: 0 FC6, 0 FC16, 0 Reads auf 125/149/150, 0 fehlgeschlagene Requests). Vor jedem Schreibbetrieb und vor einem Upstream-PR ist Stufe 5b nachzuholen (Testplan `.vibe-reports/stufe-5b-testplan-2026-12-06.md`): erst am TCP-Simulator (Ruheslots exakt alle 8 s, geänderte Werte nach 10 s, Freigabe spätestens 5 s), dann am Gerät; dabei auch das Geräteverhalten nach Write-Silence prüfen. Vor Aktivierung von `writeOwnControlOnDisable` ist die FC3-Lesbarkeit von 125/149/150 am NEO-RKM zu prüfen (ein abgelehnter Read markiert über die Bridge das ganze Gerät als defekt). Am NEO-RKM gibt es keinen einstellbaren Master-Timeout (Gerätemenü 07.12.: nur Modbus TCP ein/aus, Port 502, Unit-ID 1); `keepAliveSeconds` = 8 s orientiert sich am dokumentierten Minimum (Master-Timeout ≥ 10 s, Dok. 7734937), ob das Gerät den Timeout tatsächlich überwacht, klärt der Rückfalltest.
2. Deaktivierungs-Verhalten (Review-Prio 2, Analyse 06.12. abends abgeschlossen): Das Deaktivieren von Cluster- oder Single-Controllern ist durch den pro-Cycle-Eigenregelungs-Fallback des Treibers abgesichert; ein zusätzlicher Final-Sollwert in `deactivate()` brächte keinen Gewinn (Writes laufen erst in der nächsten WRITE-Phase). Keine Code-Änderung nötig. Offen bleibt allein das Geräteverhalten nach Write-Silence (Gerätemodul/Edge), geprüft mit Stufe 5b (Punkt 1; Details siehe 4.6).
3. Einheiten der Register 21/22, 28 und 40 am Gerät offen (als solche im Channel-Doc markiert; Review-Prio 3, Gerätefrage). Kanäle: `PRESSURE_1`/`PRESSURE_2` (Reg 21/22, Schalter `readPressures`), `VOLUME_FLOW` (Reg 28, `readFlowRate`), `EXPANSION_VALVE` (Reg 40, `readExpansionValve`); Prüfung durch Vergleich mit der NEO-RKM-Anzeige.
4. Abgeschlossen am 07.12.: PR-Kette über PR #10 nach `develop` gemergt (Variante A, Merge-Commit `57cf21181f`); dabei gefundene Lücke (Treiber-Commits `f3493969bd` und `e8a3687a2a`) über Nachmerge von PR #9 geschlossen (`ea47c6f6b3`). Docs-Commits `c56b919be0` und diese Fassung sind auf `develop`.
5. CI-Check-Runs der Fork-PRs erschienen transient leer (03.12. grün, 04.12. total_count 0); Beobachtung genügt, Gates laufen lokal.
6. Geparktes Feature: Status-/Bedarfanzeige im „Leistung & Energie"-Chart (getreppte Linie auf zweiter Achse; blockiert an Register 38, da Register 41 am BLW Neo keine Werte liefert; siehe 4.6; Review-Prio 4, fachlich korrekt geparkt).
7. Upstream-Beitrag zurückgestellt; das Projekt läuft als privates Projekt auf dem Fork (alle OpenEMS-Guidelines bleiben verbindlich), interne Übergabe (FEMS-Gitea) bei Bedarf später (Projekt-Wissen; Review-Prio 5).
8. Bedeutung und Einheit von Register 125 am Gerät sowie das Rückfallverhalten ohne Writes: nur im Labortest klärbar. Ebenso hängt die Frage, ob der Sollwert nach dem Deaktivieren der Komponente am Gerät stehen bleibt, am Labortest (siehe Punkt 2).
9. Fachfragen (offen): FORCE-Simulation am Gerät, ob Register 14 tatsächlich den Speicher abbildet, Leistungsaufnahme beim Kühlen, Speichernachrangigkeit in der Steuerung.
10. Architekturfrage (in Diskussion): ein Cluster je Verbraucherkategorie (z. B. ein eigener Wärmepumpen-Cluster) versus verbraucherübergreifende Priorisierung aller steuerbaren Verbraucher in einem Cluster.

*Ende der DOKUMENTATION_PROJEKT.md.*