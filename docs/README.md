# Navee ST3 Pro — Web-Flasher (BLE & Controller)

Ein **clientseitiger Web-Bluetooth-Flasher** für die zwei flashbaren MCUs des Navee ST3 Pro:

- **Dashboard / „BLE"** — Realtek RTL8762C (`T2202`) → `down dfu_start 1`
- **Controller / BLDC (MCU)** — ARM Cortex-M0 (`T2324`) → `down dfu_start 2`

> ⚠️ **Flashen kann den Scooter dauerhaft bricken. Nutzung auf eigenes Risiko.**
> Nur Firmware mit gültiger CRC flashen. Nicht mit NAVEE/Segway affiliiert.
> Im Straßenverkehr gelten die gesetzlichen Vorschriften (eKFV etc.).

## Benutzung

1. Seite über **HTTPS** öffnen (z. B. GitHub Pages) in **Chrome / Edge / Opera**
   (Desktop oder Android — iOS/Safari haben kein Web Bluetooth).
2. **Verbinden** → Scooter aus der BLE-Liste wählen (`NAVEE…`).
3. **Ziel** wählen (Dashboard/BLE oder Controller/BLDC).
4. **Firmware** (`.bin`) laden — der Container wird geprüft (Modell, Version, CRC) und
   das passende Ziel automatisch vorgewählt. Bei CRC-Fehler oder falschem Ziel gibt es eine Warnung.
5. Optional **Key-Index / Device-ID / Login** einstellen (siehe unten).
6. **Flashen** — Fortschritt + Live-Log werden angezeigt.

### Authentifizierung

| Feld | Bedeutung |
| :-- | :-- |
| **Key-Index 0–4** | Die 5 AES-128-Keys sind global in der Firmware; das Gerät kennt alle. Der Index sagt dem Scooter nur, welchen Key diese Sitzung für den DFU-Handshake (`ble_rand`/`ble_key`) nutzt. Index 0 = Werks-Default `A0…AF`. |
| **Device-ID** | 6-Byte-Account-ID. Nur für den App-**Login** (CMD `0x30`) nötig — relevant bei an einen Account gebundenen Scootern. |
| **Login** | Führt vor dem Flashen `0x30`/`0x31` aus. Bei Werkszustand meist nicht nötig; dann kann der DFU-Handshake direkt laufen. |

## Hosting (GitHub Pages)

Web Bluetooth braucht einen **sicheren Kontext** (HTTPS). `file://` funktioniert nicht.

1. Repo-**Settings → Pages**.
2. **Source:** Deploy from a branch → Branch `main` (bzw. dein Branch), Ordner **`/docs`**.
3. Speichern → die Seite liegt unter `https://<user>.github.io/<repo>/`.

Lokal testen:

```bash
cd docs && python3 -m http.server 8731
# http://localhost:8731  (localhost gilt als sicherer Kontext)
```

## Dateien

```
docs/
├── index.html      UI
└── js/
    ├── aes.js       AES-128-ECB (gegen FIPS-197 verifiziert)
    ├── navee.js     Protokoll: Frames, CRC-16/XMODEM, Container-Analyse,
    │                 Login-Auth, DFU-Handshake, XMODEM-Transfer
    └── app.js       UI-Verdrahtung
```

## Protokoll (Kurzfassung)

**GATT** — Service `0000d0ff-3c17-d293-8e48-14fe2e4da212`,
Write-no-response `…b002…`, Notify `…b003…`.

**Frame:** `55 AA [flag] [cmd] [len] [data…] [SUM&0xFF] FE FD`.

**DFU-Ablauf** (aus `dfu/DFUProcessor.java`):

```
1. down dfu_start <N>\r            → "ok\r"      (N: 1=meter 2=bldc 3=bms 4=screen)
2. down ble_rand\r                 → "ok <cipher>\r"
3. cipher → AES-128-ECB-encrypt(key[idx])  (bzw. XOR bei flag=0 / langer Antwort)
   down ble_key <answer>\r         → "ok\r"
4. Gerät sendet 'C' (0x43)         → XMODEM bereit
5. XMODEM-Blöcke:  01 seq ~seq <128 B> <CRC16-BE>   → ACK 0x06 / NAK 0x15 / CAN 0x18
6. EOT 0x04                        → "rsq dfu_ok\r" | "rsq dfu_error\r"
```

Die Krypto-Transformationen entsprechen `com.uz.navee.utils.f`:
`f.f` = AES-ECB-encrypt, `f.g` = XOR, `f.k` = Antwort in `down ble_key …\r` einfügen.

Vollständige Analyse (Container, Speed-Tabellen, Konfig-Offsets) im
[Repo-README](../README.md). Firmware ent-/einpacken: [`tools/navee_fw.py`](../tools/navee_fw.py).
