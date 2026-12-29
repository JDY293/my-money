'use strict';

/**
 * MY-MONEY Production Frontend Static Server (Tailscale same-origin PWA).
 * - Built-in Node.js modules only (zero external dependencies).
 * - Strictly binds to 127.0.0.1:4173 (loopback only, exposed via tailscale serve).
 * - Serves frontend/dist under /my-money/ with SPA fallback and path-traversal protection.
 * - Does NOT handle /api requests.
 */
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');

const HOST = '127.0.0.1';
const PORT = Number(process.env.FRONTEND_STATIC_PORT || 4173);
const BASE_PATH = '/my-money/';
const DIST_DIR = path.resolve(__dirname, '..', 'frontend', 'dist');
const INDEX_HTML = path.join(DIST_DIR, 'index.html');

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.ico': 'image/x-icon',
  '.woff2': 'font/woff2',
  '.woff': 'font/woff',
  '.txt': 'text/plain; charset=utf-8',
};

function cacheControlFor(relPath) {
  if (relPath === 'index.html' || relPath === 'sw.js' || relPath === 'manifest.webmanifest') {
    return 'no-cache';
  }
  if (relPath.startsWith('assets/')) {
    return 'public, max-age=31536000, immutable';
  }
  return 'public, max-age=3600';
}

function sendFile(res, filePath, relPath, method) {
  fs.stat(filePath, (err, stat) => {
    if (err || !stat.isFile()) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not Found');
      return;
    }
    const ext = path.extname(filePath).toLowerCase();
    res.writeHead(200, {
      'Content-Type': MIME_TYPES[ext] || 'application/octet-stream',
      'Content-Length': stat.size,
      'Cache-Control': cacheControlFor(relPath),
      'X-Content-Type-Options': 'nosniff',
    });
    if (method === 'HEAD') {
      res.end();
      return;
    }
    fs.createReadStream(filePath).pipe(res);
  });
}

if (!fs.existsSync(INDEX_HTML)) {
  console.error(`Missing production bundle: ${INDEX_HTML}`);
  process.exit(1);
}

const server = http.createServer((req, res) => {
  const method = req.method || 'GET';
  if (method !== 'GET' && method !== 'HEAD') {
    res.writeHead(405, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Method Not Allowed');
    return;
  }

  let pathname;
  try {
    pathname = decodeURIComponent((req.url || '/').split('?')[0]);
  } catch {
    res.writeHead(400, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Bad Request');
    return;
  }

  // Never handle API paths (Tailscale Serve routes /api separately to Backend)
  if (pathname === '/api' || pathname.startsWith('/api/')) {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Not Found');
    return;
  }

  // Redirect root and bare /my-money to /my-money/
  if (pathname === '/' || pathname === '/my-money') {
    res.writeHead(302, { Location: BASE_PATH });
    res.end();
    return;
  }

  if (!pathname.startsWith(BASE_PATH)) {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Not Found');
    return;
  }

  const rawRel = pathname.slice(BASE_PATH.length);
  const relPath = rawRel === '' ? 'index.html' : rawRel;

  // Path traversal protection: normalized absolute path must stay inside DIST_DIR
  const resolved = path.resolve(DIST_DIR, relPath);
  if (resolved !== DIST_DIR && !resolved.startsWith(DIST_DIR + path.sep)) {
    res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Forbidden');
    return;
  }

  // Serve exact static file if present; otherwise SPA fallback to index.html for extensionless routes
  if (fs.existsSync(resolved) && fs.statSync(resolved).isFile()) {
    sendFile(res, resolved, relPath.replace(/\\/g, '/'), method);
    return;
  }

  if (!path.extname(relPath)) {
    sendFile(res, INDEX_HTML, 'index.html', method);
    return;
  }

  res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
  res.end('Not Found');
});

server.listen(PORT, HOST, () => {
  console.log(`MY-MONEY static server listening on http://${HOST}:${PORT}${BASE_PATH} -> ${DIST_DIR} (PID ${process.pid})`);
});
