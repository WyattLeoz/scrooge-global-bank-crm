// Minimal static-host harness for the immutable frontend build.
//
// It reproduces what the future CloudFront distribution must do: serve the SPA with clean-route
// rewriting, and proxy API/local-support traffic to the owning backend service so failed API
// requests keep their real status/body instead of returning HTML. It is the local stand-in for that
// hosting and doubles as the executable reference for the hosting requirements.
//
// Routing rules (also the SPA-fallback exclusion list for the hosting document):
//   * /api/*, /actuator/*  -> proxied, never SPA-fallback
//   * /assets/*, any path with a file extension, /runtime-config.json -> served or 404, never fallback
//   * everything else (clean routes like /app/clients/... ) -> index.html
//
// Proxied paths are split by owning service (see scripts/service-routing.mjs): the public identity,
// staff, audit and password-reset routes go to User Management; client/account/transaction work goes
// to the consolidated Client Management service.

import { createServer } from 'node:http';
import { readFile, stat } from 'node:fs/promises';
import { extname, join, normalize, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { resolveServiceOrigin } from './service-routing.mjs';

const DIST = process.env.DIST_DIR ?? fileURLToPath(new URL('../dist', import.meta.url));
const PORT = Number(process.env.PORT ?? 4317);
const USER_MANAGEMENT_URL = process.env.USER_MANAGEMENT_URL ?? 'http://localhost:8081';
const CLIENT_MANAGEMENT_URL = process.env.CLIENT_MANAGEMENT_URL ?? 'http://localhost:8080';
const ORIGINS = {
  userManagement: USER_MANAGEMENT_URL,
  clientManagement: CLIENT_MANAGEMENT_URL,
  engagementOutreach: process.env.OUTREACH_MANAGEMENT_URL ?? 'http://localhost:8086',
};
const PROXY_PREFIXES = ['/api/', '/actuator/'];
const NEVER_FALLBACK = ['/runtime-config.json'];
const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2',
  '.png': 'image/png',
  '.ico': 'image/x-icon',
  '.map': 'application/json; charset=utf-8',
};

function isProxyPath(pathname) {
  return PROXY_PREFIXES.some((prefix) => pathname.startsWith(prefix));
}

function isNeverFallback(pathname) {
  return NEVER_FALLBACK.includes(pathname) || pathname.startsWith('/assets/') || extname(pathname) !== '';
}

function resolveInsideDist(pathname) {
  const candidate = normalize(join(DIST, decodeURIComponent(pathname)));
  if (!candidate.startsWith(DIST + sep) && candidate !== DIST) return null;
  return candidate;
}

async function fileResponse(pathname, res) {
  const filePath = pathname === '/' ? join(DIST, 'index.html') : resolveInsideDist(pathname);
  if (filePath) {
    try {
      const info = await stat(filePath);
      if (info.isFile()) {
        const body = await readFile(filePath);
        res.writeHead(200, { 'content-type': MIME[extname(filePath)] ?? 'application/octet-stream' });
        res.end(body);
        return true;
      }
    } catch {
      // fall through
    }
  }
  return false;
}

async function serve(req, res, url) {
  if (await fileResponse(url.pathname, res)) return;

  // A clean navigation route: fall back to the SPA shell so deep links work.
  if (!isNeverFallback(url.pathname)) {
    const index = await readFile(join(DIST, 'index.html'));
    res.writeHead(200, { 'content-type': MIME['.html'] });
    res.end(index);
    return;
  }

  res.writeHead(404, { 'content-type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify({ code: 'not-found', title: 'Not found', detail: url.pathname }));
}

async function proxy(req, res, url) {
  const origin = resolveServiceOrigin(url.pathname, ORIGINS);
  const target = `${origin}${url.pathname}${url.search}`;
  const headers = { ...req.headers };
  delete headers.host;
  delete headers['content-length'];
  const hasBody = req.method !== 'GET' && req.method !== 'HEAD';
  try {
    const upstream = await fetch(target, {
      method: req.method,
      headers,
      body: hasBody ? req : undefined,
      duplex: hasBody ? 'half' : undefined,
      redirect: 'manual',
    });
    const buffer = Buffer.from(await upstream.arrayBuffer());
    const responseHeaders = {};
    upstream.headers.forEach((value, key) => {
      if (key !== 'content-encoding' && key !== 'content-length' && key !== 'transfer-encoding') responseHeaders[key] = value;
    });
    res.writeHead(upstream.status, responseHeaders);
    res.end(buffer);
  } catch {
    // The owning service is unreachable: fail with a problem+json body, never the HTML shell.
    res.writeHead(502, { 'content-type': 'application/problem+json; charset=utf-8' });
    res.end(JSON.stringify({ code: 'gateway-error', title: 'Bad Gateway', detail: 'The upstream service is unreachable.' }));
  }
}

export function createStaticHost() {
  return createServer((req, res) => {
    const url = new URL(req.url ?? '/', `http://${req.headers.host ?? 'localhost'}`);
    if (isProxyPath(url.pathname)) {
      void proxy(req, res, url);
      return;
    }
    void serve(req, res, url);
  });
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  createStaticHost().listen(PORT, () => {
    console.log(
      `static host serving ${DIST} on http://localhost:${PORT} (API -> user ${USER_MANAGEMENT_URL}, client ${CLIENT_MANAGEMENT_URL})`,
    );
  });
}
