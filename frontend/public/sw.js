// Splitmint's service worker. It keeps a copy of the app itself (HTML, scripts, styles, icons) so the
// app opens without a connection. It never caches /api: money data always comes from the server, and
// expenses added offline wait in the page's own outbox until they can be sent.
const SHELL = 'splitmint-shell-v2';
const PRECACHE = ['/', '/manifest.json', '/favicon.svg', '/icons/icon-192.png', '/icons/icon-512.png'];

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(SHELL);
    await cache.addAll(PRECACHE);
    // Also cache the scripts and styles the current page needs, read from index.html.
    const html = await (await fetch('/', { cache: 'no-store' })).text();
    const assets = [...html.matchAll(/(?:src|href)="(\/assets\/[^"]+)"/g)].map((m) => m[1]);
    await cache.addAll(assets);
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    for (const k of await caches.keys()) if (k !== SHELL) await caches.delete(k);
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/actuator/')) return;
  // Video, audio and captions always come from the network: browsers ask for them in pieces (Range),
  // which a cache can't store, and keeping them offline isn't worth the space.
  if (req.headers.has('range') || req.destination === 'video' || req.destination === 'audio' || req.destination === 'track'
    || /\.(mp4|webm|vtt)$/.test(url.pathname)) return;

  // Pages: try the network so new versions show up, fall back to the saved app when offline.
  if (req.mode === 'navigate') {
    event.respondWith((async () => {
      try {
        const res = await fetch(req);
        if (res.ok) (await caches.open(SHELL)).put('/', res.clone());
        return res;
      } catch {
        return (await caches.match('/')) ?? Response.error();
      }
    })());
    return;
  }

  // Built files have a content hash in their name, so a saved copy is always right.
  if (url.pathname.startsWith('/assets/') || url.pathname.startsWith('/icons/') || url.pathname === '/favicon.svg') {
    event.respondWith((async () => {
      const hit = await caches.match(req);
      if (hit) return hit;
      const res = await fetch(req);
      if (res.ok) (await caches.open(SHELL)).put(req, res.clone());
      return res;
    })());
  }
});
