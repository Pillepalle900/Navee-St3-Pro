#!/usr/bin/env python3
# Virtuelle Hardware: Emulation der Navee ST3 Pro Controller-Firmware (T2324, Cortex-M0).
import sys, struct
from unicorn import *
from unicorn.arm_const import *
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB

IMG = open(sys.argv[1], 'rb').read()          # payload_raw.bin (file - 0x100), vector table @ 0x0

FLASH0 = 0x00000000     # Code-Alias (Link-Basis 0x0)
FLASH8 = 0x08000000     # physischer Flash + Config-Pages
FLASHSZ = 0x20000       # 128 KB
RAM = 0x20000000
RAMSZ = 0x10000         # 64 KB (reicht; echter SP 0x20003EA8)
PERIPH = 0x40000000
PERIPHSZ = 0x08000000   # deckt 0x40xxxxxx und 0x48xxxxxx grob ab (bis <0x48001000)

md = Cs(CS_ARCH_ARM, CS_MODE_THUMB)

def mkflash():
    buf = bytearray(b'\xff' * FLASHSZ)
    buf[0:len(IMG)] = IMG
    # --- Virtuelle Config-Pages mit dokumentierten Defaults ---
    # 0x0801F400 Motor-Kalibrierung: Strom 417, Spannung 1773 (je 1 Byte/Word? -> hier als Word)
    def wput(off, b): buf[off:off+len(b)] = b
    # 0x0801F800: 1 Byte pro 32-bit-Word. Config/SN/Region/Keys.
    base = 0x1F800
    cfg = [1,0,1,0x30,24,6,4]                       # V0020 Default-Konfigbytes
    sn_model = b"TK00323H0000001S73"                # Modell-/HW-SN (18)
    sn_dev   = b"00000000DE0000000"                 # Geraete-SN, Region [8..9]="DE"
    for i,v in enumerate(cfg):      struct.pack_into('<I', buf, base+ (i)*4, v & 0xFF)
    for i,c in enumerate(sn_model):  struct.pack_into('<I', buf, base+0x1C + i*4, c)
    for i,c in enumerate(sn_dev):    struct.pack_into('<I', buf, base+0x64 + i*4, c)
    # AES-Key default A0..AF ab +0xB8
    for i in range(16):              struct.pack_into('<I', buf, base+0xB8 + i*4, 0xA0+i)
    # 0x0801F400 current/voltage
    struct.pack_into('<I', buf, 0x1F400, 417)
    struct.pack_into('<I', buf, 0x1F404, 1773)
    return bytes(buf)

def run_boot(max_insn=4_000_000, trace=False):
    mu = Uc(UC_ARCH_ARM, UC_MODE_THUMB)
    flash = mkflash()
    mu.mem_map(FLASH0, FLASHSZ)
    mu.mem_write(FLASH0, flash)             # Alias @ 0x0
    mu.mem_map(FLASH8, FLASHSZ)
    mu.mem_write(FLASH8, flash)             # Flash @ 0x08000000 + Config-Pages
    mu.mem_map(RAM, RAMSZ)
    mu.mem_map(PERIPH, PERIPHSZ)            # Peripherie grob gemappt

    # Peripherie-Speicher mit 0xFF fuellen -> "warte bis Ready-Bit gesetzt"-Schleifen terminieren
    mu.mem_write(PERIPH, b'\xff' * 0x1000)             # RCC/Flash grob
    mu.mem_map(0x48000000, 0x1000); mu.mem_write(0x48000000, b'\xff'*0x1000)  # GPIO-Bank

    sp = struct.unpack('<I', flash[0:4])[0]
    pc = struct.unpack('<I', flash[4:8])[0]
    mu.reg_write(UC_ARM_REG_SP, sp)
    state = {'insn':0, 'ram_writes':0, 'min_ram':0xFFFFFFFF, 'max_ram':0, 'last_pcs':[]}

    def hook_code(uc, address, size, user):
        state['insn'] += 1
        if trace and state['insn'] < 200:
            code = uc.mem_read(address, size)
            for i in md.disasm(bytes(code), address):
                print(f"  {address:08x}: {i.mnemonic} {i.op_str}")
        state['last_pcs'].append(address)
        if len(state['last_pcs'])>8: state['last_pcs'].pop(0)

    def hook_mem_write(uc, access, address, size, value, user):
        if RAM <= address < RAM+RAMSZ:
            state['ram_writes'] += 1
            if address < state['min_ram']: state['min_ram']=address
            if address+size > state['max_ram']: state['max_ram']=address+size
        return True

    def hook_unmapped(uc, access, address, size, value, user):
        # fehlende Peripherie -> on-the-fly mappen und tolerieren
        page = address & ~0xFFF
        try:
            uc.mem_map(page, 0x1000)
            uc.mem_write(page, b'\xff'*0x1000)
        except Exception:
            pass
        return True

    mu.hook_add(UC_HOOK_CODE, hook_code)
    mu.hook_add(UC_HOOK_MEM_WRITE, hook_mem_write)
    mu.hook_add(UC_HOOK_MEM_READ_UNMAPPED | UC_HOOK_MEM_WRITE_UNMAPPED | UC_HOOK_MEM_FETCH_UNMAPPED, hook_unmapped)

    print(f"Reset: SP=0x{sp:08X}  PC=0x{pc:08X}  (erwartet SP~0x20003EA8)")
    try:
        mu.emu_start(pc, 0, count=max_insn)
    except UcError as e:
        print(f"  gestoppt @0x{mu.reg_read(UC_ARM_REG_PC):08X} nach {state['insn']} insn: {e}")
    print(f"Instruktionen ausgefuehrt: {state['insn']}")
    print(f"RAM-Writes: {state['ram_writes']}  Bereich: 0x{state['min_ram']:08X}..0x{state['max_ram']:08X}")
    return mu, state

if __name__ == '__main__':
    mu, st = run_boot(trace=('--trace' in sys.argv))
    # Speed-Tabellen (14 Regionen x u16) aus dem dekomprimierten .data auslesen
    REGS = ['CN','ES','DE','IT','AU','EU','US','JP','FR','NE','RU','SE','AT','NL']
    def u16tab(addr, n):
        raw = mu.mem_read(addr, n*2)
        return [struct.unpack('<H', bytes(raw[i*2:i*2+2]))[0] for i in range(n)]
    print("\n== Virtueller Pruefstand: Geschwindigkeits-Tabellen aus RAM ==")
    for label, addr in (('D-Speed @0x200008C8', 0x200008C8), ('S-Speed @0x200008E4', 0x200008E4)):
        vals = u16tab(addr, 14)
        print(f"  {label}:")
        for r,v in zip(REGS, vals):
            print(f"      {r}: {v:4d}  (~{v/21.62:4.1f} km/h)")
    # Hard-Cap 0x0362 im Code suchen (Payload-Offsets laut Doku 0x3E06/0x3E2C)
    for off in (0x3E06, 0x3E2C):
        w = struct.unpack('<H', IMG[off:off+2])[0]
        print(f"  Hard-Cap @payload 0x{off:04X}: {w} (0x{w:04X}) ~{w/21.62:.1f} km/h")
