/* Fetchy Help guide. Plain JS, no libraries, works offline.
   One section per topic, each with short numbered steps: "How to" first, then "Fix a problem".
   Same content and structure as the mobile app.
   Also adds: Help button, "How to fix" links, "Copy error details" and the Cookies box (in the login section).
   Styles are in app.css. */
(function () {
  'use strict';

  var TIP = 'Tip: use a second account, not your main one. It is safer if the site flags the login.';
  var COOKIE_NOTE = 'Cookies are like a password. Never share them.';

  // "How to" sections: short steps, and a note under them. The login section also holds the Cookies box.
  var GUIDES = [
    {
      id: 'download', title: 'Download a video',
      steps: ['Copy the video link from your browser\'s address bar.', 'Click Paste in Fetchy.', 'Pick a quality.', 'Click "Download video".'],
      note: 'The file goes to your Downloads folder.'
    },
    {
      id: 'many', title: 'Download many links at once',
      steps: ['Copy all the links, for example from a note or a chat.', 'Click Paste in Fetchy.', 'Pick one quality for all of them, then click Download.'],
      note: 'Up to 30 links at a time. Each one gets its own line under Downloads.'
    },
    {
      id: 'fit', title: 'Make a video small enough to send',
      steps: ['Paste the link.', 'Under "Fit to size", pick the limit of your app: 10, 16 or 25 MB.', 'Click "Download video".'],
      note: 'A long video loses more quality to fit. For a sharper result, download only a part of it.'
    },
    {
      id: 'playlist', title: 'Download a playlist',
      steps: ['Paste a playlist link.', 'Tick the videos you want.', 'Pick one quality, then click Download.', 'If some fail, click "Retry failed" at the end.'],
      note: 'Each playlist gets its own folder in Downloads. Videos you already have are skipped.'
    },
    {
      id: 'login', title: 'Log in to YouTube or Instagram', cookies: true,   // only when a site refuses without one
      steps: ['Log in to the site in Firefox on this computer.', 'Below, pick Firefox and click "Use browser cookies".', 'Paste the link again, or click "Try again".'],
      note: 'Chrome and Edge often cannot share their cookies (close the browser first). Firefox works best. You can also upload a cookies.txt file. ' + TIP + ' ' + COOKIE_NOTE
    },
    {
      id: 'find', title: 'Find your videos',
      steps: ['Open File Explorer.', 'Go to Downloads.', 'Sort by date, newest first.'],
      note: 'A name that already exists gets a number, like "video (1).mp4".'
    },
    {
      id: 'tools', title: 'Keep downloads working',
      steps: ['Click "Update tools" at the bottom of the page.', 'Wait until it finishes.', 'Try the link again.'],
      note: 'Sites change often. Updating the tools fixes most new errors.'
    }
  ];

  // One problem, one section: the title is what you see, why is one plain sentence, fix are short steps.
  // match: regex on the error text (picks the "How to fix" link).
  var PROBLEMS = [
    {
      id: 'g_browser_cookies', title: '"Could not copy cookie database" (Edge, Chrome, Brave)',
      match: /cookie database|decrypt|dpapi|cannot read .{0,20}cookies/i,
      why: 'Edge, Chrome and Brave lock their cookies while they are open, and newer versions hide them from other programs. The message says "Chrome" even for Edge.',
      fix: ['Best: log in with Firefox and pick Firefox in the Cookies box below.', 'Or upload a cookies.txt file.', 'Or click "Remove cookies" to go on without a login, then "Try again".']
    },
    {
      id: 'yt_bot', title: 'YouTube: "Sign in to confirm you\'re not a bot"',
      match: /not a bot|confirm you.?re not/i,
      why: 'YouTube does not trust the connection. A VPN makes it worse.',
      fix: ['Turn off any VPN or proxy.', 'Log in to YouTube in Firefox, then use browser cookies (see "Log in to YouTube or Instagram").', 'Click "Update tools", then "Try again".']
    },
    {
      id: 'yt_unavail', title: 'YouTube: "Video unavailable"',
      match: /video unavailable|age[- ]restrict|confirm your age|inappropriate|has been terminated|country|geo[- ]?(restrict|block)|your region|not available in your|blocked it in your/i,
      why: 'The video is private, removed, blocked where you are, or for adults only.',
      fix: ['Open the link in your browser. If it does not play there, Fetchy cannot get it.', 'For adults only: log in with an adult account and use browser cookies, then try again.', 'Removed or private: only the owner can fix that.']
    },
    {
      id: 'ig_login', title: '"Login required"',
      match: /log ?in|sign ?in|login required|authenticat|cookies|rate-limit|requires an account|members?[- ]only|need to log/i,
      why: 'The site only shows this to people who are logged in.',
      fix: ['Log in to the site in Firefox.', 'Use browser cookies (see "Log in to YouTube or Instagram").', 'Click "Try again".']
    },
    {
      id: 'ig_empty', title: 'Instagram: empty result',
      match: /empty media response|no video in this post|there is no video/i,
      why: 'You are not logged in, or the post has only photos.',
      fix: ['Log in and use browser cookies, then try again.', 'Check that the post is a video or a Reel.', 'Wait a few minutes, then try again.']
    },
    {
      id: 'ig_private', title: 'Private or deleted post',
      match: /private|deleted|removed|no longer available|content is not available/i,
      why: 'The owner made it private or deleted it.',
      fix: ['Open the link in your browser. If you cannot see it, Fetchy cannot either.', 'Private: log in with an account that can see it, use browser cookies, then try again.', 'Deleted: it is gone for good.']
    },
    {
      id: 'tt_region', title: 'TikTok is blocked here',
      match: /tiktok didn.t give/i,
      why: 'TikTok does not work in some countries, so it sends no video to your network.',
      fix: ['Open the link in your browser. If TikTok does not open there either, it is blocked where you are.', 'Try another network, for example mobile data.', 'Try a connection from another country.']
    },
    {
      id: 'g_unsupported', title: 'Link not supported',
      match: /unsupported url|aren.t allowed|private network|local and private|not supported|no video|videos only|could not find|no media|not a valid|invalid url|no supported/i,
      why: 'The link is not a video page, is cut off, or the site is not supported.',
      fix: ['Copy the link of the video itself from the address bar.', 'Paste the whole link. It starts with https://', 'Photos do not work. Fetchy downloads videos.']
    },
    {
      id: 'g_ffmpeg', title: 'No sound',
      match: /ffmpeg|ffprobe|postprocess|merg(e|ing)|no audio|no sound/i,
      why: 'Sites often send video and sound apart, and joining them failed.',
      fix: ['Click "Try again".', 'Free some disk space.', 'Click "Update tools".', 'Still broken? Install the latest Fetchy.']
    },
    {
      id: 'g_network', title: 'Slow or failed download',
      match: /timed out|timeout|too long|connection|proxy|ssl|certificate|network|failed to fetch|unreachable|429|too many requests|temporar|resolve/i,
      why: 'Weak connection, a VPN, or the site is limiting you.',
      fix: ['Check that the internet works in your browser.', 'Turn off VPN or proxy.', 'Wait a few minutes, then click "Try again".', 'Try another network.']
    },
    {
      id: 'g_update', title: '"Unable to extract" or "update yt-dlp"',
      match: /unable to extract|update yt-dlp|outdated|nsig|signature|extractor error|please report this issue|sabr|player response/i,
      why: 'The site changed, and the tools need an update.',
      fix: ['Click "Update tools" at the bottom of the page.', 'Wait until it finishes.', 'Click "Try again".']
    },
    {
      id: 'g_format', title: '"Format not available"',
      match: /format.{0,20}(is )?not available|requested format|no such format|no formats/i,
      why: 'The site gave no format Fetchy can use. Often it needs a login.',
      fix: ['Click "Update tools".', 'Pick another quality, or the best one.', 'Log in (see "Log in to YouTube or Instagram").', 'Click "Try again".']
    }
  ];

  // Order matters: the first match wins.
  var ORDER = ['tt_region', 'g_browser_cookies', 'yt_bot', 'g_format', 'g_ffmpeg', 'yt_unavail', 'g_unsupported', 'ig_private', 'ig_empty', 'ig_login', 'g_update', 'g_network'];

  function problemById(id) {
    for (var i = 0; i < PROBLEMS.length; i++) if (PROBLEMS[i].id === id) return PROBLEMS[i];
    return null;
  }

  function findTopic(text) {
    for (var i = 0; i < ORDER.length; i++) {
      var p = problemById(ORDER[i]);
      if (p && p.match && p.match.test(text || '')) return p.id;
    }
    return null;
  }

  function el(tag, props, kids) {
    var e = document.createElement(tag);
    if (props) for (var k in props) { if (k === 'text') e.textContent = props[k]; else e.setAttribute(k, props[k]); }
    (kids || []).forEach(function (c) { e.appendChild(c); });
    return e;
  }

  var icon = function (name) { return '<svg class="i" aria-hidden="true"><use href="#i-' + name + '"/></svg>'; };

  var overlay, box, lastError = '';

  function setOpen(card, open) {
    card.classList.toggle('open', open);
    card.querySelector('.fhCardHead').setAttribute('aria-expanded', open ? 'true' : 'false');
    card.querySelector('.fhCardBody').hidden = !open;
  }

  // One topic: a title button that opens and closes it, then why (problems), the steps, a note, and extra content.
  function buildSection(id, title, why, steps, note, extra) {
    var card = el('section', { 'class': 'fhCard', id: 'help-' + id });
    var head = el('button', { type: 'button', 'class': 'fhCardHead', 'aria-expanded': 'false' }, [
      el('span', { 'class': 'fhCardTitle', text: title })
    ]);
    var chev = el('span', { 'class': 'fhChev', 'aria-hidden': 'true' }); chev.innerHTML = icon('chevron');
    head.appendChild(chev);
    var body = el('div', { 'class': 'fhCardBody', hidden: '' });
    if (why) body.appendChild(el('p', { 'class': 'fhWhy', text: why }));
    var ol = el('ol');
    steps.forEach(function (s) { ol.appendChild(el('li', { text: s })); });
    body.appendChild(ol);
    if (note) body.appendChild(el('div', { 'class': 'fhTip', text: note }));
    if (extra) body.appendChild(extra);
    head.addEventListener('click', function () { setOpen(card, !card.classList.contains('open')); });
    card.appendChild(head); card.appendChild(body);
    return card;
  }

  function build() {
    box = el('div', { id: 'fhBox', role: 'dialog', 'aria-modal': 'true', 'aria-label': 'Help' });

    var x = el('button', { type: 'button', 'class': 'icon-btn fhX', 'aria-label': 'Close help' }); x.innerHTML = icon('close');
    x.addEventListener('click', closeHelp);
    box.appendChild(el('div', { 'class': 'fhHead' }, [
      el('div', null, [el('h2', { text: 'Help' }), el('p', { text: 'Click a topic to open it' })]),
      x
    ]));

    var body = el('div', { 'class': 'fhBody' });
    body.appendChild(el('h3', { 'class': 'fhGroup', text: 'How to' }));
    GUIDES.forEach(function (g) { body.appendChild(buildSection(g.id, g.title, null, g.steps, g.note, g.cookies ? buildCookies() : null)); });
    body.appendChild(el('h3', { 'class': 'fhGroup', text: 'Fix a problem' }));
    PROBLEMS.forEach(function (p) { body.appendChild(buildSection(p.id, p.title, p.why, p.fix, null, null)); });

    var copy = el('button', { type: 'button', 'class': 'btn', text: 'Copy error details' });
    copy.addEventListener('click', function () { copyDetails(copy); });
    var close = el('button', { type: 'button', 'class': 'btn', text: 'Close' });
    close.addEventListener('click', closeHelp);
    body.appendChild(el('div', { 'class': 'fhFoot' }, [copy, close]));
    box.appendChild(body);

    overlay = el('div', { id: 'fhOverlay' }, [box]);
    overlay.addEventListener('click', function (e) { if (e.target === overlay) closeHelp(); });
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') closeHelp();
    });
    document.body.appendChild(overlay);
  }

  // ---- Cookies box: use browser cookies or upload cookies.txt (local use only) ----
  function api(method, path, body) {
    return fetch(path, {
      method: method,
      headers: body ? { 'Content-Type': 'application/json' } : {},
      body: body ? JSON.stringify(body) : undefined
    }).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (j) {
        if (!r.ok) throw new Error(j.message || 'Request failed');
        return j;
      });
    });
  }

  var refreshCookies = function () {};

  function buildCookies() {
    var wrap = el('section', { 'class': 'fhCookies', id: 'help-cookies' });
    wrap.appendChild(el('h3', { text: 'Cookies' }));
    wrap.appendChild(el('p', { text: 'Only needed when a site asks for a login. Log in to the site in your browser first. Cookies stay on this computer.' }));
    var status = el('p', { 'class': 'fhStatus', role: 'status' });
    var sel = el('select', { 'aria-label': 'Browser', 'class': 'btn' });
    ['firefox', 'chrome', 'edge', 'brave', 'opera', 'chromium', 'vivaldi'].forEach(function (b) {
      sel.appendChild(el('option', { value: b, text: b === 'firefox' ? 'Firefox (best)' : b.charAt(0).toUpperCase() + b.slice(1) }));
    });
    var hint = el('p', { 'class': 'fhStatus', text: '' });
    function showHint() { hint.textContent = /^(chrome|edge|brave|chromium|opera|vivaldi)$/.test(sel.value) ? 'Newer versions of this browser block this, even when it is closed. Firefox works best.' : ''; }
    sel.addEventListener('change', showHint);
    var useBtn = el('button', { type: 'button', 'class': 'btn', text: 'Use browser cookies' });
    var file = el('input', { type: 'file', accept: '.txt,text/plain', 'aria-label': 'cookies.txt file' });
    var upBtn = el('button', { type: 'button', 'class': 'btn', text: 'Upload cookies.txt' });
    var clrBtn = el('button', { type: 'button', 'class': 'btn', text: 'Remove cookies' });
    function show(j) {
      var parts = [];
      if (j.file) parts.push('cookies.txt is in use');
      if (j.browser) parts.push('browser cookies: ' + j.browser);
      status.textContent = 'Now: ' + (parts.length ? parts.join(', ') : 'no cookies');
    }
    function fail(e) { status.textContent = 'Error: ' + e.message; }
    useBtn.addEventListener('click', function () { api('POST', '/api/cookies/browser', { browser: sel.value }).then(show, fail); });
    clrBtn.addEventListener('click', function () { api('DELETE', '/api/cookies').then(show, fail); });
    upBtn.addEventListener('click', function () {
      var f = file.files && file.files[0];
      if (!f) { status.textContent = 'Choose a cookies.txt file first.'; return; }
      f.text().then(function (t) { return api('POST', '/api/cookies/file', { text: t }); }).then(function (j) { file.value = ''; show(j); }, fail);
    });
    refreshCookies = function () { api('GET', '/api/cookies').then(show, fail); };
    wrap.appendChild(el('div', { 'class': 'fhRow' }, [sel, useBtn]));
    wrap.appendChild(hint);
    wrap.appendChild(el('div', { 'class': 'fhRow' }, [file, upBtn]));
    wrap.appendChild(el('div', { 'class': 'fhRow' }, [clrBtn]));
    wrap.appendChild(status);
    return wrap;
  }

  // Remember the technical detail the server sends with an error, for "Copy error details".
  var lastDetail = '';
  if (window.fetch) {
    var origFetch = window.fetch;
    window.fetch = function () {
      return origFetch.apply(this, arguments).then(function (resp) {
        if (!resp.ok) {
          resp.clone().json().then(function (j) { lastDetail = (j && j.detail) ? String(j.detail) : ''; }).catch(function () {});
        }
        return resp;
      });
    };
  }

  // Open the guide. With a topic id, open that section and scroll to it.
  function openHelp(topicId) {
    var cards = overlay.querySelectorAll('.fhCard');
    for (var i = 0; i < cards.length; i++) setOpen(cards[i], false);
    overlay.classList.add('open');
    box.scrollTop = 0;
    refreshCookies();
    var d = topicId && document.getElementById('help-' + topicId);
    if (!d) { box.querySelector('.fhX').focus(); return; }
    setOpen(d, true);
    d.scrollIntoView({ block: 'start' });
    d.querySelector('.fhCardHead').focus({ preventScroll: true });
  }
  function closeHelp() {
    overlay.classList.remove('open');
  }

  function details(msg) {
    var tv = document.getElementById('toolVersions');
    return [
      'Fetchy error details',
      'Time: ' + new Date().toISOString(),
      'Error: ' + (msg || lastError || '(none shown)'),
      'Technical: ' + (lastDetail || '(none)'),
      'Tools: ' + (tv ? tv.textContent.trim() : '(unknown)'),
      'Browser: ' + navigator.userAgent
    ].join('\n');
  }

  function copyDetails(btn, msg) {
    var text = details(msg), old = btn.textContent;
    function done(ok) { btn.textContent = ok ? 'Copied' : 'Copy failed'; setTimeout(function () { btn.textContent = old; }, 1800); }
    function fallback() {
      var ta = el('textarea'); ta.value = text; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      var ok = false; try { ok = document.execCommand('copy'); } catch (e) {}
      ta.remove(); done(ok);
    }
    if (navigator.clipboard && window.isSecureContext) navigator.clipboard.writeText(text).then(function () { done(true); }, fallback);
    else fallback();
  }

  // Watch the app's error text boxes and add the two small buttons next to them.
  function watch(textId) {
    var node = typeof textId === 'string' ? document.getElementById(textId) : textId;   // an id, or the element itself
    if (!node || !node.parentNode) return;
    var holder = el('div', { 'class': 'fhHolder' });
    node.parentNode.insertBefore(holder, node.nextSibling);
    function refresh() {
      var msg = (window.i18n ? window.i18n.orig(node) : node.textContent).trim();   // English text, even when the page is translated
      holder.textContent = '';
      if (!msg || /^Not supported:/.test(msg)) return;   // nothing to fix for a site Fetchy cannot download from
      lastError = msg;
      var id = findTopic(msg);
      if (id) {
        var a = el('button', { type: 'button', 'class': 'link', 'data-help-topic': id, text: 'How to fix' });
        a.addEventListener('click', function () { openHelp(id); });
        holder.appendChild(a);
      }
      var c = el('button', { type: 'button', 'class': 'link', text: 'Copy error details' });
      c.addEventListener('click', function () { copyDetails(c, msg); });
      holder.appendChild(c);
    }
    new MutationObserver(refresh).observe(node, { childList: true, characterData: true, subtree: true });
    refresh();
  }

  function init() {
    build();
    var help = el('button', { type: 'button', id: 'helpButton', 'class': 'quiet-select', text: 'Help' });
    help.addEventListener('click', function () { openHelp(); });
    var theme = document.getElementById('themeToggle');
    theme.parentNode.insertBefore(help, theme);
    watch('videoErrorText');
    window.fetchlyHelp = { open: openHelp, find: findTopic, watch: watch };
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
