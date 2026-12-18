// Added by Shelf Sync for Windows to the Shelf pages in its file window.
// Uses functions the app provides: shelfDesk_info, shelfDesk_switch,
// shelfDesk_openSync and shelfDesk_token. Does nothing in a normal browser.
(function () {
  'use strict';
  if (window.__shelfDesk || typeof window.shelfDesk_info !== 'function') return;
  window.__shelfDesk = true;

  // Sign in automatically with the app's saved login.
  (async () => {
    try {
      const me = await (await fetch('/api/me', { credentials: 'same-origin' })).json();
      if (me.app !== 'shelf' || me.authed || sessionStorage.getItem('shelfDeskTried')) return;
      const t = await window.shelfDesk_token(location.origin);
      if (!t) return;
      sessionStorage.setItem('shelfDeskTried', '1');
      document.cookie = 'shelf=' + t + '; path=/; SameSite=Lax' + (location.protocol === 'https:' ? '; Secure' : '');
      location.reload();
    } catch (e) { /* not a Shelf page */ }
  })();

  const css = `
  #shelfDesk { display: flex; align-items: center; gap: 8px; margin-right: 6px; position: relative; flex: none; }
  #shelfDesk img { width: 28px; height: 28px; }
  #shelfDesk b { font-size: 17px; }
  #shelfDesk .sd-pill { height: 30px; padding: 0 12px; border-radius: 15px; max-width: 240px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  #shelfDesk .sd-menu { position: absolute; top: 38px; left: 0; z-index: 100; min-width: 250px; background: var(--panel, #fff); color: var(--text, #111);
    border: 1px solid var(--line, #ccc); border-radius: 10px; box-shadow: 0 10px 30px rgba(0,0,0,.3); padding: 6px; }
  #shelfDesk .sd-menu button { display: block; width: 100%; text-align: left; border: 0; background: none; height: 34px; border-radius: 6px; padding: 0 10px; }
  #shelfDesk .sd-menu button:hover { background: var(--raise, #eee); }
  #shelfDesk .sd-ck { display: inline-block; width: 1.4em; }
  #shelfDesk .sd-menu hr { border: 0; border-top: 1px solid var(--line, #ccc); margin: 6px 0; }
  #shelfDeskSync svg { width: 18px; height: 18px; fill: none; stroke: currentColor; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }`;
  const logo = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" rx="11" fill="#1a1d20"/><path fill="#e0a23a" d="M9 15a4 4 0 0 1 4-4h8l4 4h10a4 4 0 0 1 4 4v14a4 4 0 0 1-4 4H13a4 4 0 0 1-4-4z"/><path fill="#1a1d20" d="M24 18.5l7 7h-4.5v7h-5v-7H17z"/></svg>');
  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  async function mount() {
    const top = document.getElementById('top'), crumbs = document.getElementById('crumbs'), tools = document.getElementById('tools');
    if (!top || !crumbs || document.getElementById('shelfDesk')) return;
    const style = document.createElement('style');
    style.textContent = css;
    document.head.append(style);
    let info = { servers: [], current: 0 };
    try { info = JSON.parse(await window.shelfDesk_info()); } catch (e) {}
    const cur = info.servers.find(s => s.id === info.current);
    const box = document.createElement('div');
    box.id = 'shelfDesk';
    box.innerHTML = `<img alt="" src="${logo}"><b>Shelf</b><button class="sd-pill" aria-haspopup="menu" title="Switch servers">${esc(cur ? cur.label : 'Server')} ▾</button><div class="sd-menu" hidden></div>`;
    top.insertBefore(box, crumbs);
    const pill = box.querySelector('.sd-pill'), menu = box.querySelector('.sd-menu');
    pill.addEventListener('click', e => {
      e.stopPropagation();
      if (!menu.hidden) { menu.hidden = true; return; }
      menu.innerHTML = info.servers.map(s => `<button data-id="${s.id}" role="menuitemradio" aria-checked="${s.id === info.current}"><span class="sd-ck" aria-hidden="true">${s.id === info.current ? '✓' : ''}</span>${esc(s.label)}</button>`).join('')
        + '<hr><button data-act="manage">Add or manage servers…</button>';
      menu.hidden = false;
    });
    menu.addEventListener('click', e => {
      const b = e.target.closest('button');
      if (!b) return;
      menu.hidden = true;
      if (b.dataset.id) window.shelfDesk_switch(+b.dataset.id);
      else window.shelfDesk_openSync();
    });
    document.addEventListener('click', () => { menu.hidden = true; });
    if (tools) {
      const sync = document.createElement('button');
      sync.id = 'shelfDeskSync';
      sync.className = 'icon';
      sync.title = 'Sync folders';
      sync.setAttribute('aria-label', 'Sync folders');
      sync.innerHTML = '<svg viewBox="0 0 24 24"><path d="M20 11a8 8 0 0 0-14.3-4.9L4 8"/><path d="M4 3v5h5"/><path d="M4 13a8 8 0 0 0 14.3 4.9L20 16"/><path d="M20 21v-5h-5"/></svg>';
      sync.addEventListener('click', () => window.shelfDesk_openSync());
      tools.prepend(sync);
    }
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', mount);
  else mount();
})();
