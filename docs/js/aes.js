// Minimal AES-128 ECB single-block encrypt (pure JS, no deps).
// Nur Verschlüsselung eines 16-Byte-Blocks wird benötigt (Navee ble_rand/0x30-Challenge).
// Entsprict javax.crypto "AES/ECB/NoPadding", Cipher.ENCRYPT_MODE (= com.uz.navee.utils.f.f).
(function (global) {
  const SBOX = (function () {
    const p = [], q = [];
    let x = 1, y = 1;
    // generate SBOX via log/exp in GF(2^8)
    const sbox = new Uint8Array(256);
    // simpler: hardcode generation
    const mulGF = (a, b) => {
      let r = 0;
      for (let i = 0; i < 8; i++) {
        if (b & 1) r ^= a;
        const hi = a & 0x80;
        a = (a << 1) & 0xff;
        if (hi) a ^= 0x1b;
        b >>= 1;
      }
      return r;
    };
    // build inverse table
    const inv = new Uint8Array(256);
    for (let i = 1; i < 256; i++) {
      for (let j = 1; j < 256; j++) {
        if (mulGF(i, j) === 1) { inv[i] = j; break; }
      }
    }
    for (let i = 0; i < 256; i++) {
      let s = inv[i];
      let xf = s;
      for (let c = 0; c < 4; c++) {
        s = ((s << 1) | (s >> 7)) & 0xff;
        xf ^= s;
      }
      xf ^= 0x63;
      sbox[i] = xf;
    }
    return sbox;
  })();

  const RCON = [0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1b, 0x36];

  function keyExpansion(key) {
    // key: Uint8Array(16) -> 176 bytes (44 words)
    const w = new Uint8Array(176);
    w.set(key.subarray(0, 16), 0);
    let bytesGen = 16, rconIdx = 0;
    const t = new Uint8Array(4);
    while (bytesGen < 176) {
      for (let i = 0; i < 4; i++) t[i] = w[bytesGen - 4 + i];
      if (bytesGen % 16 === 0) {
        // rotate
        const tmp = t[0]; t[0] = t[1]; t[1] = t[2]; t[2] = t[3]; t[3] = tmp;
        for (let i = 0; i < 4; i++) t[i] = SBOX[t[i]];
        t[0] ^= RCON[rconIdx++];
      }
      for (let i = 0; i < 4; i++) {
        w[bytesGen] = w[bytesGen - 16] ^ t[i];
        bytesGen++;
      }
    }
    return w;
  }

  function xtime(a) { return ((a << 1) ^ ((a & 0x80) ? 0x1b : 0)) & 0xff; }
  function mul(a, b) {
    let r = 0;
    while (b) {
      if (b & 1) r ^= a;
      a = xtime(a);
      b >>= 1;
    }
    return r & 0xff;
  }

  function encryptBlock(block16, key16) {
    const rk = keyExpansion(key16);
    const s = new Uint8Array(16);
    s.set(block16.subarray(0, 16));
    // initial AddRoundKey
    for (let i = 0; i < 16; i++) s[i] ^= rk[i];
    for (let round = 1; round <= 10; round++) {
      // SubBytes
      for (let i = 0; i < 16; i++) s[i] = SBOX[s[i]];
      // ShiftRows (column-major state: s[r + 4c])
      let tmp;
      // row1 shift left 1
      tmp = s[1]; s[1] = s[5]; s[5] = s[9]; s[9] = s[13]; s[13] = tmp;
      // row2 shift left 2
      tmp = s[2]; s[2] = s[10]; s[10] = tmp;
      tmp = s[6]; s[6] = s[14]; s[14] = tmp;
      // row3 shift left 3 (= right 1)
      tmp = s[15]; s[15] = s[11]; s[11] = s[7]; s[7] = s[3]; s[3] = tmp;
      // MixColumns (skip on last round)
      if (round !== 10) {
        for (let c = 0; c < 4; c++) {
          const i = c * 4;
          const a0 = s[i], a1 = s[i + 1], a2 = s[i + 2], a3 = s[i + 3];
          s[i]     = (mul(a0, 2) ^ mul(a1, 3) ^ a2 ^ a3) & 0xff;
          s[i + 1] = (a0 ^ mul(a1, 2) ^ mul(a2, 3) ^ a3) & 0xff;
          s[i + 2] = (a0 ^ a1 ^ mul(a2, 2) ^ mul(a3, 3)) & 0xff;
          s[i + 3] = (mul(a0, 3) ^ a1 ^ a2 ^ mul(a3, 2)) & 0xff;
        }
      }
      // AddRoundKey
      for (let i = 0; i < 16; i++) s[i] ^= rk[round * 16 + i];
    }
    return s;
  }

  // ECB encrypt arbitrary length (multiple of 16). Challenges sind i.d.R. 16 Byte.
  function aesEcbEncrypt(data, key) {
    const out = new Uint8Array(data.length);
    for (let off = 0; off < data.length; off += 16) {
      const blk = encryptBlock(data.subarray(off, off + 16), key);
      out.set(blk, off);
    }
    return out;
  }

  global.NaveeAES = { encryptBlock, aesEcbEncrypt };
})(window);
