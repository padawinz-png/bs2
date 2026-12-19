// Run with: npm test   (no internet needed: it screenshots a local test page)
process.env.ALLOW_PRIVATE = '1';
process.env.SHOTS_DIR = require('path').join(require('os').tmpdir(), 'shots-test-' + Date.now());
const assert = require('assert');
const http = require('http');
const fs = require('fs');
const path = require('path');

const { server, normalizeUrl, isPrivateIp, getBrowser, SHOTS_DIR } = require('./server');

const page = http.createServer((req, res) => {
  res.writeHead(200, { 'Content-Type': 'text/html' });
  res.end('<title>Test page</title><body style="background:#4caf50"><h1>Hello screenshot</h1></body>');
});

const listen = (s) => new Promise((r) => s.listen(0, '127.0.0.1', () => r(s.address().port)));

(async () => {
  assert.strictEqual(normalizeUrl('example.com').href, 'https://example.com/');
  assert.throws(() => normalizeUrl('file:///etc/passwd'));
  assert.throws(() => normalizeUrl(''));
  assert.ok(isPrivateIp('192.168.1.1') && isPrivateIp('10.0.0.5') && isPrivateIp('::1') && isPrivateIp('127.0.0.1'));
  assert.ok(!isPrivateIp('8.8.8.8'));

  const pagePort = await listen(page);
  const appPort = await listen(server);
  const base = `http://127.0.0.1:${appPort}`;
  const target = `127.0.0.1:${pagePort}`;
  delete process.env.HTTPS_PROXY; delete process.env.https_proxy;

  // Form route
  let r = await fetch(base + '/api/screenshot', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ url: 'http://' + target, device: 'phone' }),
  });
  const meta = await r.json();
  assert.strictEqual(r.status, 200, JSON.stringify(meta));
  assert.strictEqual(meta.title, 'Test page');
  const png = fs.readFileSync(path.join(SHOTS_DIR, meta.file));
  assert.strictEqual(png.slice(1, 4).toString(), 'PNG');
  assert.strictEqual(png.readUInt32BE(16), 390); // phone width

  // One-step link
  r = await fetch(`${base}/shot?url=${encodeURIComponent('http://' + target)}`, { redirect: 'manual' });
  assert.strictEqual(r.status, 302);
  r = await fetch(base + r.headers.get('location'));
  assert.strictEqual(r.headers.get('content-type'), 'image/png');

  // Gallery and delete
  let list = await (await fetch(base + '/api/screenshots')).json();
  assert.strictEqual(list.length, 2);
  r = await fetch(base + '/api/screenshots/' + encodeURIComponent(meta.file), { method: 'DELETE' });
  assert.strictEqual(r.status, 200);
  list = await (await fetch(base + '/api/screenshots')).json();
  assert.strictEqual(list.length, 1);

  // Bad input and path traversal
  r = await fetch(base + '/api/screenshot', { method: 'POST', body: JSON.stringify({ url: 'ftp://x' }) });
  assert.strictEqual(r.status, 400);
  r = await fetch(base + '/screenshots/..%2Fserver.js');
  assert.strictEqual(r.status, 404);

  // Home page
  r = await fetch(base + '/');
  assert.ok((await r.text()).includes('Website Screenshot'));

  console.log('All tests passed.');
  (await getBrowser()).close();
  server.close(); page.close();
  fs.rmSync(SHOTS_DIR, { recursive: true, force: true });
})().catch((e) => { console.error(e); process.exit(1); });
