#!/usr/bin/env python3
# Virtuelle Hardware: Emulation der Navee ST3 Pro Dashboard-Firmware (RTL8762C, Cortex-M4F).
import sys, struct
from unicorn import *
from unicorn.arm_const import *

FW = open(sys.argv[1], 'rb').read()          # dashboard container (.bin)
IMG_OFF = 0x400                              # RTL8762C image header
CODE_FILE = 0x800                            # Vektortabelle/Code
LOAD = 0x0080E400                            # load_dst / exe_base (Vektortabelle)
FLASH_BASE = 0x00800000
FLASH_SZ = 0x80000                           # 512 KB memory-mapped SPI-Flash
RAM = 0x00200000
RAM_SZ = 0x20000                             # 128 KB DATA-RAM (sys_stc @ 0x0020C61C)
PERIPH = 0x40000000
PERIPH_SZ = 0x02000000

def run():
    mu = Uc(UC_ARCH_ARM, UC_MODE_THUMB)
    mu.mem_map(FLASH_BASE, FLASH_SZ)
    # gesamten Container ab FLASH_BASE legen (file 0 -> 0x00800000); Code liegt dann korrekt @0x0080E400
    blob = bytearray(b'\xff'*FLASH_SZ)
    # Der Navee-Container ist 141 KB; die Vektortabelle (file 0x800) muss auf LOAD(0x0080E400) liegen.
    # => file_off + 0x0080DC00 = mem. Also schreibe FW ab (FLASH_BASE + 0xDC00).
    base = 0x0080DC00 - FLASH_BASE            # = 0xDC00
    end = base + len(FW)
    blob[base:end] = FW
    mu.mem_write(FLASH_BASE, bytes(blob))
    mu.mem_map(RAM, RAM_SZ)
    mu.mem_map(PERIPH, PERIPH_SZ)
    mu.mem_write(PERIPH, b'\xff'*0x1000)

    sp = struct.unpack('<I', FW[CODE_FILE:CODE_FILE+4])[0]
    pc = struct.unpack('<I', FW[CODE_FILE+4:CODE_FILE+8])[0]
    st = {'insn':0,'minram':0xFFFFFFFF,'maxram':0,'writes':0}

    def hcode(uc,a,s,u): st['insn']+=1
    def hwrite(uc,ac,a,s,v,u):
        if RAM<=a<RAM+RAM_SZ:
            st['writes']+=1
            st['minram']=min(st['minram'],a); st['maxram']=max(st['maxram'],a+s)
        return True
    def hunmap(uc,ac,a,s,v,u):
        try: uc.mem_map(a & ~0xFFF,0x1000); uc.mem_write(a & ~0xFFF,b'\xff'*0x1000)
        except Exception: pass
        return True
    mu.hook_add(UC_HOOK_CODE,hcode)
    mu.hook_add(UC_HOOK_MEM_WRITE,hwrite)
    mu.hook_add(UC_HOOK_MEM_READ_UNMAPPED|UC_HOOK_MEM_WRITE_UNMAPPED|UC_HOOK_MEM_FETCH_UNMAPPED,hunmap)

    mu.reg_write(UC_ARM_REG_SP, sp)
    print(f"Dashboard Reset: SP=0x{sp:08X}  PC=0x{pc:08X}  (Reset-Handler erwartet ~0x0080E591)")
    try:
        mu.emu_start(pc, 0, count=3_000_000)
    except UcError as e:
        print(f"  gestoppt @0x{mu.reg_read(UC_ARM_REG_PC):08X} nach {st['insn']} insn: {e}")
    print(f"Instruktionen: {st['insn']}  RAM-Writes: {st['writes']}  Bereich 0x{st['minram']:08X}..0x{st['maxram']:08X}")

run()
