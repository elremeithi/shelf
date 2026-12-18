'use strict';
// Shelf Sync settings page. Talks to the app on 127.0.0.1 with the key from the URL.
const $ = s => document.querySelector(s);
const KEY = new URLSearchParams(location.hash.slice(1)).get('k') || '';
let st = { servers: [], pairs: [] };

async function api(method, path, body) {
  const res = await fetch(path, { method, headers: { 'X-Key': KEY, 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body) });
  const j = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(j.error || 'HTTP ' + res.status);
  return j;
}
const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const ago = t => { if (!t) return 'never'; const s = (Date.now() - t) / 1000; return s < 60 ? 'just now' : s < 3600 ? Math.floor(s / 60) + ' min ago' : s < 86400 ? Math.floor(s / 3600) + ' h ago' : Math.floor(s / 86400) + ' d ago'; };
const size = n => { if (n < 1000) return n + ' B'; const u = ['kB', 'MB', 'GB', 'TB']; let i = -1; do { n /= 1000; i++; } while (n >= 1000 && i < 3); return (n < 10 ? n.toFixed(1) : Math.round(n)) + ' ' + u[i]; };
const every = m => m <= 0 ? 'Only when started' : m < 60 ? `Every ${m} minutes` : m === 60 ? 'Every hour' : m < 1440 ? `Every ${m / 60} hours` : 'Once a day';

function ask(title, text, ok, value) {
  const d = $('#askDlg');
  $('#askTitle').textContent = title;
  $('#askText').textContent = text;
  $('#askOk').textContent = ok;
  $('#askInput').hidden = value === undefined;
  $('#askInput').value = value || '';
  d.returnValue = '';
  d.showModal();
  return new Promise(r => d.addEventListener('close', () => r(d.returnValue === 'ok' ? (value === undefined ? true : $('#askInput').value.trim()) : null), { once: true }));
}

// ---- state and rendering -------------------------------------------------

let sig = '';
async function refresh() {
  try { st = await api('GET', '/api/state'); } catch (e) { return; }
  const s = JSON.stringify(st);
  if (s === sig) return;
  sig = s;
  render();
}

function render() {
  const cur = st.servers ? st.servers.find(s => s.current) : null;
  $('#srvName').textContent = cur ? cur.label : 'No server';
  $('#filesBtn').hidden = !cur || !st.canOpenFiles;
  $('#welcome').hidden = !!(st.servers && st.servers.length);
  $('#syncs').hidden = $('#settings').hidden = !$('#welcome').hidden;
  $('#settings').hidden = $('#settings').hidden || !st.canAutostart;
  $('#autostart').checked = !!st.autostart;
  $('#ver').textContent = 'Shelf Sync for Windows ' + (st.version || '');
  const many = (st.servers || []).length > 1;
  const list = $('#pairs');
  list.innerHTML = '';
  for (const p of st.pairs || []) {
    const c = document.createElement('div');
    c.className = 'card pair';
    let status, bad = false, bar = '';
    if (p.live) {
      status = p.live.status + (p.live.total > 0 ? `\n${size(p.live.done)} of ${size(p.live.total)}` : '');
      bar = `<progress ${p.live.total > 0 ? `value="${p.live.done}" max="${p.live.total}"` : ''}></progress>`;
    } else if (p.pending) {
      status = 'Waiting to start…';
      bar = '<progress></progress>';
    } else {
      status = p.lastRun ? `Last sync ${ago(p.lastRun)}: ${p.lastResult}` : 'Not synced yet';
      bad = p.lastRun && !p.lastOk;
    }
    const running = p.live || p.pending;
    c.innerHTML = `<div class="name">${esc(p.local)}</div>
      <div class="to">→ ${esc(p.remote)} on the server${many ? ' <b>' + esc(p.serverLabel) + '</b>' : ''}</div>
      <div class="dim small">${p.mode === 'move' ? 'Move to server' : 'Two-way'} · ${every(p.interval)}</div>
      <div class="status ${bad ? 'bad' : 'dim'}">${esc(status)}</div>${bar}
      <div class="btns"><button data-edit="${p.id}">Settings</button><button class="primary" data-run="${p.id}" data-mode="${p.mode}">${running ? 'Stop' : 'Sync now'}</button></div>`;
    list.append(c);
  }
  if (!(st.pairs || []).length) list.innerHTML = '<div class="card dim">No sync folders yet. Pair a folder on this PC with a folder on your Shelf server.</div>';
}

$('#pairs').addEventListener('click', async e => {
  const run = e.target.closest('[data-run]'), edit = e.target.closest('[data-edit]');
  if (edit) return pairDialog(st.pairs.find(p => p.id === +edit.dataset.edit));
  if (!run) return;
  const id = +run.dataset.run;
  if (run.textContent === 'Stop') { await api('POST', '/api/stop', { id }); return refresh(); }
  if (run.dataset.mode === 'move' && !await ask('Move files to the server?', 'Each file is uploaded and removed from this PC only after the server confirms it has an identical copy.', 'Move')) return;
  await api('POST', '/api/sync', { id });
  refresh();
});
$('#syncAll').addEventListener('click', async () => { await api('POST', '/api/sync', { id: -1 }); refresh(); });
$('#autostart').addEventListener('change', async e => {
  try { await api('POST', '/api/autostart', { on: e.target.checked }); } catch (err) { alert(err.message); }
  refresh();
});
$('#filesBtn').addEventListener('click', () => api('POST', '/api/open-files', {}));

// ---- server dropdown -------------------------------------------------------

$('#srvBtn').addEventListener('click', e => {
  e.stopPropagation();
  const m = $('#srvMenu');
  if (!m.hidden) { m.hidden = true; return; }
  m.innerHTML = (st.servers || []).map(s => `<button data-srv="${s.id}" role="menuitemradio" aria-checked="${s.current}"><span class="ck" aria-hidden="true">${s.current ? '✓' : ''}</span>${esc(s.label)}</button>`).join('')
    + ((st.servers || []).length ? '<hr>' : '')
    + '<button data-act="add">Add a server…</button>'
    + (st.servers && st.servers.length ? '<button data-act="edit">Edit this server…</button><button data-act="remove" class="danger">Remove this server…</button>' : '');
  m.hidden = false;
});
document.addEventListener('click', () => { $('#srvMenu').hidden = true; });
$('#srvMenu').addEventListener('click', async e => {
  const b = e.target.closest('button');
  if (!b) return;
  const cur = st.servers.find(s => s.current);
  if (b.dataset.srv) { await api('POST', '/api/server/current', { id: +b.dataset.srv }); return refresh(); }
  if (b.dataset.act === 'add') return serverDialog(null);
  if (b.dataset.act === 'edit') return serverDialog(cur);
  if (b.dataset.act === 'remove' && cur) {
    const n = st.pairs.filter(p => p.server === cur.id).length;
    if (await ask(`Remove ${cur.label}?`, `The app forgets this server and its login${n ? ` and its ${n} sync folder${n > 1 ? 's' : ''}` : ''}. No files are deleted, on this PC or the server.`, 'Remove')) {
      await api('POST', '/api/server/remove', { id: cur.id });
      refresh();
    }
  }
});
$('#welcomeAdd').addEventListener('click', () => serverDialog(null));

function serverDialog(s) {
  $('#srvTitle').textContent = s ? 'Edit server' : 'Add a server';
  $('#sOk').textContent = s ? 'Save' : 'Connect';
  $('#sName').value = s ? s.name : '';
  $('#sUrl').value = s ? s.url : '';
  $('#sUser').value = s ? s.user : '';
  $('#sPass').value = '';
  $('#sPass').placeholder = s ? 'leave empty to keep it' : '';
  $('#sErr').textContent = '';
  $('#srvForm').dataset.id = s ? s.id : 0;
  $('#srvDlg').showModal();
}
$('#srvForm').addEventListener('submit', async e => {
  if (e.submitter && e.submitter.value === 'cancel') return;
  e.preventDefault();
  $('#sErr').textContent = 'Connecting…';
  try {
    await api('POST', '/api/server/save', { id: +$('#srvForm').dataset.id, name: $('#sName').value, url: $('#sUrl').value, user: $('#sUser').value, pass: $('#sPass').value });
    $('#srvDlg').close();
    await refresh();
    if (st.canOpenFiles && !+$('#srvForm').dataset.id) api('POST', '/api/open-files', {});
  } catch (err) { $('#sErr').textContent = err.message; }
});

// ---- sync folder editor ----------------------------------------------------

let editing = null;
function pairDialog(p) {
  editing = p || null;
  const cur = st.servers.find(s => s.current);
  $('#pairTitle').textContent = p ? 'Sync settings' : 'New sync folder';
  $('#pServer').innerHTML = st.servers.map(s => `<option value="${s.id}">${esc(s.label)}</option>`).join('');
  $('#pServer').value = p ? p.server : cur ? cur.id : '';
  $('#pLocal').value = p ? p.local : '';
  $('#pRemote').value = p ? p.remote : '';
  document.querySelector(`input[name=mode][value="${p ? p.mode : 'two-way'}"]`).checked = true;
  $('#pInterval').value = String(p ? p.interval : 60);
  $('#pBrowse').hidden = !st.canPickFolder;
  $('#pRemove').hidden = $('#pForget').hidden = !p;
  $('#pErr').textContent = '';
  $('#pairDlg').showModal();
}
$('#addPair').addEventListener('click', () => pairDialog(null));
$('#pBrowse').addEventListener('click', async () => {
  try {
    const r = await api('POST', '/api/pick-folder', {});
    if (r.path) {
      $('#pLocal').value = r.path;
      if (!$('#pRemote').value) $('#pRemote').value = '/PC/' + r.path.split(/[\\/]/).filter(Boolean).pop();
    }
  } catch (err) { $('#pErr').textContent = err.message; }
});
$('#pairForm').addEventListener('submit', async e => {
  if (e.submitter && e.submitter.value === 'cancel') return;
  e.preventDefault();
  const mode = document.querySelector('input[name=mode]:checked').value;
  const interval = +$('#pInterval').value;
  if (mode === 'move' && interval > 0 && (!editing || editing.mode !== 'move') &&
      !await ask('Move files automatically?', `${every(interval)}, files in this folder will be uploaded and then removed from this PC once the server confirms it has them.`, 'Yes')) return;
  try {
    await api('POST', '/api/pair/save', { id: editing ? editing.id : 0, server: +$('#pServer').value, local: $('#pLocal').value, remote: $('#pRemote').value, mode, interval });
    $('#pairDlg').close();
    refresh();
  } catch (err) { $('#pErr').textContent = err.message; }
});
$('#pRemove').addEventListener('click', async () => {
  if (!editing || !await ask('Remove this sync?', 'Only the pairing is removed. No files are deleted on this PC or the server.', 'Remove')) return;
  await api('POST', '/api/pair/remove', { id: editing.id });
  $('#pairDlg').close();
  refresh();
});
$('#pForget').addEventListener('click', async () => {
  if (!editing || !await ask('Forget sync history?', 'The next two-way sync compares both folders from scratch: files deleted on one side since earlier syncs are copied back from the other. Nothing is deleted.', 'Forget')) return;
  await api('POST', '/api/pair/forget', { id: editing.id });
});

// Server folder browser.
let rPath = '/';
async function rLoad(p) {
  rPath = p;
  $('#rPath').textContent = p;
  $('#rList').innerHTML = '<li class="dim">Loading…</li>';
  try {
    const r = await api('GET', `/api/remote/ls?server=${+$('#pServer').value}&p=${encodeURIComponent(p)}`);
    rPath = r.path;
    $('#rPath').textContent = r.path + (r.missing ? '  (does not exist yet; created when you sync)' : '');
    const up = r.path !== '/' ? '<li data-up="1">‹ Up</li>' : '';
    $('#rList').innerHTML = up + r.dirs.sort((a, b) => a.localeCompare(b)).map(d => `<li data-dir="${esc(d)}">📁 ${esc(d)}</li>`).join('');
  } catch (err) { $('#rList').innerHTML = `<li class="err">${esc(err.message)}</li>`; }
}
$('#pRemoteBrowse').addEventListener('click', () => {
  const d = $('#rDlg');
  d.returnValue = '';
  d.showModal();
  rLoad($('#pRemote').value || '/');
  d.addEventListener('close', () => { if (d.returnValue === 'ok') $('#pRemote').value = rPath; }, { once: true });
});
$('#rList').addEventListener('click', e => {
  const li = e.target.closest('li');
  if (!li) return;
  if (li.dataset.up) rLoad(rPath.replace(/\/[^/]+$/, '') || '/');
  else if (li.dataset.dir) rLoad((rPath === '/' ? '' : rPath) + '/' + li.dataset.dir);
});
$('#rNew').addEventListener('click', async () => {
  const name = await ask('New folder in ' + rPath, '', 'Create', '');
  if (!name || name.includes('/')) return;
  try {
    const r = await api('POST', '/api/remote/mkdir', { server: +$('#pServer').value, path: (rPath === '/' ? '' : rPath) + '/' + name });
    rLoad(r.path);
  } catch (err) { alert(err.message); }
});

refresh();
setInterval(refresh, 800);
