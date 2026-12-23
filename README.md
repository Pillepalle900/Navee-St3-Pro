# Navee ST3 Pro — Firmware-Analyse & Dokumentation

Technische Dokumentation der **Controller-Firmware** (`T2324`, ARM Cortex-M0/M0+) und der **Dashboard-Firmware** (`T2202`, Realtek RTL8762C / ARM Cortex-M4F) des Navee ST3 Pro.

> **Hinweis zu den Dateien im Repository:**  
> In `firmware/` liegen ausschließlich die **originalen Stock-Firmwares** zur Nachvollziehbarkeit:
> - `firmware/controller_stock_V0020.bin` — Stock-Controller (`T2324`, `00201010`, `WZKPA68320 V0020`)
> - `firmware/dashboard_stock_00030001.bin` — Stock-Dashboard (`T2202`, `00030001`)

> **Haftungsausschluss:**  
> Alle Angaben und Dateien werden **ohne Gewähr** bereitgestellt. Es wird **keine Haftung oder Verantwortung für Schäden** (z. B. Defekte, Brick, Datenverlust oder rechtliche Folgen) übernommen. Nutzung auf eigenes Risiko.

---

## Inhaltsverzeichnis

1. [Teil 1 — Controller-Firmware (`T2324`: `V0020` vs. `V0012`)](#teil-1--controller-firmware-t2324-v0020-vs-v0012)
2. [Teil 2 — Dashboard-Firmware (`T2202`: `00030001`)](#teil-2--dashboard-firmware-t2202-00030001)
3. [Teil 3 — Sinnvolle Anpassungsmöglichkeiten](#teil-3--sinnvolle-anpassungsmöglichkeiten)
4. [Teil 4 — Firmware entpacken, umbauen & flashen](#teil-4--firmware-entpacken-umbauen--flashen)

---

## Teil 1 — Controller-Firmware (`T2324`: `V0020` vs. `V0012`)

> **Wichtigste Erkenntnis:**  
> Beide untersuchten Controller-Abbilder sind **vollständig unverschlüsselte ARM-Cortex-M0/M0+ (Thumb) Firmwares** für das Modell **`T2324`** (`SZMC-ES-ZM-02831`).  
> Die Vergleichsversion **`V0012`** zeigt **keinerlei Spuren eines manuellen Hex-Patches** (keine NOP-Sleds, keine ausgehebelten Regionsprüfungen, identische Speed-Tabellen, gültige `armcc`-Scatterload-Kompression und gültige CRC16-XMODEM-Checksummen). Es handelt sich um eine **eigenständig kompilierte Firmware-Variante**:
> - **Basisversion (Stock):** Header **`00201010`**, interne Kennung **`WZKPA68320 V0020`** (`26.5.19`)
> - **Vergleichsversion:** Header **`00121010`**, interne Kennung **`WZKPA68512 V0012`** (`26.5.20`)
>
> In **`V0012`** sind sowohl die **14-Länder-Speed-Tabelle**, die **DE/NL-Geschwindigkeitsbegrenzung** als auch das **40-km/h-Hard-Cap (`0x0362 = 866`)** vollständig vorhanden und aktiv. Zudem ist der maximale Strom-Multiplikator in Modus 4/5 in **`V0012` niedriger** als in **`V0020`** (`1,8×` vs. `2,5×`), und es fehlt der komplette **RGB-Ambient-LED-Streifen-Treiber**.

### 1.1 Metadaten & Container-Format

| Eigenschaft | Stock `V0020` | Vergleichsversion `V0012` |
| :--- | :--- | :--- |
| Dateigröße | **53.376 B** (`0xD080`) | **47.232 B** (`0xB880`) |
| Differenz | — | **−6.144 B** (`−0x1800`) |
| SHA-256 | `f72cc26fea4ba218c11058d8c0554f85758eae02bd2984c4736b6df322988293` | `ae1bd3af8b26ad042410935d28dd64e79c2c0bd369120eb7615606166cad48e5` |
| MD5 | `0a915d75bd053249d50f753b7c704db6` | `7b0fd0abc9a0989c38e3552f50751e55` |
| CRC32 (gesamt) | `0x09BE3032` | `0x15C0F06C` |
| Modell / Magic (`0x00..0x05`) | `T2324\0` | `T2324\0` |
| Typ-Byte (`0x06`) | `0x02` | `0x02` |
| Header-Version (`0x07..0x0E`) | `00201010` | `00121010` |
| Sub-Header-Version (`0x80..0x83`) | `00 00 02 00` (`2.0`) | `00 00 01 02` (`1.2`) |
| HW-Teilenummer (`0x90..0x9F`) | `SZMC-ES-ZM-02831` | `SZMC-ES-ZM-02831` |
| Interne Board-ID (`CMD 0xAE`) | **`WZKPA68320 V0020`** | **`WZKPA68512 V0012`** |
| Interne Version (`CMD 0x21`) | `"0020"` / `26.5.19` (`1A 05 13`) | `"0012"` / `26.5.20` (`1A 05 14`) |
| Gepaddete Payload (`0x10..0x12` BE24) | `0x00CF80` (53.120 B) | `0x00B780` (46.976 B) |
| Ungepaddete Payload (`0x84..0x87` BE32) | `0x0000CD34` (52.532 B) | `0x0000B65C` (46.684 B) |
| **CRC16-XMODEM** über `file[0x80:]` (`0x13..0x14`) | `0x48F0` (OK) | `0xF57E` (OK) |
| **CRC16-XMODEM** über `file[0x100 : 0x100+len]` (`0xB0..0xB1`) | `0x4805` (OK) | `0x0482` (OK) |

#### Container-Aufbau (256-Byte Header ab Dateioffset `0x000`)

| Dateioffset | Größe | Typ | Bedeutung |
| :--- | :---: | :--- | :--- |
| `0x000..0x005` | 6 B | ASCII | Modellcode (`T2324\0`) |
| `0x006` | 1 B | u8 | Firmware-Komponenten-ID (`0x02` = Controller) |
| `0x007..0x00E` | 8 B | ASCII | Versionsstring (`00201010` / `00121010`) |
| `0x00F` | 1 B | u8 | `0x00` |
| `0x010..0x012` | 3 B | BE24 | Länge der gepaddeten Payload (`Dateigröße − 0x100`) |
| `0x013..0x014` | 2 B | BE16 | **CRC16-XMODEM** (init `0x0000`, poly `0x1021`, no reflect) über `file[0x80:]` |
| `0x015..0x07F` | 107 B | Padding | `0xFF` |
| `0x080..0x083` | 4 B | Bytes | Struktur-/Versionskennung (`00 00 02 00` vs. `00 00 01 02`) |
| `0x084..0x087` | 4 B | BE32 | Exakte Payload-Länge ohne abschließendes `0xFF`-Padding |
| `0x088..0x08F` | 8 B | Padding | `0xFF` |
| `0x090..0x09F` | 16 B | ASCII | Hardware-/Platinenkennung (`SZMC-ES-ZM-02831`) |
| `0x0A0..0x0AF` | 16 B | Padding | `0xFF` |
| `0x0B0..0x0B1` | 2 B | BE16 | **CRC16-XMODEM** über `file[0x100 : 0x100 + unpadded_len]` |
| `0x0B2..0x0FF` | 78 B | Padding | `0xFF` |
| `0x100..Ende` | variabel | Binär | ARM-Cortex-M0/M0+ Abbild (Vector Table bei `0x100` = Adresse `0x00000000`) |

> Alle Code-/Daten-Adressen in Teil 1 beziehen sich auf das **Payload-Offset ab `file+0x100`** (Dateioffset = `Adresse + 0x100`).

### 1.2 MCU-Architektur, Speicherlayout & Flash-Pages

- **CPU:** ARM Cortex-M0 / M0+ (Thumb-1 + 32-bit-`BL`, `armcc`/Keil-Toolchain mit `__decompress1`-Scatterload)
- **Systemtakt:** **72 MHz** (`0x044AA200` in `V0012: 0x4C56`, SysTick Reload `0x0001193F` = `71.999` → 1 ms)
- **Peripherie-Basisadressen:** `GPIO` (`0x48000400/0800/0C00`), `RCC` (`0x40021000`), `FLASH` (`0x40022000`), `DMA1` (`0x40020000`), `ADC` (`0x40012400`), `TIM1` (`0x40012C00/12C40`), `TIM3/4/5/6/15/16/17` (`0x40000400..0C00/1000`, `0x40014000..4C00`), `USART` (`0x40004400/4800/4C00`, `0x40013800`), `0x40023C00` (Timer/Peripherie)
- **64-bit-Tick-Zähler:** `0x200001F8` (im ADC-IRQ12 @ `0x0CA4` erhöht; 16-kHz-FOC/ADC-Schleife → 1 Tick = 62,5 µs)

#### RAM-/Flash-Nutzung

| Bereich | Stock `V0020` | Vergleichsversion `V0012` |
| :--- | :--- | :--- |
| Initial Stack Pointer (`+0x00`) | `0x20003EA8` (16.040 B) | `0x20001C40` (7.232 B) |
| `.data` (komprimiert → @ `0x20000000`) | `0xC974..0xCD34` → **2.456 B** (`0x0998`) | `0xB2C4..0xB659` → **2.248 B** (`0x08C8`) |
| `.bss` (zero-init) | `0x20000998`, **13.584 B** (`0x3510`) | `0x200008C8`, **4.984 B** (`0x1378`) |
| Scatterload-Tabelle | `0xC954..0xC974` | `0xB2A4..0xB2C4` |
| Erkannte Funktionen (Diff) | 180 (**95** identisch, **41** geändert, **40** nur Stock) | 153 (**95** identisch, **41** geändert, **13** nur `V0012`) |
| Anomale `NOP`s (`0xBF00`/`0x46C0`) | 1 (Alignment `0x535E`) | 1 (Alignment `0x4CBE`) |

#### Interrupt-Vektor-Tabelle

| Vektor | `V0020` | `V0012` | Funktion |
| :--- | :---: | :---: | :--- |
| Reset (`+0x04`) | `0x00D5` | `0x00D5` | `__main` (`0xB564` / `0xA368`) |
| NMI (`+0x08`) | `0x4DA5` | `0x470D` | NMI-Handler |
| HardFault (`+0x0C`) | `0x00DB` | `0x00DB` | Endlosschleife |
| SysTick (`+0x3C`) | `0x4F45` | `0x48AD` | 1-ms-Loop (Stock ruft zusätzlich `0xB7CC` = RGB-LED-Animation) |
| IRQ9 (`+0x64`) | `0x10F5` | `0x1059` | ADC/DMA-Interrupt |
| IRQ12 (`+0x70`) | `0x0A9D` | `0x0A9D` | Haupt-ADC/FOC-IRQ |
| IRQ13 (`+0x74`) | `0x0A25` | `0x0A25` | TIM1-Interrupt (Motor-PWM) |
| IRQ29 (`+0xB4`) | `0x540D` | `0x4D6D` | UART-RX/TX-IRQ (`0x40004800`, Dashboard/BLE) |
| IRQ30 (`+0xB8`) | `0x561D` | `0x4F75` | UART-RX/TX-IRQ (`0x40004C00`) |

#### Persistente Flash-Pages

| Flash-Adresse | Inhalt | Gültigkeitsprüfung / Defaults |
| :--- | :--- | :--- |
| `0x08003000` | Bootloader-/App-Referenz | OTA/Auth-Handler (`V0012: 0x8098`, `V0020: 0x893C`) |
| `0x08010800` | OTA-Staging-Bereich | OTA/Auth-Handler (`V0012: 0x80BA`, `V0020: 0x895E`) |
| `0x0801F400` | Motor-Kalibrierung (`+0x00` Strom, `+0x04` Spannung) | Strom: `217..617` (Default **`417`**) · Spannung: `1573..1973` (Default **`1773`**) |
| `0x0801F600` | ADC-Nullpunkt-Offsets (3× Phase, 1× Bus) | Phase: `1949..2147` · Bus: `1849..2247` |
| `0x0801F800` | Konfig, Modell-SN, Geräte-SN (= Region), Locks & AES-Key | 1 Byte pro 32-bit-Word (s. unten) |
| `0x0801FC00` | Boot-/OTA-Flag | Page-Erase durch `0x997C` / `0x908C` |

##### Layout `0x0801F800`

| Offset | Slots | RAM-Ziel (`V0012` / `V0020`) | Bedeutung | Default |
| :--- | :---: | :--- | :--- | :--- |
| `+0x00..+0x1B` | 7 | `0x200008D4` / `0x200029F0` (`+0..+6`) | 7 Konfig-/Versionsbytes | `V0012`: `[1,0,1,'0',23,5,25]` · `V0020`: `[1,0,1,'0',24,6,4]` |
| `+0x1C..+0x63` | 18 | `BSS+7..+24` | Modell-/HW-SN | `TK00323H0000001S73` |
| `+0x64..+0xA7` | 17/20 | `BSS+25..+44` | **Geräte-SN (Bytes `[8..9]` = Region)** | `00000000000000000` (setzt `UNACTIVATED`) |
| `+0xB4` | 1 | `0x20000263` / `0x20000267` | `LOCK_SN` (sperrt `CMD 0x16` bei `1`) | `0` (`0xFF`) |
| `+0xB8..+0xF7` | 16 | `BSS+45..+60` | 16-Byte AES-Key | `A0 A1 … AF` (setzt `DEFAULT_KEY`) |
| `+0xF8` | 1 | `0x20000265` / `0x20000269` | `LOCK_CFG` (sperrt `CMD 0x1C` bei `1`) | `0` (`0xFF`) |

> Gespeichert wird nur bei ausgeschaltetem Motor-PWM (`TIM1->BDTR` Bit 15 `MOE == 0` an `0x40012C40+0x14`).

### 1.3 Unterschiede `V0020` vs. `V0012`

| Bereich | Stock `V0020` | Vergleichsversion `V0012` |
| :--- | :--- | :--- |
| Header-Version / Board-ID | `00201010` · `WZKPA68320 V0020` · `26.5.19` | `00121010` · `WZKPA68512 V0012` · `26.5.20` |
| Default-Konfigbytes `0x0801F800[0..6]` | `[1, 0, 1, 0x30, 24, 6, 4]` | `[1, 0, 1, 0x30, 23, 5, 25]` |
| Speed-Tabelle (14 Regionen) | Identisch | Identisch |
| Hard-Cap (Modus 4 & absolut) | `0x0362` = **866** (~40,0 km/h) | `0x0362` = **866** (~40,0 km/h) |
| Regionale Speed-Deckelung auf `S_SPEED` | **`DE` + `AT` + `NL`** | nur **`DE` + `NL`** |
| Fahrmodus `5` (Custom/App) | Explizit unterstützt | Fehlt im Switch (Fallback `10 km/h` / `r7×1,0`) |
| Power-State (`Byte[3]` High-Nibble) | `1..5` | `1..4` |
| Peak-Strom `0x2000020E` (Modus 4/5) | **`r7 × 2,5`** (bei `417`: **1.042**) | **`r7 × 1,8`** (bei `417`: **750**) |
| Sekundär-Peak `0x20000214` | `r7 × 1,9` (792) | `r7 × 1,8` (750) |
| S-Modus / Regen `0x20000216` | `r7 × 1,8` (750) | `r6 × 15` (615) |
| Oberer Schutz-/Burst-Wert | `r6 × 35` (1.435) | `r6 × 30` (1.230) |
| 10-Min-Leistungslimiter (DE-Typ) | **`DE` UND `NL`** | nur **`DE`** |
| Akku-SOC-Derating (`< 20 %`) | **3-stufig** (`<5`, `5–9`, `10–19`, `≥20 %`) | **2-stufig** (`<5`, `5–19`, `≥20 %`) |
| FOC-Konstante (`0x11B4` / `0x1118`) | `0x6F54` (**28.500**) | `0x6D60` (**28.000**) & `0x6ED9` (**28.377**) |
| Rücklicht-/Bremslicht-Regel `NL` | Vorhanden (`Analog[8] > 70`) | Nicht vorhanden |
| RGB-Ambient-LED-Streifen (42 LEDs) | **Vorhanden** (`CMD 0x55`, Byte `[9]` Bits `3..0`) | Nicht vorhanden |
| Zeitfenster Testmodus (`CMD 0xA0`) | **~20 s** (`0x4E200`) | **~10 s** (`0x27100`) |
| Extra-Befehle | `0x55`, `0x2D`, `0xEF`/`0xF0` | Nicht vorhanden |

### 1.4 Regionen, Geschwindigkeitstabellen & Fahrmodi

Die 2-stellige Regionskennung liegt in der 17-stelligen Geräte-SN (`0x0801F864`) an Position **`[8..9]`**. Beim Booten vergleicht die Lookup-Funktion (`V0012: 0x4754`, `V0020: 0x4DEC`) gegen **`CNESDEITAUEUUSJPFRNERUSEATNL`**. Unbekannte Codes fallen auf **`EU`** (Index `5`) zurück.

*(Skalierung: `interner Wert ≈ km/h × 21,62`; App-Limit: `app_kmh × 2089 / 96`.)*

| Index | Region | D-Modus (raw / ~km/h) | S-Modus (raw / ~km/h) | Flag (`V0012`) | Flag (`V0020`) | Sonderlogik |
| :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| 0 | **CN** | `433` (20,0) | `692` (32,0) | `0x2000035B` | `0x20000363` | — |
| 1 | **ES** | `433` (20,0) | `540` (25,0) | `0x20000355` | `0x2000035D` | — |
| 2 | **DE** | `324` (15,0) | **`476` (22,0)** | `0x20000354` | `0x2000035C` | Speed-Cap · 10-Min-Timer · Licht- & `24F`-Regel |
| 3 | **IT** | `324` (15,0) | `433` (20,0) | `0x20000356` | `0x2000035E` | — |
| 4 | **AU** | `433` (20,0) | `540` (25,0) | `0x2000035D` | `0x20000365` | — |
| 5 | **EU** *(Default)* | `433` (20,0) | `540` (25,0) | `0x2000035A` | `0x20000362` | Fallback |
| 6 | **US** | `433` (20,0) | `692` (32,0) | `0x20000357` | `0x2000035F` | Extra Motor-/BMS-Temp.-Abschaltung (130 / 70 °C) |
| 7 | **JP** | `324` (15,0) | `433` (20,0) | `0x2000035E` | `0x20000366` | — |
| 8 | **FR** | `433` (20,0) | `540` (25,0) | `0x2000035C` | `0x20000364` | — |
| 9 | **NE** | `324` (15,0) | `433` (20,0) | `0x20000359` | `0x20000361` | — |
| 10 | **RU** | `433` (20,0) | `692` (32,0) | `0x20000358` | `0x20000360` | — |
| 11 | **SE** | `324` (15,0) | `433` (20,0) | `0x2000035F` | `0x20000367` | Eigener 20-Min-Timer |
| 12 | **AT** | `433` (20,0) | `540` (25,0) | `0x20000360` | `0x20000368` | Nur `V0020`: Speed-Cap auf S |
| 13 | **NL** | `433` (20,0) | `540` (25,0) | `0x20000361` | `0x20000369` | Speed-Cap · `24F` · Nur `V0020`: 10-Min-Timer & Bremslicht |

#### Fahrmodi (`V0012: 0x20000249` / `V0020: 0x2000024D`, Default = `3`)

| ID | Name | Zielwert (raw) | ~km/h | Bemerkung |
| :---: | :--- | :---: | :---: | :--- |
| `0` / `1` | ECO / Default | `0x00D8` (216) | 10,0 | Fallback |
| `2` | D (Drive) | `D_SPEED` | 15 / 20 | regionsabhängig |
| `3` | S (Sport) | `S_SPEED` | 20 / 22 / 25 / 32 | Default |
| `4` | Boost / Unlock | `0x0362` (866) | 40,0 | DE/NL (`V0020`: +AT) auf `S_SPEED` gedeckelt |
| `5` | Custom / App | `V0020`: `S_SPEED` | variabel | App-Limit × `2089 / 96` |
| `11` | Walk | `0x0081` (129) | 6,0 | Rücklicht blinkt |
| *Test* | `CMD 0xA0` | `540` | 25,0 | nur in ersten 10 s / 20 s |
| **Hard-Cap** | Absolutlimit | `0x0362` (866) | **40,0** | In beiden Versionen am Ende erzwungen |

- **Übergeschwindigkeits-Rekuperation:** Wenn Flag `0x200003EF`/`3F7 == 1` und Speed ≥ `1,125 × S_SPEED` für 100 Ticks → automatische E-Bremse.

### 1.5 Strom-, Leistungs-, Zeit-, Temperatur- & SOC-Limits

- **Basisfaktor:** `r7 = [0x20000200]` (Default **`417`**, Flash `0x0801F400`), `r6 = r7 / 10` (Default **`41`**).
- **DE-Leistungstimer (`V0020`: `DE + NL`, `V0012`: `DE`):** volle Leistung bis **~10 min** (`9.600.000` Ticks), lineare Abregelung über **~3 min**, danach Basisstrom (`417`).
- **SE-Leistungstimer:** volle Leistung bis **~20 min**, Abregelung über **~5 min**, danach `r6 × 6` (`246`).
- **Controller-Temperatur:** **90 → 110 °C** lineare Reduktion auf `0`; **> 110 °C / ≤ −40 °C**: Aus + Fehlerbit `0x40`.
- **Motor- & Sekundär-/BMS-Temperatur** *(nur `US` oder `UNACTIVATED`)*: Motor **120 → 130 °C** (Bit `0x200`); Sekundär **> 70 °C** Aus (Bit `0x8000`), Reset `< 65 °C`.
- **Akku-SOC-Tabelle:** `[100, 90, 80, 60, 40, 20, 0] %` ↔ `[53000, 52600, 51200, 48900, 47300, 46500, 44400] mV`; Derating ab `< 20 %`.

### 1.6 Echtzeit-Steuerpaket (Dashboard → Controller) & Protokollbefehle

| Byte | Bits | RAM (`V0012` / `V0020`) | Bedeutung |
| :---: | :---: | :--- | :--- |
| `[3]` | `7..4` | `0x20000248` / `0x2000024C` | Power-State (`V0012`: `1..4`, `V0020`: `1..5`) |
| `[3]` | `3..0` | `0x20000249` / `0x2000024D` | Fahrmodus (`0/1`=ECO, `2`=D, `3`=S, `4`=Boost, `5`=App, `11`=Walk) |
| `[4]` | `6` | `0x2000024B` / `0x2000024F` | Scheinwerfer (`GPIOB` Pin 9) |
| `[4]` | `5` | `0x2000024C` / `0x20000250` | PB2-Ausgang / Licht 2 / Relais (Default `1`) |
| `[4]` | `3 \| 0` | `0x2000024A` / `0x2000024E` | Bremse (links/rechts) |
| `[5]` | `7,6,5,3,1,0` | `0x2000024D..252` / `251..256` | Feature-Bitfeld (`24D`=Stop-Flag, `24F`=DE/NL, `250`=Default `1`) |
| `[6]` | `7..0` | `0x20000253` / `0x20000257` | Gasgriff (`0..100`) |
| `[7]` | `7..0` | `0x20000254` / `0x20000258` | Analog- / E-Bremse (`0..100`) |
| `[8]` | `7..0` | `0x20000255` / `0x20000259` | Analog-Wert 3 (`0..100`) |
| `[9]` | `6 / 5 / 3..0` | `0x3EF` / `0x369` / `0x938` | Overspeed-Reku / Soft-Ramp / *(nur `V0020`)* RGB-LED-Modus |
| `[10]` | `7..0` | `0x2000025C` / `0x20000260` | App-Geschwindigkeitslimit (`km/h`) |
| `[11]` | `7..0` | `0x200003E9` / `0x200003F1` | Parameter (Default `5`) |

**Wichtige Protokollbefehle:** `0x14` Zeit · `0x15` Modell-SN · `0x16` Geräte-SN/Region (gesperrt bei `LOCK_SN`) · `0x18` `LOCK_SN` setzen · `0x1A` AES-Key · `0x1C` Konfigbytes (gesperrt bei `LOCK_CFG`) · `0x21` Version · `0x22` Konfig lesen · `0x28` Modell-SN lesen · `0x55` *(nur `V0020`)* RGB-LED · `0xA0..0xA6` Werks-Testmodus & Kalibrierung (10 s / 20 s nach Boot) · `0xAE` Board-ID · `0xAF` Debug-Dump. DFU-Strings: `ok\r`, `rsq dfu_ok\r`, `rsq dfu_error\r`.

**Eingebettete Krypto-/Default-Daten:** AES-128 (S-Box, Inv-S-Box, `Rcon`), Default-Key `A0 A1 … AF`, `.data`-String `TJSSZDDKJYXGSYFB`, Default-SN `20211111111111111111`, Modell-SN `TK00323H0000001S73`.

### 1.7 Konfigurations-Offsets im Controller

| Einstellung | Payload-Offset (`File - 0x100`) |
| :--- | :--- |
| 14 Regions-Limits (`D` / `S`) | `.data` entpackt @ `0x20000880`/`89C` (`V0012`) · `0x200008C8`/`8E4` (`V0020`) |
| Regionscode-String (`CNESDE...`) | `V0012: 0xB07C` · `V0020: 0xC464` |
| 40-km/h-Hard-Cap (`0x0362`) | `V0012: 0x38A6, 0x38CC` · `V0020: 0x3E06, 0x3E2C` |
| DE/NL(/AT) Speed-Clamp | `V0012: 0x387C..38B6` · `V0020: 0x3DD4..3E16` |
| Strom-Multiplikatoren | `V0012: 0x31F0..32B6` · `V0020: 0x373A..3818` |
| 10-/20-Min-Timer | `V0012: 0x41E6..43F2` · `V0020: 0x4750..4972` |
| Temperatur-Derating | `V0012: 0x43B4..4596` · `V0020: 0x4A80..4BEA` |
| Testmodus-Boot-Fenster | `V0012: 0x64F6` · `V0020: 0x6D04` |
| CRC16-XMODEM nach Änderungen | erst `0x0B0..0x0B1` (`file[0x100:0x100+len]`), dann `0x013..0x014` (`file[0x80:]`) |

---

## Teil 2 — Dashboard-Firmware (`T2202`: `00030001`)

### 2.1 Metadaten & Container-Header

| Eigenschaft | Wert |
| :--- | :--- |
| Größe | `141.312` Bytes (`0x22800`) |
| SHA-256 | `181173192adbd96d44467476567717dce01b0442dd8eea6451df02082e317aec` |
| MD5 | `84b729b908fd157ff496646de155fba5` |
| CRC32 | `0x3F09B31C` |
| Entropie | `7,0222` bits/byte (unverschlüsselter ARM-Thumb-2-Code) |
| SoC / Architektur | **Realtek RTL8762C (Bee2)**, ARM Cortex-M4F |

| File-Offset | Länge | Rohwert | Bedeutung |
| :--- | :---: | :--- | :--- |
| `0x000..0x005` | 6 B | `T2202\0` | Modell-/Hardware-Kennung |
| `0x006` | 1 B | `0x01` | Komponenten-ID (`0x01` = Dashboard) |
| `0x007..0x00F` | 9 B | `00030001\0` | Firmware-Version |
| `0x010..0x012` | 3 B | `0x022400` (BE24) | Image-Bereich (`140.288` B = `0x0400..0x227FF`) |
| `0x013..0x014` | 2 B | `0x9BCE` | **Exakte `CRC16-XMODEM` über `file[0x0400:0x22800]`** |
| `0x015..0x3FF` | 1003 B | `0xFF…` | Padding |

### 2.2 Realtek RTL8762C Image-Header (`file 0x0400`) & Adress-Mapping

| Header-Offset | Wert (LE32) | Bedeutung |
| :--- | :--- | :--- |
| `+0x00` | `0x09810005` | `ic_type = 0x05` (RTL8762C / Bee2) + Flags |
| `+0x04` | `0x00002793` | Image-ID (`IMG_MCUAPP`) |
| `+0x08` | `0x00021CBC` | Payload-Länge (`138.428` B: `file 0x0800..0x224BB`) |
| `+0x0C..+0x1B` | `6D 67 DE F1 … DE 01` | 16-Byte Header-UUID / Digest-Feld |
| `+0x1C` / `+0x20` | `0x0080E400` | `load_dst` / `exe_base` (Vektortabelle) |
| `+0x28` | `0x0080E000` | `FLASH_BASE` |
| `+0x60` / `+0x64` / `+0x68` | `0x2011` / `0x1A224B82` / `"sdk#####"` | Realtek SDK-Metadaten |

* **Adress-Umrechnung:** `runtime_addr = file_off + 0x0080DC00`
* **Entry:** `file 0x0800` (`0x0080E400`) → Reset `0x0080E591`
* **Peripherie:** `UART0` `0x40011000`, `UART1` `0x40012000`, `LOG_UART/ADC` `0x40010000`, `GPIO` `0x40001000`, `TIM` `0x40002000`, `SPI0` `0x40013000`

### 2.3 Zentrale RAM-Strukturen & `sys_stc` (`0x0020C61C`)

| RAM-Adresse | Aufgabe |
| :--- | :--- |
| `0x0020C61C` | **`sys_stc`** (System-/Einstellungs-Struct, 39 Literal-Pool-Treffer) |
| `0x0020D130` | Menü-Status (`+0` aktiv, `+2` Punkt, `+3` temp `lift_speed_limit`, `+4` temp `unit`, `+5` Trigger-Flag) |
| `0x0020A7F7` | Produkt-/Regions-Struct (`+0` `product_type`, `+1` `country_code`) |
| `0x0020BDE0` | Seriennummern-Puffer (`[0..4]` Modell, `[5]` Regionsbuchstabe) |
| `0x0020C34C` | ADC-/Hebel-Messwerte (`+2` u16 Trigger-Schwellen `600 / 700 / 1400`) |
| `0x0020C2B0` | Button-/UI-State (`+0x0B` Debounce, `+0x0D` Lock-Maske, `+0x16` 7-Klick-Zähler) |
| `0x0020D0E0` | Command-Callback-Tabelle (`CMD 0x29, 0x2A, 0x2B, 0x2C, 0x2F, 0x30`) |

### 2.4 Vollständige FTL-Flash-Map (`ftl_save` = `0xB918`, `ftl_load` = `0xB906`)

*(49× `ftl_save`, 47× `ftl_load`)*

#### System / BLE / Find My (`0x0000..0x032F`)
`0x0000` (4 B) · `0x0004` (60 B) · `0x0010` (16 B) · `0x0040` (48 B) · `0x0070` (32 B) · `0x0090` (4 B) · `0x0094` (32 B) · `0x00B4` (32 B) · `0x00D4` (60 B) · `0x0110` (4 B) · `0x0114` (32 B) · `0x0138` (8 B) · **`0x0320` (16 B: Flash-Seriennummer)**.

#### Fahrdaten & Einstellungen (`0x092C..0x0AB8`)

| FTL-Offset | Länge | `sys_stc` | Beschreibung |
| :--- | :---: | :---: | :--- |
| `0x092C` | 12 B | — | Aktuelle Fahrt / `10 history miles` |
| `0x09A4` | 12 B | — | `total mile info` |
| `0x09C4` | 4 B | — | `perkm_mah` / History |
| `0x09EC` | var. | — | `sn info` |
| `0x0A00` | 12 B | ja | `gear info` |
| `0x0A18` | 4 B | `+0x0D` | `energy recovery` |
| `0x0A1C` | 4 B | `+0x09` | `cruise` (Tempomat) |
| `0x0A20` | 4 B | `+0x1B` | `open_lux` (Lichtautomatik) |
| `0x0A24` | 4 B | `+0x02` | `tail light` (Rücklicht) |
| `0x0A28` | 4 B | `+0x06` | `lock` |
| `0x0A2C` | 4 B | `+0x15` | `imperial` (Einheit Nicht-US) |
| `0x0A34` | 4 B | `+0x16` | `us unit` (Einheit US) |
| `0x0A38` | 4 B | `+0x13` | `inactive_state` |
| **`0x0A3C`** | **4 B** | **`+0x1C`** | **`lift_speed_limit` (`0`→`20`, `1`→`32`)** |
| `0x0A40` | 4 B | `+0x26` | `ambient light` |
| `0x0A44` | 4 B | `+0x27` | `open tcs` |
| `0x0A48` | 4 B | `+0x28` | `turn sound` (Blinker-Ton) |
| `0x0A4C` | 4 B | `+0x29` | `findmy / ble_unlock` |
| `0x0A50` | 4 B | `+0x3C` | `estimated mile gear` |
| `0x0A58` | 4 B | `+0x3D` | `turbo gear` |
| `0x0A5C` | 4 B | `+0x40,+0x45,+0x46` | `pin enable` |
| `0x0A60` | 4 B | ja | `pin num` |
| `0x0A70` | 4 B | `+0x48` | `start speed` (Kick-Start) |
| `0x0A74` | 4 B | `+0x47` | `s max speed` |
| `0x0A78` | 4 B | `+0x49` | `lock time` |
| `0x0A80` | var. | — | `Carsn info` |
| `0x0A88` | var. | — | `hw version` |
| `0x0A8C` | 8 B | — | `bind_info` |
| `0x0A9C` | 4 B | — | `bms_version` |
| `0x0AA8` | 4 B | — | `bldc_version` |
| `0x0AB4` | 4 B | `+0x4D` | `overspeed control` |
| `0x0AB8` | 4 B | `+0x4E` | `overspeed alarm` |

### 2.5 Modell-, Regions- & Geschwindigkeitslogik

- **Produkt-Typen (`0x0081890C`, Getter `0x00818900`):** `1`=`T2402`, `2`=`T2403`, `3`=`T2418`, `4`=`T2401`, `5`=`T2345`, `6`=`T2714`, `7`=`T2704`.
- **Regionscodes (`0x00818A5C`, Getter `0x00818906`, aus SN-Zeichen `[5]`):**
  `'E'`→`1` (EU) · `'N'`→`1` + `sys_stc+0x4B=1` (NL/NE) · `'A'`→`2` (AU) · `'D'`→`3` (DE) · `'I'`→`4` (IT) · `'S'`→`5` (ES) · `'U'`→`6` + `+0x13=0` (US) · `'C'`/`'R'`→`7` + `+0x13=0` (CN/RU).
- **Geschwindigkeitslimit-Tabelle (`0x008189A2`, Einheit `0,1 km/h`):**
  - `mode == 1`: **`10,5 km/h`** (`0x69`) · App-Limit (`sys_stc+0x4A == 2`): `(sys_stc+0x47) × 10 + 5`

| `country_code` | Code | Mode 2 (ECO/D) | Mode 3 (S) | Mode 4 (Boost) | Mode 5 | Mode 11 (Walk) |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `1` | `E`/`N` | `20,5` | `25,5` | `32,5` | `25,5` | `6,5` |
| `2` | `A` | `20,5` | `25,5` | — | `25,5` | `6,5` |
| `3` | `D` (DE) | `15,5` | **`22,5`** | — | **`22,5`** | `6,5` |
| `4` | `I` (IT) | `15,5` | `25,5` | `32,5` | `25,5` | `6,5` |
| `5` | `S` (ES) | `15,5` | `25,5` | — | `25,5` | `6,5` |
| `6` | `U` (US) | `20,5` | `32,5` | **`40,5`** | `32,5` | `6,5` |
| `7` | `C`/`R` | `20,5` | `32,5` | **`40,5`** | `32,5` | `6,5` |

### 2.6 Button-Handler & verstecktes Settings-Menü

- **Haupt-Button-Handler (`0x0C5BE`):** unterscheidet Klicks `1..7` (getaktet über `CMD 0x29`):
  - `1`: Kurz-Aktion bzw. Menü-Toggle · `2`: Modus-/Lock-Prüfung · `3`/`5`: ADC-geprüfte Aktionen (`> 1400`) · `4`: Sprung `0x81A3AA` · `7`: 200-Schritt-Zähler → `0x819D4E`.
  - **`6` Klicks + entsperrt (`sys_stc+0x06 == 0`) + ADC `> 1400` (`0x20C34C+2`)** → **`enter_settings_menu` (`0x00821A08`)**.
- **Menü-Verhalten (`0x13D24..0x13EEA`):**
  - Schaltet zwischen `unit` (`+0x15` bzw. US `+0x16`) und `lift_speed_limit` (`+0x1C`: `0` → **`20`**, `1` → **`32`**) um.
  - Hebel-Umschaltung (`0x00821A80`, ADC `600..700`) und Speichern von `lift_speed_limit` (`FTL 0x0A3C`, `0x00821924`) sind **nur aktiv** bei `country_code == 6` (US) **oder** `country_code == 7 && product_type ∈ {4,5,6}`.

### 2.7 BLE-Status-Serialisierung, CMD-Callbacks & Subsysteme

- **Registrierte Callbacks (`0x0020D0E0`):** `0x29` (`0x11A80` Button-Tick) · `0x2A` (`0x11AAA`) · `0x2B` (`0x11BD2` Init/Reset) · `0x2C` (`0x11C7C` 6 Subsystem-Handler) · `0x2F` (`0x11D50`) · `0x30` (`0x11CE0`).
- **BLE-Status-Puffer (`0x105F4`):** `[0]` `+0x1D`, `[1]` `3` (oder `5` bei `turbo gear`), `[2]` `lock`, `[3]` `cruise`, `[4]` `tail light`, `[5]` `energy recovery`, `[6]` `estimated mile gear`, `[7]` `0x81E12C()`, `[8]` `open_lux`, `[10]` `ambient light`, `[11]` `open tcs`, `[12]` `turn sound`, `[13]` `findmy/ble_unlock`, `[19]` `start speed`, `[25]` `s max speed`.
- **UART0 & Controller-DFU:** `UART0_Handler`, `down dfu_start`, `rsq dfu_ok\r`, `down ble_rand\r`, Versions-Sync für BMS/BLDC.
- **OTA:** `[OTA] mible_upgrade_firmware: app base addr: 0x%x`, `[OTA] upgrade verify ok, restarting....`.
- **Werks-Testbefehle (`LINETEST_*`, `0x1487B..0x14998`):** `LIGHT_CTL`, `TUBE_CTL`, `BEEP_CTL`, `SN_WRITE`, `HW_VERSION_GET`, `KEY_STATE_GET`, `TURN_STATE_GET`, `BRAKE_STATE_GET`, `MAC_GET`, `SN_GET`, `CTL`.
- **Apple Find My (`FMNA`):** `TTCX_IOT0078_FINDMY` (`v1.1.1`), `NAVEE - Find My`, `CMD_GET_DFINDMY_STATE`, Pairing/Nearby/Separated-Advertising, Key-Rotation, `FMNA factory reset`.

---

## Teil 3 — Sinnvolle Anpassungsmöglichkeiten

### Auf dem Controller
- **Strom- & Leistungsprofile** (`0x2000020E..236`), **10-/20-Min-Leistungstimer** und **SOC-Derating** anpassen.
- **Geschwindigkeitslimits / Modi** (Regions-Tabelle, `S_SPEED`, `40-km/h`-Cap `0x0362`).
- **Field Weakening:** Der Controller nutzt eine **vollständige Q15-FOC-Regelung** (Park/Inverse-Park) — Field Weakening (negativer `Id`-Sollwert oberhalb der Basisdrehzahl) wäre prinzipiell in Software möglich, erfordert aber präzise Strom-/Temperatur-/Spannungsbegrenzung, um Motor/MOSFETs nicht zu überlasten.
- **Komfort:** Rekuperation/E-Bremse, RGB-Ambient-LED (`V0020`), Soft-Ramp.

### Auf dem Dashboard
- **Tastenbelegung & Menü:** Klick-Kombos (`0x0C5BE`) neu belegen; verstecktes Menü (`0x00821A08`) um `open_lux`, `turn sound`, `ambient light` oder `open tcs` erweitern; Länder-Gating anpassen.
- **Alltags-Defaults (`sys_stc` / FTL):** `turn sound` & `overspeed alarm` reduzieren/abschalten, Lichtlogik (`tail light`, `open_lux`), `cruise`, `energy recovery`, `start speed`, `lock time`, `inactive_state`.
- **Display (`0x0A800`):** Zusatzinfos (z. B. genauere Spannung/Prozent/Fehlercodes) auf der 7-Segment-Anzeige.
- **Standby-Strom:** `FMNA`-Advertising deaktivieren, wenn Find My nicht genutzt wird.
- **Eigene BLE-Firmware?** Theoretisch möglich (Realtek RTL8762C), praktisch aber sehr aufwendig (UART, Display, BLE-Stack, App-Protokoll & Find My müssten neu gebaut werden). Gezielte Byte-Patches oder kleine Code-Caves sind deutlich realistischer und risikoärmer.

> **Wichtig:** Nach Änderungen müssen die jeweiligen **`CRC16-XMODEM`**-Checksummen im Header neu berechnet werden. Im öffentlichen Straßenverkehr gelten die jeweiligen gesetzlichen Vorschriften (z. B. eKFV).

---

## Teil 4 — Firmware entpacken, umbauen & flashen

### 4.1 „Entschlüsseln" = Container aufbrechen (die Firmware ist **nicht** verschlüsselt)

Die von der Navee-Cloud (`myusnavee.s3.amazonaws.com`) ausgelieferten `.bin`-Dateien sind **Klartext**: ein Navee-Container-Header (256 B beim Controller, 1024 B beim Dashboard) + rohes ARM-Image. Die aktuell verfügbaren Downloads sind **byte-identisch** mit den Stock-Dateien in `firmware/`:

| App-Anzeige | Datei | Modell / Version | SHA-256 |
| :-- | :-- | :-- | :-- |
| „BLE" `2.0.4.6` | Dashboard | `T2202` / `00030001` | `18117319…e317aec` |
| „MCU" `0.0.2.0` | Controller | `T2324` / `00201010` | `f72cc26f…22988293` |

> Die App-Versionsnummern (`2.0.4.6`, `0.0.2.0`) sind reine Anzeigewerte; im Container stehen die Header-Versionen `00030001` bzw. `00201010`.

„Entschlüsseln, um umzubauen" bedeutet hier also: **Container entpacken → rohes ARM-Image extrahieren → patchen → neu verpacken (CRCs neu berechnen).** Das erledigt [`tools/navee_fw.py`](tools/navee_fw.py).

> **Weiterführend:**
> - [`docs/SIMULATION.md`](docs/SIMULATION.md) — Firmware-Emulation auf virtueller Hardware (Unicorn); Controller bootet voll, Speed-Tabellen live aus RAM verifiziert, End-to-End-Patch-Durchlauf.
> - [`docs/MODIFICATIONS.md`](docs/MODIFICATIONS.md) — **Gesamtkatalog**: alles, was an Controller, Dashboard/BLE und auf Protokollebene geändert/hinzugefügt werden kann (inkl. neuer Funktionen) + Machbarkeit der Auslieferung.

### 4.2 Tooling: `tools/navee_fw.py`

```bash
# Container + CRC-Status anzeigen (verifiziert alle CRC16-XMODEM)
python3 tools/navee_fw.py analyze  controller.bin

# Entpacken: Container-Header + rohes ARM-Image + Metadaten
python3 tools/navee_fw.py unpack   controller.bin  out_dir/

# Umbauen: gepatchtes Payload zurück in den Container, CRCs werden neu berechnet
python3 tools/navee_fw.py repack   orig.bin  payload_patched.bin  neu.bin

# Nur Prüfsummen im Header neu berechnen (nach manuellem Hex-Patch)
python3 tools/navee_fw.py fixcrc   firmware.bin  [out.bin]
```

Verifiziert: `analyze` reproduziert exakt die dokumentierten CRCs (Controller `0x48F0`/`0x4805`, Dashboard `0x9BCE`); ein `repack` des unveränderten Payloads liefert ein **byte-identisches** Original zurück → der Repacker ist korrekt.

### 4.3 Entpackte Images (`firmware/extracted/`)

```
firmware/extracted/
├── controller_V0020/     # T2324, Cortex-M0  (Payload ab 0x100)
│   ├── container_header.bin   (256 B)
│   ├── payload_raw.bin        (53120 B)  ← Vektortabelle @ +0x00 = Adresse 0x0
│   ├── payload_unpadded.bin   (52532 B)  ← exakte Codelänge
│   └── metadata.json
└── dashboard_00030001/   # T2202, RTL8762C  (Image ab 0x400, Code ab 0x800)
    ├── container_header.bin   (1024 B)
    ├── payload_raw.bin        (140288 B) ← RTL8762C-Image-Header @ +0x00
    ├── rtl8762c_code.bin      (139264 B) ← Code/Vektortabelle (file 0x800)
    └── metadata.json
```

Adress-Mapping: Controller `Datei-Offset = Adresse + 0x100`; Dashboard `runtime_addr = file_off + 0x0080DC00` (Code ab `0x0080E400`). Konkrete Patch-Offsets (Speed-Cap `0x0362`, Regions-Tabelle, Strom-Multiplikatoren …) siehe [Teil 1.7](#17-konfigurations-offsets-im-controller).

**Typischer Umbau-Workflow:**

```bash
python3 tools/navee_fw.py unpack controller.bin work/
# work/payload_raw.bin disassemblieren (z. B. Ghidra, Cortex-M0, Basis 0x0) und patchen
python3 tools/navee_fw.py repack controller.bin work/payload_raw.bin controller_mod.bin
# controller_mod.bin hat gültige CRCs und ist flashbar
```

### 4.4 Web-Flasher (`docs/`) — BLE & Controller

Ein **clientseitiger Web-Bluetooth-Flasher** liegt in [`docs/`](docs/) (siehe [docs/README.md](docs/README.md)). Er flasht beide MCUs direkt aus dem Browser (Chrome/Edge/Opera, Desktop oder Android) und ist per **GitHub Pages** (`Settings → Pages → /docs`) hostbar.

Funktionen: BLE-Scan/Connect, Geräteinfo (FW-Version/SN), Ziel-Auswahl (Dashboard/BLE bzw. Controller/BLDC), Container-Validierung der gewählten Datei (Modell/Version/CRC + Warnung bei Mismatch), konfigurierbarer Key-Index / Device-ID / optionaler App-Login, XMODEM-Transfer mit Fortschritt und Live-Log. AES-128 ist gegen die FIPS-197-Testvektoren verifiziert.

### 4.5 OTA-/BLE-Protokoll (rekonstruiert aus der offiziellen APK)

**GATT:** Service `0000d0ff-3c17-d293-8e48-14fe2e4da212` · Write-no-response `0000b002-…` · Notify `0000b003-…`.

**Frame:** `55 AA [flag] [cmd] [len] [data…] [SUM&0xFF] FE FD` (Prüfsumme = Summe aller Bytes vor der Prüfsumme).

**AES-Keys (global, 5 Stück, in Firmware):** Index 0 = Werks-Default `A0 A1 … AF`, Index 1–4 Produktions-Keys. Das Gerät kennt alle; der im Login (`0x30`, Byte 5) gewählte Index bestimmt den Key für den DFU-Handshake.

**Login (optional, bei gebundenen Scootern):** `0x30` → Challenge; Antwort = `AES-ECB-encrypt(Challenge, key[idx])` (bzw. XOR bei `flag=0`/langer Antwort) → als `0x31` zurück.

**DFU-Sequenz** (`dfu/DFUProcessor.java`):

| Schritt | TX | RX |
| :-- | :-- | :-- |
| 1 | `down dfu_start <N>\r` (1=meter/BLE, 2=bldc, 3=bms, 4=screen) | `ok\r` |
| 2 | `down ble_rand\r` | `ok <cipher>\r` |
| 3 | `down ble_key <AES-ECB-enc(cipher,key[idx])>\r` | `ok\r` |
| 4 | — | `C` (`0x43`, XMODEM bereit) |
| 5 | XMODEM-Blöcke `01 seq ~seq <128 B> <CRC16-BE>` | `ACK 0x06` / `NAK 0x15` / `CAN 0x18` |
| 6 | `EOT 0x04` | `rsq dfu_ok\r` / `rsq dfu_error\r` |

Krypto-Primitive (`com.uz.navee.utils.f`): `f.f` = AES-ECB-encrypt, `f.g` = XOR, `f.k` = Antwort in `down ble_key …\r` einsetzen. Blockfolge `seq` startet bei 1 und läuft `255 → 1` (nie 0); letzter Block mit `0x1A` gepolstert; CRC-16/XMODEM nur über die 128 Datenbytes.

> **Hinweis (ScooterTeam-Analyse):** Nur **Dashboard/Meter**-DFU (`dfu_start 1`) wird vom Dashboard-Bootloader zuverlässig per XMODEM entgegengenommen. Ein **Controller/BLDC**-OTA über dasselbe BLE-Dashboard ist experimentell (das Dashboard relayt die XMODEM-Blöcke nicht 1:1 auf die interne UART). Vor realen Flash-Versuchen am besten erst `Info lesen` und einen Backup-/Recovery-Plan haben.

### 4.6 Referenzen

- [lippling/navee-st3-pro](https://github.com/lippling/navee-st3-pro) — APK-Dekompilierung, Protokoll, Android-Client.
- [scooterteam/navee-flasher](https://github.com/scooterteam/navee-flasher) — Community-Flasher (Android).
