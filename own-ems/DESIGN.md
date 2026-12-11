# Entwurf: Priorisierungs-Controller für PV-Überschuss

Status: Entwurf. Nichts davon ist implementiert. Bestandsaufnahme und Testaufbau stehen in [README.md](README.md).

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

### Nötige Änderungen an bestehenden Bundles

Je ein eigener Commit, Standardverhalten bleibt unverändert:

1. **`Heat.MyPv`: Modus `EXTERNAL`.** Der Treiber übernimmt den Sollwert eines anderen Controllers. Kam im Zyklus keiner, schreibt er 0. Heute schreibt er auch in `OFF` jeden Zyklus 0 und überschreibt damit jeden fremden Sollwert.
2. **`Evse.Controller.Cluster`: optionales Leistungsbudget.**
   - Im Budget-Modus ersetzt das Budget die eigene Überschussrechnung. Netz- und Speicherwerte liest der Cluster dann gar nicht.
   - Heute rechnet `EvsePowerDistributionManager.calculateTotalExcessPower()` mit `getGridActivePower().orElse(0)` und `getEssDischargePower().orElse(0)`. Fehlende Werte wirken wie „kein Bezug, keine Entladung“, die Wallbox lädt weiter.
   - **Fehlt das Budget oder stammt es nicht aus dem aktuellen Zyklus, gilt Stopp.** Ein fehlender Wert zählt nie als 0.
   - Beim Fallback stoppt der Cluster sofort, ohne Ausschaltverzögerung und Rampe.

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
| `filterTimeConstant` | 45 s | Mittelung des Überschusses |
| `maxIncreasePerSecond` | 100 W/s | Rampe aufwärts |
| `maxDecreasePerSecond` | 500 W/s | Rampe abwärts |
| `fallbackDelay` | 10 s | So lange dürfen Messwerte fehlen |

```json
[
  { "strategy": "FIXED_ORDER",
    "consumers": [ { "id": "surplusEvse0", "enabled": true, "minPower": 4140, "minRuntime": 300, "hysteresis": 300 } ] },
  { "strategy": "LARGEST_DEVIATION_FIRST",
    "consumers": [ { "id": "surplusHeat0" }, { "id": "surplusHeat1" } ] }
]
```

- Die Reihenfolge der Stufen ist die Priorität. Regeln: `LARGEST_DEVIATION_FIRST`, `EQUAL`, `FIXED_ORDER`.
- `minPower` ergänzt die Mindestleistung des Geräts; es gilt der größere Wert.
- `@Modified` übernimmt Änderungen im Betrieb. Filter und Laufzeiten bleiben erhalten.
- Unbekannte oder doppelte IDs setzen `CONFIG_INVALID`, der Rest läuft weiter. Entfernte Verbraucher bekommen einmal 0 W.

### Adapter

| Komponente | Eigenschaften |
|---|---|
| `Controller.Surplus.Heat` | `heat.id`, `targetTemperature` (leer = Höchsttemperatur vom Gerät), `temperatureHysteresis` 3 K, `maxPower` 9000 W |
| `Controller.Surplus.Evse` | `cluster.id`. Fallback ist fest Stopp |

Beispieldateien liegen unter [config/planned](config/planned).

## Reihenfolge im Zyklus

`Scheduler.FixedOrder`, so auch in `config/edge-sim` eingetragen:

1. `ctrlSurplusPriority0` berechnet und verteilt.
2. `surplusEvse0`, `surplusHeat0`, `surplusHeat1` geben die Leistung an die Geräte-Controller weiter.
3. `heat0`, `heat1` schreiben den Sollwert.
4. `ctrlEvseCluster0` verteilt das Budget auf die Ladepunkte.
5. `ctrlDebugLog0`, `ctrlApiWebsocket0`.

- Alles wirkt im selben Zyklus.
- Die Reihenfolge setzt den Modus `EXTERNAL` voraus. Mit dem heutigen Modus `OFF` würde `heat0` den Sollwert danach mit 0 überschreiben.
- `Evse.Controller.Single` fehlt bewusst: `run()` ist dort leer, die Logik läuft im Cluster.
- `Scheduler.FixedOrder` führt nur genannte Controller aus. Auch `ctrlApiWebsocket0` und später `ctrlBackend0` müssen deshalb in die Liste.

## Ablauf pro Zyklus

1. **Messwerte lesen:** `GridActivePower`, `EssDischargePower` und `EssSoc` aus `Sum`, `getParams()` aller Verbraucher.
   - Fehlt einer der drei Werte, bleibt die letzte Zuteilung höchstens `fallbackDelay` bestehen. Danach `applyFallback()` für alle, Filter zurücksetzen.
   - Nach der Rückkehr startet die Regelung bei 0 W.
2. **Überschuss berechnen** nach der Formel unten.
3. **Dämpfen:** `PT1Filter`, danach Rampe in W/s. `RampFilter` rechnet je Aufruf, die Grenze wird daher mit der Zykluszeit multipliziert.
4. **Stufen durchgehen:** Status und `enabled` prüfen. Start ab Mindestleistung + Hysterese, Stopp unter Mindestleistung und frühestens nach der Mindestlaufzeit.
5. **In der Gruppe verteilen,** auf `step` abrunden, Rest an die nächste Stufe geben.
6. **Belegte Leistung abziehen:** bei laufenden Verbrauchern das Größere aus Zuteilung und Messwert. So heizen die AC•THOR nicht mit Leistung, die die Wallbox in ihrer Ausschaltverzögerung noch zieht.
7. **`applyPower()`** für alle, Channels setzen.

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
- **Mindestlaufzeit der Wallbox** kann diese Dauer verlängern. 300 s bedeuten im ungünstigsten Fall 300 s Bezug aus Speicher oder Netz mit mindestens 4140 W. Das ist beim Einstellen abzuwägen.

## Channels

| Channel | Bedeutung |
|---|---|
| `SURPLUS_POWER_RAW` | Überschuss vor der Dämpfung |
| `SURPLUS_POWER` | Überschuss nach Filter und Rampe |
| `DISTRIBUTED_POWER` | Summe der Zuteilungen |
| `ESS_RESERVED_CHARGE_POWER` | Aktuell freigehaltene Ladeleistung |
| `ESS_CHARGE_COUNTS_AS_SURPLUS` | Schwelle erreicht (mit Hysterese) |
| `STATE_MACHINE` | `RUNNING`, `WAITING_FOR_DATA`, `FALLBACK` |
| `DATA_UNAVAILABLE` | Warnung: Messwerte fehlen |
| `CONFIG_INVALID` | Warnung: Liste fehlerhaft |

Je Adapter: `ALLOWED_POWER`, `CONSUMER_STATUS`.

## Lesende Anbindung des bestehenden EMS

Drei kleine Komponenten in `io.openems.edge.edge2edge` auf Basis von `AbstractEdge2Edge`:

| Komponente | Natures | Register (relativ zu 302) |
|---|---|---|
| `Edge2Edge.Sum.Meter` | `ElectricityMeter`, fest Typ `GRID` | 13, 95–99 |
| `Edge2Edge.Sum.Charger` | `EssDcCharger` | 37 |
| `Edge2Edge.Sum.Ess` | `SymmetricEss`, `HybridEss` | 0, 1, 113, 118 |

- Bewusst **nicht** `ManagedSymmetricEss` und kein Schreib-Task. Damit ist Schreiben auch auf unserer Seite strukturell ausgeschlossen.
- Die PV wird als `EssDcCharger` abgebildet, **nicht** als Zähler vom Typ `PRODUCTION`. `SumImpl` rechnet Verbrauch = Speicher (AC) + Netz + AC-Erzeugung. `EssActivePower` enthält die DC-PV bereits; als Zähler zählte sie im Hausverbrauch doppelt.
- `AbstractEdge2Edge` sucht die Register nur beim Start, teils ohne Wiederholung. Die neuen Komponenten müssen nach jedem Verbindungsverlust neu suchen, weil sich Adressen mit der Komponentenliste ändern können.
- Register 101 (`SystemTimeUtc`) eignet sich als Lebenszeichen: Bleibt es stehen, gelten die Werte als fehlend.

## Tests

JUnit 5 nach `.github/skills/oe-junit/SKILL.md`, mit `ControllerTest`, `DummySum`, Testuhr und einem Dummy-Verbraucher.

**Formel**
- Alle Vorzeichen, Hybridfall, Speicherentladung, SoC-Hysterese 80/75
- Freigehaltene Ladeleistung: unter 80 %, 80–99 %, 100 %, Wert 0
- Speicher nimmt weniger an als freigehalten; Rückkehr ohne Pendeln

**Dämpfung**
- Filter und Rampe mit Testuhr, unabhängig von der Zykluszeit
- Messwerte 2 s verzögert: kein Aufschwingen

**Verteilung**
- Wallbox unter Mindestleistung: Leistung geht an die AC•THOR, danach startet die Wallbox
- Drei Verteilregeln, kein Pendeln bei gleicher Temperatur
- Voll und warm werden übersprungen
- Mindestlaufzeit, Ausschaltverzögerung, Reihenfolgewechsel im Betrieb

**Fehlerfälle**
- Netz, Speicher und SoC einzeln undefiniert: AC•THOR 0 W, Wallbox Stopp, sauberer Wiederanlauf
- Ungültige Liste, doppelte und unbekannte IDs

**Änderungen an Bestehendem**
- `Heat.MyPv`: `EXTERNAL` übernimmt den Sollwert; ohne Sollwert im Zyklus schreibt er 0
- EVSE-Cluster ohne Budget: bestehende Tests bleiben grün
- EVSE-Cluster mit Budget: fehlt oder veraltet bedeutet Stopp

Die Formel ist bereits als Referenz in [sim/plant.py](sim/plant.py) (`SurplusReference`) umgesetzt und im geschlossenen Kreis getestet. Sie steuert nichts; die JUnit-Tests können dieselben Zahlen verwenden.
