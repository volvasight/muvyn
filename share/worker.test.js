import { test } from 'node:test';
import assert from 'node:assert/strict';
import worker, { validate, escapeHtml, newCode, page, quotaIp } from './worker.js';

const ID = 'abcdefghijk';
const song = (i = 0, extra = {}) => ({ id: ID, title: 't' + i, artist: 'a' + i, ...extra });
const list = (n = 1, name = 'chill') => ({ name, songs: Array.from({ length: n }, (_, i) => song(i)) });

function fakeDb() {
  const lists = new Map(); // code -> row
  const quota = new Map();
  return {
    lists,
    prepare(sql) {
      const verb = sql.trim().split(/\s+/)[0].toUpperCase();
      return {
        bind(...a) {
          return {
            async first() {
              if (verb === 'INSERT' && sql.includes('quota')) {
                const n = (quota.get(a[0]) ?? 0) + 1;
                quota.set(a[0], n);
                return { n };
              }
              if (verb === 'SELECT' && sql.includes('hash')) {
                const r = [...lists.values()].find((x) => x.hash === a[0]);
                return r ? { code: r.code } : null;
              }
              if (verb === 'SELECT') return lists.get(a[0]) ?? null;
              throw new Error('unhandled ' + sql);
            },
            async run() {
              if (verb === 'INSERT' && sql.includes('lists')) {
                const [code, hash, body, created] = a;
                if (lists.has(code) || [...lists.values()].some((x) => x.hash === hash)) throw new Error('UNIQUE');
                lists.set(code, { code, hash, body, created });
                return {};
              }
              throw new Error('unhandled ' + sql);
            },
          };
        },
      };
    },
  };
}

const env = () => ({ DB: fakeDb(), ANDROID_CERT_SHA256: 'AA:BB', IP_SALT: 'pepper' });
const post = (e, body, ip = '1.1.1.1', raw) =>
  worker.fetch(
    new Request('https://x.dev/api/lists', {
      method: 'POST',
      headers: { 'CF-Connecting-IP': ip },
      body: raw ?? JSON.stringify(body),
    }),
    e,
  );
const get = (e, path) => worker.fetch(new Request('https://x.dev' + path), e);

test('validate rejects bad lists', () => {
  assert.equal(typeof validate(list(0)), 'string');
  assert.equal(typeof validate(list(2001)), 'string');
  assert.equal(typeof validate({ name: 'x', songs: [song(0, { id: 'short12345' })] }), 'string');
  assert.equal(typeof validate(list(1, 'x'.repeat(101))), 'string');
  assert.equal(typeof validate({ name: 'x', songs: [song(0, { title: 't'.repeat(201) })] }), 'string');
  assert.equal(typeof validate({ name: 'x', songs: [song(0, { artist: 'a'.repeat(201) })] }), 'string');
  assert.equal(typeof validate({ name: '   ', songs: [song()] }), 'string');
  assert.equal(typeof validate(null), 'string');
});

test('validate trims the name and keeps title/artist', () => {
  const v = validate({ name: '  chill  ', songs: [{ id: ID, title: 'T', artist: 'A', junk: 1 }] });
  assert.deepEqual(v, { name: 'chill', songs: [{ id: ID, title: 'T', artist: 'A' }] });
});

test('POST then GET round-trips name and songs', async () => {
  const e = env();
  const r = await post(e, list(3));
  assert.equal(r.status, 201);
  const { code } = await r.json();
  const g = await get(e, '/api/lists/' + code);
  assert.equal(g.status, 200);
  assert.equal(g.headers.get('access-control-allow-origin'), '*');
  assert.deepEqual(await g.json(), list(3));
});

test('POST the same list twice gives the same code and 200 the second time', async () => {
  const e = env();
  const a = await post(e, list(2));
  const b = await post(e, list(2));
  assert.equal(a.status, 201);
  assert.equal(b.status, 200);
  assert.equal((await a.json()).code, (await b.json()).code);
});

test('the 51st new list from one IP gets 429, re-posting an existing one does not', async () => {
  const e = env();
  for (let i = 0; i < 50; i++) assert.equal((await post(e, list(1, 'n' + i))).status, 201);
  assert.equal((await post(e, list(1, 'n0'))).status, 200);
  assert.equal((await post(e, list(1, 'new'))).status, 429);
  assert.equal((await post(e, list(1, 'new'), '2.2.2.2')).status, 201);
});

test('body over 512 KB gets 413', async () => {
  const r = await post(env(), null, '1.1.1.1', 'x'.repeat(512 * 1024 + 1));
  assert.equal(r.status, 413);
});

test('bad json gets 400', async () => {
  const r = await post(env(), null, '1.1.1.1', '{nope');
  assert.equal(r.status, 400);
  assert.ok((await r.json()).error);
});

test('GET unknown code: api 404, page 404', async () => {
  const e = env();
  assert.equal((await get(e, '/api/lists/abcdefg')).status, 404);
  const p = await get(e, '/abcdefg');
  assert.equal(p.status, 404);
  assert.match(p.headers.get('content-type'), /html/);
});

test('page escapes <script> in name and title, in body and og:title', () => {
  const html = page({ name: '<script>alert(1)</script>', songs: [{ id: ID, title: '<script>x</script>', artist: '"a"' }] }, 'abcdefg', 'https://x.dev');
  assert.ok(!html.includes('<script>'));
  assert.ok(html.includes('&lt;script&gt;alert(1)&lt;/script&gt;'));
  assert.match(html, /<meta property="og:title" content="[^"]*&lt;script&gt;/);
  assert.equal(escapeHtml(`<&>"'`), '&lt;&amp;&gt;&quot;&#39;');
});

test('page has og:title and og:image of the first song', () => {
  const html = page({ name: 'chill', songs: [song(0), song(1)] }, 'abcdefg', 'https://x.dev');
  assert.ok(html.includes('<meta property="og:title" content="chill · 2 songs">'));
  assert.ok(html.includes(`<meta property="og:image" content="https://i.ytimg.com/vi/${ID}/hqdefault.jpg">`));
  assert.ok(!html.includes('intent://'));
  assert.ok(html.includes('href="https://x.dev/abcdefg"'));
  const droid = page({ name: 'chill', songs: [song(0)] }, 'abcdefg', 'https://x.dev', true);
  assert.ok(droid.includes('intent://x.dev/abcdefg#Intent;scheme=https;package=id.volvasight.muvyn;'));
  assert.ok(html.includes('https://volvasight.github.io/muvyn/download/'));
  assert.ok(droid.includes(`;S.browser_fallback_url=${encodeURIComponent('https://volvasight.github.io/muvyn/')};end`));
});

test('assetlinks.json names the package and the fingerprint', async () => {
  const r = await get(env(), '/.well-known/assetlinks.json');
  const j = await r.json();
  assert.equal(j[0].target.package_name, 'id.volvasight.muvyn');
  assert.deepEqual(j[0].target.sha256_cert_fingerprints, ['AA:BB']);
});

test('newCode is 7 chars of [0-9a-zA-Z]', () => {
  for (let i = 0; i < 100; i++) assert.match(newCode(), /^[0-9a-zA-Z]{7}$/);
});

test('create refuses with 500 when IP_SALT is missing', async () => {
  const e = env();
  delete e.IP_SALT;
  assert.equal((await post(e, list(1))).status, 500);
});

test('quota key does not contain the plain ip hash (salted)', async () => {
  const a = env(), b = env();
  b.IP_SALT = 'other';
  let ka, kb;
  for (const [e, set] of [[a, (k) => (ka = k)], [b, (k) => (kb = k)]]) {
    const orig = e.DB.prepare.bind(e.DB);
    e.DB.prepare = (sql) => { const p = orig(sql); const bind = p.bind; p.bind = (...x) => { if (sql.includes('quota') && !x[0].endsWith(':all')) set(x[0]); return bind(...x); }; return p; };
    await post(e, list(1));
  }
  assert.ok(ka && kb && ka !== kb);
});

test('chunked upload over 512 KB gets 413 without content-length', async () => {
  const chunk = new TextEncoder().encode('x'.repeat(100 * 1024));
  let sent = 0;
  const body = new ReadableStream({ pull(c) { if (sent++ < 10) c.enqueue(chunk); else c.close(); } });
  const r = await worker.fetch(new Request('https://x.dev/api/lists', { method: 'POST', body, duplex: 'half' }), env());
  assert.equal(r.status, 413);
});

test('declared content-length over 512 KB gets 413', async () => {
  const r = await worker.fetch(new Request('https://x.dev/api/lists', { method: 'POST', headers: { 'content-length': String(512 * 1024 + 1) }, body: '{}' }), env());
  assert.equal(r.status, 413);
});

test('quotaIp buckets ipv6 by /64 and leaves ipv4 alone', () => {
  assert.equal(quotaIp('1.2.3.4'), '1.2.3.4');
  assert.equal(quotaIp('2001:db8:1:2:aaaa:bbbb:cccc:dddd'), quotaIp('2001:0db8:0001:0002::1'));
  assert.notEqual(quotaIp('2001:db8:1:2::1'), quotaIp('2001:db8:1:3::1'));
  assert.equal(quotaIp('2001:db8::5'), quotaIp('2001:db8:0:0:9::'));
  assert.equal(quotaIp('::1'), quotaIp('0:0:0:0:5:5:5:5'));
  assert.equal(quotaIp('::ffff:1.2.3.4'), '1.2.3.4');
});

test('one ipv6 /64 shares one daily limit', async () => {
  const e = env();
  let last;
  for (let i = 0; i < 51; i++) last = await post(e, list(1, 'n' + i), `2001:db8:1:2:${i}::1`);
  assert.equal(last.status, 429);
});

test('global daily cap of 5000 new lists, dedupe hits do not count', async () => {
  const e = env();
  const ip = (i) => `10.${i >> 16}.${(i >> 8) & 255}.${i & 255}`;
  for (let i = 0; i < 5000; i++) assert.equal((await post(e, list(1, 'g' + i), ip(i))).status, 201);
  assert.equal((await post(e, list(1, 'g0'), ip(9000))).status, 200); // dedupe, not counted
  assert.equal((await post(e, list(1, 'over'), ip(9001))).status, 429);
});
