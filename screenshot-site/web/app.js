// Online (static) version: screenshots come from the Microlink API and are
// saved in this browser (IndexedDB) and, optionally, downloaded to the device.
const $ = (id) => document.getElementById(id);
const form = $('form'), urlIn = $('url'), go = $('go'), statusEl = $('status');

const VIEWPORTS = {
  desktop: { width: 1366, height: 768 },
  laptop: { width: 1280, height: 800 },
  tablet: { width: 820, height: 1180, mobile: true },
  phone: { width: 390, height: 844, mobile: true },
};

function setStatus(text, isError = false) {
  statusEl.textContent = text;
  statusEl.className = isError ? 'error' : '';
}

function normalizeUrl(s) {
  s = String(s || '').trim();
  if (!/^[a-z][a-z0-9+.-]*:\/\//i.test(s)) s = 'https://' + s;
  const u = new URL(s);
  if (u.protocol !== 'http:' && u.protocol !== 'https:') throw new Error('Only http and https addresses are supported.');
  return u;
}

function fileNameFor(u) {
  const stamp = new Date().toISOString().replace(/[:.]/g, '-').replace('T', '_').slice(0, 19);
  return `${u.hostname.replace(/[^a-z0-9.-]/gi, '_')}_${stamp}.png`;
}

// ---- storage (IndexedDB) ----
const dbp = new Promise((resolve, reject) => {
  const r = indexedDB.open('website-screenshots', 1);
  r.onupgradeneeded = () => r.result.createObjectStore('shots', { keyPath: 'id' });
  r.onsuccess = () => resolve(r.result);
  r.onerror = () => reject(r.error);
});
async function store(mode, fn) {
  const db = await dbp;
  return new Promise((resolve, reject) => {
    const tx = db.transaction('shots', mode);
    const req = fn(tx.objectStore('shots'));
    tx.oncomplete = () => resolve(req && req.result);
    tx.onerror = () => reject(tx.error);
  });
}
const saveShot = (s) => store('readwrite', (os) => os.put(s));
const deleteShot = (id) => store('readwrite', (os) => os.delete(id));
const allShots = () => store('readonly', (os) => os.getAll());

function downloadBlob(blob, name) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 10000);
}

async function takeShot(input) {
  let u;
  try { u = normalizeUrl(input); } catch (e) { return setStatus(e.message || 'That is not a valid website address.', true); }
  const device = $('device').value;
  const vp = VIEWPORTS[device] || VIEWPORTS.desktop;
  const q = new URLSearchParams({
    url: u.href,
    screenshot: 'true',
    meta: 'false',
    'viewport.width': vp.width,
    'viewport.height': vp.height,
    'viewport.deviceScaleFactor': 1,
    'viewport.isMobile': vp.mobile ? 'true' : 'false',
    'screenshot.type': 'png',
  });
  if ($('full').checked) q.set('screenshot.fullPage', 'true');
  const delay = Number($('delay').value);
  if (delay) q.set('waitForTimeout', delay);

  go.disabled = true;
  setStatus(`Taking a screenshot of ${u.href}…`);
  try {
    const res = await fetch('https://api.microlink.io/?' + q);
    const data = await res.json().catch(() => ({}));
    if (!res.ok || data.status !== 'success' || !data.data?.screenshot?.url) {
      if (res.status === 429) throw new Error('The free daily limit of the screenshot service is used up. Try again tomorrow.');
      throw new Error(data.message || `Could not take a screenshot of ${u.href}.`);
    }
    const imgRes = await fetch(data.data.screenshot.url);
    if (!imgRes.ok) throw new Error('Could not fetch the screenshot image.');
    const blob = await imgRes.blob();
    const shot = {
      id: Date.now() + '-' + Math.random().toString(36).slice(2, 6),
      file: fileNameFor(u),
      url: u.href,
      title: data.data.title || '',
      device,
      fullPage: $('full').checked,
      takenAt: new Date().toISOString(),
      blob,
    };
    await saveShot(shot);
    setStatus('Saved.');
    showResult(shot);
    if ($('autodl').checked) downloadBlob(blob, shot.file);
    loadGallery();
  } catch (err) {
    setStatus(err.message || 'Screenshot failed.', true);
  } finally {
    go.disabled = false;
  }
}

let resultUrl = null;
function showResult(s) {
  if (resultUrl) URL.revokeObjectURL(resultUrl);
  resultUrl = URL.createObjectURL(s.blob);
  $('result').hidden = false;
  $('resultImg').src = resultUrl;
  $('resultLink').href = resultUrl;
  $('resultDl').href = resultUrl;
  $('resultDl').download = s.file;
  $('resultInfo').textContent = `${s.title || s.url} · saved as ${s.file}`;
}

let galleryUrls = [];
async function loadGallery() {
  const list = (await allShots().catch(() => [])).sort((a, b) => b.takenAt.localeCompare(a.takenAt));
  galleryUrls.forEach(URL.revokeObjectURL);
  galleryUrls = [];
  const ul = $('gallery');
  ul.innerHTML = '';
  $('empty').hidden = list.length > 0;
  for (const m of list) {
    const src = URL.createObjectURL(m.blob);
    galleryUrls.push(src);
    const li = document.createElement('li');
    const a = document.createElement('a');
    a.href = src; a.target = '_blank'; a.rel = 'noopener';
    const img = document.createElement('img');
    img.src = src; img.alt = m.title || m.url; img.loading = 'lazy';
    a.appendChild(img);
    const meta = document.createElement('div');
    meta.className = 'meta';
    const b = document.createElement('b');
    b.textContent = m.title || m.url; b.title = m.url;
    const when = document.createElement('div');
    when.className = 'muted';
    when.textContent = `${new Date(m.takenAt).toLocaleString()} · ${m.device}${m.fullPage ? ', whole page' : ''}`;
    const row = document.createElement('div');
    row.className = 'row';
    const dl = document.createElement('a');
    dl.href = src; dl.download = m.file; dl.textContent = 'Download';
    const again = document.createElement('button');
    again.type = 'button'; again.textContent = 'Retake';
    again.onclick = () => { urlIn.value = m.url; takeShot(m.url); window.scrollTo({ top: 0, behavior: 'smooth' }); };
    const del = document.createElement('button');
    del.type = 'button'; del.className = 'del'; del.textContent = 'Delete';
    del.onclick = async () => { await deleteShot(m.id); loadGallery(); };
    row.append(dl, again, del);
    meta.append(b, when, row);
    li.append(a, meta);
    ul.appendChild(li);
  }
}

form.addEventListener('submit', (e) => {
  e.preventDefault();
  const url = urlIn.value.trim();
  if (!url) return;
  history.replaceState(null, '', '?url=' + encodeURIComponent(url));
  takeShot(url);
});

// Default website: saved in this browser (or set for everyone in config.js /
// the DEFAULT_URL server setting). Opening the page screenshots it right away.
// Options are remembered too, so the automatic screenshot uses them.
const PREF_KEY = 'screenshot-prefs';
const prefs = JSON.parse(localStorage.getItem(PREF_KEY) || '{}');
const siteDefault = (window.SCREENSHOT_CONFIG && window.SCREENSHOT_CONFIG.defaultUrl) || '';
const savePrefs = () => localStorage.setItem(PREF_KEY, JSON.stringify(prefs));
if (prefs.device) $('device').value = prefs.device;
if (prefs.delay != null) $('delay').value = prefs.delay;
if (prefs.full != null) $('full').checked = prefs.full;
if (prefs.autodl != null) $('autodl').checked = prefs.autodl;
for (const [id, key, prop] of [['device', 'device', 'value'], ['delay', 'delay', 'value'], ['full', 'full', 'checked'], ['autodl', 'autodl', 'checked']]) {
  $(id).addEventListener('change', () => { prefs[key] = $(id)[prop]; savePrefs(); });
}
function defaultUrl() { return prefs.defaultUrl || siteDefault; }
function showDefault() {
  const d = defaultUrl();
  $('defaultShow').textContent = d ? d + (prefs.defaultUrl ? '' : ' (set for this site)') : 'none';
  $('defaultUrl').value = prefs.defaultUrl || '';
}
$('defaultSave').onclick = () => {
  const v = $('defaultUrl').value.trim();
  if (!v) return;
  prefs.defaultUrl = v; savePrefs(); showDefault();
  setStatus(`Default saved. Opening this page will now screenshot ${v} automatically.`);
};
$('defaultClear').onclick = () => {
  delete prefs.defaultUrl; savePrefs(); showDefault();
  setStatus(siteDefault ? `Your default is cleared; the site default ${siteDefault} applies.` : 'Default cleared.');
};
showDefault();

const params = new URLSearchParams(location.search);
if (params.get('device')) $('device').value = params.get('device');
if (params.get('delay')) $('delay').value = params.get('delay');
if (params.get('full')) $('full').checked = params.get('full') === '1';
if (params.get('download')) $('autodl').checked = params.get('download') !== '0';
$('tipLink').textContent = location.origin + location.pathname + '?url=example.com';
loadGallery();
// Opening ?url=... (or the page with a default website set) takes the screenshot right away.
const autoUrl = params.get('url') || defaultUrl();
if (autoUrl) {
  urlIn.value = autoUrl;
  takeShot(autoUrl);
}
