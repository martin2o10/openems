# ANLEITUNG_NUTZER.md

**Anwender- und Funktionsanleitung: Wärmepumpen-Integration für OpenEMS (ManagedHeatPump, Controller.HeatPump, Heat.Broetje.Neo)**

Diese Anleitung richtet sich an OpenEMS-Nutzer und Integratoren. Sie beschreibt, was die Umsetzung leistet und wie sie eingesetzt wird, unabhängig von einer konkreten Einzelinstallation. Alle Angaben beruhen auf Codebestand und Git-Historie des Projektstands vom 2026-12-07 (`develop` nach dem Merge der PR-Kette; einschließlich des Vibe-Code-Reviews vom 06.12.).

---

## 1. Zweck und Funktionsweise

### 1.1 Was leistet die Umsetzung?

Das Projekt ergänzt OpenEMS um ein vollständiges Wärmepumpen-Ökosystem:

1. **Geräteunabhängige Nature `ManagedHeatPump`** (`io.openems.edge.heat.api`): eine einheitliche Schnittstelle für Wärmepumpen im Edge, vergleichbar mit der EVSE-Nature für Ladepunkte. Jede Wärmepumpe, die diese Nature implementiert, kann von denselben Controllern gesteuert und in derselben UI angezeigt werden.
2. **Steuer-Controller** (`Controller.HeatPump.Single` und `Controller.HeatPump.Cluster`): Betriebsarten je Wärmepumpe (Eigenregelung, Überschuss, Erzwungen, Smart) und eine systemweite Überschuss-Verteilung über alle Wärmepumpen hinweg, unter Berücksichtigung von Netzbezug und Batteriespeicher.
3. **Gerätemodul `Heat.Broetje.Neo`** (`io.openems.edge.heat.broetje`): Anbindung von Brötje BLW NEO Wärmepumpen mit NEO-RKM-Kommunikationsmodul über Modbus TCP, als `ManagedHeatPump`.
4. **Simulator** (`Simulator.HeatPump`): eine Wärmepumpe mit Speichermodell, um die Steuerung ohne Hardware zu testen und zu entwickeln.
5. **UI**: Live-Karte für die Wärmepumpe und ein Historiemodul mit drei Diagramm-Tabs (Temperaturen, Leistung & Energie, COP).

### 1.2 Welches Problem löst sie im OpenEMS-Kontext?

Wärmepumpen sind steuerbare Verbraucher mit hohem Energiebedarf und zugleich thermischen Speichern. Vor dieser Integration gab es keine leistungsgeregelte, geräteunabhängige Wärmepumpen-Nature: Wärmepumpen ließen sich als Zähler beobachten oder über den bestehenden SG-Ready-Relais-Controller (`Controller.Io.HeatPump.SgReady`, schaltend über Relais-Kontakte) ein- und ausschalten. Mit dieser Umsetzung wird die Wärmepumpe zu einem leistungsgeregelten Teilnehmer im Energiemanagement:

- **Überschussnutzung (SURPLUS):** PV-Überschuss, der sonst eingespeist oder in die Batterie geladen würde, kann gezielt in Wärme umgesetzt werden, mit korrekter Berücksichtigung der Batterieladung (die Batterie hat Vorrang, siehe 1.4).
- **EVU-Sperre (LOCK, wird abgelehnt):** Nature und Treiber sehen die Sperr-Aktion vor; der Treiber lehnt sie aber ab, solange das Schreiben der Sperrregister am Gerät nicht verifiziert ist. Es wird nie eine Sperre geschrieben, stattdessen gilt die Eigenregelung. Eine Leistungsvorgabe schreibt die Freigabe (149 = 1 / 150 = 0) und hebt damit eine noch am Gerät stehende Sperre auf. Eine Sperre lässt sich nur am Gerät selbst (NEO-RKM/SG-Ready) setzen.
- **Erzwungener Betrieb (FORCE):** Vorgabe der maximalen Leistung, z. B. für Tests oder Abkommen mit dem Netzbetreiber.
- **Smart-Planung (SMART):** automatische Wahl zwischen Überschuss- und erzwungenem Betrieb je Periode anhand eines Speichermodells.
- **Beobachtbarkeit:** Temperaturen, Zustände, Leistungen, Energien und COP werden als Channels bereitgestellt, persistiert und in der UI aufbereitet.

### 1.3 Funktionsprinzip

Der Datenfluss folgt dem OpenEMS-IPO-Modell (Input, Process, Output) je Cycle:

1. **Input:** Das Gerätemodul (z. B. `Heat.Broetje.Neo`) liest die Wärmepumpe über Modbus und meldet Kanäle und "Abilities": den steuerbaren Leistungsbereich (min/max), Mindestlauf- und Mindestsperrzeiten.
2. **Process:** `Controller.HeatPump.Cluster` sammelt die Parameter aller Single-Controller, berechnet den System-Überschuss und entscheidet je Wärmepumpe eine Aktion (`HeatPumpAction`): `OWN_CONTROL` oder `Power(power, force)`. Die Aktion `LOCK` ist in der Nature vorbereitet, wird aber derzeit von keinem Controller erzeugt.
3. **Output:** Das Gerätemodul setzt die Aktion um. Bei Brötje: Leistungssollwert (Register 125) und Freigabe (Register 149/150) über Modbus FC6, rate-limited; eine Sperre wird nicht geschrieben.

**Verhalten im Normalbetrieb:** Im Mode `OWN_CONTROL` greift OpenEMS nicht ein, die Wärmepumpe regelt sich selbst; die Kanäle werden dennoch beobachtet. Im Mode `SURPLUS` bekommt die Wärmepumpe Leistung zugeteilt, sobald Überschuss (negativer Netzbezug abzüglich Batterieladung) vorhanden ist; mehrere Wärmepumpen werden in konfigurierbarer Priorität bedient. `FORCE` setzt Dauerleistung, `SMART` plant periodisch.

**Verhalten bei Störungen:**

- Wird die Wärmepumpe nicht (mehr) gelesen, meldet das Gerätemodul keine Abilities mehr; die Controller beenden die Steuerung, löschen ihre Anzeigekanäle und setzen interne Schutzkurven (Anti-Cycling) zurück. Sobald das Gerät wieder erreichbar ist, wird zuerst sicherheitshalber die Eigenregelung geschrieben, bevor neue Steuerbefehle folgen.
- Bei Kommunikationsausfall werden wartende Schreibwerte verworfen, nicht nachgeholt geburstet.
- Die Geräteinterne Regelung (Frostschutz, Komfort) hat jederzeit Vorrang; ein Leistungssollwert ist eine Anforderung innerhalb des vom Gerät erlaubten Bereichs.

### 1.4 Surplus-Modell im Detail

Überschuss = Σ(Leistungsfähigkeit der Wärmepumpen im Mode SURPLUS) − Netzbezug (positive Zahl = Einkauf) − Batterie-Entladung (positive Zahl = Entladung; negatives Vorzeichen = Ladung). Das Ergebnis wird auf 0 begrenzt. Das bedeutet: Batterieladen konsumiert Überschuss, bevor die Wärmepumpe ihn nutzen kann, analog zur Logik für Ladestationen (EVSE). Wärmepumpen im read-only Modus erhalten keinen Überschuss zugeteilt; ihre theoretische Entscheidung ("Schattenbetrieb") wird nur angezeigt.

---

## 2. Voraussetzungen und Kompatibilität

### 2.1 Benötigte OpenEMS-Umgebung

| Voraussetzung | Details |
|---|---|
| OpenEMS/FEMS Edge | Build, der die Bundles `io.openems.edge.heat.api`, `io.openems.edge.controller.heatpump`, `io.openems.edge.heat.broetje` enthält (im Projekt registriert in `EdgeApp.bndrun`). Der Fork martin2o10/openems enthält die Integration auf `develop` (PR-Kette #6/#7/#9/#10, am 2026-12-07 per Merge-Commit überführt; die Branches wurden danach gelöscht). |
| UI | Live-Widget und Historiemodul liegen ebenfalls auf `develop`. Die UI funktioniert auch ohne Edge-Schreibrechte (reines Monitoring). |
| Modbus-Bridge | `Bridge.Modbus.Tcp` (Standardcomponente von OpenEMS) als `modbus_id`-Referenz. |
| Gerät (für den Brötje-Treiber) | Brötje BLW NEO Wärmepumpe mit NEO-RKM-Kommunikationsmodul, Modbus TCP (Standard-Port 502, Unit-ID werkseitig 1). Andere Geräte: siehe 2.3. |

### 2.2 Geräte-Kompatibilität des Treibers

Der Treiber `Heat.Broetje.Neo` ist für Luft-Wasser-Wärmepumpen der Baureihe Brötje BLW NEO mit NEO-RKM-Modul gebaut und folgt dem Registermapping des NEO-RKM-Installationshandbuchs 7734937, Kapitel 7.1, Tabellen 4+5. Das Steuermodell ist ein kontinuierlicher elektrischer Leistungssollwert (Bedarfsprofil 3, Register 125) plus Freigabe der EVU-Sperre (Register 149/150); eine Sperre wird nicht geschrieben. Geräte mit identischem NEO-RKM-Registermapping und aktivierbarem Modbus TCP sind grundsätzlich übertragbar; die Registerbedeutungen sind im Handbuch je Firmware zu verifizieren. Für externe Referenz wird in der readme.adoc die Home-Assistant-Integration `ha-broetje-neo` genannt.

### 2.3 Übertragbarkeit auf andere Wärmepumpen

Die Nature `ManagedHeatPump` ist geräteunabhängig. Sie kennt zwei Leistungsprofile: `Continuous` (stufenlos, min/max, wie der Brötje) und `SgReady` (feste Empfehlungs- oder Zwangsleistung, für SG-Ready-Geräte). Ein neues Gerätemodul muss nur die Nature implementieren (Kanäle füllen, Abilities melden, `apply()` umsetzen); Controller und UI funktionieren dann unverändert. Für Tests steht `Simulator.HeatPump` bereit.

### 2.4 Wichtige verifizierte Geräteeigenschaften (Brötje NEO-RKM)

Diese Eigenschaften sind geräteverifiziert und in der readme.adoc des Treibers dokumentiert:

- **Modbus TCP ist ab Werk deaktiviert** und muss am NEO-RKM aktiviert werden.
- Das NEO-RKM verlangt ein **Schreibintervall von mindestens 5 Sekunden** und zyklisches Schreiben unterhalb des Master-Timeouts (Dok. 7734937); der Treiber erzwingt beides code-seitig (`writeIntervalSeconds` ≥ 5, Keep-Alive `keepAliveSeconds` = 8 s). Am Gerät gibt es keinen einstellbaren Master-Timeout (Menü: nur Modbus TCP ein/aus, Port 502, Unit-ID 1).
- Temperaturrohwerte **≤ −500** (in 0,1 °C) bedeuten "kein Sensor" und werden vom Treiber unterdrückt.
- Energieregister sind in kWh; die OpenEMS-Kanäle sind in Wh (Skalierung ×1000).
- Register 70 (elektrische Leistung) ist der Gesamtverbrauch des Geräts, nicht nur des Verdichters.
- Betriebsstunden: Register 42-43 zählen Warmwasser-Betrieb (SP 171), Register 44-45 Heizbetrieb (SP 172), Einheit Stunden.
- Die interne Regelung des Geräts (Frostschutz, Komfort) hat immer Vorrang.

---

## 3. Einrichtung und Konfiguration

### 3.1 Schritt 1: Modbus am Gerät aktivieren

Am NEO-RKM die Modbus-TCP-Kommunikation aktivieren (ab Werk deaktiviert). Der Treiber erwartet Port 502 und die Unit-ID 1 (beide konfigurierbar).

### 3.2 Schritt 2: Modbus-Bridge in OpenEMS anlegen

Eine `Bridge.Modbus.Tcp`-Komponente anlegen, z. B. mit der IP-Adresse der Wärmepumpe, Port 502. Die ID der Bridge (z. B. `modbus0`) wird im nächsten Schritt referenziert.

### 3.3 Schritt 3: Gerätemodul `Heat.Broetje.Neo` konfigurieren

| Parameter | Default | Pflicht | Hinweis |
|---|---|---|---|
| `id` | `heatPump0` | ja | Component-ID, z. B. für UI und Controller-Referenzen |
| `alias` | leer | nein | Anzeigename |
| `enabled` | true | ja | Aktivierung |
| `modbus_id` | `modbus0` | ja | ID der Modbus-Bridge aus Schritt 2 |
| `modbusUnitId` | 1 | ja | Unit-ID des NEO-RKM |
| `readOnly` | **true** | ja | true = nur Lesen (empfohlen für Inbetriebnahme); false = Steuerung aktiv, siehe Sicherheitshinweis unten |
| `minPower` | 800 W | ja | Untergrenze des steuerbaren Verdichterbereichs, gemäß Datenblatt setzen |
| `maxPower` | 3500 W | ja | Obergrenze des steuerbaren Verdichterbereichs, gemäß Datenblatt setzen |
| `minRunTimeSeconds` | 1200 s | ja | Mindestlaufzeit (Schutz vor Kurzzyklen), gemäß Herstellerempfehlung |
| `minOffTimeSeconds` | 600 s | ja | Mindestsperrzeit |
| `writeIntervalSeconds` | 10 s | ja | Mind. 5 s (NEO-RKM-Anforderung, code-seitig erzwungen); gilt für geänderte Werte von Register 125 |
| `keepAliveSeconds` | 8 s | nein | Zyklischer Keep-Alive unveränderter Werte (Herstellervorgabe); muss unter dem Master-Timeout des Geräts liegen |
| `writeOwnControlOnDisable` | **aus** | nein | Opt-in: in `readOnly = true` per Readback prüfen, ob noch ein Sollwert am Gerät steht, und ihn einmalig durch Eigenregelung ersetzen |
| 15 × `read*`-Schalter | false | nein | Optionale Registergruppen, siehe 3.6 (der Schreibschutz `readOnly` ist ein eigener, davon unabhängiger Schalter) |

**Sicherheitshinweis:** Im Auslieferungszustand ist `readOnly = true`; es findet keinerlei Schreibzugriff auf das Gerät statt. Das Abschalten von `readOnly` aktiviert den Leistungssollwert als schreibende Funktion; eine EVU-Sperre wird nicht geschrieben, eine noch am Gerät stehende Sperre wird per Leistungsvorgabe freigegeben. Der Schreibpfad sollte zuerst im Simulator (siehe 3.7) und dann am Gerät unter Beobachtung getestet werden. Die interne Regelung des Geräts hat auch bei aktivem Schreibpfad Vorrang; ein Leistungssollwert ist eine Anforderung, kein Zwang. Der Schreibpfad ist bislang nur im Simulator und durch Unit-Tests verifiziert, **nicht am echten Gerät**; die reale Anlage läuft rein lesend. Nur mit aktiviertem `writeOwnControlOnDisable` kann der Treiber im `readOnly`-Modus die Eigenregelung zurückschreiben.

### 3.4 Schritt 4: Single-Controller je Wärmepumpe

Für jede Wärmepumpe eine Komponente `Controller.HeatPump.Single` anlegen:

| Parameter | Default | Bedeutung |
|---|---|---|
| `id`, `alias`, `enabled` | Standard | Component-Kennung |
| `mode` | siehe Tabelle unten | Betriebsart dieser Wärmepumpe |
| `heatPump_id` | - | ID der `ManagedHeatPump`-Komponente aus Schritt 3 |
| `storageVolume` | 500 l | Speichervolumen für die Smart-Planung und Hysterese |
| `minStorageTemperature` | 35 °C | untere Grenze der Speicher-Hysterese |
| `maxStorageTemperature` | 55 °C | obere Grenze der Speicher-Hysterese |
| `averageHeatDemand` | 2000 W | mittlerer Wärmebedarf für die Planung |
| `estimatedCop` | 35 (= COP 3,5) | geschätzte Leistungszahl in Zehnteln; Minimum 10 (= COP 1,0) |

**Betriebsarten (`mode`):**

| Mode | Verhalten |
|---|---|
| `OWN_CONTROL` | Kein Eingriff; die Wärmepumpe regelt selbst. Monitoring und Schattenbetrieb bleiben aktiv. |
| `SURPLUS` | Leistungszuteilung aus dem Systemüberschuss, in Prioritätsreihenfolge des Clusters (3.5). |
| `FORCE` | Dauerhaft maximale Leistung (`maxPower`), sofern das Gerät Strom aufnehmen kann. |
| `SMART` | Periodenweise Wahl zwischen SURPLUS und FORCE anhand des Speichermodells (Kapazität = Volumen × ΔT × 1,163 Wh/(l·K)) und des geschätzten COP. Setzt einen aktiven Time-of-Use-Optimizer des Frameworks voraus; ohne einen solchen fällt SMART auf SURPLUS zurück. |

### 3.5 Schritt 5: Cluster-Controller

Eine Komponente `Controller.HeatPump.Cluster` anlegen. Parameter: `ctrl_ids` (Liste der Single-Controller-IDs) und `missingMeasurementCycles` (Default 3). **Die Reihenfolge der Liste ist die Priorität** für die Überschuss-Zuteilung: Bei begrenztem Überschuss werden die zuerst genannten Wärmepumpen bedient. Der Cluster liest Netzbezug und Batterieentladung über die `Sum`-Komponente des Edge; dafür muss die Anlage Zähler- und ggf. Speicher-Kanäle an die Sum korrekt liefern (maßgeblich sind die `Sum.GridActivePower`- und `Sum.EssDischargePower`-Kanäle). Fehlen die Messwerte länger als `missingMeasurementCycles` Zyklen, verteilt der Cluster vorsorglich keinen Überschuss mehr (alle SURPLUS-Wärmepumpen erhalten Eigenregelung) und warnt über den Kanal `MEASUREMENT_MISSING`. Cluster und Single-Controller müssen außerdem im Scheduler des Edge eingetragen sein (bei `Scheduler.AllAlphabetically` automatisch, sonst manuell).

### 3.6 Schritt 6: Optionale Registergruppen (Brötje)

Der Treiber pollt nur die Pflichtregister, bis Gruppen explizit aktiviert werden. Das hält Buslast und Datenmenge klein. Verfügbar sind u. a.: Drücke (21/22, Einheit am Gerät verifizieren), Quellentemperaturen (15/16), Kältekreistemperaturen (17-20), Pumpenflags (23/24), Volumenstrom (28), Frischwassertemperatur (31), verzögerte Außentemperatur (33), Mischer-Sollwerte (35/36), Expansionsventil (40), Betriebsstunden (42-45: Warmwasser und Heizen), Holding-Register (101-106), Drehzahlsollwert (126), externe Anforderungen (117/127), Sensor-Overrides (129-134), zweite Stufe (147/148). Aktiviert werden sie über die gleichnamigen `read*`-Konfigurationsschalter; die Werte erscheinen dann in der Live-Karte (Modal) und als Channels.

### 3.7 Schritt 7: Inbetriebnahme ohne Hardware (empfohlen)

1. `Simulator.HeatPump` als `ManagedHeatPump` konfigurieren (Carnot-COP, Hysterese, Mindestzeiten konfigurierbar) und in den Single-/Cluster-Controller referenzieren; Controller-Verhalten und UI testen.
2. Für den Brötje-Treiber: das Test-Bundle enthält `BroetjeNeoModbusSlaveSimulator`, einen vollständigen NEO-Modbus-Slave (Port 1502, Unit-ID 1) mit dynamischen Energiezählern, der als Java-Hauptklasse gestartet werden kann. Die `modbus_id` der Bridge auf diesen Sklave richten und den Treiber im read-only Modus prüfen.

### 3.8 Grundeinstellungen (Vorschlag)

- Erst `readOnly = true` betreiben, bis Monitoring und Kanäle plausibel sind.
- `minPower`/`maxPower` aus dem Datenblatt des Verdichters übernehmen, nicht schätzen.
- `minRunTimeSeconds` nicht unter den Herstellerwert setzen.
- SURPLUS-Priorität: Wärmepumpe mit dem größeren Speicher zuerst, wenn Überschuss knapp ist.
- SMART erst nutzen, wenn `storageVolume`, `averageHeatDemand` und `estimatedCop` realistisch gesetzt sind; andernfalls FORCE/SURPLUS manuell wählen.

---

## 4. Betrieb, Monitoring und Fehlersuche

### 4.1 Relevante Channels (Auswahl)

| Channel | Bedeutung | Einheit |
|---|---|---|
| `OperatingState` | Betriebszustand: UNDEFINED, OFF, SPACE_HEATING, DOMESTIC_HOT_WATER, COOLING, DEFROST, BLOCKED, FAULT | Enum |
| `ActivePower` | Gesamte elektrische Leistungsaufnahme | W |
| `ThermalPower` | Thermische Abgabeleistung | W |
| `CoefficientOfPerformance` | Leistungszahl des Geräts | - |
| `OutdoorTemperature`, `FlowTemperature`, `ReturnTemperature`, `DomesticHotWaterTemperature` | Temperaturfeld | °C (Kanal intern in 0,1 °C-Schritten, angezeigt wird °C) |
| `Demand` | Aktueller Wärmebedarf des Geräts (NONE, COOLING, SPACE_HEATING, DOMESTIC_HOT_WATER) | Enum |
| `OperatingMode` | Betriebsart des Geräts (OFF, AUTOMATIC, COOLING, SUMMER, CONTINUOUS, SETBACK, HOLIDAY, PARTY, SCREED_DRYING, GRID_OPERATOR_LOCK, MAIN_SWITCH_OFF) | Enum |
| `GridOperatorRelease` | EVU-Freigabe; false = Gerät gesperrt | Boolean |
| `DeviceFault` | Gerätefehler (Register 26) | Level FAULT |
| `CompressorRunning`, `CompressorSpeed`, `DefrostValveActive` | Verdichterzustand | Boolean/‰ |
| `ThermalEnergyHeating`, `ElectricEnergyHeating`, `ThermalEnergyDhws`, `ElectricEnergyDhws`, `ThermalEnergyTotal` | Energiezähler (Heizen, Warmwasser, gesamt) | Wh |
| `Action`, `ActionPower` | Aktuell angewandte Steueraktion und Leistung | Enum/W |
| `Controller.HeatPump.Cluster/SURPLUS_POWER` | Berechneter Systemüberschuss | W |
| Betriebsstunden (optional) | WW-Betrieb (Reg 42-43) und HZG-Betrieb (Reg 44-45) | h |

### 4.2 UI

- **Live-Karte:** zeigt Betriebszustand (farbcodiert), Leistungen, COP (locale-bewusst formatiert), Temperaturen und bei Brötje zusätzlich Betriebsart und Bedarf. Nicht verfügbare Werte werden ausgeblendet, statt als 0 zu erscheinen. Das Detail-Modal zeigt alle aktivierten optionalen Register.
- **Detailseite in der neuen Navigation (neues UI-Design):** jede Wärmepumpe erhält eine eigene Seite mit groß dargestelltem Betriebsstatus, einem eingebetteten Tages-Chart (elektrische und thermische Leistung) und einem Datenraster; eine zugehörige Historie-Seite stellt die drei bekannten Charts bereit. Die Seite erscheint, sobald die neue Navigation aktiv ist (bei Brötje automatisch, wenn eine schreibbare Komponente mit `readOnly = false` existiert); sie ordnet ausschließlich bereits bestehende Kanäle und Labels neu an, es kommen keine neuen Kanäle hinzu. Die Temperaturcharts skalieren ihre Achse dynamisch (höchster Messwert plus 10 % Rand). [Stand: committet am 2026-12-06 als `3e786abcc2`]
- **Historie, Tab "Temperaturen":** Tagesansicht als Linien, Monatsansicht als Tagesmittel-Balken, Jahresansicht als Monatsmittel-Balken (je Serie ein Balken, nebeneinander).
- **Historie, Tab "Leistung & Energie":** Tagesansicht als Leistungslinien (elektrisch, thermisch); Monats-/Jahresansicht als Energie-Balken mit Aufteilung in thermisch/elektrisch und Heizen/Warmwasser (Brötje), sonst Gesamtverbrauchsenergie.
- **Historie, Tab "COP":** Tagesansicht als COP-Linie; Monats-/Jahresansicht als Balken, dessen Wert das Energieverhältnis thermisch/elektrisch des jeweiligen Tages/Monats ist ; fachlich eine Tages-/Monatsarbeitszahl (elektrische Energie inkl. Standby), in der Tagesansicht durch die ganzzahligen kWh-Zähler auf etwa ±1 kWh je Zähler quantisiert). Tage ohne elektrischen Verbrauch erhalten keinen Balken. Dies gilt für Geräte mit Energiekanälen (Brötje); generische ManagedHeatPump-Geräte zeigen den Kanal-Durchschnitt als Balken.

### 4.3 Watchdog-Verhalten (wichtig für die Fehlersuche)

Der Treiber überwacht eigenständig zwei Pflichtkanäle (Verdichterlauf-Flag und elektrische Leistung). Werden sie länger als 30 Sekunden nicht gültig gelesen, gilt die Wärmepumpe als nicht verfügbar: Die Controller beenden die Steuerung, und es werden keine Schreibversuche unternommen. Grund für den eigenen Watchdog: die allgemeine Modbus-Fehlermeldung (`ModbusCommunicationFailed`) des OpenEMS-Modbus-Stacks erscheint erst nach mehreren entprellten Fehlern und ist für Steuerzwecke zu träge (in Versuchen 2 bis über 3 Minuten Latenz). Nach Wiederkehr wird zuerst die Eigenregelung an das Gerät geschrieben (Register 125 = 0, 150 = 0), erst danach folgen Controller-Aktionen.

### 4.4 Typische Stolpersteine

1. **Keine Werte, keine Verbindung:** Modbus TCP am NEO-RKM ab Werk deaktiviert. Prüfen: Gerät-Web-UI bzw. Display, Bridge-IP, Port 502, Unit-ID.
2. **Temperaturen fehlen einzeln:** Temperaturrohwerte ≤ −500 (in 0,1 °C) sind die "kein Sensor"-Kennung des Geräts und werden bewusst unterdrückt (z. B. Frischwassersensor nicht verbaut).
3. **Nur-Lesen vs. Steuerung:** Mit `readOnly = true` (Default) existiert keine schreibende Modbus-Task (außer temporär mit aktiviertem `writeOwnControlOnDisable`); die Controller zeigen Entscheidungen nur als "Schatten" an, das Gerät regelt selbst. Ohne die UI/Controller-Kanäle `Action`/`ActionPower` zu prüfen, kann das wie "keine Reaktion" aussehen.
4. **Steuerung wirkt verzögert:** Schreibvorgänge sind slot-basiert (gerätebezogen mind. 5 s Abstand); geänderte Werte gehen frühestens nach `writeIntervalSeconds` (Default 10 s) seit der letzten Bestätigung heraus, unveränderte als Keep-Alive alle 8 s. Die Freigabe hat Vorrang und geht spätestens 5 s nach Fälligkeit raus; eine Sperre wird nie geschrieben. Nach Kommunikationslücken wird zuerst die Eigenregelung geschrieben. Das ist gewolltes Verhalten, keine Störung.
5. **Gerät folgt dem Sollwert nicht:** Die interne Regelung hat Vorrang (Frostschutz, Komfort, Mindestlaufzeiten). Der Sollwert wirkt innerhalb des vom Gerät freigegebenen Bereichs; prüfe `GridOperatorRelease` und `OperatingMode` (z. B. GRID_OPERATOR_LOCK).
6. **Überschuss-Rechnung überraschend niedrig:** Batterieladen zählt als Überschuss-Verbraucher. Der Surplus-Kanal des Clusters (`SURPLUS_POWER`) zeigt den berechneten Wert; mit `Sum.GridActivePower` und `Sum.EssDischargePower` abgleichen.
7. **Kurzzyklen trotz Steuerung:** AntiCycling (60 s Startverzögerung, Mindestsperrzeit) und die als Abilities gemeldeten Mindestzeiten schützen das Gerät; nach Verfügbarkeitslücken und nach jedem Edge-Start wird die Mindestsperrzeit neu aufgezählt (bis zu `minOffTimeSeconds`, Default 600 s) und zusätzlich die Startverzögerung erneut aktiviert, auch für erzwungene Anforderungen.
8. **Energiewerte unplausibel hoch/niedrig:** Die Zählerkanäle sind kumulative Zähler in Wh; die UI zeigt Differenzen je Tag/Monat. Beim Abgleich mit der Geräteweb-UI: dort sind die Werte in kWh (Faktor 1000).

### 4.5 Diagnose-Schritte (empfohlene Reihenfolge)

1. Kanal `OperatingState` prüfen: kommen Werte, ist Modbus intakt.
2. Bridge-Kanäle (`Bridge.Modbus.Tcp`): Zähler der successful/failed requests beobachten.
3. Treiber-Kanäle `CompressorRunning`/`ActivePower`: gültig? Wenn nicht, greift der Watchdog (siehe 4.3).
4. Controller: Mode je Single-Controller und Cluster `SURPLUS_POWER` prüfen; `Action`/`ActionPower` zeigt, was tatsächlich angewandt wurde (nur bei angewandten Aktionen gefüllt).
5. Im Zweifel: zuerst den Single-Controller auf `OWN_CONTROL` stellen, einen Schreibzyklus abwarten (Kanal `Action` = OWN_CONTROL) und erst dann `readOnly = true` setzen und beobachten; ein direkter Wechsel von `readOnly = false` auf `true` ließe sonst den zuletzt geschriebenen Sollwert am Gerät stehen (siehe FAQ). Nur mit aktiviertem `writeOwnControlOnDisable` erledigt der Treiber das Zurückschreiben automatisch. Schreibpfad erst wieder aktivieren, wenn die Ursache klar ist.

### 4.6 FAQ

**F: Funktioniert das auch ohne Schreibrechte am Gerät?**
A: Ja. Im Default (`readOnly = true`) ist es ein reines Monitoring- und Energiezählmodul; die Controller bleiben konfigurierbar und zeigen ihre Entscheidung als Schatten an.

**F: Kann ich mehrere Wärmepumpen betreiben?**
A: Ja. Je Wärmepumpe ein Gerätemodul und ein Single-Controller; ein Cluster-Controller verteilt den Überschuss in der Reihenfolge von `ctrl_ids`. Read-only-Geräte werden beobachtet, erhalten aber keinen Überschuss.

**F: Kann ich andere Wärmepumpen-Marken anschließen?**
A: Für das Steuer- und UI-Ökosystem ja, über die Nature `ManagedHeatPump` (Continuous oder SgReady-Profil). Der konkrete Treiber hier (Register, Skalierungen, Schreibpfad) gilt für Brötje BLW NEO mit NEO-RKM; für andere Geräte braucht es ein eigenes Gerätemodul, das dieselbe Nature implementiert.

**F: Was passiert bei einem Edge-Neustart?**
A: Der Treiber schreibt beim ersten Schreibvorgang nach dem Start zunächst die Eigenregelung (Register 125 = 0, 150 = 0) und wartet deren Bestätigung ab, bevor Controller-Aktionen folgen. Außerdem zählt der Kurzzyklenschutz nach jedem Start die Mindestsperrzeit einmal neu ab (bis zu `minOffTimeSeconds`, Default 600 s), wenn der Verdichter steht.

**F: Was passiert, wenn ich einen Controller deaktiviere?**
A: Die Wärmepumpe fällt automatisch in die eigene Regelung zurück. Der Treiber schreibt eigenständig die Eigenregelung (Register 125 = 0, 150 = 0), sobald in einem Zyklus kein Controller mehr handelt; das geschieht im nächsten zulässigen Schreib-Slot (Slots gerätebezogen mindestens 5 s auseinander; unveränderte Werte werden als Keep-Alive alle 8 s wiederholt). Es ist kein manueller Eingriff nötig.

**F: Was passiert, wenn ich das Gerätemodul `Heat.Broetje.Neo` deaktiviere oder den Edge stillsetze?**
A: Es wird kein abschließender Eigenregelungs-Sollwert mehr geschrieben (dokumentierte Grenze: die Deaktivierung läuft synchron, ein Schreibvorgang wäre nicht mehr möglich); das Gerät bleibt im zuletzt geschriebenen Zustand, bis die interne Regelung oder ein manueller Eingriff greift. Wie das NEO-RKM sich nach dem Ausbleiben von Schreibvorgängen verhält, wird am Gerät noch verifiziert (offener Punkt; auch Bedeutung und Einheit von Register 125 sind nur im Labortest klärbar). Vor geplanten Stillsetzen also ggf. vorher auf OWN_CONTROL schalten; alternativ `writeOwnControlOnDisable` aktivieren, damit der Treiber beim Wechsel auf `readOnly` selbst prüft und aufräumt (Opt-in; vor der Aktivierung am Gerät klären, ob FC3 auf 125/149/150 lesbar ist).

**F: Verändert der Treiber Einstellungen am Gerät?**
A: Im read-only Modus niemals. Mit aktivem Schreibpfad nur die zwei dokumentierten Funktionen: Leistungssollwert (Register 125) und Freigabe (Register 149/150); eine Sperre (150 = 1) wird nie geschrieben. Alle sonstigen Register werden nur gelesen.

---

*Ende der ANLEITUNG_NUTZER.md.*