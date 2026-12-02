// Llegeix-me — service worker: funciona sense connexió i rep arxius compartits
const V = 'llegeixme-v4';
const CDN = 'llegeixme-cdn';
const SHELL = ['./', './index.html', './manifest.webmanifest', './icon.svg', './icon-192.png', './icon-512.png'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(V).then(c => c.addAll(SHELL)));
  self.skipWaiting();
});

self.addEventListener('activate', e => {
  e.waitUntil(
    caches.keys()
      .then(ks => Promise.all(ks.filter(k => ![V, CDN, 'share-inbox'].includes(k)).map(k => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', e => {
  const r = e.request;
  const u = new URL(r.url);

  // Arxius compartits des d'altres apps (Android: "Comparteix amb Llegeix-me")
  if (r.method === 'POST' && u.pathname.endsWith('/share')) {
    e.respondWith((async () => {
      try {
        const fd = await r.formData();
        const c = await caches.open('share-inbox');
        let n = 0;
        for (const f of fd.getAll('files')) {
          if (f && typeof f === 'object' && f.name) {
            await c.put(new Request(`./inbox/${Date.now()}-${n++}/${encodeURIComponent(f.name)}`),
              new Response(f, { headers: { 'content-type': f.type || 'application/octet-stream' } }));
          }
        }
        const text = [fd.get('title'), fd.get('text'), fd.get('url')].filter(Boolean).join('\n\n');
        if (text && !n) {
          const name = (fd.get('title') || 'Text compartit').toString().slice(0, 60) + '.txt';
          await c.put(new Request(`./inbox/${Date.now()}/${encodeURIComponent(name)}`),
            new Response(text, { headers: { 'content-type': 'text/plain' } }));
        }
      } catch (err) { /* ignora */ }
      return Response.redirect('./?share=1', 303);
    })());
    return;
  }

  if (r.method !== 'GET') return;

  // Llibreries i fonts: primer la memòria cau
  if (/(^|\.)cdn\.jsdelivr\.net$|^fonts\.(googleapis|gstatic)\.com$/.test(u.host)) {
    e.respondWith(caches.open(CDN).then(async c => {
      const hit = await c.match(r);
      if (hit) return hit;
      const res = await fetch(r);
      if (res.ok || res.type === 'opaque') c.put(r, res.clone());
      return res;
    }));
    return;
  }

  // L'app: mostra la versió desada i actualitza-la en segon pla
  if (u.origin === self.location.origin) {
    e.respondWith(caches.match(r, { ignoreSearch: r.mode === 'navigate' }).then(hit => {
      const net = fetch(r).then(res => {
        if (res.ok) { const cl = res.clone(); caches.open(V).then(c => c.put(r, cl)); }
        return res;
      }).catch(() => hit || caches.match('./index.html'));
      return hit || net;
    }));
  }
});
