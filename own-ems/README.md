# Eigenes EMS parallel zur bestehenden Haupt-Edge

Eine zweite, eigene OpenEMS-Edge verteilt PV-Überschuss auf eine Wallbox (go-e) und zwei AC•THOR 9s. Die Haupt-Edge (das bestehende EMS mit Speichersteuerung) regelt den Speicher allein weiter und wird nur gelesen.

Stand: 11.12.2026. Die Regelung ist vollständig umgesetzt und läuft gegen den Simulator: lesende Anbindung `Edge2Edge.Sum.*`, Priority-Controller, Adapter für Wallbox und AC•THOR. An echten Geräten ist nichts geprüft.

| Datei | Inhalt |
|---|---|
| [DESIGN.md](DESIGN.md) | Entwurf des Priorisierungs-Controllers |
| [sim/plant.py](sim/plant.py) | Anlagensimulator, Modbus/TCP nur auf 127.0.0.1 |
| [sim/test_plant.py](sim/test_plant.py) | Tests des Simulators und der Überschussformel |
| [config/edge-sim](config/edge-sim) | Edge-Konfiguration gegen den Simulator |

## Ergebnis in Kürze

- **Rein lesende Anbindung ist möglich:** `Controller.Api.ModbusTcp.ReadOnly` an der Haupt-Edge verwirft jeden Schreibzugriff. Auf unserer Seite lesen die neuen Komponenten `Edge2Edge.Sum.*` nur `_sum`.
- **Der my-PV-Treiber ist jetzt fremdsteuerbar:** Der neue Modus `EXTERNAL` übernimmt den Sollwert eines Controllers. Ohne Sollwert im Zyklus schreibt er 0 W.
- **Fehlende Messwerte gelten in den vorhandenen Überschuss-Modi als 0:** Das betrifft my-PV und den EVSE-Cluster. Beide laufen bei einem Ausfall der Haupt-Edge weiter. Mit `EXTERNAL` und dem Budget-Modus des Clusters stoppen sie.
- **Die go-e hat keinen dokumentierten Timeout:** Fällt die eigene Edge aus, lädt sie vermutlich weiter.

## Bestandsaufnahme

### my-PV (`io.openems.edge.heat.mypv`)

Zwei Komponenten: `Heat.MyPv` schreibt. `Heat.MyPv.AcThor9s` liest nur, obwohl sie `ManagedHeatElement` implementiert. **Wir nehmen `Heat.MyPv`.**

| Thema | Befund |
|---|---|
| Leistungssollwert | `TARGET_ACTIVE_POWER` auf Register 1000 (FC6), begrenzt auf `maxHeatPower`. Standard 3000 W, für den AC•THOR 9s auf 9000 W stellen. `readOnly` ist im Standard an |
| Schreibtakt | Jeder Zyklus, weil der Channel keinen Lesewert hat. Das hält den Geräte-Timeout zurück |
| Temperatur | 1001 Ist, 1002 Höchsttemperatur, je 0,1 °C. Weitere Fühler liest der Treiber nicht |
| Timeout | Register 1004 (10–600 s) wird weder gelesen noch gesetzt. Einmalig am Gerät einstellen: Außer den Leistungs- und Uhrzeitregistern darf laut Hersteller nichts häufiger als täglich geschrieben werden |
| Verhalten nach Timeout | In der Registerdoku (Version 241205) nicht beschrieben |

Lücken:

1. **Verbindungsverlust zur Haupt-Edge:** `statemachine/Context.java` rechnet im Modus `SURPLUS` mit `getGridActivePower().orElse(0)`. Ohne Netzwert gilt „Überschuss = eigene Leistung“, der Stab heizt mit aktueller Leistung weiter.
2. **Keine Fremdsteuerung (behoben):** `HeatMyPvImpl` ist selbst Controller und schreibt auch im Modus `OFF` jeden Zyklus 0. Dafür gibt es jetzt den Modus `EXTERNAL`. Die Weboberfläche kennt ihn noch nicht.
3. **Zwei Geräte:** Im Modus `SURPLUS` verplanen beide denselben Überschuss.
4. **Einheiten, nebensächlich:** Laut Registerdoku liefern 1061/1067/1072 Volt und 1062/1068/1073 Zehntel-Ampere. Der Treiber übernimmt sie ohne Umrechnung in Channels mit mV und mA. Die Leistung ist nicht betroffen.

**Spätere Option:** Der vorhandene Modus `FAST_HEAT` (10 h an, 1 h Pause) könnte Legionellenschutz oder Mindesttemperatur abdecken. Aktuell nicht gewünscht.

### go-e (`io.openems.edge.evse.chargepoint.goe`)

Der Treiber ist bereits in `develop` enthalten. Er schreibt Strom (299, flüchtig), Phasenmodus (332) und Force State (337) per FC16 und gleicht sie mit dem Rücklesewert ab.

**Eigener Timeout für Modbus-Sollwerte: keiner dokumentiert.** Geprüft wurden die Modbus-Doku (deutsch und englisch) vollständig und die API-Schlüsselliste teilweise (Schlüssel ab „n“ nur als Zusammenfassung).

| Fall | Verhalten |
|---|---|
| Haupt-Edge fällt aus, eigene Edge läuft | Edge stoppt die Wallbox über Force State „Aus“ (so entworfen) |
| Eigene Edge fällt aus | Vermutlich lädt die Wallbox mit dem letzten Sollwert weiter, auch aus Netz oder Speicher. **Am Gerät zu prüfen** |
| Wallbox startet neu | Register 299 fällt auf den gespeicherten Wert (Register 300) zurück. Für 337 nichts dokumentiert |

Gegen den zweiten Fall hilft keine Logik in der Edge selbst. Möglich sind ein automatischer Neustart des Dienstes und ein niedriger gespeicherter Strom in Register 300.

### Haupt-Edge nur lesend einbinden

| Variante | Nur lesend? | Bewertung |
|---|---|---|
| `Controller.Api.ModbusTcp.ReadOnly` an der Haupt-Edge + neue `Edge2Edge.Sum.*` | Ja, doppelt: Server verwirft Schreibzugriffe, Client hat keinen Schreib-Task | **Empfohlen** |
| `Edge2Edge.Websocket.GenericReadComponent` | Komponente ja, Bridge nein | **Geprüfte Alternative.** Liest `_sum` ohne neuen Code. Die Bridge kann aber `SetChannelValue` senden und Updates der Gegenseite auslösen, braucht ein Login und liefert keine Zähler- oder Speicher-Natures |
| `Edge2Edge.Meter` | Ja, fest `READ_ONLY` | Braucht freigegebene Zähler, kann `_sum` nicht lesen |
| `Edge2Edge.Ess` | Standard `READ_ONLY`, per Konfiguration umschaltbar | Ungeeignet: ist `ManagedSymmetricEss`, also ein steuerbarer Speicher, und kennt die reine Batterieleistung nicht |

- **Sperre im Server:** `ModbusRecordChannel.writeValue` kehrt bei `READ_ONLY` ohne Wirkung zurück. Es gibt keine Fehlermeldung an den Client.
- **Registerkarte:** Der Export deiner Haupt-Edge (Version 2026.12.1) stimmt mit dem Quellcode überein. Ein Test vergleicht ihn Register für Register mit dem Simulator.
- **Beschränkung auf `_sum`:** Die Adressen bleiben gleich, weil `_sum` an erster Stelle steht. Solange alles freigegeben ist, enthält die Karte auch ein Schreibregister (1162, `ctrlBalancing0/SetGridActivePower`). Der Server verwirft Zugriffe darauf.
- **Blocklängen:** Die Längenangabe je Komponente zählt die 20 Kopfregister nicht mit. Der nächste Block beginnt deshalb innerhalb des letzten Nature-Blocks. Das ist im Simulator nachgebildet.
- **Undefinierte Werte** (0xFFFF, NaN) übersetzt `AbstractEdge2Edge` richtig in „kein Wert“.
- **Schwäche:** `AbstractEdge2Edge` sucht die Register nur beim Start, teils ohne Wiederholung. Ändert sich danach die Komponentenliste der Haupt-Edge, würde es falsche Adressen lesen. `Edge2Edge.Sum.*` behebt das für sich; `Edge2Edge.Meter` und `.Ess` verhalten sich unverändert.

Relevante Register:

| Adresse | Channel | Typ |
|---|---|---|
| 302 | `EssSoc` | uint16 |
| 303 | `EssActivePower` (enthält DC-PV) | float32 |
| 315 | `GridActivePower` | float32 |
| 327 | `ProductionActivePower` | float32 |
| 339 | `ProductionDcActualPower` | float32 |
| 415 | `EssDischargePower` (reine Batterieleistung) | float32 |

### Natures und Controller zum Andocken

| Baustein | Nutzen | Lücke |
|---|---|---|
| `Evse.Controller.Single` / `.Cluster` | Zustände, Phasenumschaltung, Rampen, Verzögerungen, „Auto voll“ | Rechnet Überschuss selbst und nutzt dabei `orElse(0)` für Netz **und** Speicher. Mit `externalPowerBudget` kommt die Leistung von außen |
| `PowerDistribution` (EVSE) | Muster: erst Mindestleistung, dann Rest | Fest an EVSE-Typen, Paket nicht exportiert. Reihenfolge folgt der Bindung, nicht der Konfiguration |
| `Heat`, `ManagedHeatElement` | Temperatur und Sollwert, herstellerneutral | Keine Angabe von Mindest- und Höchstleistung |
| `PT1Filter`, `RampFilter` (`edge.common.filter`) | Dämpfung | Rampe rechnet je Aufruf, nicht je Sekunde |
| `Controller.Ess.Balancing` | – | Steuert den Speicher, für uns tabu |

Eine Nature „steuerbarer Verbraucher“ gibt es nicht.

Die Wärmepumpe (`feature/broetje-blw-neo`, `readOnly` im Standard an) ist für die Regelung nicht nötig. Ihr Verbrauch steckt im Netzwert.

### Edge, Backend, InfluxDB (späterer Schritt)

- **Edge:** `Timedata.Rrd4j` lokal und `Controller.Api.Backend`. InfluxDB auf der Edge ist unnötig.
- **Backend-Host:** besser der N100 als ein Raspberry Pi mit SD-Karte. Nötig sind:

| Dienst | Port |
|---|---|
| Backend (UI-Verbindung / intern) | 8082 / 8083 |
| Backend-Edge-App, hier verbinden sich Edges | 8081 |
| InfluxDB 2.x | 8086 |
| UI | frei wählbar |

- Vorlagen liegen unter `tools/docker/`, Images gibt es für amd64 und arm64. Die Compose-Datei des Backends enthält die Backend-Edge-App **nicht**, und deren `uri` zeigt im Standard auf `localhost`.
- **Achtung:** `Metadata.File` kennt keine Anmeldung, jeder im Netz ist Admin. Nur im Heimnetz oder per VPN nutzen und die Beispiel-API-Schlüssel ersetzen.

## Testaufbau

Die vorhandenen Simulator-Komponenten reichen nicht. `Simulator.GridMeter.Reacting` ignoriert geregelte Verbraucher, der Netzwert reagiert also nicht auf Wallbox und AC•THOR.

`plant.py` bildet die Anlage als geschlossenen Kreis nach:

| Port | Gerät |
|---|---|
| 15020 | API der Haupt-Edge mit deiner Registerkarte. Schreibzugriffe werden verworfen und gezählt |
| 15021, 15022 | AC•THOR 9s mit Puffer (Temp 1), Timeout 60 s |
| 15023 | go-e mit Auto, ein- und dreiphasig |

### Starten

Voraussetzung: Python 3.11 oder neuer, einmalig `.\gradlew.bat buildEdge`. Die Befehle beginnen im Hauptordner des Repos.

Tests des Simulators:

```powershell
python -m unittest discover -s own-ems/sim
```

Simulator starten:

```powershell
python own-ems/sim/plant.py --scenario reserved-charge --csv "$env:TEMP\own-ems.csv"
```

Konfiguration kopieren (in einem zweiten Fenster, ebenfalls im Hauptordner). Die Edge schreibt in ihren Konfigurationsordner, deshalb nie direkt mit `own-ems/config` starten:

```powershell
Copy-Item -Recurse own-ems/config/edge-sim "$env:TEMP\own-ems-config"
```

In einen leeren Arbeitsordner wechseln. **Die Edge nicht aus dem Repo-Hauptordner starten:** Sie löscht beim Start und danach alle 5 Minuten jede `*.log`-Datei in ihrem Arbeitsordner (`OutOfMemoryHeapDumpWorker`).

```powershell
Set-Location (New-Item -ItemType Directory -Force "$env:TEMP\own-ems-run")
```

Edge starten (Repo-Pfad anpassen, falls nötig):

```powershell
java "-Dfelix.cm.dir=$env:TEMP\own-ems-config" "-Dopenems.data.dir=$env:TEMP\own-ems-data" -jar C:/git/openems/build/openems-edge.jar
```

Szenarien: `sunny`, `clouds`, `ems-outage`, `ems-undefined`, `ems-frozen`, `car-full`, `buffer-warm`, `evse-below-minimum`, `reserved-charge`, `battery-taper`. Weitere Schalter zeigt `--help`. `--speed` über 10 löst mit laufender Edge den Timeout der AC•THOR aus.

### Aufbau der Konfiguration

- `Scheduler.FixedOrder` enthält alle Controller in fester Reihenfolge. Wer dort fehlt, läuft nicht.
- `ctrlSurplusPriority0` berechnet und verteilt den Überschuss. `surplusEvse0`, `surplusHeat0` und `surplusHeat1` geben ihn an die Geräte weiter.
- `meter0`, `charger0` und `ess0` lesen Netz, DC-PV und Speicher mit `Edge2Edge.Sum.*`. Dafür genügt `_sum`; mit `--components sum` zeigt der Simulator nur das, wie später die Haupt-Edge.
- `heat0`, `heat1` stehen auf `EXTERNAL`, der Ladepunkt auf `SURPLUS` und der Cluster auf `externalPowerBudget`. Ohne Priority-Controller bekommen alle 0 W.

### Annahmen im Simulator

- Die Hauslast rauscht um ±20 W (reproduzierbar). Sonst wären alle Werte konstant und sähen aus wie eine hängende Haupt-Edge.
- Nach dem Timeout schaltet der AC•THOR ab.
- Die go-e behält den letzten Sollwert.
- Die go-e meldet bei gestopptem oder vollem Auto den Zustand 4.
- Speicher 22 kWh, 10 kW Lade- und Entladeleistung, ab 95 % linear fallend, Wechselrichter 15 kW. Das sind Platzhalter, keine Werte deiner Anlage.
- Herstellername und Seriennummer aus dem Register-Export sind durch neutrale Werte ersetzt.

### Geprüft am 10.12.2026

Alles lief nur auf 127.0.0.1, kein echtes Gerät wurde angesprochen.

| Prüfung | Ergebnis |
|---|---|
| Tests des Simulators | 36 von 36 bestanden |
| Registerkarte gegen den Export deiner Haupt-Edge | Alle Adressen, Typen, Hashes und Längen gleich |
| Kopfdaten von `_sum` gegen eine echte `Controller.Api.ModbusTcp.ReadOnly` | Gleich, bis auf die Patch-Version (2026.12.1 an der Haupt-Edge, 2026.12.0 im Repo) |
| `buildEdge`, Edge mit `edge-sim` | Netz, SoC, beide Temperaturen und Wallbox liefern Werte. Die vier künftigen Controller werden wie erwartet als fehlend gemeldet |
| Schreibzugriffe auf die Haupt-Edge | 0 in allen drei Läufen |
| Ausfall der Haupt-Edge | `_sum` wird „undefiniert“, nicht 0. Nach der Rückkehr kommen die Werte wieder |

Zusätzlich liefen `heat0` und die Wallbox in einer Kopie der Konfiguration in ihren **vorhandenen** Überschuss-Modi. Das bestätigt zwei Befunde:

- **Ausfall wird ignoriert:** Während 160 s ohne Werte der Haupt-Edge liefen Wallbox (4830 W) und Heizstab (2000 W) unverändert weiter.
- **`Edge2Edge.Ess` ist beim Hybrid unbrauchbar:** Bei 8000 W PV und 500 W Haus meldete die Edge 500 W Entladung, während der Speicher mit 7500 W lud. Bei vollem Speicher und 7000 W Einspeisung blieben Heizstab und Wallbox deshalb aus.

Nicht geprüft: Die Edge lief nur mit den Szenarien „Ausfall der Haupt-Edge“ und einer Variante mit vollem Speicher. Die übrigen Szenarien sind nur durch die Simulator-Tests abgedeckt. Den Vergleich mit dem Export führt der Test nur aus, wenn `EMS_REGISTER_EXPORT` auf die Datei zeigt; sie liegt nicht im Repo.

### Geprüft am 11.12.2026: `Edge2Edge.Sum.*`

Edge mit `edge-sim`, Simulator mit `--components sum`, Ausfall von 100 bis 140 s, undefinierte Werte von 200 bis 220 s.

| Prüfung | Ergebnis |
|---|---|
| Speicher lädt 7500 W, PV 8000 W, Haus 500 W | `_sum` der eigenen Edge stimmt mit der Anlage überein, Hausverbrauch 500 W |
| Verbindung weg, undefinierte Werte | Netz, Speicher, SoC, PV und Verbrauch sind „undefiniert“, nicht 0 |
| Rückkehr nach 40 s Ausfall | Speicher nach etwa 7 s, PV nach 9 s, Netz nach 19 s |
| Schreibzugriffe auf die Haupt-Edge | 0 |

- **Die drei Komponenten kommen nacheinander zurück.** Die Modbus-Bridge verlängert die Wartezeit je Komponente mit jedem Fehlversuch um 2 s (höchstens 5 min). In dieser Zeit ist der Hausverbrauch in `_sum` unvollständig. Der Priority-Controller prüft deshalb Netz, Speicher und SoC einzeln und startet erst, wenn alle 30 s stabil sind (siehe [DESIGN.md](DESIGN.md#überwachung-der-messwerte)).
- **DC-PV hinkt einen Zyklus nach:** Das vorhandene `SumImpl` liest die DC-Erzeugung, bevor es sie neu berechnet. Die Überschussformel nutzt die PV nicht und ist nicht betroffen.

### Geprüft am 11.12.2026: `Controller.Surplus.Priority`

Edge mit `edge-sim`, Simulator mit `--components sum`, SoC 85 %, 8000 W PV, 500 W Haus. Ausfall von 120 bis 160 s, eingefrorene Werte von 300 bis 390 s.

| Prüfung | Ergebnis |
|---|---|
| Überschuss gegen die Referenz im Simulator | Beide rund 5250 W |
| Normalbetrieb mit Rauschen | Keine falsche Erkennung eingefrorener Werte |
| Verbindung weg | Zuteilung bleibt 10 s, dann Fallback |
| Rückkehr | 30 s nach dem letzten fehlenden Wert, Start bei 0 W mit 100 W/s |
| Eingefrorene Werte | Fallback nach 60 s, Neustart 30 s nach der ersten Änderung |
| Schreibzugriffe auf die Haupt-Edge | 0 |

### Geprüft am 11.12.2026: ganze Regelung, alle Szenarien

Edge mit `edge-sim`, Simulator mit `--components sum`, alle Adapter aktiv. Soweit nicht anders genannt: SoC 85 %, 8000 W PV, 500 W Haus, also rund 5250 W Überschuss.

| Szenario | Ergebnis |
|---|---|
| `reserved-charge` | Wallbox zuerst mit 4830 W (7 A), die übrigen 420 W an den AC•THOR. Der Speicher lädt mit 2250 W weiter |
| `evse-below-minimum` | 2250 W Überschuss reichen der Wallbox nicht, sie gehen an den AC•THOR. Als die PV steigt, startet die Wallbox nach 60 s |
| `car-full` | 60 s nach dem Ladeende gibt der Adapter alles über 4140 W frei, nach 5 min gilt das Auto als voll und die AC•THOR bekommen die ganzen 5250 W |
| `buffer-warm` (kein Auto) | Beide Puffer melden „warm“, alle Verbraucher bekommen 0 W |
| `ems-outage`, `ems-undefined` | 12 s nach dem letzten Wert sind Wallbox und AC•THOR aus. Neustart 30 s, nachdem alle Werte wieder da sind |
| `ems-frozen` | Abschaltung nach 60 s, Neustart 30 s nach der ersten Änderung |
| `clouds` | PV fällt schlagartig von 9000 auf 2000 W: Die Verbraucher laufen höchstens 18 s aus dem Speicher, kein Pendeln |
| `battery-taper` (SoC 98,5 %) | Die freigehaltene Ladeleistung sinkt mit der Ladekurve auf 0, die Verbraucher übernehmen bis auf 250 W |
| `sunny` (ganzer Tag, 10-fach beschleunigt) | Bis SoC 80 % nur Speicher, danach Wallbox bis 11 040 W, nach vollem Auto die AC•THOR bis 9000 W. Keine Entladung durch Verbraucher |
| `reserved-charge`, Wallbox auf `FORCE` | Wallbox lädt mit 11 040 W und zählt als Hauslast, die AC•THOR bleiben aus |

**Schreibzugriffe auf die Haupt-Edge: 0 in allen elf Läufen.** Ebenso 0 Schreibzugriffe auf verschleißende Register von go-e und AC•THOR und 0 Timeouts der AC•THOR.

- **Fehler dabei gefunden und behoben:** Die go-e nimmt den Sollwert in Milliampere an, rundet aber auf ganze Ampere ab. Bis zu 690 W blieben dadurch ungenutzt. Der Adapter rechnet jetzt mit mindestens 1 A je Stufe.
- **`car-full`:** In den 5 min bis „voll“ gehen rund 4100 W in den Speicher oder bei vollem Speicher ins Netz. Die Zeit stammt aus der vorhandenen Erkennung in `Evse.Controller.Single`.
- **Nicht im Simulator geprüft:** Wolke kurz nach dem Start der Wallbox. Dann läuft sie wegen `minRuntime` bis zu 300 s mit 6 A aus dem Speicher weiter. Einphasiges Laden und Phasenumschaltung sind nur in JUnit-Tests geprüft.

## Entscheidungen

| Frage | Entscheidung |
|---|---|
| Zugriff an der Haupt-Edge | `Controller.Api.ModbusTcp.ReadOnly`, Port 502, wird auf `_sum` beschränkt. REST (Port 8084) nur zum Prüfen |
| Anlage | Hybrid mit zwei DC-Laderegler, daher `EssDischargePower` statt `EssActivePower` |
| Speicher über 80 % | Lädt mit freigehaltenen 2000 W weiter bis 100 % |
| Wallbox-Fallback | Stopp |
| Kurze Speicherentladung | 10–30 s bei Wolken sind in Ordnung |
| Legionellenschutz, Mindesttemperatur | Aktuell nicht gewünscht |
| my-PV-App an der Haupt-Edge | Läuft bis zur Übernahme weiter |

## Noch offen

1. **Haupt-Edge:** Modbus auf `_sum` beschränken. Per REST prüfen, ob `EssDischargePower` beim Laden negativ ist.
2. **AC•THOR:** Steuerungsart „Modbus TCP“, Timeout 60 s, Fühler auf Temp 1, Verhalten nach Timeout.
3. **go-e:** Verhalten, wenn die eigene Edge während des Ladens ausfällt.
4. **Übernahme:** my-PV-App an der Haupt-Edge abschalten, **bevor** die eigene Edge schreibt. Sonst regeln zwei Systeme dieselben Geräte.

## Nächste Schritte

1. ~~`Edge2Edge.Sum.*` lesend~~ (fertig)
2. ~~Nature und Priority-Controller mit Tests~~ (fertig)
3. ~~Heat-Adapter und Modus `EXTERNAL`~~ (fertig)
4. ~~EVSE-Budget und Adapter~~ (fertig)
5. ~~Durchlauf aller Szenarien im Simulator~~ (fertig)
6. Backend und InfluxDB
