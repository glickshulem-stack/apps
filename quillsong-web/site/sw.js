// Quillsong reading website: offline support.
// - Book files saved with "Save on this phone" live in cache 'qs-books-v1' under /f/<book>/<file> (no key).
//   Audio needs byte ranges (iPhone asks for them), so ranges are cut from the saved file here.
// - The page itself is kept in 'qs-shell' so the app opens without internet.
const BOOKS = 'qs-books-v1', SHELL = 'qs-shell-v2';
const SHELL_FILES = ['/', '/index.html', '/page-flip.browser.js', '/manifest.webmanifest', '/icon.svg', '/icon-180.png', '/icon-512.png'];
self.addEventListener('install', e => { e.waitUntil(caches.open(SHELL).then(c => c.addAll(SHELL_FILES)).catch(() => {})); self.skipWaiting(); });
self.addEventListener('activate', e => e.waitUntil(caches.delete('qs-shell-v1').catch(() => {}).then(() => self.clients.claim())));

async function fromSaved(req) {
  const url = new URL(req.url);
  const hit = await (await caches.open(BOOKS)).match(url.pathname);
  if (!hit) return null;
  const range = req.headers.get('range');
  if (!range) return hit;
  const buf = await hit.arrayBuffer();
  const size = buf.byteLength;
  const m = /^bytes=(\d*)-(\d*)$/.exec(range) || [];
  let start = m[1] ? +m[1] : (m[2] ? Math.max(0, size - +m[2]) : 0);
  let end = m[1] && m[2] ? Math.min(+m[2], size - 1) : size - 1;
  if (start >= size) return new Response(null, { status: 416, headers: { 'content-range': `bytes */${size}` } });
  return new Response(buf.slice(start, end + 1), { status: 206, headers: {
    'content-type': hit.headers.get('content-type') || 'audio/mp4', 'content-range': `bytes ${start}-${end}/${size}`,
    'content-length': String(end - start + 1), 'accept-ranges': 'bytes' } });
}

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== location.origin) return;
  if (url.pathname.startsWith('/f/')) {
    e.respondWith(fromSaved(req).then(r => r || fetch(req)));
    return;
  }
  if (url.pathname.startsWith('/api/')) return;
  // page + icons: fresh when online, saved copy when offline
  e.respondWith(fetch(req).then(r => {
    if (r.ok && (req.mode === 'navigate' || SHELL_FILES.includes(url.pathname))) {
      const copy = r.clone();
      caches.open(SHELL).then(c => c.put(req.mode === 'navigate' ? '/' : url.pathname, copy));
    }
    return r;
  }).catch(async () => (await caches.match(req.mode === 'navigate' ? '/' : url.pathname)) || Response.error()));
});
