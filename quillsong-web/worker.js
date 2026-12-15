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
//   PUT  /api/upload/<bookId>/<file>  or  /api/upload/<bookId>/v/<Voice>/<file>  (one folder per recorded voice)  Authorization: Bearer <Su's ID token>   (book.json last: it updates the library)
//   DELETE /api/book/<bookId>  or  /api/book/<bookId>/v/<Voice>   Authorization: Bearer <Su's ID token>
//   PUT /api/inbox/<file name>?k=KEY  a reader's own book file -> {file:'_inbox/<uid>/<time>-<name>'}; GET/DELETE /api/inbox/<uid>/<time>-<name> (Su only)
//   PUT /api/upload/_voices/<Name>.m4a | voices.json, DELETE /api/voice/<Name>.m4a   (Su only)
const VER = '0.15.2';
const KEY_DAYS = 14;
const FILE_RE = /^(book\.json|cover\.(jpg|png)|source\.(epub|pdf)|ch\d{3}\.(json|m4a|draft\.json))$/;
// Voice samples: _voices/voices.json = [{name, sample:'<Name>.m4a', note?}] and _voices/<Name>.m4a
const VOICE_RE = /^(voices\.json|[A-Za-z0-9][A-Za-z0-9 _-]{0,39}\.m4a)$/;
const okPath = (id, name) => id === '_voices' ? VOICE_RE.test(name || '') : ID_RE.test(id || '') && FILE_RE.test(name || '');
// A book can be recorded in several voices: <id>/v/<Voice>/book.json + chNNN.* (0.6.0). Old books keep files at <id>/.
const IMG_RE = /^i\d{3,4}\.(jpg|png|gif|webp)$/;
const ctype = n => n.endsWith('.epub') ? 'application/epub+zip' : n.endsWith('.pdf') ? 'application/pdf' : n.endsWith('.m4a') ? 'audio/mp4' : n.endsWith('.json') ? 'application/json' : n.endsWith('.png') ? 'image/png' : n.endsWith('.gif') ? 'image/gif' : n.endsWith('.webp') ? 'image/webp' : 'image/jpeg';
const VNAME_RE = /^[A-Za-z0-9][A-Za-z0-9 _-]{0,39}$/;
function splitKey(key) {   // -> normalized R2 key or null
  const a = key.split('/');
  if (a.length === 2 && okPath(a[0], a[1])) return a.join('/');
  // book pictures (0.10.1): <id>/img/<name> or <id>/v/<Voice>/img/<name>
  if (a.length === 3 && a[1] === 'img' && ID_RE.test(a[0]) && IMG_RE.test(a[2])) return a.join('/');
  if (a.length === 5 && a[1] === 'v' && a[3] === 'img' && ID_RE.test(a[0]) && VNAME_RE.test(a[2]) && IMG_RE.test(a[4])) return a.join('/');
  if (a.length === 4 && a[1] === 'v' && ID_RE.test(a[0]) && VNAME_RE.test(a[2]) && FILE_RE.test(a[3]) && !/^cover/.test(a[3])) return a.join('/');
  return null;
}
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
      if (p === '/api/usage' && req.method === 'GET') return await usage(req, env);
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
// Removed readers (Su's Recorder writes _access/revoked.json = {uids:[...], at}); read at most every 45 s.
// Only Su can write it (owner upload) and nobody can download it (not a book path).
const REVOKED = '_access/revoked.json';
let revoked = null;
async function revokedSet(env) {
  if (revoked && Date.now() - revoked.t < 45000) return revoked.s;
  let s = new Set();
  try { const o = await env.BOOKS.get(REVOKED); if (o) s = new Set(((await o.json()) || {}).uids || []); } catch {}
  revoked = { t: Date.now(), s };
  return s;
}
async function checkKey(k, env) {
  const m = /^([A-Za-z0-9]+)\.(\d+)\.([0-9a-f]{32})$/.exec(k || '');
  if (!m || +m[2] < Date.now() / 1000) return false;
  if ((await revokedSet(env)).has(m[1])) return false;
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
  if (status !== 'approved' || (await revokedSet(env)).has(claims.sub)) return json({ status: status === 'approved' ? 'removed' : status });
  return json({ status, admin: false, key: await makeKey(claims.sub, env) });
}

async function file(req, env, url) {
  if (!(await checkKey(url.searchParams.get('k'), env))) return new Response('Sign in again', { status: 401 });
  const key = decodeURIComponent(url.pathname.slice(3));
  if (!splitKey(key)) return new Response('Not found', { status: 404 });
  const name = key.split('/').pop();
  const range = req.headers.get('range');
  const head = await env.BOOKS.head(key);
  if (!head) return new Response('Not found', { status: 404 });
  const size = head.size;
  const h = new Headers();
  head.writeHttpMetadata(h);
  h.set('etag', head.httpEtag);
  h.set('accept-ranges', 'bytes');
  h.set('cache-control', 'private, max-age=86400');
  if (!h.get('content-type')) h.set('content-type', ctype(name));
  const dl = url.searchParams.get('dl');
  if (dl && /^source\./.test(name)) h.set('content-disposition', `attachment; filename*=UTF-8''${encodeURIComponent(dl.slice(0, 150) + name.slice(6))}`);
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
  const raw = decodeURIComponent(p.slice('/api/upload/'.length));
  if (raw === REVOKED) { await env.BOOKS.put(REVOKED, req.body, { httpMetadata: { contentType: 'application/json' } }); revoked = null; return json({ ok: true }); }
  const key = splitKey(raw);
  if (!key) return json({ error: 'bad name' }, 400);
  const id = key.split('/')[0], name = key.split('/').pop();
  const type = ctype(name);
  await env.BOOKS.put(key, req.body, { httpMetadata: { contentType: type } });
  if (name === 'book.json' && id !== '_voices') { await findCover(env, id); await reindex(env); }
  else if (/^(cover|source)\./.test(name) && key.split('/').length === 2) await reindex(env);   // a book or series cover changed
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

// Su: how much of the bucket is used (R2 free tier = 10 GB). books = bytes per top-level folder
async function usage(req, env) {
  try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
  let bytes = 0, objects = 0, cursor; const books = {};
  do {
    const l = await env.BOOKS.list({ cursor, limit: 1000 });
    for (const o of l.objects) { bytes += o.size; objects++; const id = o.key.split('/')[0]; books[id] = (books[id] || 0) + o.size; }
    cursor = l.truncated ? l.cursor : null;
  } while (cursor);
  return json({ bytes, objects, books });
}

async function removeBook(req, env, p) {
  try { await requireSu(req, env); } catch (e) { return json({ error: e.message }, e.status || 401); }
  const id = decodeURIComponent(p.slice('/api/book/'.length));   // <bookId>  or  <bookId>/v/<Voice> (only that voice)
  const a = id.split('/');
  if (!(a.length === 1 && ID_RE.test(id)) && !(a.length === 3 && a[1] === 'v' && ID_RE.test(a[0]) && VNAME_RE.test(a[2]))) return json({ error: 'bad name' }, 400);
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
    const v = await bookVoices(env, id); if (!v.length) return;
    const b = v[0].b;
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
// Every recorded voice of a book: the old top-level book.json (if any) + each v/<Voice>/book.json.
async function bookVoices(env, id) {
  const out = [];
  const top = await env.BOOKS.get(id + '/book.json');
  if (top) { try { const b = await top.json(); out.push({ name: b.voice || 'Voice', path: '', b, at: top.uploaded }); } catch {} }
  const l = await env.BOOKS.list({ prefix: id + '/v/', delimiter: '/' });
  for (const pre of l.delimitedPrefixes) {
    const o = await env.BOOKS.get(pre + 'book.json'); if (!o) continue;
    try { const b = await o.json(); out.push({ name: pre.slice(id.length + 3, -1), path: pre.slice(id.length + 1), b, at: o.uploaded }); } catch {}
  }
  return out;
}

async function reindex(env) {
  const books = [], serCov = {};
  let cursor;
  do {
    const l = await env.BOOKS.list({ delimiter: '/', cursor });
    for (const pre of l.delimitedPrefixes) {
      const id = pre.slice(0, -1);
      if (id.startsWith('_')) continue;
      const vs = await bookVoices(env, id);
      if (!vs.length) continue;
      const voices = vs.map(v => {   // a book still recording lists unrecorded chapters as {pending, ready}
        const chapters = (v.b.chapters || []).map(c => c.pending || !c.audio || !c.text
          ? { title: c.title, pending: true, ready: +c.ready || 0, ...(typeof c.draft === 'string' && FILE_RE.test(c.draft) ? { draft: c.draft } : {}) }
          : { title: c.title, audio: c.audio, text: c.text, duration: c.duration });
        const rec = !!v.b.recording || chapters.some(c => c.pending);
        return { name: v.name, path: v.path, duration: v.b.duration || chapters.reduce((a, c) => a + (c.duration || 0), 0), chapters,
          ...(rec ? { recording: true, eta: +v.b.eta || 0 } : {}) };
      });
      const b = vs[0].b;
      const cover = b.cover || ((await env.BOOKS.head(id + '/cover.jpg')) ? 'cover.jpg' : null);
      const added = vs.map(v => String(v.at)).sort()[0];
      books.push({ id, title: b.title || id, author: b.author || '', cover, duration: voices[0].duration, voice: voices[0].name,
        added, chapters: voices[0].chapters, voices, ...(voices[0].recording ? { recording: true, eta: voices[0].eta } : {}),
        ...(b.series && b.series.id ? { series: { id: String(b.series.id).slice(0, 120), title: String(b.series.title || b.series.id).slice(0, 200), number: +b.series.number || 0, of: +b.series.of || 0 } } : {}) });
    }
    cursor = l.truncated ? l.cursor : null;
  } while (cursor);
  // series cover set in the Recorder: <seriesId>/cover.jpg (a folder with no book.json)
  for (const b of books) if (b.series) {
    const sid = b.series.id;
    if (!(sid in serCov)) serCov[sid] = ID_RE.test(sid) && !!(await env.BOOKS.head(sid + '/cover.jpg'));
    if (serCov[sid]) b.series.cover = 'cover.jpg';
  }
  // the original book file (no audio) that readers may download: <id>/source.epub|pdf, else the series' <seriesId>/source.*
  const srcOf = async id => { if (!ID_RE.test(id)) return null; for (const n of ['source.epub', 'source.pdf']) if (await env.BOOKS.head(id + '/' + n)) return n; return null; };
  const serSrc = {};
  for (const b of books) {
    let n = await srcOf(b.id);
    if (n) { b.source = { id: b.id, name: n }; continue; }
    if (b.series) { const sid = b.series.id; if (!(sid in serSrc)) serSrc[sid] = await srcOf(sid); if (serSrc[sid]) b.source = { id: sid, name: serSrc[sid], whole: true }; }
  }
  books.sort((a, b) => String(b.added).localeCompare(String(a.added)));
  await env.BOOKS.put('index.json', JSON.stringify({ books }), { httpMetadata: { contentType: 'application/json' } });
}
