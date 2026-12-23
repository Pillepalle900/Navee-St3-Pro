# Firmware-Simulation auf virtueller Hardware

Die Stock-Firmwares werden mit [Unicorn](https://www.unicorn-engine.org/) (ARM-CPU-Emulator)
auf **virtueller Hardware** ausgeführt — ohne echten Scooter. Das dient als sicherer
„Prüfstand", um Firmware zu verstehen und Patches **vor** dem Flashen zu verifizieren.

```bash
pip install -r tools/emu/requirements.txt         # unicorn + capstone
python3 tools/emu/emu_controller.py firmware/extracted/controller_V0020/payload_raw.bin
python3 tools/emu/emu_dashboard.py  firmware/dashboard_stock_00030001.bin
```

## Controller (T2324, ARM Cortex-M0) — **vollständig lauffähig**

Die Controller-Firmware ist ein eigenständiges `armcc`-Image und bootet im Emulator komplett:

| Prüfpunkt | Ergebnis |
| :-- | :-- |
| Initial Stack Pointer (Vektor `+0x00`) | `0x20003EA8` — **exakt** wie dokumentiert |
| Reset-Vektor (`+0x04`) | `0x000000D5` → `__main` |
| Scatterload / `.data`-Dekompression | läuft; **6077 RAM-Writes** in `0x20000000..0x20003EA8` |
| `.data` → RAM-Inhalt | siehe unten |

**Live aus dem emulierten RAM gelesene Geschwindigkeitstabellen** (nach echtem Dekompressor-Lauf)
stimmen zu 100 % mit der statischen Analyse (Teil 1.4) überein:

```
D-Speed @0x200008C8:  CN 433(20) · DE 324(15) · US 433(20) · JP 324(15) …
S-Speed @0x200008E4:  CN 692(32) · DE 476(22) · US 692(32) · IT 433(20) …
SOC-Tabelle @0x20000880:  [100, 90, 80, 60, 40, 20, 0] %
```

Das beweist: Der Emulator führt den **echten** Flash-Dekompressor aus und erzeugt den
korrekten Laufzeit-Zustand → ein verlässlicher Prüfstand.

### Verifizierter Patch-Durchlauf (End-to-End)

```
1. Patch:   Hard-Cap-Literal @payload 0x4064:  866 (~40 km/h) → 1120 (~51,8 km/h)
2. Repack:  tools/navee_fw.py  → CRC16 neu:  hdr 0xF9A3, img 0x4C5D  [beide OK]
3. Diff:    cmp zeigt GENAU 3 Stellen geändert (Literal + 2 CRC-Felder)
4. Re-Boot: gepatchte Firmware bootet sauber (SP 0x20003EA8, Dekompression identisch)
```

→ Der Weg **Patch → Neu-Versiegeln (CRC) → Boot** funktioniert nachweislich.

## Dashboard (T2202, Realtek RTL8762C, Cortex-M4F) — **teilweise**

Der Reset-Vektor wird korrekt getroffen (`PC = 0x0080E591`, exakt die dokumentierte
`Reset_Handler`-Adresse → Adress-Mapping `runtime = file_off + 0x0080DC00` stimmt).
Die weitere Ausführung springt aber sofort in die **Realtek-BootROM** (`0x0000C760`),
die nicht gedumpt ist. Volle Ausführung ist daher ohne ROM-Dump nicht möglich — die
Firmware wird stattdessen **statisch** verifiziert (Image-Header, **SHA-256**, FTL-Map,
siehe Teil 2). Das deckt sich mit der Hardware-Analyse der Referenz (BootROM „not dumped").

## Grenzen

Vollständige System-Emulation (Motorregelung/FOC, ADC, UART, Display, BLE-Stack)
ist **nicht** das Ziel — dafür fehlen Peripherie-Modelle und Sensordaten. Der Prüfstand
deckt ab: Boot, Scatterload/Dekompression, Speicher-Layout, Konstanten/Tabellen und die
Validierung, dass ein Patch das Image nicht zerstört.
