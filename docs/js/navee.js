// navee.js — Navee ST3 Pro BLE OTA-Protokoll über Web Bluetooth.
// Basiert auf der dekompilierten offiziellen APK (b4/a.java, dfu/DFUProcessor.java,
// utils/f.java) und der Protokolldoku von lippling/navee-st3-pro + scooterteam/navee-flasher.
//
// WARNUNG: Firmware flashen kann den Scooter dauerhaft unbrauchbar machen (Brick).
// Es gibt keine garantierte Wiederherstellung. Nutzung auf eigenes Risiko.
(function (global) {
  'use strict';

  const SERVICE_UUID = '0000d0ff-3c17-d293-8e48-14fe2e4da212';
  const WRITE_UUID = '0000b002-0000-1000-8000-00805f9b34fb';
  const NOTIFY_UUID = '0000b003-0000-1000-8000-00805f9b34fb';

  // 5 globale AES-128-Keys aus der Firmware (b4.a.f1923l). Index 0 = Werks-Default.
  const KEYS = [
    [0xA0,0xA1,0xA2,0xA3,0xA4,0xA5,0xA6,0xA7,0xA8,0xA9,0xAA,0xAB,0xAC,0xAD,0xAE,0xAF],
    [0x44,0x6D,0x10,0x72,0x6D,0xBE,0x05,0xF6,0x62,0xDF,0xAA,0xF0,0x13,0x27,0x30,0x3F],
    [0xA2,0x85,0xCC,0xEC,0x81,0x4F,0xE9,0x61,0x74,0x29,0x95,0xE8,0xEB,0xA9,0x22,0x47],
    [0x3F,0xEE,0x80,0xFF,0x9A,0xDF,0x5C,0xF5,0x42,0xEA,0xAC,0x93,0x28,0x1F,0xE5,0x29],
    [0x4E,0xB4,0xD4,0x64,0xD6,0xEF,0x53,0xED,0x6C,0xE9,0x45,0x58,0xDE,0x9A,0x5E,0xE3],
  ].map(k => Uint8Array.from(k));

  // DFU-Zieltypen -> "down dfu_start N"
  const TARGETS = {
    meter:      { startN: 1, label: 'Dashboard / Meter ("BLE")', model: 'T2202' },
    controller: { startN: 2, label: 'Controller / BLDC (MCU)',   model: 'T2324' },
    bms:        { startN: 3, label: 'BMS (Akku)',                 model: null },
    screen:     { startN: 4, label: 'Screen',                    model: null },
  };

  const SOH = 0x01, EOT = 0x04, ACK = 0x06, NAK = 0x15, CAN = 0x18, XC = 0x43;
  const SUB = 0x1A;
  const te = new TextEncoder();
  const td = new TextDecoder('latin1');

  // ---- Hilfsfunktionen -------------------------------------------------
  function crc16xmodem(data, crc = 0x0000) {
    for (let i = 0; i < data.length; i++) {
      crc ^= data[i] << 8;
      for (let b = 0; b < 8; b++) {
        crc = (crc & 0x8000) ? ((crc << 1) ^ 0x1021) : (crc << 1);
        crc &= 0xFFFF;
      }
    }
    return crc;
  }
  function hex(a) { return Array.from(a).map(b => b.toString(16).padStart(2, '0')).join(' '); }
  function hexToBytes(s) {
    s = s.replace(/[^0-9a-fA-F]/g, '');
    const out = new Uint8Array(s.length / 2);
    for (let i = 0; i < out.length; i++) out[i] = parseInt(s.substr(i * 2, 2), 16);
    return out;
  }
  function concat(...arrs) {
    let n = 0; for (const a of arrs) n += a.length;
    const out = new Uint8Array(n); let o = 0;
    for (const a of arrs) { out.set(a, o); o += a.length; }
    return out;
  }
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  function xorBytes(data, key) {
    const out = new Uint8Array(data.length);
    for (let i = 0; i < data.length; i++) out[i] = data[i] ^ key[i % key.length];
    return out;
  }

  // ---- Navee-Frame -----------------------------------------------------
  function buildFrame(cmd, data) {
    data = data || new Uint8Array(0);
    let body;
    if (data.length === 0) body = Uint8Array.from([0x55, 0xAA, 0x00, cmd]);
    else body = concat(Uint8Array.from([0x55, 0xAA, 0x00, cmd, data.length]), data);
    let sum = 0; for (const b of body) sum = (sum + b) & 0xFF;
    return concat(body, Uint8Array.from([sum, 0xFE, 0xFD]));
  }
  // Login-Auth (0x30): [55 AA 00 30 (len+3) keyIdx loginType <deviceId> 00] + sum + FE FD
  function buildAuthFrame(deviceId, keyIndex, loginType) {
    const head = Uint8Array.from([0x55, 0xAA, 0x00, 0x30, (deviceId.length + 3) & 0xFF, keyIndex & 0xFF, loginType & 0xFF]);
    let body = concat(head, deviceId, Uint8Array.from([0x00]));
    let sum = 0; for (const b of body) sum = (sum + b) & 0xFF;
    return concat(body, Uint8Array.from([sum, 0xFE, 0xFD]));
  }
  function parseFrame(raw) {
    if (raw.length < 5) return null;
    if (raw[0] !== 0x55 || raw[1] !== 0xAA) return null;
    if (raw[raw.length - 2] !== 0xFE || raw[raw.length - 1] !== 0xFD) return null;
    const cmd = raw[3];
    const len = raw[4];
    const data = raw.slice(5, 5 + len);
    return { cmd, len, data };
  }

  // ---- Container-Analyse (für UI-Validierung) --------------------------
  function analyzeContainer(bytes) {
    const model = td.decode(bytes.slice(0, 6)).replace(/\0+$/, '');
    const comp = bytes[6];
    const version = td.decode(bytes.slice(7, 15)).replace(/\0+$/, '');
    const be24 = o => (bytes[o] << 16) | (bytes[o + 1] << 8) | bytes[o + 2];
    const be16 = o => (bytes[o] << 8) | bytes[o + 1];
    if (model === 'T2324') {
      const unpadded = (bytes[0x84] << 24) | (bytes[0x85] << 16) | (bytes[0x86] << 8) | bytes[0x87];
      const hdrCalc = crc16xmodem(bytes.slice(0x80));
      const imgCalc = crc16xmodem(bytes.slice(0x100, 0x100 + unpadded));
      return {
        model, comp, version, kind: 'controller', target: 'controller',
        payloadOffset: 0x100, size: bytes.length,
        crcOk: (hdrCalc === be16(0x13)) && (imgCalc === be16(0xB0)),
        detail: `Controller/BLDC · HW ${td.decode(bytes.slice(0x90, 0xA0)).replace(/\xff+$/,'')} · ` +
                `hdrCRC ${be16(0x13).toString(16)}/${hdrCalc.toString(16)} · imgCRC ${be16(0xB0).toString(16)}/${imgCalc.toString(16)}`,
      };
    } else if (model === 'T2202') {
      const imgLen = be24(0x10);
      const calc = crc16xmodem(bytes.slice(0x400, 0x400 + imgLen));
      return {
        model, comp, version, kind: 'dashboard', target: 'meter',
        payloadOffset: 0x400, size: bytes.length,
        crcOk: calc === be16(0x13),
        detail: `Dashboard/Meter (RTL8762C) · imgCRC ${be16(0x13).toString(16)}/${calc.toString(16)}`,
      };
    }
    return { model, comp, version, kind: 'unknown', target: null, size: bytes.length, crcOk: false, detail: 'Unbekannter Container' };
  }

  // ---- Flasher ---------------------------------------------------------
  class NaveeFlasher {
    constructor(opts) {
      opts = opts || {};
      this.log = opts.log || (() => {});
      this.onProgress = opts.onProgress || (() => {});
      this.onState = opts.onState || (() => {});
      this.device = null; this.server = null;
      this.writeChar = null; this.notifyChar = null;
      this._waiters = [];
      this.keyIndex = 1;
      this.lastText = '';
    }

    _emit(bytes) {
      // allen Wartenden anbieten; erster passender gewinnt
      for (let i = 0; i < this._waiters.length; i++) {
        const w = this._waiters[i];
        let m = false;
        try { m = w.pred(bytes); } catch (e) { m = false; }
        if (m) { this._waiters.splice(i, 1); clearTimeout(w.timer); w.resolve(bytes); return; }
      }
    }
    _onNotify(ev) {
      const dv = ev.target.value;
      const bytes = new Uint8Array(dv.buffer, dv.byteOffset, dv.byteLength);
      // Textantworten zusammenführen (ok\r / rsq dfu_ok\r)
      const asText = td.decode(bytes);
      this.lastText = asText;
      this.log('RX', hex(bytes) + (/[\x20-\x7e]/.test(asText) ? '   "' + asText.replace(/[\r\n]/g, '·') + '"' : ''), 'rx');
      this._emit(bytes);
    }
    waitFor(pred, timeoutMs, label) {
      return new Promise((resolve, reject) => {
        const w = { pred, resolve };
        w.timer = setTimeout(() => {
          const idx = this._waiters.indexOf(w);
          if (idx >= 0) this._waiters.splice(idx, 1);
          reject(new Error('Timeout: ' + (label || 'warte auf Antwort')));
        }, timeoutMs);
        this._waiters.push(w);
      });
    }
    async _writeChunked(bytes, chunk = 20) {
      // writeValueWithoutResponse ist auf ~MTU-3 begrenzt -> fragmentieren.
      for (let off = 0; off < bytes.length; off += chunk) {
        const part = bytes.slice(off, off + chunk);
        await this.writeChar.writeValueWithoutResponse(part);
      }
    }
    async _send(bytes, note) {
      this.log('TX', hex(bytes) + (note ? '   (' + note + ')' : ''), 'tx');
      await this._writeChunked(bytes);
    }

    async connect() {
      if (!navigator.bluetooth) throw new Error('Web Bluetooth nicht verfügbar (Chrome/Edge/Opera auf Desktop oder Android nutzen).');
      this.onState('scanning');
      this.device = await navigator.bluetooth.requestDevice({
        filters: [{ services: [SERVICE_UUID] }, { namePrefix: 'NAVEE' }, { namePrefix: 'NV' }, { namePrefix: 'ST' }],
        optionalServices: [SERVICE_UUID],
      });
      this.log('BLE', 'Gerät: ' + (this.device.name || this.device.id), 'info');
      this.device.addEventListener('gattserverdisconnected', () => {
        this.log('BLE', 'Verbindung getrennt', 'warn'); this.onState('disconnected');
      });
      this.onState('connecting');
      this.server = await this.device.gatt.connect();
      const svc = await this.server.getPrimaryService(SERVICE_UUID);
      this.writeChar = await svc.getCharacteristic(WRITE_UUID);
      this.notifyChar = await svc.getCharacteristic(NOTIFY_UUID);
      await this.notifyChar.startNotifications();
      this.notifyChar.addEventListener('characteristicvaluechanged', this._onNotify.bind(this));
      this.log('BLE', 'Verbunden & Notifications aktiv', 'ok');
      this.onState('connected');
      return true;
    }
    async disconnect() {
      try { if (this.server && this.server.connected) this.server.disconnect(); } catch (e) {}
      this.onState('disconnected');
    }

    // --- Info lesen ---
    async readInfo() {
      const info = {};
      try {
        const fw = await this._cmd(0x73, null, 2500, 'read FW');
        if (fw) info.firmware = td.decode(fw.data.slice(1)).replace(/\0+/g, ' ').trim();
      } catch (e) { this.log('INFO', 'FW-Version: ' + e.message, 'warn'); }
      try {
        const sn = await this._cmd(0x74, null, 2500, 'read SN');
        if (sn) info.serial = td.decode(sn.data.slice(1)).replace(/\0+$/, '').trim();
      } catch (e) { this.log('INFO', 'Seriennummer: ' + e.message, 'warn'); }
      return info;
    }
    async _cmd(cmd, data, timeoutMs, note) {
      const frame = buildFrame(cmd, data);
      const p = this.waitFor(b => { const f = parseFrame(b); return f && f.cmd === cmd; }, timeoutMs, note || ('cmd 0x' + cmd.toString(16)));
      await this._send(frame, note);
      const resp = await p;
      return parseFrame(resp);
    }

    // --- Login-Auth (0x30/0x31) ---
    async login(deviceIdHex, keyIndex) {
      this.keyIndex = keyIndex;
      const deviceId = hexToBytes(deviceIdHex);
      if (deviceId.length !== 6) throw new Error('Device ID muss 6 Byte (12 Hex-Zeichen) sein.');
      this.log('AUTH', `Login mit Key-Index ${keyIndex}, Device-ID ${hex(deviceId)}`, 'info');
      const frame = buildAuthFrame(deviceId, keyIndex, 0);
      const p = this.waitFor(b => { const f = parseFrame(b); return f && f.cmd === 0x30; }, 4000, 'auth challenge');
      await this._send(frame, 'CMD 0x30 auth');
      const resp = parseFrame(await p);
      const errorCode = resp.data[0];
      if (errorCode !== 0) throw new Error('Login abgelehnt (errorCode=' + errorCode + (errorCode === 2 ? ', unbekanntes Gerät/Device-ID)' : ')'));
      const challenge = resp.data.slice(1);
      const answer = this._answerChallenge(challenge, resp.len);
      const p2 = this.waitFor(b => { const f = parseFrame(b); return f && f.cmd === 0x31; }, 4000, 'auth result');
      await this._send(buildFrame(0x31, answer), 'CMD 0x31 response');
      const r2 = parseFrame(await p2);
      if (r2.data[0] !== 0) throw new Error('Auth fehlgeschlagen (0x31 errorCode=' + r2.data[0] + ')');
      this.log('AUTH', 'Authentifiziert ✓', 'ok');
      return true;
    }
    // transform wie b4.a (0x30) bzw. DFUProcessor.C (ble_rand): AES-ECB verschlüsseln bzw. XOR
    _answerChallenge(challenge, lenField) {
      const key = KEYS[this.keyIndex];
      if (lenField <= 17) {
        // genau 16 Byte -> AES-Block
        const blk = challenge.length === 16 ? challenge : (() => { const t = new Uint8Array(16); t.set(challenge.slice(0, 16)); return t; })();
        return global.NaveeAES.aesEcbEncrypt(blk, key);
      }
      const flag = challenge[0];
      const rest = challenge.slice(1);
      return flag === 0 ? xorBytes(rest, key) : global.NaveeAES.aesEcbEncrypt(rest, key);
    }

    // --- DFU + XMODEM ---
    async flash(firmwareBytes, targetKey, opts) {
      opts = opts || {};
      const tgt = TARGETS[targetKey];
      if (!tgt) throw new Error('Unbekanntes Ziel: ' + targetKey);
      this.onState('flashing');
      this.log('DFU', `Ziel: ${tgt.label} → down dfu_start ${tgt.startN}`, 'info');

      // 1) dfu_start N  -> "ok\r"
      {
        const p = this.waitFor(b => td.decode(b).indexOf('ok') >= 0, 6000, 'dfu_start ok');
        await this._send(te.encode(`down dfu_start ${tgt.startN}\r`), 'dfu_start');
        await p;
        this.log('DFU', 'dfu_start bestätigt (ok)', 'ok');
      }
      // 2) ble_rand -> "ok <cipher>\r" ; dann ble_key
      {
        const p = this.waitFor(b => { const t = td.decode(b); return t.startsWith('ok ') && t.indexOf('\r') >= 0; }, 6000, 'ble_rand');
        await this._send(te.encode('down ble_rand\r'), 'ble_rand');
        const resp = await p;
        // resp: 'o','k',' ', <cipher...>, '\r'
        const i6 = resp.length - 1;                   // index des '\r'
        const totalLen = resp.length;
        let answer;
        const key = KEYS[this.keyIndex];
        if (totalLen <= 20) {
          const cipher = resp.slice(3, i6);
          const blk = cipher.length === 16 ? cipher : (() => { const t = new Uint8Array(16); t.set(cipher.slice(0, 16)); return t; })();
          answer = global.NaveeAES.aesEcbEncrypt(blk, key);
        } else {
          const flag = resp[3];
          const rest = resp.slice(4, i6);
          answer = flag === 0 ? xorBytes(rest, key) : global.NaveeAES.aesEcbEncrypt(rest, key);
        }
        // "down ble_key " + answer + "\r"
        const prefix = te.encode('down ble_key ');
        const msg = concat(prefix, answer, te.encode('\r'));
        const pk = this.waitFor(b => td.decode(b).indexOf('ok') >= 0, 6000, 'ble_key ok');
        await this._send(msg, 'ble_key');
        await pk;
        this.log('DFU', 'ble_key bestätigt (xmodemReady)', 'ok');
      }
      // 3) warte auf 'C' (0x43)
      {
        await this.waitFor(b => b.indexOf(XC) >= 0 && b.length <= 4, 8000, "XMODEM 'C'");
        this.log('DFU', "XMODEM bereit ('C')", 'ok');
      }
      // 4) XMODEM-Blöcke
      await this._xmodemSend(firmwareBytes, opts);
      // 5) EOT
      await this._sendEOT();
      // 6) Ergebnis
      const res = await this.waitFor(b => { const t = td.decode(b); return t.indexOf('rsq dfu_ok') >= 0 || t.indexOf('rsq dfu_error') >= 0; }, 15000, 'dfu result');
      const ok = td.decode(res).indexOf('rsq dfu_ok') >= 0;
      this.onState(ok ? 'done' : 'error');
      if (!ok) throw new Error('Gerät meldete rsq dfu_error');
      this.log('DFU', 'FLASH ERFOLGREICH — rsq dfu_ok ✓', 'ok');
      return true;
    }

    async _xmodemSend(fw, opts) {
      const BLK = 128;
      const total = Math.ceil(fw.length / BLK);
      let seq = 0;
      for (let i = 0; i < total; i++) {
        let data = fw.slice(i * BLK, i * BLK + BLK);
        if (data.length < BLK) { const t = new Uint8Array(BLK).fill(SUB); t.set(data); data = t; }
        seq = (seq + 1) % 256; if (seq === 0) seq = 1;
        const crc = crc16xmodem(data);
        const block = concat(Uint8Array.from([SOH, seq, (~seq) & 0xFF]), data, Uint8Array.from([(crc >> 8) & 0xFF, crc & 0xFF]));

        let ok = false;
        for (let retry = 0; retry < 5 && !ok; retry++) {
          const p = this.waitFor(b => b.indexOf(ACK) >= 0 || b.indexOf(NAK) >= 0 || b.indexOf(CAN) >= 0, 3000, 'ACK block ' + (i + 1));
          await this._writeChunked(block);
          let resp;
          try { resp = await p; } catch (e) { this.log('XMODEM', `Block ${i + 1}: Timeout (retry ${retry + 1})`, 'warn'); continue; }
          if (resp.indexOf(CAN) >= 0) throw new Error('XMODEM abgebrochen (CAN) bei Block ' + (i + 1));
          if (resp.indexOf(NAK) >= 0 && resp.indexOf(ACK) < 0) { this.log('XMODEM', `Block ${i + 1}: NAK (retry ${retry + 1})`, 'warn'); await sleep(200); continue; }
          ok = true;
        }
        if (!ok) throw new Error('Block ' + (i + 1) + ' endgültig fehlgeschlagen');
        this.onProgress({ block: i + 1, total, pct: ((i + 1) / total) * 100 });
      }
      this.log('XMODEM', `Alle ${total} Blöcke gesendet`, 'ok');
    }
    async _sendEOT() {
      for (let i = 0; i < 6; i++) {
        const p = this.waitFor(b => b.indexOf(ACK) >= 0, 2000, 'EOT ack').catch(() => null);
        await this._writeChunked(Uint8Array.from([EOT]));
        const r = await p;
        if (r) { this.log('DFU', 'EOT bestätigt', 'ok'); return; }
        await sleep(300);
      }
      this.log('DFU', 'EOT ohne ACK — warte auf Geräte-Ergebnis', 'warn');
    }
  }

  global.NaveeProto = {
    SERVICE_UUID, WRITE_UUID, NOTIFY_UUID, KEYS, TARGETS,
    crc16xmodem, analyzeContainer, buildFrame, parseFrame, hex, hexToBytes,
    NaveeFlasher,
  };
})(window);
