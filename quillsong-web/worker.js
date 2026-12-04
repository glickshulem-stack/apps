// Quillsong reading website — the gatekeeper.
// Books live in the private R2 bucket "quillsong-books" as <bookId>/book.json, chNNN.json, chNNN.m4a, cover.jpg
// (format: recorder/NOTES.md). Only approved readers (Firestore readers/{uid}.status == 'approved',
// a books-only list Su approves in Studio) get a key to read them. Only Su (the Studio
// email/password user) may upload or delete.
//
// API
//   POST /api/session        Authorization: Bearer <Firebase ID token>  -> {status, key?, admin}
//   GET  /api/books?k=KEY    -> {books:[{id,title,author,cover,duration,chapters}]}
//   GET  /f/<bookId>/<file>?k=KEY   the file itself (Range supported, so audio can stream and jump)
//   PUT  /api/upload/<bookId>/<file>  Authorization: Bearer <Su's ID token>   (book.json last: it updates the library)
//   DELETE /api/book/<bookId>        Authorization: Bearer <Su's ID token>
//   PUT /api/inbox/<file name>?k=KEY  a reader's own book file -> {file:'_inbox/<uid>/<time>-<name>'}; GET/DELETE /api/inbox/<uid>/<time>-<name> (Su only)
//   PUT /api/upload/_voices/<Name>.m4a | voices.json, DELETE /api/voice/<Name>.m4a   (Su only)
const VER = '0.4.0';
const KEY_DAYS = 14;
const FILE_RE = /^(book\.json|cover\.(jpg|png)|ch\d{3}\.(json|m4a))$/;
// Voice samples: _voices/voices.json = [{name, sample:'<Name>.m4a', note?}] and _voices/<Name>.m4a
const VOICE_RE = /^(voices\.json|[A-Za-z0-9][A-Za-z0-9 _-]{0,39}\.m4a)$/;
const okPath = (id, name) => id === '_voices' ? VOICE_RE.test(name || '') : ID_RE.test(id || '') && FILE_RE.test(name || '');
const ID_RE = /^[A-Za-z0-9][A-Za-z0-9 _.,'()&!-]{0,99}$/;

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const p = url.pathname;
    try {
      if (p === '/api/ping') return json({ ok: true, ver: VER });
      if (p === '/api/session' && req.method === 'POST') return await session(req, env);
      if (p === '/api/books' && req.method === 'GET') {
        if (!(await checkKey(url.searchParams.get('k'), env))) return json({ error: 'key' }, 401);
        const idx = await env.BOOKS.get('index.json');
        return new Response(idx ? idx.body : '{"books":[]}', { headers: { 'content-type': 'application/json', 'cache-control': 'no-store' } });
      }
      if (p.startsWith('/f/') && (req.method === 'GET' || req.method === 'HEAD')) return await file(req, env, url);
      if (p.startsWith('/api/upload/') && req.method === 'PUT') return await upload(req, env, p);
      if (p.startsWith('/api/book/') && req.method === 'DELETE') return await removeBook(req, env, p);
      if (p === '/api/covers' && req.method === 'POST') {   // Su: find covers for books that have none, then rebuild the list
        try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
        const idx = await (await env.BOOKS.get('index.json'))?.json() || { books: [] };
        for (const b of idx.books) if (!b.cover) await findCover(env, b.id);
        await reindex(env);
        return json({ ok: true });
      }
      if (p.startsWith('/api/inbox/') && req.method === 'PUT') return await inboxPut(req, env, url);
      if (p.startsWith('/api/inbox/') && req.method === 'GET') return await inboxGet(req, env, p);
      if (p.startsWith('/api/inbox/') && req.method === 'DELETE') return await inboxDel(req, env, p);
      if (p.startsWith('/api/voice/') && req.method === 'DELETE') return await removeVoice(req, env, p);
      return json({ error: 'not found' }, 404);
    } catch (e) {
      return json({ error: String(e && e.message || e) }, 500);
    }
  },
};

function json(o, status = 200) {
  return new Response(JSON.stringify(o), { status, headers: { 'content-type': 'application/json', 'cache-control': 'no-store' } });
}

// ---------- Firebase ID tokens ----------
let jwks = null, jwksAt = 0;
async function googleKeys() {
  if (jwks && Date.now() - jwksAt < 3600e3) return jwks;
  const r = await fetch('https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com');
  jwks = (await r.json()).keys; jwksAt = Date.now();
  return jwks;
}
const b64u = s => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((s.length + 3) % 4)), c => c.charCodeAt(0));
async function verifyIdToken(tok, env) {
  const [h, b, s] = (tok || '').split('.');
  if (!s) throw new Error('bad token');
  const head = JSON.parse(new TextDecoder().decode(b64u(h)));
  const body = JSON.parse(new TextDecoder().decode(b64u(b)));
  const jwk = (await googleKeys()).find(k => k.kid === head.kid);
  if (!jwk || head.alg !== 'RS256') throw new Error('bad token');
  const key = await crypto.subtle.importKey('jwk', jwk, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['verify']);
  const ok = await crypto.subtle.verify('RSASSA-PKCS1-v1_5', key, b64u(s), new TextEncoder().encode(h + '.' + b));
  const now = Date.now() / 1000;
  if (!ok || body.aud !== env.FIREBASE_PROJECT || body.iss !== 'https://securetoken.google.com/' + env.FIREBASE_PROJECT
      || body.exp < now || !body.sub) throw new Error('bad token');
  return body;
}
const bearer = req => (req.headers.get('authorization') || '').replace(/^Bearer\s+/i, '');
const fsUrl = (env, path) => `https://firestore.googleapis.com/v1/projects/${env.FIREBASE_PROJECT}/databases/(default)/documents/${path}`;

// Su is the only one the Firestore rules let list members/ (isSu()), so a successful list = Su.
async function isSu(tok, env) {
  const r = await fetch(fsUrl(env, 'members?pageSize=1'), { headers: { authorization: 'Bearer ' + tok } });
  return r.ok;
}
async function requireSu(req, env) {
  const tok = bearer(req);
  await verifyIdToken(tok, env);
  if (!(await isSu(tok, env))) throw Object.assign(new Error('only Su may do this'), { status: 403 });
}

// ---------- reader keys (HMAC, secret kept in the bucket) ----------
let hmacKey = null;
async function secret(env) {
  if (hmacKey) return hmacKey;
  let o = await env.BOOKS.get('_secret');
  let raw;
  if (o) raw = await o.text();
  else {
    raw = [...crypto.getRandomValues(new Uint8Array(32))].map(x => x.toString(16).padStart(2, '0')).join('');
    await env.BOOKS.put('_secret', raw);
  }
  hmacKey = await crypto.subtle.importKey('raw', new TextEncoder().encode(raw), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign', 'verify']);
  return hmacKey;
}
const hex = buf => [...new Uint8Array(buf)].map(x => x.toString(16).padStart(2, '0')).join('');
async function makeKey(uid, env) {
  const exp = Math.floor(Date.now() / 1000) + KEY_DAYS * 86400;
  const msg = uid + '.' + exp;
  const sig = hex(await crypto.subtle.sign('HMAC', await secret(env), new TextEncoder().encode(msg)));
  return msg + '.' + sig.slice(0, 32);
}
async function checkKey(k, env) {
  const m = /^([A-Za-z0-9]+)\.(\d+)\.([0-9a-f]{32})$/.exec(k || '');
  if (!m || +m[2] < Date.now() / 1000) return false;
  const sig = hex(await crypto.subtle.sign('HMAC', await secret(env), new TextEncoder().encode(m[1] + '.' + m[2])));
  return sig.slice(0, 32) === m[3];
}

async function session(req, env) {
  const tok = bearer(req);
  let claims;
  try { claims = await verifyIdToken(tok, env); } catch { return json({ error: 'sign in again' }, 401); }
  if (await isSu(tok, env)) return json({ status: 'approved', admin: true, key: await makeKey(claims.sub, env) });
  const r = await fetch(fsUrl(env, 'readers/' + claims.sub), { headers: { authorization: 'Bearer ' + tok } });
  if (r.status === 404) return json({ status: 'none' });
  if (!r.ok) return json({ status: 'none', note: 'readers ' + r.status });
  const doc = await r.json();
  const status = doc.fields && doc.fields.status && doc.fields.status.stringValue || 'none';
  if (status !== 'approved') return json({ status });
  return json({ status, admin: false, key: await makeKey(claims.sub, env) });
}

async function file(req, env, url) {
  if (!(await checkKey(url.searchParams.get('k'), env))) return new Response('Sign in again', { status: 401 });
  const key = decodeURIComponent(url.pathname.slice(3));
  const [id, name, extra] = key.split('/');
  if (extra !== undefined || !okPath(id, name)) return new Response('Not found', { status: 404 });
  const range = req.headers.get('range');
  const head = await env.BOOKS.head(key);
  if (!head) return new Response('Not found', { status: 404 });
  const size = head.size;
  const h = new Headers();
  head.writeHttpMetadata(h);
  h.set('etag', head.httpEtag);
  h.set('accept-ranges', 'bytes');
  h.set('cache-control', 'private, max-age=86400');
  if (!h.get('content-type')) h.set('content-type', name.endsWith('.m4a') ? 'audio/mp4' : name.endsWith('.json') ? 'application/json' : 'image/jpeg');
  let opt = {};
  let status = 200;
  const m = range && /^bytes=(\d*)-(\d*)$/.exec(range);
  if (m && (m[1] || m[2])) {
    let start, end;
    if (m[1] === '') { start = Math.max(0, size - +m[2]); end = size - 1; }
    else { start = +m[1]; end = m[2] ? Math.min(+m[2], size - 1) : size - 1; }
    if (start >= size || start > end) return new Response(null, { status: 416, headers: { 'content-range': `bytes */${size}` } });
    opt.range = { offset: start, length: end - start + 1 };
    h.set('content-range', `bytes ${start}-${end}/${size}`);
    h.set('content-length', String(end - start + 1));
    status = 206;
  } else h.set('content-length', String(size));
  if (req.method === 'HEAD') return new Response(null, { status, headers: h });
  const obj = await env.BOOKS.get(key, opt);
  return new Response(obj.body, { status, headers: h });
}

async function upload(req, env, p) {
  try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
  const [id, name, extra] = decodeURIComponent(p.slice('/api/upload/'.length)).split('/');
  if (extra !== undefined || !okPath(id, name)) return json({ error: 'bad name' }, 400);
  const type = name.endsWith('.m4a') ? 'audio/mp4' : name.endsWith('.json') ? 'application/json' : name.endsWith('.png') ? 'image/png' : 'image/jpeg';
  await env.BOOKS.put(id + '/' + name, req.body, { httpMetadata: { contentType: type } });
  if (name === 'book.json' && id !== '_voices') { await findCover(env, id); await reindex(env); }
  return json({ ok: true });
}

// Readers send their own book file (EPUB/PDF/Word) to Su: _inbox/<uid>/<time>-<name>
const INBOX_MAX = 95 * 1024 * 1024;
async function inboxPut(req, env, url) {
  const k = url.searchParams.get('k');
  if (!(await checkKey(k, env))) return json({ error: 'key' }, 401);
  const uid = k.split('.')[0];
  const raw = decodeURIComponent(url.pathname.slice('/api/inbox/'.length));
  const ext = (/\.(epub|pdf|docx|doc|txt)$/i.exec(raw) || [])[1];
  if (!ext) return json({ error: 'Only EPUB, PDF or Word files' }, 400);
  const len = +req.headers.get('content-length') || 0;
  if (len > INBOX_MAX) return json({ error: 'File too big (max 95 MB)' }, 413);
  const name = raw.replace(/[^A-Za-z0-9 ._()-]+/g, '').replace(/\s+/g, ' ').trim().slice(-120) || ('book.' + ext);
  const key = `_inbox/${uid}/${Date.now()}-${name}`;
  await env.BOOKS.put(key, req.body, { httpMetadata: { contentDisposition: `attachment; filename="${name}"` } });
  return json({ ok: true, file: key, name });
}
async function inboxGet(req, env, p) {
  try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
  const key = '_inbox/' + decodeURIComponent(p.slice('/api/inbox/'.length));
  const o = await env.BOOKS.get(key);
  if (!o) return json({ error: 'not found' }, 404);
  const h = new Headers(); o.writeHttpMetadata(h); h.set('content-length', String(o.size));
  return new Response(o.body, { headers: h });
}
async function inboxDel(req, env, p) {
  try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
  await env.BOOKS.delete('_inbox/' + decodeURIComponent(p.slice('/api/inbox/'.length)));
  return json({ ok: true });
}

async function removeVoice(req, env, p) {
  try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
  const name = decodeURIComponent(p.slice('/api/voice/'.length));
  if (!VOICE_RE.test(name) || name === 'voices.json') return json({ error: 'bad name' }, 400);
  await env.BOOKS.delete('_voices/' + name);
  return json({ ok: true });
}

async function removeBook(req, env, p) {
  try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
  const id = decodeURIComponent(p.slice('/api/book/'.length));
  if (!ID_RE.test(id)) return json({ error: 'bad name' }, 400);
  let cursor;
  do {
    const l = await env.BOOKS.list({ prefix: id + '/', cursor });
    if (l.objects.length) await env.BOOKS.delete(l.objects.map(o => o.key));
    cursor = l.truncated ? l.cursor : null;
  } while (cursor);
  await reindex(env);
  return json({ ok: true });
}

// A book without its own cover gets one from Open Library (by title + author), saved as <id>/cover.jpg.
async function findCover(env, id) {
  try {
    if (await env.BOOKS.head(id + '/cover.jpg')) return;
    const b = await (await env.BOOKS.get(id + '/book.json')).json();
    const q = new URLSearchParams({ title: b.title || id, limit: '5', fields: 'cover_i,title,author_name' });
    if (b.author) q.set('author', b.author);
    const r = await fetch('https://openlibrary.org/search.json?' + q, { headers: { 'user-agent': 'QuillsongReader/1.0' } });
    const doc = ((await r.json()).docs || []).find(d => d.cover_i);
    if (!doc) return;
    const img = await fetch(`https://covers.openlibrary.org/b/id/${doc.cover_i}-L.jpg`);
    if (!img.ok) return;
    await env.BOOKS.put(id + '/cover.jpg', await img.arrayBuffer(), { httpMetadata: { contentType: 'image/jpeg' } });
  } catch {}
}

// index.json = the library list, rebuilt from every <id>/book.json.
async function reindex(env) {
  const books = [];
  let cursor;
  do {
    const l = await env.BOOKS.list({ delimiter: '/', cursor });
    for (const pre of l.delimitedPrefixes) {
      const id = pre.slice(0, -1);
      if (id.startsWith('_')) continue;
      const o = await env.BOOKS.get(id + '/book.json');
      if (!o) continue;
      try {
        const b = await o.json();
        const cover = b.cover || ((await env.BOOKS.head(id + '/cover.jpg')) ? 'cover.jpg' : null);
        books.push({ id, title: b.title || id, author: b.author || '', cover, duration: b.duration || 0,
          voice: b.voice || '', added: o.uploaded, chapters: (b.chapters || []).map(c => ({ title: c.title, audio: c.audio, text: c.text, duration: c.duration })) });
      } catch {}
    }
    cursor = l.truncated ? l.cursor : null;
  } while (cursor);
  books.sort((a, b) => String(b.added).localeCompare(String(a.added)));
  await env.BOOKS.put('index.json', JSON.stringify({ books }), { httpMetadata: { contentType: 'application/json' } });
}
