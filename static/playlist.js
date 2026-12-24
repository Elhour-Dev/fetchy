/* Fetchy playlists (desktop app only): video list, selection and download queue. */
(function () {
  'use strict';

  const F = window.Fetchy;
  const panel = document.getElementById('playlistPanel');
  if (!F || !panel) return;

  const PAGE = 100;                      // rows shown at a time ("Load more" adds another page)
  const KBPS = { best: 4500, 1080: 4000, 720: 2200, 480: 1200, audio: 192 };   // rough, for the size estimate
  const QUALITIES = [['best', 'Best quality'], ['1080', '1080p'], ['720', '720p'], ['480', '480p'], ['audio', 'Audio only (MP3)']];
  const OPEN = ['queued', 'starting', 'downloading', 'processing', 'paused'];
  const LABEL = { queued: 'Waiting', starting: 'Starting…', processing: 'Finishing up…', paused: 'Paused', done: 'Done', cancelled: 'Cancelled' };

  const st = { seq: 0, id: null, title: '', uploader: '', capped: false, cap: 0, entries: [], selected: new Set(), filter: '', shown: PAGE, rows: new Map(), timer: null, status: null, ui: {} };

  function h(tag, cls, text) {
    const el = document.createElement(tag);
    if (cls) el.className = cls;
    if (text != null) el.textContent = text;
    return el;
  }

  function button(label, onClick, cls) {
    const el = h('button', cls || 'btn small', label);
    el.type = 'button';
    el.addEventListener('click', onClick);
    return el;
  }

  function quality() {
    try { return localStorage.getItem('fetchly-playlist-quality') || 'best'; } catch (_) { return 'best'; }
  }

  // ---------------------------------------------------------------------
  // Opening a link
  // ---------------------------------------------------------------------
  function open(url, singleVideo) {
    let u;
    try { u = new URL(url); } catch (_) { return false; }
    if (!u.searchParams.has('list') && !/\/playlist/.test(u.pathname)) return false;
    const hasVideo = u.searchParams.has('v') || (u.hostname === 'youtu.be' && u.pathname.length > 1);
    st.seq += 1;
    stopPolling();
    F.setVideoPhase('playlist');
    if (!hasVideo) { load(url); return true; }

    const box = h('div', 'panel card');
    box.append(h('h2', '', 'This link has a video and a playlist'), h('p', 'hint', 'What do you want to download?'));
    const row = h('div', 'row-btns');
    row.append(button('This video only', singleVideo, 'btn'), button('Whole playlist', () => load(url), 'btn'));
    box.append(row);
    panel.replaceChildren(box);
    return true;
  }

  async function load(url) {
    const seq = ++st.seq;
    const wait = h('div', 'wait');
    wait.innerHTML = '<div class="fetching" aria-hidden="true"><span><i class="ball"></i></span></div>';
    wait.append(h('p', '', 'Fetching playlist…'), h('p', 'hint', 'Big playlists can take a few seconds'));
    panel.replaceChildren(wait);
    try {
      const r = await F.api('/api/playlist/info', { method: 'POST', body: { url }, timeout: 250000 });
      if (seq !== st.seq) return;
      Object.assign(st, { id: r.id, title: r.title, uploader: r.uploader, capped: r.capped, cap: r.cap, entries: r.entries, filter: '', shown: PAGE, status: null });
      st.selected = new Set(r.entries.map((e) => e.n));
      renderSelect();
    } catch (error) {
      if (seq !== st.seq) return;
      const message = error.message || 'Could not load this playlist.';
      const box = h('div', 'problem');
      box.append(h('h2', '', "Couldn't load that playlist"), h('p', '', message));
      const row = h('div', 'row-btns');
      row.append(button('Try again', () => load(url), 'btn'));
      box.append(row);
      panel.replaceChildren(box);
      F.toast(message, 'error', 5200);
    }
  }

  // ---------------------------------------------------------------------
  // Shared row parts
  // ---------------------------------------------------------------------
  function header() {
    const box = h('div', 'panel-head');
    const title = h('h2', '', st.title);
    title.dir = 'auto';
    box.append(title);
    const cap = st.capped ? ` · Mix playlists never end, so only the first ${st.cap} are listed` : '';
    box.append(h('p', 'hint', `${st.uploader ? st.uploader + ' · ' : ''}${st.entries.length} videos${cap}`));
    return box;
  }

  function rowParts(e) {
    const num = h('span', 'pl-num meta num', String(e.n));
    const thumb = h('span', 'pl-thumb');
    if (e.thumb) {
      const img = h('img');
      img.loading = 'lazy';
      img.referrerPolicy = 'no-referrer';
      img.alt = '';
      img.onerror = () => img.remove();
      img.src = e.thumb;
      thumb.append(img);
    }
    const text = h('span', 'pl-text');
    const title = h('span', '', e.title);
    title.dir = 'auto';
    title.title = e.title;
    const sub = h('span', 'meta');
    text.append(title, sub);
    const dur = h('span', 'meta num', F.formatDuration(e.duration));
    return { num, thumb, text, sub, dur };
  }

  function show(...parts) {
    const box = h('div', 'panel');
    box.append(...parts);
    panel.replaceChildren(box);
  }

  function listBox() {
    return h('div', 'pl-list');
  }

  // ---------------------------------------------------------------------
  // Step 1: choose videos
  // ---------------------------------------------------------------------
  function matches() {
    const q = st.filter.trim().toLowerCase();
    return q ? st.entries.filter((e) => e.title.toLowerCase().includes(q)) : st.entries;
  }

  function parseRange(text) {
    const picked = new Set();
    for (const part of text.split(/[,\s]+/).filter(Boolean)) {
      const m = /^(\d+)(?:\s*[-–]\s*(\d+))?$/.exec(part);
      if (!m) return null;
      const a = Number(m[1]);
      const b = m[2] ? Number(m[2]) : a;
      for (let n = Math.min(a, b); n <= Math.max(a, b) && n <= st.entries.length; n += 1) picked.add(n);
    }
    return picked;
  }

  function renderSelect() {
    const ui = st.ui = {};
    const tools = h('div', 'pl-tools');
    const search = h('input', 'input grow');
    search.type = 'search';
    search.placeholder = 'Search titles';
    search.value = st.filter;
    search.addEventListener('input', () => { st.filter = search.value; st.shown = PAGE; drawList(); });
    const range = h('input', 'input short');
    range.placeholder = 'e.g. 5-20';
    range.setAttribute('aria-label', 'Range of video numbers');
    const applyRange = () => {
      const picked = range.value.trim() ? parseRange(range.value) : null;
      if (!picked) { F.toast('Type a range like 5-20 or 1-3, 8.', 'info'); return; }
      st.selected = picked;
      drawList();
    };
    range.addEventListener('keydown', (ev) => { if (ev.key === 'Enter') { ev.preventDefault(); applyRange(); } });
    const pick = (fn) => () => { matches().forEach((e) => fn(e.n)); drawList(); };
    tools.append(search, range, button('Select range', applyRange),
      button('All', pick((n) => st.selected.add(n))),
      button('None', pick((n) => st.selected.delete(n))),
      button('Invert', pick((n) => (st.selected.has(n) ? st.selected.delete(n) : st.selected.add(n)))));

    ui.list = listBox();
    ui.more = button('Load more', () => { st.shown += PAGE; drawList(); });

    const qRow = h('div', 'group-head');
    qRow.append(h('span', '', 'Quality for all videos'));
    ui.count = h('span', 'num');
    qRow.append(ui.count);
    ui.quality = h('select');
    ui.quality.setAttribute('aria-label', 'Quality for all videos');
    QUALITIES.forEach(([value, label]) => { const o = h('option', '', label); o.value = value; ui.quality.append(o); });
    ui.quality.value = quality();
    if (!ui.quality.value) ui.quality.value = 'best';
    ui.quality.addEventListener('change', () => {
      try { localStorage.setItem('fetchly-playlist-quality', ui.quality.value); } catch (_) {}
      drawCount();
    });
    ui.start = button('Download', start, 'btn primary big');

    const select = h('div', 'select');
    select.append(ui.quality);
    select.insertAdjacentHTML('beforeend', F.icon('chevron'));
    const group = h('div', 'group');
    group.append(qRow, select);
    show(header(), tools, ui.list, ui.more, group, ui.start);
    drawList();
  }

  function drawList() {
    const ui = st.ui;
    const all = matches();
    const rows = all.slice(0, st.shown).map((e) => {
      const row = h('label', 'pl-row');
      const box = h('input');
      box.type = 'checkbox';
      box.checked = st.selected.has(e.n);
      box.addEventListener('change', () => { if (box.checked) st.selected.add(e.n); else st.selected.delete(e.n); drawCount(); });
      const p = rowParts(e);
      const note = e.unavailable || (e.have ? 'Already downloaded' : '');
      if (note) { p.sub.textContent = `${note} · will be skipped`; row.classList.add('dim'); } else p.sub.remove();
      row.append(box, p.num, p.thumb, p.text, p.dur);
      return row;
    });
    if (!rows.length) rows.push(h('p', 'pl-none hint', 'No videos match your search'));
    ui.list.replaceChildren(...rows);
    const left = all.length - Math.min(all.length, st.shown);
    ui.more.hidden = left <= 0;
    ui.more.textContent = `Load more (${left} left)`;
    drawCount();
  }

  function drawCount() {
    const ui = st.ui;
    const picked = st.entries.filter((e) => st.selected.has(e.n));
    const real = picked.filter((e) => !e.unavailable && !e.have);
    const timed = real.filter((e) => e.duration > 0);
    let size = '';
    if (timed.length) {
      const seconds = timed.reduce((sum, e) => sum + e.duration, 0) * (real.length / timed.length);
      size = ` · about ${F.formatBytes(seconds * KBPS[ui.quality.value] * 125)}`;
    }
    ui.count.textContent = `${picked.length} of ${st.entries.length} selected${size}`;
    ui.start.disabled = !picked.length;
    ui.start.textContent = picked.length ? `Download ${picked.length} video${picked.length === 1 ? '' : 's'}` : 'Select videos to download';
  }

  // ---------------------------------------------------------------------
  // Step 2: the queue
  // ---------------------------------------------------------------------
  async function start() {
    st.ui.start.disabled = true;
    try {
      const status = await F.api(`/api/playlist/${st.id}/start`, {
        method: 'POST', body: { items: [...st.selected], quality: st.ui.quality.value }, timeout: 60000,
      });
      renderQueue(status);
    } catch (error) {
      st.ui.start.disabled = false;
      F.toast(error.message || 'The download could not start.', 'error', 5200);
    }
  }

  function renderQueue(status) {
    const ui = st.ui = {};
    const top = h('div', 'panel-head');
    const line = h('p', 'dl-line');
    ui.stage = h('span');
    ui.percent = h('span', 'num');
    line.append(ui.stage, ui.percent);
    ui.track = h('div', 'track');
    ui.track.innerHTML = '<span class="track-fill"></span><span class="track-run"><i class="ball"></i></span>';
    ui.counts = h('p', 'hint');
    ui.buttons = h('div', 'row-btns');
    top.append(ui.track, line, ui.counts, ui.buttons);

    ui.list = listBox();
    st.rows = new Map();
    const byNumber = new Map(st.entries.map((e) => [e.n, e]));
    status.items.forEach((item) => {
      const e = byNumber.get(item.n);
      const row = h('div', 'pl-row');
      const p = rowParts(e);
      const track = h('span', 'track thin');
      track.append(h('span', 'track-fill'));
      p.text.append(track);
      const actions = h('span', 'pl-acts');
      row.append(p.num, p.thumb, p.text, actions);
      ui.list.append(row);
      st.rows.set(item.n, { sub: p.sub, track, actions, state: null });
    });
    show(header(), top, ui.list);
    applyStatus(status);
  }

  function act(action, n) {
    return async () => {
      try {
        applyStatus(await F.api(`/api/playlist/${st.id}/action`, { method: 'POST', body: n == null ? { action } : { action, n }, timeout: 30000 }));
      } catch (error) {
        F.toast(error.message || 'That did not work.', 'error');
      }
    };
  }

  function applyStatus(status) {
    const ui = st.ui;
    if (!ui.stage) return;
    st.status = status;
    const count = { done: 0, failed: 0, skipped: 0, cancelled: 0, paused: 0 };
    let open = 0;
    let parts = 0;
    status.items.forEach((item) => {
      const row = st.rows.get(item.n);
      if (!row) return;
      if (item.state in count) count[item.state] += 1;
      if (OPEN.includes(item.state)) { open += 1; parts += (item.percent || 0) / 100; } else parts += 1;

      let text = LABEL[item.state] || '';
      if (item.state === 'downloading') text = `${Math.round(item.percent)}%${item.speed ? ' · ' + F.formatBytes(item.speed) + '/s' : ''}`;
      if (item.state === 'paused' && item.percent > 0) text = `Paused at ${Math.round(item.percent)}%`;
      if (item.state === 'failed') text = `Failed: ${item.error || 'unknown error'}`;
      if (item.state === 'skipped') text = `Skipped: ${item.error || 'not available'}`;
      row.sub.textContent = text;
      row.sub.title = text;
      row.track.style.setProperty('--p', (item.percent || 0) / 100);
      if (row.state === item.state) return;
      row.state = item.state;
      row.track.hidden = !['starting', 'downloading', 'processing', 'paused'].includes(item.state);
      row.sub.className = `meta ${{ done: 'good', failed: 'bad', skipped: 'warn' }[item.state] || ''}`;
      const buttons = [];
      if (['queued', 'starting', 'downloading'].includes(item.state)) buttons.push(button('Pause', act('pause', item.n)));
      if (item.state === 'paused') buttons.push(button('Resume', act('resume', item.n)));
      if (['queued', 'starting', 'downloading', 'paused'].includes(item.state)) buttons.push(button('Cancel', act('cancel', item.n)));
      if (['failed', 'cancelled'].includes(item.state)) buttons.push(button('Retry', act('retry', item.n)));
      row.actions.replaceChildren(...buttons);
    });

    const total = status.items.length;
    const percent = total ? Math.floor((parts / total) * 100) : 100;
    const finished = open === 0;
    ui.track.style.setProperty('--p', percent / 100);
    ui.percent.textContent = `${percent}%`;
    ui.stage.textContent = finished ? 'Finished' : status.running ? `Downloading · ${total - open} of ${total} finished` : 'Paused';
    const bits = [`${count.done} done`, `${count.failed} failed`, `${count.skipped} skipped`];
    if (count.cancelled) bits.push(`${count.cancelled} cancelled`);
    ui.counts.textContent = bits.join(' · ') + (status.folder ? ` · Saved in ${status.folder}` : '');

    const key = `${finished}|${status.running}|${count.paused > 0}|${count.failed > 0}`;
    if (ui.key !== key) {
      ui.key = key;
      const buttons = [];
      if (!finished && status.running) buttons.push(button('Pause all', act('pause')));
      if (count.paused) buttons.push(button('Resume all', act('resume')));
      if (!finished) buttons.push(button('Cancel all', act('cancel')));
      buttons.push(button('Open folder', () => F.api(`/api/playlist/${st.id}/open`, { method: 'POST' }).catch(() => {})));
      if (count.failed && (finished || !status.running)) buttons.push(button('Retry failed', act('retry')));
      if (finished) buttons.push(button('Back to the list', backToList));
      ui.buttons.replaceChildren(...buttons);
      if (finished) {
        F.toast(`Playlist finished: ${bits.join(', ')}.`, count.failed ? 'info' : 'success', 6000);
        if (count.done && F.playlistFinished) F.playlistFinished(st.title, document.getElementById('videoUrl').value.trim(), `${count.done} of ${total} done`);
      }
    }

    stopPolling();
    if (status.running) st.timer = setTimeout(poll, 800);
  }

  async function poll() {
    const id = st.id;
    try {
      const status = await F.api(`/api/playlist/${id}/status`, { timeout: 20000 });
      if (id === st.id) applyStatus(status);
    } catch (_) {
      if (id === st.id) st.timer = setTimeout(poll, 2500);
    }
  }

  function stopPolling() {
    clearTimeout(st.timer);
    st.timer = null;
  }

  function backToList() {
    const done = new Set((st.status ? st.status.items : []).filter((i) => i.state === 'done').map((i) => i.n));
    st.entries.forEach((e) => { if (done.has(e.n)) e.have = true; });
    st.status = null;
    renderSelect();
  }

  window.FetchyPlaylist = {
    open,
    busy: () => Boolean(st.status && st.status.items.some((i) => OPEN.includes(i.state))),
  };
})();
