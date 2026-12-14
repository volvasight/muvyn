const MAX_BODY = 512 * 1024;
const DAILY_LIMIT = 50;
const GLOBAL_DAILY_LIMIT = 5000;
const ALPHABET = '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ';
const CORS = { 'access-control-allow-origin': '*' };

export function validate(body) {
  if (!body || typeof body !== 'object' || typeof body.name !== 'string' || !Array.isArray(body.songs)) return 'bad body';
  const name = body.name.trim();
  if (name.length < 1 || name.length > 100) return 'name must be 1-100 characters';
  if (body.songs.length < 1 || body.songs.length > 2000) return 'songs must be 1-2000';
  const songs = [];
  for (const s of body.songs) {
    if (!s || typeof s.id !== 'string' || !/^[A-Za-z0-9_-]{11}$/.test(s.id)) return 'bad song id';
    if (typeof s.title !== 'string' || s.title.length > 200) return 'bad song title';
    if (typeof s.artist !== 'string' || s.artist.length > 200) return 'bad song artist';
    songs.push({ id: s.id, title: s.title, artist: s.artist });
  }
  return { name, songs };
}

export function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
}

// ipv6 users get a whole /64 each, so one address per request must not dodge the limit
export function quotaIp(ip) {
  const v4 = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/i.exec(ip);
  if (v4) return v4[1];
  if (!ip.includes(':')) return ip;
  const [head, tail] = ip.split('::');
  const h = head ? head.split(':') : [];
  const t = tail === undefined ? [] : tail ? tail.split(':') : [];
  const all = tail === undefined ? h : [...h, ...Array(Math.max(0, 8 - h.length - t.length)).fill('0'), ...t];
  return all.slice(0, 4).map((x) => parseInt(x || '0', 16).toString(16)).join(':');
}

export function newCode() {
  // 248 = largest multiple of 62 under 256, so the modulo stays unbiased
  let out = '';
  while (out.length < 7) {
    for (const b of crypto.getRandomValues(new Uint8Array(16))) {
      if (b < 248 && out.length < 7) out += ALPHABET[b % 62];
    }
  }
  return out;
}

async function sha256(text) {
  const d = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

const cover = (id, q) => `https://i.ytimg.com/vi/${id}/${q}.jpg`;

export function page(list, code, base, android = false) {
  const n = list.songs.length;
  const count = `${n} song${n === 1 ? '' : 's'}`;
  const title = escapeHtml(`${list.name} · ${count}`);
  const link = `${base}/${code}`;
  const open = android ? `intent://${new URL(base).host}/${code}#Intent;scheme=https;package=id.volvasight.muvyn;S.browser_fallback_url=${encodeURIComponent('https://volvasight.github.io/muvyn/')};end` : link;
  const rows = list.songs
    .map(
      (s) =>
        `<li><img src="${escapeHtml(cover(s.id, 'mqdefault'))}" alt="" loading="lazy"><div><b>${escapeHtml(s.title)}</b><span>${escapeHtml(s.artist)}</span></div></li>`,
    )
    .join('');
  return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${title}</title>
<meta property="og:title" content="${title}">
<meta property="og:image" content="${escapeHtml(cover(list.songs[0].id, 'hqdefault'))}">
<meta property="og:url" content="${escapeHtml(link)}">
<meta property="og:site_name" content="MUVYN">
<style>body{margin:0;background:#0C0D10;color:#eee;font:16px system-ui,sans-serif}main{max-width:640px;margin:0 auto;padding:24px 16px}h1{margin:0 0 4px}p{margin:0 0 16px;color:#999}.btns{display:flex;gap:8px;margin-bottom:20px}a.b{flex:1;text-align:center;padding:12px;border-radius:24px;border:1px solid #FF8A3D;color:#FF8A3D;text-decoration:none;font-weight:600}a.b.p{background:#FF8A3D;color:#0C0D10}ul{list-style:none;margin:0;padding:0}li{display:flex;gap:12px;align-items:center;margin-bottom:10px}img{width:80px;height:45px;object-fit:cover;border-radius:6px;background:#1a1b20}li div{min-width:0;display:flex;flex-direction:column}li b,li span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}li span{color:#999;font-size:14px}</style>
</head><body><main><h1>${escapeHtml(list.name)}</h1><p>${count}</p>
<div class="btns"><a class="b p" href="${escapeHtml(open)}">Open in MUVYN</a><a class="b" href="https://volvasight.github.io/muvyn/download/">Get MUVYN</a></div>
<ul>${rows}</ul></main></body></html>`;
}

const json = (obj, status = 200, extra = {}) =>
  new Response(JSON.stringify(obj), { status, headers: { 'content-type': 'application/json', ...CORS, ...extra } });

// reads the body as a stream and gives up once it passes MAX_BODY
async function readCapped(request) {
  if (Number(request.headers.get('content-length') ?? 0) > MAX_BODY) return null;
  if (!request.body) return '';
  const chunks = [];
  let total = 0;
  for await (const c of request.body) {
    total += c.length;
    if (total > MAX_BODY) return null;
    chunks.push(c);
  }
  const all = new Uint8Array(total);
  let at = 0;
  for (const c of chunks) { all.set(c, at); at += c.length; }
  return new TextDecoder().decode(all);
}

async function create(request, env) {
  if (!env.IP_SALT) return json({ error: 'server not configured' }, 500);
  const text = await readCapped(request);
  if (text === null) return json({ error: 'too large' }, 413);
  let parsed;
  try {
    parsed = JSON.parse(text);
  } catch {
    return json({ error: 'bad json' }, 400);
  }
  const v = validate(parsed);
  if (typeof v === 'string') return json({ error: v }, 400);

  const hash = await sha256(JSON.stringify(v));
  const existing = await env.DB.prepare('SELECT code FROM lists WHERE hash = ?').bind(hash).first();
  if (existing) return json({ code: existing.code }, 200);

  const day = new Date().toISOString().slice(0, 10);
  const ip = request.headers.get('CF-Connecting-IP') ?? 'unknown';
  const key = `${day}:${await sha256(`${env.IP_SALT}|${day}|${quotaIp(ip)}`)}`;
  const row = await env.DB.prepare('INSERT INTO quota (key, n) VALUES (?, 1) ON CONFLICT(key) DO UPDATE SET n = n + 1 RETURNING n').bind(key).first();
  if (row.n > DAILY_LIMIT) return json({ error: 'daily limit reached' }, 429);
  const all = await env.DB.prepare('INSERT INTO quota (key, n) VALUES (?, 1) ON CONFLICT(key) DO UPDATE SET n = n + 1 RETURNING n').bind(`${day}:all`).first();
  if (all.n > GLOBAL_DAILY_LIMIT) return json({ error: 'daily limit reached' }, 429);

  for (let i = 0; i < 5; i++) {
    const code = newCode();
    try {
      await env.DB.prepare('INSERT INTO lists (code, hash, body, created) VALUES (?, ?, ?, ?)').bind(code, hash, JSON.stringify(v), Date.now()).run();
      return json({ code }, 201);
    } catch {
      // code taken, or the same content landed a moment ago
      const again = await env.DB.prepare('SELECT code FROM lists WHERE hash = ?').bind(hash).first();
      if (again) return json({ code: again.code }, 200);
    }
  }
  return json({ error: 'try again' }, 500);
}

const loadList = async (env, code) => {
  const r = await env.DB.prepare('SELECT body FROM lists WHERE code = ?').bind(code).first();
  return r ? JSON.parse(r.body) : null;
};

const html = (s, status = 200) => new Response(s, { status, headers: { 'content-type': 'text/html; charset=utf-8' } });

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;

    if (path.startsWith('/api/') && request.method === 'OPTIONS')
      return new Response(null, { status: 204, headers: { ...CORS, 'access-control-allow-methods': 'GET, POST', 'access-control-allow-headers': 'content-type' } });

    if (path === '/api/lists' && request.method === 'POST') return create(request, env);

    let m = path.match(/^\/api\/lists\/([0-9a-zA-Z]{7})$/);
    if (m && request.method === 'GET') {
      const list = await loadList(env, m[1]);
      return list ? json(list) : json({ error: 'not found' }, 404);
    }

    if (path === '/.well-known/assetlinks.json')
      return json([
        {
          relation: ['delegate_permission/common.handle_all_urls'],
          target: { namespace: 'android_app', package_name: 'id.volvasight.muvyn', sha256_cert_fingerprints: [env.ANDROID_CERT_SHA256] },
        },
      ]);

    m = path.match(/^\/([0-9a-zA-Z]{7})$/);
    if (m && request.method === 'GET') {
      const list = await loadList(env, m[1]);
      if (!list) return html('<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Not found</title><body style="background:#0C0D10;color:#eee;font:16px system-ui;text-align:center;padding:48px"><h1>Link not found</h1><p><a style="color:#FF8A3D" href="https://volvasight.github.io/muvyn/download/">Get MUVYN</a></p>', 404);
      const android = /Android/i.test(request.headers.get('user-agent') ?? '');
      return html(page(list, m[1], url.origin, android));
    }

    return new Response('not found', { status: 404 });
  },
};
