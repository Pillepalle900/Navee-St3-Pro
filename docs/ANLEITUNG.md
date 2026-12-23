# Praktische Anleitung — was du konkret tun kannst (Speeds, Funktionen, Firmware)

Sortiert nach **Aufwand & Risiko**. Rechtlicher Hinweis: Entdrosselung/Tuning macht die
Straßenzulassung (ABE) ungültig und ist im öffentlichen Verkehr unzulässig (eKFV, Versicherung).
Nur auf **Privatgelände**. Alles auf **eigenes Risiko** — Flashen kann bricken.

Tooling in diesem Repo:
- `tools/navee_fw.py` — Firmware ent-/einpacken, CRC+SHA neu berechnen
- `tools/emu/…` — Firmware auf virtueller Hardware testen (vor dem Flashen)
- `docs/` (Flasher‑Website) — BLE‑OTA im Browser
- `docs/MODIFICATIONS.md` — alle Offsets/Parameter · `docs/SIMULATION.md` — Emulation

---

## Stufe 0 — Sofort, ohne Flashen, ohne Hardware (nur BLE/App)

Das wirkt am Stock‑Scooter und ist **nicht permanent schädlich**.

### 0.1 Mehr Speed über die **Region** (der einzige zuverlässige Software‑Weg)
Der Controller erzwingt das Limit selbst; manipulierte `0x6E`‑Werte ignoriert er. **Aber**
die Region wählt die S‑Speed‑Tabelle:

| Region | S‑Speed | So setzen |
| :-- | :-- | :-- |
| DE | 22 km/h | (Werk) |
| EU/ES/FR/AU/AT/NL | 25 km/h | — |
| **US / CN / RU** | **32 km/h** | Ziel fürs Entdrosseln |

- Per BLE‑Befehl beim Binden: `0x6F [0x08, <country>]`.
- Oder Geräte‑SN‑Region (Zeichen `[8..9]`) via `CMD 0x16` setzen (sofern nicht `LOCK_SN`).
- Danach wählt der Controller automatisch die höhere S‑Speed. **Mehr als 32 km/h geht so nicht.**

### 0.2 Funktionen live umschalten (kein Flashen nötig)
Über BLE direkt setzbar: **Lock** `0x51`, **Tempomat/Cruise** `0x52`, **Rekuperation** `0x53`,
**Rücklicht** `0x54`, **Auto‑Scheinwerfer** `0x57`, **Blinkerton** `0x60`, **Kickstart‑Speed** `0x6A`,
**Custom‑Limit** `0x6B`, **Max‑Speed/Modus** `0x6E`. Lesen: Status `0x70`, FW `0x73`, SN `0x74`.

> Die Flasher‑Website (`docs/`) spricht genau dieses Protokoll — kann als Basis für ein
> kleines „Settings‑Panel" dienen (sag Bescheid, dann baue ich die Schalter in die Seite ein).

---

## Stufe 1 — Firmware **patchen** (Image bauen + prüfen, noch nicht flashen)

Das kann ich **jetzt** für dich erzeugen und im Emulator gegenchecken — fertige, CRC/SHA‑gültige Images.

### 1.1 Controller‑Patches (Speed/Leistung)
```bash
python3 tools/navee_fw.py unpack controller.bin work/        # entpacken
# work/payload_raw.bin patchen, z. B.:
#   - Hard‑Cap 866 (~40) anheben           @payload 0x4064 (Literal, 32‑bit)
#   - DE/AT/NL‑Clamp deaktivieren (BLS→NOP) @payload 0x3DD4..0x3E16
#   - Regions‑S‑Speeds / Strom‑Multiplikatoren (siehe MODIFICATIONS.md)
python3 tools/navee_fw.py repack controller.bin work/payload_raw.bin controller_mod.bin
python3 tools/emu/emu_controller.py work/payload_raw.bin      # bootet es noch sauber?
```
Verifiziert: Hard‑Cap‑Patch 866→1120 → Image bootet, CRCs gültig (siehe SIMULATION.md).

### 1.2 Dashboard‑Patches (Funktionen/Menü)
```bash
# Custom‑Speed‑Menü in allen Regionen: Muster 0E 2D 02 D9 → letzte 2 Byte 00 BF (BLS→NOP)
python3 tools/navee_fw.py repack dashboard.bin payload_patched.bin dashboard_mod.bin
#   -> rechnet Container‑CRC16 + internes RTL8762C‑SHA‑256 neu (beides gültig)
```
Weitere Dashboard‑Ziele: Länder‑Gating aufheben, Button‑Kombos, Display‑Zusatzinfos,
FMNA aus — alle Offsets in `docs/MODIFICATIONS.md` (Abschnitt B).

---

## Stufe 2 — Patches **aufs Gerät** bringen (der Engpass)

| Weg | Für | Hardware/Kosten | Realität |
| :-- | :-- | :-- | :-- |
| **BLE‑OTA Meter stock** | Dashboard | nur Handy/PC | ✅ Original‑FW updaten geht |
| **BLE‑OTA Meter patched** | Dashboard | nur Handy/PC | ❌ 2. Validator lehnt still ab |
| **BLE‑OTA Controller** (`dfu_start 2`) | BLDC | nur Handy/PC | ❌ kein Handler → NAK |
| **SPI‑direkt** (`rtltool`) | Dashboard‑Flash | Arduino UNO + CP2102, ~10 € | ✅ schreibt & bootet (Dump+Write verifiziert) |
| **SWD / ST‑Link v2** | Controller‑Flash | ST‑Link v2 ~10 € + SWD‑Pads finden | ⏳ machbar, kein HW‑RDP; Pads auf verpottetem PCB |
| **Controller‑Tausch (Global)** | Hardware | Global‑Controller ~30–50 € | 💶 Community‑verifiziert, ~60 % |

**Fazit Speed:** echter Software‑Speed > 32 km/h braucht realistisch **SWD** am Controller
oder **Controller‑Tausch**. Dashboard‑Funktionspatches realistisch via **SPI‑direkt**.
Reine BLE‑Flasherei: nur Stock‑Updates + Region (32 km/h).

---

## Stufe 3 — Neue Funktionen hinzufügen (Code‑Caves)

Möglich, sobald ein Flash‑Weg (Stufe 2) steht:
- Eigene Speed‑Profile je Modus, Boost‑Taste, besserer Tempomat.
- LED‑Animationen (V0020‑RGB) inkl. Brems‑/Blinklicht.
- Erweitertes Display: Live‑Spannung/Strom/Temperatur/Fehlercodes/Trip.
- Eigener BLE‑Diagnose‑/Logging‑Befehl (Telemetrie‑Stream).
- Entsperr‑/Profil‑Schalter per Tastenkombo (Handler `0x0C5BE`).

---

## Was ich dir sofort bauen kann (sag einfach, was)
1. **Fertige gepatchte Images** (Controller: Hard‑Cap/Clamp/Strom; Dashboard: Custom‑Speed/Menü) — CRC/SHA‑gültig, im Emulator gegengecheckt.
2. **Settings‑Panel in der Flasher‑Website** (Lichter, Cruise, Rekup, Region, Max‑Speed per BLE).
3. **Ghidra/Disassembly‑Export** einzelner Funktionen (Speed‑Logik, Clamp) für gezielte Patches.
4. **SWD‑/rtltool‑Schritt‑für‑Schritt** inkl. Pinbelegung, wenn du die Hardware hast.
