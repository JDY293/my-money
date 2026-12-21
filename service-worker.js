const CACHE_NAME = 'my-money-v4';
const ASSETS = [
  './',
  './index.html',
  './style.css',
  './db.js',
  './transaction.js',
  './budget.js',
  './statistics.js',
  './recurring.js',
  './savings.js',
  './assets.js',
  './backup.js',
  './import-kakaobank.js',
  './app.js',
  './manifest.json',
  './icon.png',
  './icon.svg'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(ASSETS))
  );
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
    )
  );
  self.clients.claim();
});

self.addEventListener('fetch', (event) => {
  if (event.request.method !== 'GET') return;
  event.respondWith(
    caches.match(event.request).then((cached) => {
      if (cached) return cached;
      return fetch(event.request).catch(() => caches.match('./index.html'));
    })
  );
});
