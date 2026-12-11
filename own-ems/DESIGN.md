# Entwurf: Priorisierungs-Controller für PV-Überschuss

Status: Umgesetzt, einschließlich der Adapter und der Änderungen an `Heat.MyPv` und am EVSE-Cluster. Geprüft mit JUnit-Tests und gegen den Simulator, nicht an echten Geräten. Bestandsaufnahme, Testaufbau und Ergebnisse stehen in [README.md](README.md).

Vorzeichen wie in OpenEMS: Netz + = Bezug, Speicher + = Entladung.

## Struktur

Ein neues Bundle `io.openems.edge.controller.surplus`, Vendor „OpenEMS Association e.V.“. Aufgeteilt wie EVSE Single/Cluster:

| Komponente | Aufgabe |
|---|---|
| Nature `SurplusConsumer` (exportiertes Paket `api`) | Beschreibt einen steuerbaren Verbraucher, kennt keine Gerätetypen |
| `Controller.Surplus.Priority` | Berechnet den Überschuss und verteilt ihn |
| `Controller.Surplus.Heat` | Adapter für `ManagedHeatElement` + `Heat` + `ElectricityMeter` |
| `Controller.Surplus.Evse` | Adapter für `Evse.Controller.Cluster` |

```java
public interface SurplusConsumer extends OpenemsComponent {

	/** Momentaufnahme für diesen Zyklus; null, wenn noch keine Werte vorliegen. */
	Params getParams();

	/** Setzt die erlaubte Leistung [W] für diesen Zyklus. */
	void applyPower(int power);

	/** Messwerte fehlen: sicherer Zustand. */
	void applyFallback();

	record Params(Status status, Integer activePower, int minPower, int maxPower, int step, Integer deviation) {
	}

	enum Status {
		AVAILABLE, SATISFIED, NOT_AVAILABLE, EXTERNALLY_CONTROLLED
	}
}
```

| Status | Bedeutung | Wirkung |
|---|---|---|
| `AVAILABLE` | Kann Leistung aufnehmen | Nimmt an der Verteilung teil |
| `SATISFIED` | Puffer warm, Auto voll | Wird übersprungen, bekommt 0 W |
| `NOT_AVAILABLE` | Kein Auto, Gerät nicht erreichbar, Fehler | Wird übersprungen, bekommt 0 W |
| `EXTERNALLY_CONTROLLED` | Zum Beispiel Wallbox von Hand auf Sofortladen | Zählt als Hauslast, nicht als eigener Verbraucher |

- `deviation` ist der Abstand zum Sollwert in 0,1 K. Ohne Wert gilt der Verbraucher als letzter seiner Gruppe.
- `step` ist 0 bei stufenloser Leistung. Die Wallbox meldet 230 W (einphasig) oder 690 W (dreiphasig) je Ampere.

### Änderungen an bestehenden Bundles

Je ein eigener Commit, das Standardverhalten ist unverändert:

1. **`Heat.MyPv`: Modus `EXTERNAL`.** Der Treiber übernimmt den Sollwert eines anderen Controllers. Kam im Zyklus keiner, schreibt er 0. Alle anderen Modi überschreiben einen fremden Sollwert weiterhin, auch `OFF` schreibt jeden Zyklus 0. Die Weboberfläche kennt `EXTERNAL` noch nicht; der Modus wird in der Konfiguration eingestellt.
2. **`Evse.Controller.Cluster`: optionales Leistungsbudget** (`externalPowerBudget`, Standard aus).
   - Im Budget-Modus ersetzt das Budget die eigene Überschussrechnung. Netz- und Speicherwerte liest der Cluster dann gar nicht.
   - Ohne Budget-Modus rechnet `EvsePowerDistributionManager.calculateTotalExcessPower()` weiterhin mit `getGridActivePower().orElse(0)` und `getEssDischargePower().orElse(0)`. Fehlende Werte wirken wie „kein Bezug, keine Entladung“, die Wallbox lädt weiter.
   - **Fehlt das Budget oder stammt es nicht aus dem aktuellen Zyklus, gilt Stopp.** Ein fehlender Wert zählt nie als 0.
   - Beim Fallback stoppt der Cluster sofort, ohne Ausschaltverzögerung und Rampe. Das gilt in jedem Modus, auch bei Sofortladen.
   - Das Budget gilt nur für den Modus `SURPLUS`. Ein- und Ausschaltverzögerung des Clusters entfallen, dafür sorgen Mindestlaufzeit und Hysterese im Priority-Controller.
   - Bekannte Grenze: `Evse.Controller.Single` erlaubt in einigen Zuständen auch bei Budget 0 die Mindestleistung. Nach dem Anstecken lädt das Auto deshalb bis zu 60 s mit 6 A, und ein volles Auto darf kurz anlaufen. Nur ohne Budget (Fallback) ist die Wallbox immer aus.

## Konfiguration

### `Controller.Surplus.Priority`

| Eigenschaft | Standard | Bedeutung |
|---|---|---|
| `priorities` | `[]` | JSON-Liste der Stufen, siehe unten |
| `essPriority` | `ESS_FIRST` | `ESS_FIRST` oder `CONSUMERS_FIRST` |
| `essSocThreshold` | 80 % | Ab hier zählt Ladeleistung als Überschuss |
| `essSocHysteresis` | 5 % | Zurück erst unter Schwelle minus Hysterese |
| `essReservedChargePower` | 2000 W | Freigehaltene Ladeleistung ab der Schwelle bis SoC 100 % |
| `reservePower` | 250 W | Ständiger Abstand zur Null |
| `filterTimeConstantDown` | 25 s | Mittelung bei sinkendem Überschuss |
| `filterTimeConstantUp` | 45 s | Mittelung bei steigendem Überschuss |
| `maxIncreasePerSecond` | 100 W/s | Rampe aufwärts |
| `maxDecreasePerSecond` | 500 W/s | Rampe abwärts |
| `fallbackDelay` | 10 s | So lange dürfen Messwerte fehlen |
| `recoveryDelay` | 30 s | So lange müssen alle Messwerte ununterbrochen gültig sein, bevor die Regelung wieder startet |
| `frozenValuesTimeout` | 60 s | Ändern sich die Werte so lange nicht, gilt das als Ausfall. 0 schaltet die Erkennung ab |

```json
[
  { "strategy": "FIXED_ORDER",
    "consumers": [ { "id": "surplusEvse0", "enabled": true, "minPower": 4140, "minRuntime": 300, "hysteresis": 300 } ] },
  { "strategy": "LARGEST_DEVIATION_FIRST",
    "consumers": [ { "id": "surplusHeat0" }, { "id": "surplusHeat1" } ] }
]
```

- Die Reihenfolge der Stufen ist die Priorität. Regeln: `LARGEST_DEVIATION_FIRST`, `EQUAL`, `FIXED_ORDER`.
- Standardwerte je Verbraucher: `enabled` true, `minPower` 0, `minRuntime` 0, `hysteresis` 100 W.
- `minPower` ergänzt die Mindestleistung des Geräts; es gilt der größere Wert.
- `@Modified` übernimmt Änderungen im Betrieb. Filter und Laufzeiten bleiben erhalten.
- Unbekannte oder doppelte IDs setzen `CONFIG_INVALID`, der Rest läuft weiter. Entfernte Verbraucher bekommen einmal 0 W.

### Adapter

| Komponente | Eigenschaften |
|---|---|
| `Controller.Surplus.Heat` | `heat.id`, `targetTemperature` (0 = Höchsttemperatur vom Gerät), `temperatureHysteresis` 3 K, `maxPower` 9000 W |
| `Controller.Surplus.Evse` | `cluster.id`. Fallback ist fest Stopp |

Beispieldateien liegen unter [config/edge-sim/Controller/Surplus](config/edge-sim/Controller/Surplus). Die Geräte müssen fremdgesteuert sein: `Heat.MyPv` im Modus `EXTERNAL`, der Cluster mit `externalPowerBudget`, der Ladepunkt im Modus `SURPLUS`.

**Status der Wallbox**

| Status | Wann |
|---|---|
| `SATISFIED` | Auto voll, Auto startet nicht, oder Energiegrenze der Ladung erreicht |
| `NOT_AVAILABLE` | Kein Auto, Ladepunkt nicht bereit, Modus `ZERO` |
| `EXTERNALLY_CONTROLLED` | Modus `FORCE` oder `MINIMUM`, oder `externalPowerBudget` nicht eingeschaltet |

**Tatsächliche Höchstleistung (`USABLE_POWER`)**
- Nimmt ein Verbraucher 60 s lang deutlich weniger auf als erlaubt, meldet der Adapter nur noch den Messwert plus Toleranz (200 W, bei der Wallbox ein Schritt). Der Rest wird für die anderen frei.
- Nutzt der Verbraucher diesen Abstand wieder aus, entfällt die Grenze.
- Ausnahme: Ein Verbraucher, der immer denselben **Anteil** nutzt, etwa ein einphasiges Auto an der dreiphasigen Box. Eine Grenze würde seine Leistung Schritt für Schritt drosseln. Das erkennt der Adapter nach der ersten Grenze und hebt sie auf.

## Reihenfolge im Zyklus

`Scheduler.FixedOrder`, so auch in `config/edge-sim` eingetragen:

1. `ctrlSurplusPriority0` berechnet und verteilt.
2. `surplusEvse0`, `surplusHeat0`, `surplusHeat1` geben die Leistung an die Geräte-Controller weiter.
3. `heat0`, `heat1` schreiben den Sollwert.
4. `ctrlEvseCluster0` verteilt das Budget auf die Ladepunkte.
5. `ctrlDebugLog0`, `ctrlApiWebsocket0`.

- Alles wirkt im selben Zyklus.
- Die Reihenfolge setzt den Modus `EXTERNAL` voraus. Im Modus `OFF` würde `heat0` den Sollwert danach mit 0 überschreiben.
- `Evse.Controller.Single` fehlt bewusst: `run()` ist dort leer, die Logik läuft im Cluster.
- `Scheduler.FixedOrder` führt nur genannte Controller aus. Auch `ctrlApiWebsocket0` und später `ctrlBackend0` müssen deshalb in die Liste.

## Ablauf pro Zyklus

1. **Messwerte lesen:** `GridActivePower`, `EssDischargePower` und `EssSoc` aus `Sum`, `getParams()` aller Verbraucher.
   - Gültigkeit, Rückkehr und eingefrorene Werte prüft der Baustein unter [Überwachung der Messwerte](#überwachung-der-messwerte).
   - Bei Ausfall `applyFallback()` für alle, Filter zurücksetzen. Nach der Rückkehr startet die Regelung bei 0 W.
2. **Überschuss berechnen** nach der Formel unten.
3. **Dämpfen:** PT1-Filter mit getrennten Zeiten für sinkenden und steigenden Überschuss (`PT1Filter` kennt nur eine), danach Rampe in W/s. `RampFilter` rechnet je Aufruf, die Grenze wird daher mit der Zykluszeit multipliziert.
4. **Stufen durchgehen:** Status und `enabled` prüfen. Start ab Mindestleistung + Hysterese, Stopp unter Mindestleistung und frühestens nach der Mindestlaufzeit.
5. **In der Gruppe verteilen,** auf `step` abrunden, Rest an die nächste Stufe geben.
6. **Belegte Leistung abziehen:** bei laufenden Verbrauchern das Größere aus Zuteilung und Messwert. So heizen die AC•THOR nicht mit Leistung, die die Wallbox noch zieht.
7. **`applyPower()`** für alle, Channels setzen.

Nimmt ein laufender Verbraucher dauerhaft weniger auf als zugeteilt, meldet sein Adapter nach 60 s eine kleinere Höchstleistung. Bekannte Grenze: Bei einem einphasigen Auto an der dreiphasigen Box und bei automatischer Phasenumschaltung geht das nicht. Dort bleibt der Rest für die nachfolgenden gesperrt und geht in Speicher oder Netz.

Ist die Leistung eines Verbrauchers unbekannt, zählt sie in der Formel als 0. Das verringert den Überschuss und ist die sichere Seite.

### Überwachung der Messwerte

Eigener Baustein im Priority-Controller, nicht in `Edge2Edge.Sum.*`.

**Fehlende Werte**
- `GridActivePower`, `EssDischargePower` und `EssSoc` werden **einzeln** geprüft. Ein fehlender Wert zählt nie als 0.
- Fehlt einer davon, bleibt die letzte Zuteilung höchstens `fallbackDelay` bestehen. Danach gilt Fallback.
- Der Fallback endet erst, wenn **alle drei wieder da und mindestens `recoveryDelay` (30 s) ununterbrochen gültig** sind. Jede Lücke startet die Zeit neu.
- Grund: Die Komponenten kommen nacheinander zurück, im Simulator nach 7–19 s, nach langen Ausfällen erst nach bis zu 5 min.

**Eingefrorene Werte (hängende Haupt-Edge)**
- Ändern sich `GridActivePower`, `EssDischargePower` **und** `ProductionDcActualPower` zusammen länger als `frozenValuesTimeout` (60 s) nicht, gilt das wie ein Ausfall. Der Fallback greift dann sofort, ohne zusätzliches `fallbackDelay`.
- Ändert sich einer der drei Werte, beginnt die Zeit neu. So löst eine konstante PV von 0 W in der Nacht allein nichts aus.
- Für die Rückkehr gilt ebenfalls `recoveryDelay`, gerechnet ab der ersten Änderung.
- Bis zur Erkennung laufen die Verbraucher bis zu 60 s mit der letzten Zuteilung weiter.
- Im Simulator blieben die Werte in ruhigen Szenarien konstant. Deshalb rauscht dort die Hauslast um ±20 W (`house_noise`), sonst schlüge die Erkennung fälschlich an.

**Versatz zwischen den Werten**
- Netz, PV und Speicher können aus verschiedenen Zyklen der Haupt-Edge stammen. Mit dem PT1-Filter ist das akzeptabel, eine Synchronisierung ist nicht vorgesehen.

### Formel

`eigene` = Summe der gemessenen Leistung aller Verbraucher, die der Controller steuert.

| Zustand bei `ESS_FIRST` | Überschuss |
|---|---|
| SoC unter der Schwelle | `eigene − Netz − max(0, Speicher) − Reserve` |
| SoC ab der Schwelle, unter 100 % | `eigene − Netz − Speicher − freigehalten − Reserve` |
| SoC 100 % | `eigene − Netz − Speicher − Reserve` |

`CONSUMERS_FIRST` nutzt immer die letzte Zeile. Speicherentladung verringert den Überschuss in jedem Zustand.

`Speicher` ist `EssDischargePower`, also die reine Batterieleistung. `EssActivePower` enthält beim Hybrid-Wechselrichter die DC-PV und wäre falsch.

### Freigehaltene Ladeleistung

Beispiel bei SoC 85 %: 8000 W PV, 500 W Haus. Die Verbraucher bekommen 5250 W, der Speicher lädt mit 2250 W (2000 W freigehalten + 250 W Reserve).

Der feste Abzug macht die Ladeleistung sofort frei. Die Alternative „nur Ladeleistung über 2000 W zählt“ würde den Speicher nur langsam über die Reserve wieder hochfahren.

**Der Speicher nimmt weniger an als freigehalten** (Ladekurve nahe 100 %). Da das bestehende EMS das Netz auf 0 regelt, bedeutet anhaltende Einspeisung: Der Speicher ist am Limit.

- Einspeisung über der halben Reserve für 60 s: Der Abzug sinkt auf die gemessene Ladeleistung.
- Danach bleibt eine Einspeisung in Höhe der Reserve. Der Zustand ist stabil.
- Endet die Einspeisung, steigt der Abzug mit 10 W/s wieder auf den eingestellten Wert.
- Sonderfall `reservePower` = 0: Dann fehlt das Erkennungsmerkmal. Die Einspeiseschwelle braucht ein Minimum von 50 W.

### Verteilung in der Gruppe

- **`LARGEST_DEVIATION_FIRST`:** Der kälteste Puffer bekommt bis zu seiner Höchstleistung, der Rest geht an den nächsten. Der Vorrang wechselt erst ab 1 K Unterschied, sonst pendelt er.
- **`EQUAL`:** Gleiche Anteile. Was ein Verbraucher nicht aufnehmen kann, geht an die anderen.
- **`FIXED_ORDER`:** Reihenfolge der Liste.

### Verhältnis zur Regelung des bestehenden EMS

- **Über der Schwelle** heben sich Speicher- und Netzänderungen in der Summe auf. Übrig bleibt PV minus Hauslast. Den Zeitversatz der Messwerte von wenigen Sekunden dämpft der Filter.
- **Unter der Schwelle** nimmt der Speicher jede frei werdende Leistung. Laufende Verbraucher regeln über die Reserve in einigen Minuten herunter, bis der Speicher voll lädt.
- **Kurze Entladung** von 10–30 s bei Wolken ist akzeptiert. Der Simulator misst die längste Dauer.
- **Wolken:** Fällt die PV schlagartig von 9000 auf 2000 W (nur AC•THOR, SoC 85 %), entlädt der Speicher im Test rund 30 s; mit 45 s abwärts wären es rund 52 s. Kehrt die Sonne zurück, steigt die Leistung ohne Entladung wieder an. Kein Schwingen bei 2 Zyklen Versatz (`ClosedLoopTest`).
- **Mindestlaufzeit der Wallbox** kann diese Dauer verlängern. 300 s bedeuten im ungünstigsten Fall 300 s Bezug aus Speicher oder Netz mit mindestens 4140 W. Das ist beim Einstellen abzuwägen.

## Channels

| Channel | Bedeutung |
|---|---|
| `SURPLUS_POWER_RAW` | Überschuss vor der Dämpfung |
| `SURPLUS_POWER` | Überschuss nach Filter und Rampe |
| `DISTRIBUTED_POWER` | Summe der Zuteilungen |
| `ESS_RESERVED_CHARGE_POWER` | Aktuell freigehaltene Ladeleistung; undefiniert unter der Schwelle |
| `ESS_CHARGE_COUNTS_AS_SURPLUS` | Schwelle erreicht (mit Hysterese) |
| `STATE_MACHINE` | `RUNNING`; `WAITING_FOR_DATA` (Werte fehlen kurz, Zuteilung bleibt); `FALLBACK` (auch nach dem Start, bis alle Werte stabil sind) |
| `DATA_UNAVAILABLE` | Warnung: Messwerte fehlen |
| `DATA_FROZEN` | Warnung: Messwerte ändern sich nicht mehr |
| `CONFIG_INVALID` | Warnung: Liste fehlerhaft |

Je Adapter: `ALLOWED_POWER`, `CONSUMER_STATUS`, `USABLE_POWER`. Am Cluster: `POWER_BUDGET` (undefiniert, wenn keines kam).

## Lesende Anbindung des bestehenden EMS

**Umgesetzt** in `io.openems.edge.edge2edge`, Paket `sum`, auf Basis von `AbstractEdge2Edge`:

| Komponente | Natures | Werte aus `_sum` |
|---|---|---|
| `Edge2Edge.Sum.Meter` | `ElectricityMeter`, fest Typ `GRID` | Netzleistung gesamt und L1–L3, Bezug, Einspeisung |
| `Edge2Edge.Sum.Charger` | `EssDcCharger` | DC-Erzeugung, Leistung und Energie |
| `Edge2Edge.Sum.Ess` | `SymmetricEss`, `HybridEss` | SoC, Kapazität, Netzmodus, Leistung mit und ohne DC-PV, Blindleistung, Energien |

- Bewusst **nicht** `ManagedSymmetricEss`, kein Schreib-Task und kein schreibbarer Channel. Damit ist Schreiben auch auf unserer Seite strukturell ausgeschlossen.
- Die PV wird als `EssDcCharger` abgebildet, **nicht** als Zähler vom Typ `PRODUCTION`. `SumImpl` rechnet Verbrauch = Speicher (AC) + Netz + AC-Erzeugung. `EssActivePower` enthält die DC-PV bereits; als Zähler zählte sie im Hausverbrauch doppelt.
- **Ein Lesevorgang je Komponente** (höchstens 122 Register). Er enthält Kennung und Länge des `Sum`-Blocks. Werte gelten nur, wenn beide stimmen, sonst sind sie undefiniert und `MAPPING_REMOTE_PROTOCOL_FAULT` ist gesetzt.
- **Ein gemeinsamer Lesevorgang für alle drei** wäre nur mit einer vierten Komponente möglich, weil jede Komponente ihr eigenes Modbus-Protokoll hat. Folge: Die Werte können aus zwei aufeinanderfolgenden Zyklen der Haupt-Edge stammen. Der Filter dämpft das.
- **Nach einem Lesefehler** wird zuerst die bekannte Adresse neu geprüft, sonst die Registerkarte ganz neu durchsucht.

Grenzen:

- AC-Erzeugung der Haupt-Edge wird nicht übernommen. Gäbe es sie, wäre der Hausverbrauch in unserem `_sum` zu niedrig.
- Die Phasenwerte des Speichers sind ein Drittel der Gesamtleistung. Das entspricht der Haupt-Edge, solange ihr Speicher keine eigenen Phasenwerte liefert.
- Ein anderer Aufbau von `Sum` nach einem Update der Haupt-Edge führt zum Fault, nicht zu falschen Werten. Dann muss die eigene Edge mit aktualisiert werden.
- Eine hängende Haupt-Edge, deren Modbus-API weiter antwortet, erkennen diese Komponenten nicht. Das übernimmt die [Überwachung der Messwerte](#überwachung-der-messwerte) im Priority-Controller.

## Tests

JUnit 5 nach `.github/skills/oe-junit/SKILL.md`, mit `ControllerTest`, `DummySum`, Testuhr und einem Dummy-Verbraucher.

**Formel**
- Alle Vorzeichen, Hybridfall, Speicherentladung, SoC-Hysterese 80/75
- Freigehaltene Ladeleistung: unter 80 %, 80–99 %, 100 %, Wert 0
- Speicher nimmt weniger an als freigehalten; Rückkehr ohne Pendeln

**Dämpfung**
- Filter und Rampe mit Testuhr, unabhängig von der Zykluszeit
- Messwerte 2 s verzögert: kein Aufschwingen
- Netz, PV und Speicher um 1–2 Zyklen gegeneinander versetzt, jeder Wert einmal als Nachzügler: kein Aufschwingen, kein Pendeln der Verbraucher

**Verteilung**
- Wallbox unter Mindestleistung: Leistung geht an die AC•THOR, danach startet die Wallbox
- Drei Verteilregeln, kein Pendeln bei gleicher Temperatur
- Voll und warm werden übersprungen
- Mindestlaufzeit, Ausschaltverzögerung, Reihenfolgewechsel im Betrieb

**Fehlerfälle**
- Netz, Speicher und SoC einzeln undefiniert: AC•THOR 0 W, Wallbox Stopp, sauberer Wiederanlauf
- Rückkehr nacheinander (7, 9, 19 s): Fallback bis 30 s nach dem letzten Wert; kurze Lücke startet die 30 s neu
- Eingefrorene Werte: Fallback nach 60 s; keine Auslösung, solange sich einer der drei Werte ändert; eingestellte Zeit wirkt
- Ungültige Liste, doppelte und unbekannte IDs

**Änderungen an Bestehendem**
- `Heat.MyPv`: `EXTERNAL` übernimmt den Sollwert; ohne Sollwert im Zyklus schreibt er 0
- EVSE-Cluster ohne Budget: bestehende Tests bleiben grün
- EVSE-Cluster mit Budget: fehlt oder veraltet bedeutet Stopp

Die Formel ist bereits als Referenz in [sim/plant.py](sim/plant.py) (`SurplusReference`) umgesetzt und im geschlossenen Kreis getestet. Sie steuert nichts; die JUnit-Tests können dieselben Zahlen verwenden.
