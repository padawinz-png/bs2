// Website screenshot server.
// Open http://localhost:3000, enter a website address, and the server loads it
// in a headless browser, takes a screenshot and saves it in ./screenshots.
// Visiting http://localhost:3000/shot?url=example.com does the same in one step.

const http = require('http');
const fs = require('fs');
const path = require('path');
const dns = require('dns').promises;
const net = require('net');
const { chromium } = require('playwright');

const PORT = Number(process.env.PORT) || 3000;
const HOST = process.env.HOST || '127.0.0.1';
const SHOTS_DIR = path.resolve(process.env.SHOTS_DIR || path.join(__dirname, 'screenshots'));
const PUBLIC_DIR = path.join(__dirname, 'public');
const ALLOW_PRIVATE = process.env.ALLOW_PRIVATE === '1';
const NAV_TIMEOUT = Number(process.env.NAV_TIMEOUT_MS) || 30000;

fs.mkdirSync(SHOTS_DIR, { recursive: true });

let browserPromise = null;
function getBrowser() {
  if (!browserPromise) {
    const opts = {};
    if (process.env.CHROMIUM_PATH) opts.executablePath = process.env.CHROMIUM_PATH;
    const proxy = process.env.HTTPS_PROXY || process.env.https_proxy;
    if (proxy) opts.proxy = { server: proxy, bypass: process.env.NO_PROXY || process.env.no_proxy || '' };
    browserPromise = chromium.launch(opts).catch((err) => {
      browserPromise = null;
      throw err;
    });
  }
  return browserPromise;
}

// Accepts "example.com" or "https://example.com/page"; only http and https.
function normalizeUrl(input) {
  let s = String(input || '').trim();
  if (!s) throw new UserError('Enter a website address.');
  if (!/^[a-z][a-z0-9+.-]*:\/\//i.test(s)) s = 'https://' + s;
  let u;
  try {
    u = new URL(s);
  } catch {
    throw new UserError('That is not a valid website address.');
  }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') {
    throw new UserError('Only http and https addresses are supported.');
  }
  return u;
}

function isPrivateIp(ip) {
  if (net.isIPv4(ip)) {
    const [a, b] = ip.split('.').map(Number);
    return a === 10 || a === 127 || a === 0 ||
      (a === 169 && b === 254) ||
      (a === 172 && b >= 16 && b <= 31) ||
      (a === 192 && b === 168) ||
      (a === 100 && b >= 64 && b <= 127);
  }
  const v = ip.toLowerCase();
  if (v.startsWith('::ffff:')) return isPrivateIp(v.slice(7));
  return v === '::1' || v === '::' || v.startsWith('fc') || v.startsWith('fd') || v.startsWith('fe80');
}

// Stops the server from being used to screenshot the machine's own network
// (routers, admin panels). Set ALLOW_PRIVATE=1 to turn this off.
async function checkHost(u) {
  if (ALLOW_PRIVATE) return;
  const host = u.hostname.replace(/^\[|\]$/g, '');
  if (host === 'localhost' || host.endsWith('.localhost')) {
    throw new UserError('Local addresses are blocked. Start the server with ALLOW_PRIVATE=1 to allow them.');
  }
  let addrs;
  try {
    addrs = net.isIP(host) ? [{ address: host }] : await dns.lookup(host, { all: true });
  } catch {
    throw new UserError(`Could not find the website "${host}".`);
  }
  if (addrs.some((a) => isPrivateIp(a.address))) {
    throw new UserError('Local and private network addresses are blocked. Start the server with ALLOW_PRIVATE=1 to allow them.');
  }
}

class UserError extends Error {}

function fileNameFor(u) {
  const host = u.hostname.replace(/[^a-z0-9.-]/gi, '_');
  const stamp = new Date().toISOString().replace(/[:.]/g, '-').replace('T', '_').slice(0, 19);
  const rand = Math.random().toString(36).slice(2, 6);
  return `${host}_${stamp}_${rand}.png`;
}

const VIEWPORTS = {
  desktop: { width: 1366, height: 768 },
  laptop: { width: 1280, height: 800 },
  tablet: { width: 820, height: 1180 },
  phone: { width: 390, height: 844 },
};

async function takeScreenshot({ url, fullPage = false, device = 'desktop', delayMs = 0 }) {
  const u = normalizeUrl(url);
  await checkHost(u);
  const viewport = VIEWPORTS[device] || VIEWPORTS.desktop;
  const browser = await getBrowser();
  const context = await browser.newContext({
    viewport,
    deviceScaleFactor: 1,
    ignoreHTTPSErrors: process.env.IGNORE_HTTPS_ERRORS === '1',
    isMobile: device === 'phone',
    hasTouch: device === 'phone' || device === 'tablet',
  });
  // Block redirects or sub-requests into the private network too.
  if (!ALLOW_PRIVATE) {
    await context.route('**/*', async (route) => {
      try {
        const ru = new URL(route.request().url());
        if (ru.protocol === 'http:' || ru.protocol === 'https:') await checkHost(ru);
        await route.continue();
      } catch {
        await route.abort('blockedbyclient');
      }
    });
  }
  try {
    const page = await context.newPage();
    try {
      await page.goto(u.href, { waitUntil: 'load', timeout: NAV_TIMEOUT });
    } catch (err) {
      if (/Timeout/i.test(err.message)) {
        // Slow page: take what has loaded so far.
      } else {
        throw new UserError(`Could not open ${u.href}: ${err.message.split('\n')[0]}`);
      }
    }
    // Give late content (fonts, lazy images) a moment.
    await page.waitForLoadState('networkidle', { timeout: 5000 }).catch(() => {});
    const delay = Math.min(Math.max(Number(delayMs) || 0, 0), 10000);
    if (delay) await page.waitForTimeout(delay);
    const title = await page.title().catch(() => '');
    const file = fileNameFor(u);
    await page.screenshot({ path: path.join(SHOTS_DIR, file), fullPage: !!fullPage });
    const meta = { file, url: page.url() || u.href, title, device, fullPage: !!fullPage, takenAt: new Date().toISOString() };
    fs.writeFileSync(path.join(SHOTS_DIR, file.replace(/\.png$/, '.json')), JSON.stringify(meta, null, 2));
    return meta;
  } finally {
    await context.close().catch(() => {});
  }
}

function listShots() {
  return fs.readdirSync(SHOTS_DIR)
    .filter((f) => f.endsWith('.json'))
    .map((f) => {
      try { return JSON.parse(fs.readFileSync(path.join(SHOTS_DIR, f), 'utf8')); } catch { return null; }
    })
    .filter((m) => m && fs.existsSync(path.join(SHOTS_DIR, m.file)))
    .sort((a, b) => b.takenAt.localeCompare(a.takenAt));
}

function safeShotPath(name) {
  const base = path.basename(String(name || ''));
  if (!/^[\w.-]+\.png$/.test(base)) return null;
  const p = path.join(SHOTS_DIR, base);
  return fs.existsSync(p) ? p : null;
}

function send(res, status, body, type = 'application/json; charset=utf-8', extra = {}) {
  res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store', ...extra });
  res.end(typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body));
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    let data = '';
    req.on('data', (c) => {
      data += c;
      if (data.length > 1e5) { reject(new UserError('Request too large.')); req.destroy(); }
    });
    req.on('end', () => resolve(data));
    req.on('error', reject);
  });
}

const STATIC = { '/': 'index.html', '/app.js': 'app.js', '/style.css': 'style.css' };
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8' };

const server = http.createServer(async (req, res) => {
  const reqUrl = new URL(req.url, 'http://localhost');
  const p = reqUrl.pathname;
  try {
    if (req.method === 'GET' && p === '/config.js') {
      const cfg = { defaultUrl: process.env.DEFAULT_URL || '' };
      return send(res, 200, `window.SCREENSHOT_CONFIG = ${JSON.stringify(cfg)};\n`, TYPES['.js']);
    }
    if (req.method === 'GET' && STATIC[p]) {
      const f = path.join(PUBLIC_DIR, STATIC[p]);
      return send(res, 200, fs.readFileSync(f), TYPES[path.extname(f)]);
    }

    // POST /api/screenshot  {url, fullPage, device, delayMs}
    if (req.method === 'POST' && p === '/api/screenshot') {
      const body = JSON.parse((await readBody(req)) || '{}');
      const meta = await takeScreenshot(body);
      return send(res, 200, meta);
    }

    if (req.method === 'GET' && p === '/api/screenshots') {
      return send(res, 200, listShots());
    }

    if (req.method === 'DELETE' && p.startsWith('/api/screenshots/')) {
      const f = safeShotPath(decodeURIComponent(p.slice('/api/screenshots/'.length)));
      if (!f) return send(res, 404, { error: 'Not found.' });
      fs.unlinkSync(f);
      fs.rmSync(f.replace(/\.png$/, '.json'), { force: true });
      return send(res, 200, { ok: true });
    }

    // GET /screenshots/<file>.png  (?download=1 to save it as a file)
    if (req.method === 'GET' && p.startsWith('/screenshots/')) {
      const f = safeShotPath(decodeURIComponent(p.slice('/screenshots/'.length)));
      if (!f) return send(res, 404, 'Not found', 'text/plain');
      const extra = reqUrl.searchParams.get('download')
        ? { 'Content-Disposition': `attachment; filename="${path.basename(f)}"` }
        : {};
      return send(res, 200, fs.readFileSync(f), 'image/png', extra);
    }

    // GET /shot?url=example.com[&full=1&device=phone&delay=1000][&download=1]
    // Visiting this link takes and saves the screenshot, then shows the image.
    if (req.method === 'GET' && p === '/shot') {
      const q = reqUrl.searchParams;
      const meta = await takeScreenshot({
        url: q.get('url'),
        fullPage: q.get('full') === '1' || q.get('full') === 'true',
        device: q.get('device') || 'desktop',
        delayMs: q.get('delay'),
      });
      const loc = `/screenshots/${encodeURIComponent(meta.file)}${q.get('download') ? '?download=1' : ''}`;
      return send(res, 302, '', 'text/plain', { Location: loc });
    }

    send(res, 404, { error: 'Not found.' });
  } catch (err) {
    const status = err instanceof UserError || err instanceof SyntaxError ? 400 : 500;
    if (status === 500) console.error(err);
    const msg = status === 400 ? err.message : `Screenshot failed: ${err.message.split('\n')[0]}`;
    if (p === '/shot') return send(res, status, msg, 'text/plain; charset=utf-8');
    send(res, status, { error: msg });
  }
});

if (require.main === module) {
  server.listen(PORT, HOST, () => {
    console.log(`Website screenshot app running at http://${HOST === '0.0.0.0' ? 'localhost' : HOST}:${PORT}`);
    console.log(`Screenshots are saved in ${SHOTS_DIR}`);
  });
  const shutdown = async () => {
    server.close();
    if (browserPromise) await (await browserPromise).close().catch(() => {});
    process.exit(0);
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

module.exports = { server, takeScreenshot, normalizeUrl, isPrivateIp, getBrowser, SHOTS_DIR };
