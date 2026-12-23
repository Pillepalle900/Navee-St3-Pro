// app.js — UI-Verdrahtung für den Navee ST3 Pro Flasher.
(function () {
  'use strict';
  const P = window.NaveeProto;
  const $ = s => document.querySelector(s);

  if (!navigator.bluetooth) $('#nosupport').classList.remove('hide');

  const logEl = $('#log');
  function log(tag, msg, cls) {
    const span = document.createElement('div');
    const c = { tx: 'ltx', rx: 'lrx', ok: 'lok', warn: 'lwarn', err: 'lerr', info: 'linfo' }[cls] || 'lg';
    const t = new Date().toLocaleTimeString();
    span.innerHTML = `<span class="lg">${t}</span> <span class="${c}">[${tag}]</span> ${escapeHtml(msg)}`;
    logEl.appendChild(span);
    logEl.scrollTop = logEl.scrollHeight;
  }
  function escapeHtml(s) { return String(s).replace(/[&<>]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c])); }

  let flasher = null;
  let selectedTarget = null;
  let fwBytes = null;
  let fwInfo = null;

  function setProgress(pct, txt) { $('#prog').style.width = pct + '%'; $('#progTxt').textContent = txt || ''; }

  function makeFlasher() {
    return new P.NaveeFlasher({
      log,
      onProgress: p => setProgress(p.pct, `Block ${p.block}/${p.total} — ${p.pct.toFixed(1)}%`),
      onState: st => {
        const map = {
          scanning: 'Suche Geräte…', connecting: 'Verbinde…', connected: 'Verbunden ✓',
          disconnected: 'Getrennt.', flashing: 'Flashe…', done: 'Fertig ✓', error: 'Fehler',
        };
        $('#connStatus').textContent = map[st] || st;
        const conn = (st === 'connected' || st === 'flashing' || st === 'done' || st === 'error');
        $('#btnDisconnect').disabled = !conn;
        $('#btnInfo').disabled = !conn;
        updateFlashBtn();
        if (st === 'disconnected') { $('#deviceInfo').textContent = ''; }
      },
    });
  }

  function updateFlashBtn() {
    const connected = flasher && flasher.server && flasher.server.connected;
    $('#btnFlash').disabled = !(connected && selectedTarget && fwBytes && fwInfo);
  }

  // --- Verbinden ---
  $('#btnConnect').onclick = async () => {
    try {
      flasher = makeFlasher();
      await flasher.connect();
      $('#btnConnect').disabled = true;
      const d = flasher.device;
      $('#deviceInfo').innerHTML = `Gerät: <b>${escapeHtml(d.name || d.id)}</b>`;
    } catch (e) {
      log('BLE', 'Verbindung fehlgeschlagen: ' + e.message, 'err');
      $('#btnConnect').disabled = false;
    }
  };
  $('#btnDisconnect').onclick = async () => {
    if (flasher) await flasher.disconnect();
    $('#btnConnect').disabled = false;
  };
  $('#btnInfo').onclick = async () => {
    try {
      log('INFO', 'Lese Geräteinformationen…', 'info');
      const info = await flasher.readInfo();
      let html = flasher.device ? `Gerät: <b>${escapeHtml(flasher.device.name || flasher.device.id)}</b><br>` : '';
      if (info.firmware) html += `Firmware: <b>${escapeHtml(info.firmware)}</b><br>`;
      if (info.serial) html += `Seriennummer: <b>${escapeHtml(info.serial)}</b>`;
      $('#deviceInfo').innerHTML = html || 'Keine Info gelesen.';
    } catch (e) { log('INFO', e.message, 'err'); }
  };

  // --- Ziel-Auswahl ---
  document.querySelectorAll('.tgt').forEach(el => {
    el.onclick = () => {
      document.querySelectorAll('.tgt').forEach(t => t.classList.remove('sel'));
      el.classList.add('sel');
      selectedTarget = el.dataset.target;
      // Key-Index-Default: Werks-Default 0 für Controller empfohlen? beides erlaubt.
      checkMatch();
      updateFlashBtn();
    };
  });

  // --- Firmware laden ---
  const drop = $('#drop'), fileInput = $('#file');
  $('#pick').onclick = e => { e.preventDefault(); fileInput.click(); };
  fileInput.onchange = e => { if (e.target.files[0]) loadFirmware(e.target.files[0]); };
  ['dragenter', 'dragover'].forEach(ev => drop.addEventListener(ev, e => { e.preventDefault(); drop.classList.add('hl'); }));
  ['dragleave', 'drop'].forEach(ev => drop.addEventListener(ev, e => { e.preventDefault(); drop.classList.remove('hl'); }));
  drop.addEventListener('drop', e => { if (e.dataTransfer.files[0]) loadFirmware(e.dataTransfer.files[0]); });

  async function loadFirmware(file) {
    const buf = new Uint8Array(await file.arrayBuffer());
    fwBytes = buf;
    try { fwInfo = P.analyzeContainer(buf); }
    catch (e) { fwInfo = null; $('#fwInfo').innerHTML = `<span class="err">Analyse fehlgeschlagen: ${escapeHtml(e.message)}</span>`; updateFlashBtn(); return; }
    renderFwInfo(file.name);
    // Ziel automatisch vorwählen
    if (fwInfo.target) {
      document.querySelectorAll('.tgt').forEach(t => {
        t.classList.toggle('sel', t.dataset.target === fwInfo.target);
        if (t.dataset.target === fwInfo.target) selectedTarget = fwInfo.target;
      });
    }
    checkMatch();
    updateFlashBtn();
  }

  function renderFwInfo(name) {
    const i = fwInfo;
    const crcPill = i.crcOk ? '<span class="pill g">CRC gültig</span>' : '<span class="pill r">CRC UNGÜLTIG</span>';
    const blocks = Math.ceil(i.size / 128);
    $('#fwInfo').innerHTML =
      `<div class="row" style="justify-content:space-between">
        <div><b>${escapeHtml(name)}</b> ${crcPill}</div>
        <div class="mut">${i.size.toLocaleString('de-DE')} B · ${blocks} XMODEM‑Blöcke</div>
      </div>
      <div class="mut" style="font-size:13px;margin-top:6px">
        Modell <code>${escapeHtml(i.model)}</code> · Version <code>${escapeHtml(i.version)}</code> ·
        Typ: <b>${escapeHtml(i.kind)}</b><br>${escapeHtml(i.detail)}
      </div>
      <div id="matchMsg" style="margin-top:8px"></div>`;
  }

  function checkMatch() {
    const m = document.getElementById('matchMsg');
    if (!m || !fwInfo) return;
    if (!fwInfo.crcOk) { m.innerHTML = '<span class="warn" style="display:block">⚠ CRC‑Prüfsumme ungültig — Datei beschädigt oder falsch signiert. <b>Nicht flashen.</b></span>'; return; }
    if (selectedTarget && fwInfo.target && selectedTarget !== fwInfo.target) {
      m.innerHTML = `<span class="warn" style="display:block">⚠ <b>Ziel passt nicht zur Datei!</b> Datei ist für <b>${escapeHtml(fwInfo.target)}</b> (${escapeHtml(fwInfo.model)}), gewählt ist <b>${escapeHtml(selectedTarget)}</b>. Falsches Image kann bricken.</span>`;
    } else {
      m.innerHTML = '<span class="ok">✓ Datei &amp; Ziel passen zusammen.</span>';
    }
  }

  // --- Flashen ---
  $('#btnClear').onclick = () => { logEl.innerHTML = ''; };
  $('#btnFlash').onclick = async () => {
    if (!confirm('Firmware wirklich flashen?\n\nFalsche oder unterbrochene Flashes können den Scooter dauerhaft beschädigen. Akku geladen? Scooter nah am Gerät?')) return;
    const keyIndex = parseInt($('#keyIdx').value, 10);
    const doLogin = $('#doLogin').checked;
    const devId = $('#devId').value.trim();

    $('#btnFlash').disabled = true;
    setProgress(0, '');
    $('#flashStatus').textContent = 'Flashe…';
    try {
      flasher.keyIndex = keyIndex;
      if (doLogin) {
        if (!devId) throw new Error('Login aktiviert, aber keine Device‑ID angegeben.');
        await flasher.login(devId, keyIndex);
      } else {
        log('AUTH', `Login übersprungen — nutze Key‑Index ${keyIndex} direkt für DFU‑Handshake.`, 'warn');
      }
      const t0 = performance.now();
      await flasher.flash(fwBytes, selectedTarget, { keyIndex });
      const secs = ((performance.now() - t0) / 1000).toFixed(1);
      $('#flashStatus').innerHTML = `<span class="ok">Flash erfolgreich (${secs}s)</span>`;
      setProgress(100, 'Fertig ✓');
    } catch (e) {
      log('FLASH', 'Abgebrochen: ' + e.message, 'err');
      $('#flashStatus').innerHTML = `<span class="err">Fehler: ${escapeHtml(e.message)}</span>`;
    } finally {
      $('#btnFlash').disabled = false;
      updateFlashBtn();
    }
  };

  log('SYS', 'Flasher geladen. 1) Verbinden 2) Ziel 3) Firmware 4) Flashen.', 'info');
})();
