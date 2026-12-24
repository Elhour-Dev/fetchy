// Checks GitHub for a newer app version. Failures are silent: the start screen just goes on to the app.
const API = 'https://api.github.com/repos/Elhour-Dev/fetchy/releases/latest';
const FEED = 'https://github.com/Elhour-Dev/fetchy/releases.atom';   // used when the API refuses (rate limit)

// "v1.2.0" vs "1.0.0": true when latest is higher than current.
function isNewer(latest, current) {
  const parts = v => String(v).trim().replace(/^v/, '').split('.').map(x => parseInt(x, 10) || 0);
  const a = parts(latest), b = parts(current);
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const x = a[i] || 0, y = b[i] || 0;
    if (x !== y) return x > y;
  }
  return false;
}

// Returns { tag, url, file } or null (offline, rate limited, draft/prerelease...). file: direct .exe link, or null. fetchFn: fetch-like function.
async function latestRelease(fetchFn) {
  try {
    const r = await fetchFn(API, { headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'Fetchy-Desktop' } });
    if (r.status === 403 || r.status === 429) return await fromFeed(fetchFn);
    if (!r.ok) return null;
    const j = await r.json();
    if (j.draft || j.prerelease || !j.tag_name || !j.html_url) return null;
    const exe = (j.assets || []).find(a => /\.exe$/i.test(a.name || '') && a.browser_download_url);
    return { tag: j.tag_name, url: j.html_url, file: exe ? exe.browser_download_url : null, notes: String(j.body || '').trim() };
  } catch { return null; }
}

// Release notes in the feed are escaped HTML: make them plain text.
function plain(html) {
  const un = t => t.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&');
  return un(un(html).replace(/<li>/gi, '- ').replace(/<[^>]*>/g, '')).trim();
}

// Newest release from the public feed (not rate limited like the API). No file link: "Update" opens the release page.
async function fromFeed(fetchFn) {
  const r = await fetchFn(FEED, { headers: { 'User-Agent': 'Fetchy-Desktop' } });
  if (!r.ok) return null;
  const entry = ((await r.text()).match(/<entry>[\s\S]*?<\/entry>/) || [])[0] || '';
  const link = entry.match(/href="(https:\/\/github\.com\/[^"]*\/releases\/tag\/(v?\d[^"]*))"/);
  if (!link) return null;
  const body = (entry.match(/<content[^>]*>([\s\S]*?)<\/content>/) || [])[1] || '';
  return { tag: decodeURIComponent(link[2]), url: link[1], file: null, notes: plain(body) };
}

// Newest release when it is newer than [version], else null. Gives up after [ms] (slow or no network): never throws.
async function findUpdate(fetchFn, version, ms = 6000) {
  const timer = new Promise(ok => setTimeout(() => ok(null), ms));
  const rel = await Promise.race([latestRelease(fetchFn), timer]);
  return rel && isNewer(rel.tag, version) ? rel : null;
}

module.exports = { isNewer, latestRelease, findUpdate, fromFeed };
