/* Fetchy: several pasted links. Shows the list, one quality for all, then starts one download per link. */
(function () {
  'use strict';

  const F = window.Fetchy;
  const panel = document.getElementById('manyPanel');
  if (!F || !panel) return;

  let links = [];
  let fit = 0;

  function h(tag, cls, text) {
    const el = document.createElement(tag);
    if (cls) el.className = cls;
    if (text != null) el.textContent = text;
    return el;
  }

  // Why a link is left out, or ''.
  function problem(url) {
    if (F.unsupportedLink(url)) return 'Not supported';
    if (/\/playlist\b/.test(new URL(url).pathname)) return 'Paste playlist links on their own';
    return '';
  }

  function open(list) {
    if (list.join(' ') !== links.join(' ')) fit = 0;
    links = list;
    draw();
  }

  function draw() {
    const good = links.filter((url) => !problem(url));
    let preset = F.pref.get('preset', 'best');
    if (!F.PRESETS.some(([key]) => key === preset)) preset = 'best';

    const head = h('div', 'panel-head');
    head.append(h('h2', '', `${links.length} links`));

    const list = h('div', 'pl-list');
    links.forEach((url) => {
      const row = h('div', 'pl-row');
      const text = h('span', 'pl-text');
      const link = h('span', '', url.replace(/^https?:\/\/(www\.)?/i, ''));
      link.dir = 'ltr';
      link.title = url;
      text.append(link);
      const why = problem(url);
      if (why) { row.classList.add('dim'); text.append(h('span', 'meta warn', why)); }
      const remove = h('button', 'icon-btn small');
      remove.type = 'button';
      remove.setAttribute('aria-label', 'Remove from the list');
      remove.innerHTML = F.icon('close');
      remove.addEventListener('click', () => {
        links = links.filter((item) => item !== url);
        const box = document.getElementById('videoUrl');
        box.value = links.join(' ');
        if (links.length > 1) draw();
        else { F.resetVideo(); box.dispatchEvent(new Event('input', { bubbles: true })); }   // one left: a normal single video
      });
      row.append(text, remove);
      list.append(row);
    });

    const quality = h('div', 'group');
    const qualityHead = h('div', 'group-head');
    qualityHead.append(h('span', '', 'Quality for all videos'));
    const qualitySeg = h('div', 'seg');
    qualitySeg.setAttribute('role', 'group');
    qualitySeg.setAttribute('aria-label', 'Quality for all videos');
    quality.append(qualityHead, qualitySeg, h('p', 'hint', 'A video without this quality uses the closest one below it'));

    const fitGroup = h('div', 'group');
    const fitHead = h('div', 'group-head');
    fitHead.append(h('span', '', 'Fit to size'));
    const fitSeg = h('div', 'seg');
    fitSeg.setAttribute('role', 'group');
    fitSeg.setAttribute('aria-label', 'Fit to size');
    const fitHint = h('p', 'hint');
    fitGroup.append(fitHead, fitSeg, fitHint);

    const drawChoices = () => {
      F.drawSegments(qualitySeg, F.PRESETS, preset, (key) => { preset = key; F.pref.set('preset', key); drawChoices(); });
      F.drawFit(fitSeg, fitHint, fit, (mb) => { fit = mb; drawChoices(); });
      fitGroup.hidden = preset === 'audio';
    };
    drawChoices();

    const start = h('button', 'btn primary big', good.length ? `Download ${good.length} video${good.length === 1 ? '' : 's'}` : 'No link here can be downloaded');
    start.type = 'button';
    start.disabled = !good.length;
    start.addEventListener('click', () => { links = []; F.manyStarted(good, preset, fit); });

    panel.className = 'panel';
    panel.replaceChildren(head, list, quality, fitGroup, start);
  }

  window.FetchyMany = { open };
})();
