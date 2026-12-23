#!/usr/bin/env python3
"""
navee_fw.py — Navee ST3 Pro Firmware-Container Tool (unpack / repack / analyze)

Die von der Navee-Cloud (S3) gelieferten .bin-Dateien sind **nicht** verschlüsselt.
Sie bestehen aus einem Klartext-Header-"Container" + rohem ARM-Image:

  Controller / BLDC  (Modell "T2324", Cortex-M0/M0+)
    0x000 256-Byte-Navee-Header, Nutzdaten (ARM-Image) ab 0x100

  Dashboard / Meter / "BLE" (Modell "T2202", Realtek RTL8762C, Cortex-M4F)
    0x000 1024-Byte-Navee-Header, RTL8762C-Image ab 0x400, Code ab 0x800

"Entschlüsseln" bedeutet hier also: Container aufbrechen und das rohe ARM-Image
extrahieren, damit es disassembliert / gepatcht werden kann. Nach einem Patch
baut `repack` den Container wieder zusammen und berechnet alle CRC16-XMODEM-
Prüfsummen neu, damit Bootloader/OTA das Image akzeptieren.

Nutzung:
  python3 navee_fw.py analyze  <firmware.bin>
  python3 navee_fw.py unpack   <firmware.bin> <out_dir>
  python3 navee_fw.py repack   <orig.bin> <patched_payload.bin> <out.bin>
  python3 navee_fw.py fixcrc   <firmware.bin> [out.bin]   # CRCs neu berechnen

Dies ist ein reines Analyse-/Build-Werkzeug. Es spricht keine Hardware an.
"""
import hashlib
import json
import struct
import sys
from pathlib import Path


# --------------------------------------------------------------------------
# CRC-16/XMODEM  (poly 0x1021, init 0x0000, kein reflect, xorout 0x0000)
# --------------------------------------------------------------------------
def crc16_xmodem(data: bytes, crc: int = 0x0000) -> int:
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) if (crc & 0x8000) else (crc << 1)
            crc &= 0xFFFF
    return crc


def be24(b: bytes) -> int:
    return (b[0] << 16) | (b[1] << 8) | b[2]


def put_be16(v: int) -> bytes:
    return bytes([(v >> 8) & 0xFF, v & 0xFF])


def put_be24(v: int) -> bytes:
    return bytes([(v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF])


# --------------------------------------------------------------------------
# Container-Erkennung
# --------------------------------------------------------------------------
MODEL_CONTROLLER = b"T2324"   # BLDC / Controller
MODEL_DASHBOARD = b"T2202"    # Meter / Dashboard ("BLE")


def detect(data: bytes) -> dict:
    """Erkennt Typ und liefert die Container-Metadaten."""
    model = data[0:6].rstrip(b"\x00")
    comp = data[6]
    version = data[7:15].decode("latin-1").rstrip("\x00")

    if model == MODEL_CONTROLLER:
        # 256-Byte-Header, Payload ab 0x100
        kind = "controller"      # BLDC, dfu_start 2
        payload_off = 0x100
        padded_len = be24(data[0x10:0x13])                 # = len(file) - 0x100
        unpadded_len = struct.unpack(">I", data[0x84:0x88])[0]
        hdr_part = data[0x90:0xA0].rstrip(b"\xff").decode("latin-1", "replace")
        crcs = {
            "hdr_crc@0x13 (over file[0x80:])": {
                "stored": struct.unpack(">H", data[0x13:0x15])[0],
                "calc": crc16_xmodem(data[0x80:]),
            },
            "img_crc@0xB0 (over file[0x100:0x100+unpadded])": {
                "stored": struct.unpack(">H", data[0xB0:0xB2])[0],
                "calc": crc16_xmodem(data[0x100:0x100 + unpadded_len]),
            },
        }
        extra = {
            "padded_payload_len": padded_len,
            "unpadded_payload_len": unpadded_len,
            "hw_part_number": hdr_part,
        }
    elif model == MODEL_DASHBOARD:
        # 1024-Byte-Header, RTL8762C-Image ab 0x400
        kind = "dashboard"       # Meter / "BLE", dfu_start 1
        payload_off = 0x400
        img_len = be24(data[0x10:0x13])                    # Bytereich ab 0x400
        crcs = {
            "img_crc@0x13 (over file[0x400:0x400+img_len])": {
                "stored": struct.unpack(">H", data[0x13:0x15])[0],
                "calc": crc16_xmodem(data[0x400:0x400 + img_len]),
            },
        }
        # RTL8762C Image-Header @ 0x400
        ic_type_word = struct.unpack("<I", data[0x400:0x404])[0]
        img_id = struct.unpack("<I", data[0x404:0x408])[0]
        rtl_payload_len = struct.unpack("<I", data[0x408:0x40C])[0]
        load_dst = struct.unpack("<I", data[0x41C:0x420])[0]
        crc16_field = struct.unpack("<H", data[0x406:0x408])[0]
        if crc16_field == 0:
            sha_stored = bytes(data[0x400 + 372:0x400 + 404])
            sha_calc = _rtl_sha256(bytearray(data), 0x400, rtl_payload_len)
            crcs["rtl_sha256@0x574 (image, Bee2 3-Region)"] = {
                "stored": sha_stored.hex(), "calc": sha_calc.hex(),
            }
        extra = {
            "image_region_len": img_len,
            "rtl_ic_type_word": f"0x{ic_type_word:08X}",
            "rtl_image_id": f"0x{img_id:08X}",
            "rtl_payload_len": rtl_payload_len,
            "rtl_load_dst": f"0x{load_dst:08X}",
            "rtl_checksum_mode": "SHA-256" if crc16_field == 0 else "CRC-16",
        }
    else:
        raise ValueError(f"Unbekanntes Modell {model!r} (kein T2324/T2202 Navee-Container)")

    return {
        "model": model.decode(),
        "component_id": comp,
        "version": version,
        "kind": kind,
        "payload_offset": payload_off,
        "file_size": len(data),
        "crc16": crcs,
        **extra,
    }


# --------------------------------------------------------------------------
# Befehle
# --------------------------------------------------------------------------
def cmd_analyze(fw: Path) -> dict:
    data = fw.read_bytes()
    info = detect(data)
    print(f"# {fw.name}")
    print(json.dumps(info, indent=2, ensure_ascii=False))
    for name, c in info["crc16"].items():
        ok = "OK" if c["stored"] == c["calc"] else "MISMATCH"
        if isinstance(c["stored"], int):
            print(f"  CRC {name}: stored=0x{c['stored']:04X} calc=0x{c['calc']:04X}  [{ok}]")
        else:
            print(f"  SHA {name}: stored={c['stored'][:16]}… calc={c['calc'][:16]}…  [{ok}]")
    return info


def cmd_unpack(fw: Path, out_dir: Path) -> None:
    data = fw.read_bytes()
    info = detect(data)
    out_dir.mkdir(parents=True, exist_ok=True)
    off = info["payload_offset"]

    # Container-Header separat sichern
    (out_dir / "container_header.bin").write_bytes(data[:off])
    # Rohes Image (alles ab payload offset)
    raw = data[off:]
    (out_dir / "payload_raw.bin").write_bytes(raw)

    if info["kind"] == "controller":
        # exakte, unpadded Codelänge als zusätzliche Datei
        n = info["unpadded_payload_len"]
        (out_dir / "payload_unpadded.bin").write_bytes(data[off:off + n])
        note = ("ARM Cortex-M0/M0+ Image. Vektortabelle bei payload_raw.bin+0x00 "
                "= Adresse 0x00000000. Datei-Offset = Adresse + 0x100.")
    else:
        # Dashboard: zusätzlich den reinen Code ab 0x800 (0x400 Header -> file 0x800)
        (out_dir / "rtl8762c_code.bin").write_bytes(data[0x800:])
        note = ("Realtek RTL8762C (Bee2) Image. Image-Header bei payload_raw.bin+0x00 "
                "(= file 0x400), Code/Vektortabelle ab file 0x800. "
                "runtime_addr = file_off + 0x0080DC00.")

    meta = dict(info)
    meta["source_file"] = fw.name
    meta["note"] = note
    (out_dir / "metadata.json").write_text(json.dumps(meta, indent=2, ensure_ascii=False))
    print(f"Entpackt nach {out_dir}/:")
    for p in sorted(out_dir.iterdir()):
        print(f"  {p.name:24s} {p.stat().st_size:>8d} B")
    print(f"\nHinweis: {note}")


def _rebuild_crc(data: bytearray) -> bytearray:
    """Berechnet alle Container-CRC16 neu (in-place) und gibt den Puffer zurück."""
    model = bytes(data[0:6]).rstrip(b"\x00")
    if model == MODEL_CONTROLLER:
        unpadded = struct.unpack(">I", bytes(data[0x84:0x88]))[0]
        # 1) Image-CRC @ 0xB0 über file[0x100:0x100+unpadded]
        img_crc = crc16_xmodem(bytes(data[0x100:0x100 + unpadded]))
        data[0xB0:0xB2] = put_be16(img_crc)
        # 2) padded length @ 0x10 (BE24) = len - 0x100
        data[0x10:0x13] = put_be24(len(data) - 0x100)
        # 3) Header-CRC @ 0x13 über file[0x80:]  (NACH obigen Änderungen!)
        hdr_crc = crc16_xmodem(bytes(data[0x80:]))
        data[0x13:0x15] = put_be16(hdr_crc)
    elif model == MODEL_DASHBOARD:
        # a) Internes RTL8762C-Image: SHA-256 (crc16-Feld == 0) ODER CRC16-Feld neu berechnen
        io = 0x400
        crc16_field = struct.unpack("<H", bytes(data[io + 6:io + 8]))[0]
        payload_len = struct.unpack("<I", bytes(data[io + 8:io + 12]))[0]
        if crc16_field == 0:
            # Realtek Bee2 slient_dfu_check_sha256(): 3 Regionen
            sha = _rtl_sha256(data, io, payload_len)
            data[io + 372:io + 404] = sha
        # b) Navee-Container-CRC16 ueber file[0x400:0x400+img_len]
        img_len = be24(bytes(data[0x10:0x13]))
        img_crc = crc16_xmodem(bytes(data[0x400:0x400 + img_len]))
        data[0x13:0x15] = put_be16(img_crc)
    else:
        raise ValueError(f"Unbekanntes Modell {model!r}")
    return data


def _rtl_sha256(data, io, payload_len) -> bytes:
    """Realtek RTL8762C (Bee2) OTA-SHA-256 ueber Header[12:372] + Header[404:752]
    + Header[1008:1024]+Payload. Quelle: Bee2 SDK silent_dfu_flash.c."""
    r1 = bytes(data[io + 12:io + 372])
    r2 = bytes(data[io + 404:io + 752])
    r3 = bytes(data[io + 1008:io + 1024 + payload_len])
    return hashlib.sha256(r1 + r2 + r3).digest()


def cmd_repack(orig: Path, patched_payload: Path, out: Path) -> None:
    """Setzt gepatchtes Payload in den Original-Container und fixt alle CRCs."""
    data = bytearray(orig.read_bytes())
    info = detect(bytes(data))
    off = info["payload_offset"]
    new_payload = patched_payload.read_bytes()

    orig_payload_len = len(data) - off
    if len(new_payload) > orig_payload_len:
        print(f"WARN: Payload ({len(new_payload)} B) groesser als Original "
              f"({orig_payload_len} B) - Container waechst.")
    # Payload ersetzen (Rest des Containers verwerfen, neu aufbauen)
    data = bytearray(data[:off]) + bytearray(new_payload)

    if info["kind"] == "controller":
        # unpadded length @ 0x84 neu setzen: letzte Nicht-0xFF-Bytegrenze
        body = data[off:]
        n = len(body)
        while n > 0 and body[n - 1] == 0xFF:
            n -= 1
        data[0x84:0x88] = struct.pack(">I", n)

    _rebuild_crc(data)
    out.write_bytes(bytes(data))
    print(f"Repack -> {out}  ({len(data)} B)")
    cmd_analyze(out)


def cmd_fixcrc(fw: Path, out: Path = None) -> None:
    data = bytearray(fw.read_bytes())
    _rebuild_crc(data)
    out = out or fw
    out.write_bytes(bytes(data))
    print(f"CRCs neu berechnet -> {out}")
    cmd_analyze(out)


USAGE = __doc__


def main(argv):
    if len(argv) < 3:
        print(USAGE)
        return 1
    cmd = argv[1]
    if cmd == "analyze":
        cmd_analyze(Path(argv[2]))
    elif cmd == "unpack":
        cmd_unpack(Path(argv[2]), Path(argv[3]))
    elif cmd == "repack":
        cmd_repack(Path(argv[2]), Path(argv[3]), Path(argv[4]))
    elif cmd == "fixcrc":
        cmd_fixcrc(Path(argv[2]), Path(argv[3]) if len(argv) > 3 else None)
    else:
        print(USAGE)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
