const $ = (id) => document.getElementById(id);
const form = $('form'), urlIn = $('url'), go = $('go'), statusEl = $('status');

function setStatus(text, isError = false) {
  statusEl.textContent = text;
  statusEl.className = isError ? 'error' : '';
}

const imgUrl = (file) => '/screenshots/' + encodeURIComponent(file);
const dlUrl = (file) => imgUrl(file) + '?download=1';

function triggerDownload(file) {
  const a = document.createElement('a');
  a.href = dlUrl(file);
  a.download = file;
  document.body.appendChild(a);
  a.click();
  a.remove();
}

function showResult(meta) {
  $('result').hidden = false;
  $('resultImg').src = imgUrl(meta.file) + '?t=' + Date.now();
  $('resultLink').href = imgUrl(meta.file);
  $('resultDl').href = dlUrl(meta.file);
  $('resultDl').download = meta.file;
  $('resultInfo').textContent = `${meta.title || meta.url} · saved as ${meta.file}`;
}

async function takeShot(url) {
  go.disabled = true;
  setStatus(`Taking a screenshot of ${url}…`);
  try {
    const res = await fetch('/api/screenshot', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        url,
        device: $('device').value,
        delayMs: Number($('delay').value),
        fullPage: $('full').checked,
      }),
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Screenshot failed.');
    setStatus('Saved.');
    showResult(data);
    if ($('autodl').checked) triggerDownload(data.file);
    loadGallery();
  } catch (err) {
    setStatus(err.message, true);
  } finally {
    go.disabled = false;
  }
}

async function loadGallery() {
  const list = await fetch('/api/screenshots').then((r) => r.json()).catch(() => []);
  const ul = $('gallery');
  ul.innerHTML = '';
  $('empty').hidden = list.length > 0;
  for (const m of list) {
    const li = document.createElement('li');
    const a = document.createElement('a');
    a.href = imgUrl(m.file); a.target = '_blank'; a.rel = 'noopener';
    const img = document.createElement('img');
    img.src = imgUrl(m.file); img.alt = m.title || m.url; img.loading = 'lazy';
    a.appendChild(img);
    const meta = document.createElement('div');
    meta.className = 'meta';
    const b = document.createElement('b');
    b.textContent = m.title || m.url;
    b.title = m.url;
    const when = document.createElement('div');
    when.className = 'muted';
    when.textContent = `${new Date(m.takenAt).toLocaleString()} · ${m.device}${m.fullPage ? ', whole page' : ''}`;
    const row = document.createElement('div');
    row.className = 'row';
    const dl = document.createElement('a');
    dl.href = dlUrl(m.file); dl.download = m.file; dl.textContent = 'Download';
    const again = document.createElement('button');
    again.type = 'button'; again.textContent = 'Retake';
    again.onclick = () => { urlIn.value = m.url; takeShot(m.url); window.scrollTo({ top: 0, behavior: 'smooth' }); };
    const del = document.createElement('button');
    del.type = 'button'; del.className = 'del'; del.textContent = 'Delete';
    del.onclick = async () => {
      await fetch('/api/screenshots/' + encodeURIComponent(m.file), { method: 'DELETE' });
      loadGallery();
    };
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
  history.replaceState(null, '', '/?url=' + encodeURIComponent(url));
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

// Optional: &device=phone&full=1&delay=3000&download=0
const params = new URLSearchParams(location.search);
if (params.get('device')) $('device').value = params.get('device');
if (params.get('delay')) $('delay').value = params.get('delay');
if (params.get('full')) $('full').checked = params.get('full') === '1';
if (params.get('download')) $('autodl').checked = params.get('download') !== '0';
$('tipLink').textContent = location.origin + '/?url=example.com';
loadGallery();
// Opening ?url=... (or the page with a default website set) takes the screenshot right away.
const autoUrl = params.get('url') || defaultUrl();
if (autoUrl) {
  urlIn.value = autoUrl;
  takeShot(autoUrl);
}
