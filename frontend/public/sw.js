/* MY-MONEY Service Worker — Static app shell caching only.
 * Security policy: NEVER cache /api/**, auth requests, JWT/refresh tokens,
 * financial/transaction data, or cross-origin/Tailscale backend responses.
 */
const CACHE_NAME = 'my-money-shell-v1';
const BASE_PATH = '/my-money/';
const SHELL_ASSETS = [
  BASE_PATH,
  `${BASE_PATH}index.html`,
  `${BASE_PATH}manifest.webmanifest`,
  `${BASE_PATH}favicon.svg`,
  `${BASE_PATH}icons/icon-192.png`,
  `${BASE_PATH}icons/icon-512.png`,
];

const EXCLUDED_PATH_PREFIXES = [
  '/api/',
  `${BASE_PATH}api/`,
];

const EXCLUDED_AUTH_SEGMENTS = [
  '/login',
  '/signup',
  '/logout',
  '/refresh',
  '/oauth',
  '/verify-email',
  '/forgot-password',
  '/reset-password',
];

function isCacheableStaticRequest(request) {
  if (request.method !== 'GET') return false;
  if (request.headers.has('Authorization')) return false;

  let url;
  try {
    url = new URL(request.url);
  } catch {
    return false;
  }

  // Strictly exclude cross-origin requests (e.g., Tailscale / external backend APIs)
  if (url.origin !== self.location.origin) return false;
  if (!url.pathname.startsWith(BASE_PATH)) return false;

  // Strictly exclude API paths
  if (EXCLUDED_PATH_PREFIXES.some((prefix) => url.pathname.startsWith(prefix))) {
    return false;
  }

  // Navigation requests are handled separately (network-first)
  if (request.mode === 'navigate') return false;

  // Exclude auth endpoints just in case any non-navigate fetch hits them
  const relPath = url.pathname.slice(BASE_PATH.length - 1);
  if (EXCLUDED_AUTH_SEGMENTS.some((seg) => relPath === seg || relPath.startsWith(`${seg}/`))) {
    return false;
  }

  return (
    url.pathname.startsWith(`${BASE_PATH}assets/`) ||
    url.pathname.startsWith(`${BASE_PATH}icons/`) ||
    url.pathname === `${BASE_PATH}manifest.webmanifest` ||
    url.pathname === `${BASE_PATH}favicon.svg`
  );
}

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) => cache.addAll(SHELL_ASSETS))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(
          keys
            .filter((key) => key !== CACHE_NAME)
            .map((key) => caches.delete(key))
        )
      )
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const { request } = event;
  if (request.method !== 'GET') return;

  let url;
  try {
    url = new URL(request.url);
  } catch {
    return;
  }

  // Never intercept cross-origin or API requests
  if (url.origin !== self.location.origin) return;
  if (EXCLUDED_PATH_PREFIXES.some((prefix) => url.pathname.startsWith(prefix))) return;
  if (request.headers.has('Authorization')) return;

  // HTML navigations inside /my-money/: Network-first with cached shell fallback offline
  if (request.mode === 'navigate' && url.pathname.startsWith(BASE_PATH)) {
    event.respondWith(
      fetch(request)
        .then((response) => {
          if (response && response.ok && response.type === 'basic') {
            const copy = response.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(`${BASE_PATH}index.html`, copy));
          }
          return response;
        })
        .catch(() => caches.match(`${BASE_PATH}index.html`))
    );
    return;
  }

  // Versioned static assets: Cache-first, populating cache on successful network fetch
  if (isCacheableStaticRequest(request)) {
    event.respondWith(
      caches.match(request).then((cached) => {
        if (cached) return cached;
        return fetch(request).then((response) => {
          if (response && response.ok && response.type === 'basic') {
            const copy = response.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(request, copy));
          }
          return response;
        });
      })
    );
  }
});
