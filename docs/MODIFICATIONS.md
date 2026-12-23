# Was man am Navee ST3 Pro ändern & hinzufügen kann — Gesamtkatalog

Vollständige Liste der möglichen Modifikationen an **Controller** (`T2324`, Cortex‑M0),
**Dashboard/BLE** (`T2202`, RTL8762C) und auf **BLE‑Protokollebene** — inkl. neuer Funktionen.
Offsets beziehen sich auf die entpackten Payloads (`firmware/extracted/…`), Analyse siehe
[README Teil 1–3](../README.md). Lieferbarkeit (Flashen) siehe **Abschnitt E** — das ist der
eigentliche Engpass.

> ⚠️ **Wichtig:** „Änderbar" heißt *im Binärimage patchbar und per Emulation verifizierbar*
> (siehe [SIMULATION.md](SIMULATION.md)) — **nicht** automatisch „per BLE‑OTA flashbar".
> Die Referenz‑RE (`lippling`) zeigt: modifizierte Firmware wird vom OTA‑Pfad abgewiesen;
> reale Auslieferung braucht oft **SWD** (Controller) bzw. **SPI‑direkt** (Dashboard).
> Straßenverkehr: es gelten die gesetzlichen Vorschriften (eKFV); Tuning i. d. R. nur auf Privatgelände.

---

## A. Controller (`T2324`, BLDC/Motor) — alles Fahr‑ & Leistungsrelevante

### A1. Geschwindigkeit & Fahrmodi
| Was | Wo (Payload‑Offset `V0020`) | Default | Möglichkeit |
| :-- | :-- | :-- | :-- |
| **40‑km/h‑Hard‑Cap** (`0x0362`=866) | Literal @`0x4064`; Code @`0x3E06/0x3E2C` | 866 (~40) | auf beliebig anheben/senken (Emu‑Patch verifiziert) |
| **14 Regions‑Speeds** D & S | `.data`‑RAM @`0x200008C8`/`0x200008E4` (komprimiert @`0xC974`) | s. Teil 1.4 | jede Region frei setzen (z. B. DE‑S 22→32) |
| **DE/AT/NL Speed‑Clamp** | `0x3DD4..0x3E16` | aktiv | Clamp‑Branch auf `NOP` → keine Länder‑Deckelung |
| **Regions‑Lookup‑String** `CNESDE…` | `0xC464` | — | Default‑Region/Reihenfolge umdefinieren |
| **Fahrmodus‑Default** | RAM `0x2000024D` | 3 (S) | Boot‑Default z. B. auf Boost |
| **Custom/App‑Modus 5** | Switch‑Logik | S‑Speed | eigene Kennlinie hinterlegen |
| **Walk‑Speed** (`0x0081`=129) | Code | 6 km/h | anpassen |

### A2. Strom / Drehmoment / Leistung
| Was | Wo | Default | Möglichkeit |
| :-- | :-- | :-- | :-- |
| Basis‑Strom `r7` | Flash `0x0801F400` / RAM `0x20000200` | 417 | Grundstrom skalieren |
| Peak‑Strom Modus 4/5 | `0x373A..0x3818` | `r7×2,5` | Multiplikator ändern (Vorsicht MOSFET/Motor!) |
| Sekundär‑/S‑/Burst‑Peaks | `0x20000214/216`, Schutzwert | div. | je Faktor einstellbar |
| **Field Weakening** | FOC‑Regelung (Q15, Park/Inv‑Park) | aus | negativer `Id`‑Sollwert > Basisdrehzahl → höhere Topspeed (anspruchsvoll, Strom/Temp/Spannung streng begrenzen) |
| FOC‑Konstante | `0x11B4/0x1118` (`0x6F54`=28500) | 28500 | Regler‑Tuning |

### A3. Timer / Temperatur / Akku
| Was | Wo | Default | Möglichkeit |
| :-- | :-- | :-- | :-- |
| 10‑Min‑Leistungslimiter (DE/NL) | `0x4750..0x4972` | 10 min | verlängern/deaktivieren |
| SE‑20‑Min‑Timer | — | 20 min | anpassen |
| Controller‑Temp‑Derating | `0x4A80..0x4BEA` | 90→110 °C | Schwellen verschieben |
| Motor‑/BMS‑Temp‑Abschaltung | US/UNACTIVATED | 130/70 °C | Schwellen ändern |
| SOC‑Derating `<20 %` | `.data`‑Tabelle (emuliert gelesen) | 3‑stufig | Kurve glätten/abschalten |
| Übergeschwindigkeits‑Rekuperation | Flag `0x200003EF` | an | E‑Bremse‑Verhalten ändern |

### A4. Komfort/LED (nur `V0020`)
- **RGB‑Ambient‑LED‑Streifen** (42 LEDs, `CMD 0x55`): Muster/Farben/Modi frei.
- Soft‑Ramp / Beschleunigungsrampe (Paket‑Byte `[9]`).

---

## B. Dashboard / BLE (`T2202`, RTL8762C)

### B1. Einstellungen & Defaults (FTL / `sys_stc @0x0020C61C`)
Direkt patchbar bzw. per verstecktem Menü/BLE setzbar:
`tail light`, `open_lux` (Lichtautomatik), `cruise` (Tempomat), `energy recovery`,
`ambient light`, `open tcs`, `turn sound` (Blinkerton), `start speed` (Kickstart),
`s max speed`, `lock time`, `inactive_state`, `overspeed control/alarm`,
`findmy/ble_unlock`, `imperial/us unit`, `estimated mile gear`, `turbo gear`,
`lift_speed_limit` (FTL `0x0A3C`: `0`→20, `1`→32).

### B2. Verhalten / Code‑Patches
| Was | Wo | Möglichkeit |
| :-- | :-- | :-- |
| **`lift_speed_limit`‑Gate** (`BLS`→`NOP`) | Muster `0E 2D 02 D9` → `… 00 BF` | Custom‑Speed‑Menü in **allen** Regionen freischalten (statt nur US) |
| Länder‑Gating des Menüs | `0x821A08` / `0x821924` | `country_code`‑Prüfung aufheben |
| Button‑Klick‑Kombos (1–7) | Handler `0x0C5BE` | Tasten neu belegen, eigene Aktionen |
| Verstecktes Settings‑Menü | `0x821A08` | um `open_lux`/`turn sound`/`ambient`/`tcs` erweitern |
| 7‑Segment‑Display | `0x0A800` | Zusatzinfos (Spannung, %, Fehlercodes) anzeigen |
| Geschwindigkeits‑Limit‑Tabelle | `0x008189A2` (0,1 km/h) | pro `country_code`/Modus setzen |
| Produkt‑Typ/Region‑Mapping | `0x0081890C` / `0x00818A5C` | Modell‑/Regionszuordnung ändern |

### B3. Standby / Find My
- **FMNA‑Advertising** abschalten (Standby‑Strom sparen), wenn Find My ungenutzt.
- Komplett eigene BLE‑Firmware theoretisch möglich (RTL8762C), praktisch sehr aufwendig
  (UART, Display, BLE‑Stack, App‑Protokoll, Find My neu bauen) → gezielte Byte‑Patches realistischer.

### B4. Nach jeder Dashboard‑Änderung
`tools/navee_fw.py repack` berechnet **Container‑CRC16 + internes RTL8762C‑SHA‑256** neu
(beides verifiziert). **Aber:** OTA‑Zweit‑Validator lehnt Mods trotzdem ab → Abschnitt E.

---

## C. BLE‑Protokollebene — **ohne Firmware‑Patch** (live, am Stock‑Scooter)

Über die Flasher‑/Protokoll‑Befehle direkt setzbar (BLE `55 AA …`):
| Befehl | Wirkung |
| :-- | :-- |
| `0x6E` sub `[1,kmh]` | Max‑Speed/Modus setzen (App‑Slider; wird aber vom Controller intern gedeckelt) |
| `0x6B` `int` | Custom‑Limit an/aus |
| `0x6F` `[8,country]` | **Region setzen** (nur beim Bind) → wählt Regions‑Speed (z. B. US=32) |
| `0x51/0x52/0x53/0x54/0x57/0x60` | Lock, Tempomat, Rekuperation, Rück‑/Auto‑Licht, Blinkerton |
| `0x6A` | Kickstart‑Speed |
| `0x16`/`0x1C` | Geräte‑SN/Region bzw. Konfigbytes am Controller (falls nicht `LOCK_*`) |
| `0x1A` | AES‑Key setzen |
| `0xA0..0xA6` | Werks‑Testmodus/Kalibrierung (nur 10–20 s nach Boot) |

> Wichtige Einschränkung (empirisch, Referenz): Über `0x6E`/UART gesendete Speed‑Werte
> werden vom **Controller intern ignoriert** — das Limit sitzt in der Controller‑FW.
> Der zuverlässigste Software‑Weg ist daher **Region** (`0x6F`/SN) oder ein echter FW‑Patch.

---

## D. Neue Funktionen (Hinzufügen)

Realistisch über kleine Code‑Caves / zusätzliche Handler:
- **Tempomat/Cruise‑Verbesserung**, **Boost‑Taste**, **frei konfigurierbares Speed‑Profil** je Modus.
- **Eigene LED‑Lichtanimationen** (V0020‑RGB) inkl. Brems‑/Blinklicht‑Logik.
- **Erweitertes Display**: Live‑Spannung/%, Momentan‑Strom, Temperatur, Fehlercodes, Trip‑Daten.
- **Diagnose/Logging‑Befehl** über BLE (eigener `CMD`), der Telemetrie streamt.
- **Entsperr‑/Profil‑Schalter** per Tastenkombo (Button‑Handler `0x0C5BE` erweitern).
- **„Dyno‑Modus"** rein virtuell (siehe SIMULATION.md): Kennlinien im Emulator testen, bevor geflasht wird.
- Größere Eigenentwicklungen (komplett eigener Regler/BLE‑Stack) sind möglich, aber Projektgröße „Neubau".

---

## E. Auslieferung & Machbarkeit (der eigentliche Engpass)

| Pfad | Ziel | Status (Referenz‑RE) |
| :-- | :-- | :-- |
| **BLE‑OTA Meter** (`dfu_start 1`) Stock | Dashboard | ✅ funktioniert (1080/1080 Blöcke, `rsq dfu_ok`) |
| **BLE‑OTA Meter patched** (SHA‑256 korrekt) | Dashboard | ❌ 2. Validator lehnt still ab (kein `rsq dfu_ok/error` nach EOT) |
| **BLE‑OTA Controller** (`dfu_start 2`) | BLDC | ❌ kein Handler in dieser Dashboard‑FW → NAK (36+ Sessions) |
| **SPI‑direkt** (`rtltool`, UART‑DL‑Mode) | Dashboard‑Flash | ✅ Dump+Sektor‑Write verifiziert; bootet (Boot‑Check nur SHA, 2.‑Validator boot‑seitig umgangen) |
| **SWD / ST‑Link v2** | Controller‑Flash | ⏳ nicht getestet; Blocker = SWD‑Pads auf verpottetem ESC‑PCB finden; kein HW‑RDP |
| **Controller‑Tausch (Global‑Variante)** | Hardware | 💶 ~30–50 €, Community‑verifiziert |

**Kurz:** Software‑only‑Patches am **Controller** sind im Image patchbar + emulations‑verifizierbar,
aber per BLE **nicht** zuverlässig auslieferbar → realistisch **SWD** oder **Controller‑Tausch**.
Am **Dashboard** boot‑taugliche Patches via **SPI‑direkt**; BLE‑OTA‑patched wird abgewiesen.
Der **harmloseste, wirksame** Software‑Hebel bleibt die **Region** (US/CN → 32 km/h) über BLE/SN.

> Hinweis zur Hardware‑Variante: Die hier emulierte Controller‑FW ist `T2324` (SZMC). Teile der
> Referenz‑RE beziehen sich auf eine `LKS32MC081`‑Variante (Region‑Byte @`0x0011`). Welcher
> Auslieferungspfad greift, hängt von der konkreten Controller‑/Dashboard‑Revision ab.
