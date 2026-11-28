// Origin website: hero -> the launcher -> in game -> built in -> versions -> store -> download.
// Plain document scrolling (Lenis smooths it on wide screens with a mouse); text splits and
// reveals as it comes into view, the same motion language as willhenry.me (2026-11-28 redesign).

// ---------------------------------------------------------------------------
// THE ONE SWITCH: flip `live` to true on release day.
const DOWNLOAD = {
  live: true,
  url: 'https://github.com/dozeyy/originclient/releases/latest/download/OriginLauncher-Setup.exe',
  // Linux (64-bit PCs only: Mojang ships no Java or game libraries for ARM Linux).
  // Names are fixed by tools/linux/package.sh and checked by check_consistency.py.
  linux: [
    { label: 'AppImage', file: 'OriginLauncher-linux-x86_64.AppImage', note: 'any distro' },
    { label: '.deb', file: 'origin-launcher_amd64.deb', note: 'Ubuntu, Debian, Mint' },
    { label: '.rpm', file: 'origin-launcher.x86_64.rpm', note: 'Fedora, openSUSE, Alma' },
    { label: '.tar.gz', file: 'OriginLauncher-linux-x64.tar.gz', note: 'unpack and run' },
  ],
  // The Mac beta (docs/RELEASING.md, launcher-release.yml mac job). `live: false` hides every
  // [data-mac] element and the Mac downloads, so the site shows Windows and Linux only.
  mac: {
    live: true,
    appleSilicon: 'https://github.com/dozeyy/originclient/releases/latest/download/Origin-Mac-AppleSilicon.dmg',
    intel: 'https://github.com/dozeyy/originclient/releases/latest/download/Origin-Mac-Intel.dmg',
  },
};
const RELEASE_FILE = f => 'https://github.com/dozeyy/originclient/releases/latest/download/' + f;
const UA = navigator.userAgent, UA_PLATFORM = (navigator.userAgentData && navigator.userAgentData.platform) || navigator.platform || '';
// Phones and tablets can't run Origin, so no file is offered to them (an iPad also says "Mac":
// touch points tell it apart; Android also says "Linux").
const ON_PHONE = !!(navigator.userAgentData && navigator.userAgentData.mobile)
  || /android|iphone|ipad|ipod|mobile/i.test(UA) || (/mac/i.test(UA_PLATFORM) && navigator.maxTouchPoints > 1);
// A Chromebook runs the Linux builds once Linux is turned on in its settings.
const ON_CHROMEOS = !ON_PHONE && (/CrOS/.test(UA) || /chrome ?os/i.test(UA_PLATFORM));
const ON_LINUX = !ON_PHONE && (ON_CHROMEOS || /linux/i.test(UA_PLATFORM || UA));
const ON_MAC = DOWNLOAD.mac.live && !ON_PHONE && /mac/i.test(UA_PLATFORM);

// ---------------------------------------------------------------------------

// Every live Minecraft version, grouped exactly like the launcher's picker
// (src/OriginLauncher.App/Core/Versions/VersionCatalog.cs; supported =
// VersionManager.OriginBuilds). Keep this list, the version count in index.html
// ("26") and its meta description in step with that file.
const VERSION_GROUPS = [
  { title: '26.1 – 26.3', tag: 'The Latest Releases', versions: ['26.3', '26.2', '26.1.2', '26.1.1', '26.1'] },
  { title: '1.21 – 1.21.11', tag: 'Tricky Trials', versions: ['1.21.11', '1.21.10', '1.21.8', '1.21.7', '1.21.6', '1.21.4', '1.21.3', '1.21.2', '1.21.1', '1.21'] },
  { title: '1.20 – 1.20.4', tag: 'Trails & Tales', versions: ['1.20.4', '1.20.2', '1.20.1', '1.20'] },
  { title: '1.19.2 – 1.19.4', tag: 'The Wild Update', versions: ['1.19.4', '1.19.3', '1.19.2'] },
  { title: '1.18.2', tag: 'Caves & Cliffs II', versions: ['1.18.2'] },
  { title: '1.17.1', tag: 'Caves & Cliffs I', versions: ['1.17.1'] },
  { title: '1.16.5', tag: 'The Nether Update', versions: ['1.16.5'] },
  { title: '1.8.9', tag: 'The Bountiful Update', versions: ['1.8.9'] },
];

const $ = (s, el = document) => el.querySelector(s);
const $$ = (s, el = document) => [...el.querySelectorAll(s)];
const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));
const smooth = t => t * t * (3 - 2 * t);
const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)').matches;
const root = document.documentElement;

// Which Mac: Chromium browsers say it outright (high-entropy "architecture": "arm" or "x86").
// Elsewhere the graphics chip's name can: an Intel Mac reports an Intel, AMD or NVIDIA GPU.
// Safari hides both, and then Apple Silicon (every Mac sold since 2020) stays the guess.
async function macIsIntel() {
  try {
    const hints = await navigator.userAgentData?.getHighEntropyValues?.(['architecture']);
    if (hints?.architecture) return hints.architecture === 'x86';
  } catch { /* not offered: fall through to the GPU name */ }
  try {
    const gl = document.createElement('canvas').getContext('webgl');
    const info = gl && gl.getExtension('WEBGL_debug_renderer_info');
    const gpu = info ? String(gl.getParameter(info.UNMASKED_RENDERER_WEBGL)) : '';
    gl?.getExtension('WEBGL_lose_context')?.loseContext();
    return /intel|amd|radeon|nvidia/i.test(gpu) && !/apple/i.test(gpu);
  } catch { return false; }
}

async function initDownload() {
  for (const a of $$('[data-download]')) {
    if (DOWNLOAD.live) {
      a.href = ON_LINUX ? RELEASE_FILE(DOWNLOAD.linux[0].file) : DOWNLOAD.url;
      a.removeAttribute('data-soon');
      a.removeAttribute('aria-disabled');
    } else {
      a.dataset.soon = '';
      a.setAttribute('aria-disabled', 'true');
      a.title = 'Download coming soon';
      a.href = '#get';
      // Inside the download section the button has nowhere further to go.
      if (a.closest('#get')) a.addEventListener('click', e => e.preventDefault());
    }
  }
  if (!DOWNLOAD.live) {
    // The HTML's own text is the live state (so the page works without JavaScript).
    $('[data-get-note]').textContent = 'Origin isn’t available to download just yet. This button lights up the day it is.';
    $('[data-get-main]').textContent = 'Download';
    $('[data-hero-label]').textContent = 'Download';
    $('[data-hero-sub]').textContent = 'Free · coming soon';
    return;
  }
  initGet(ON_PHONE ? 'phone' : ON_MAC ? (await macIsIntel() ? 'macIntel' : 'mac') : ON_CHROMEOS ? 'chromeos' : ON_LINUX ? 'linux' : 'win');
  pinMissingDownloads();
}

// ------------------------------------------------------------------ live download count
// How many people clicked Download, from the cosmetics service (services/cosmetics/
// src/downloads.js counts once per address per day, live site only). Here: each
// browser counts once, and a browser that opened the site with ?me never counts
// (Will's own, so his testing stays out). Every link to a release file counts
// (the big button, the hero, the header, the other-systems list): Windows, Mac or
// Linux. Shown after the hero's meta line and first in the download section's
// specs; hidden until there's a real number (COUNT_SHOW_FROM: "1 download" on a
// brand-new site reads as "nobody uses this", so tiny counts stay hidden).
const COUNT_SHOW_FROM = 100;
const COUNT_KEYS = { counted: 'origin-download-counted', me: 'origin-download-me' };
const store = {
  get: k => { try { return localStorage.getItem(k); } catch { return null; } },
  set: k => { try { localStorage.setItem(k, '1'); } catch {} },
};
let countApi = null;
let shownCount = 0;

function showCount(n) {
  if (!Number.isFinite(n) || n < COUNT_SHOW_FROM || n === shownCount) return;
  const from = shownCount;
  shownCount = n;
  const word = n === 1 ? 'download' : 'downloads';
  for (const el of $$('[data-dl-word]')) el.textContent = word;
  for (const el of $$('[data-dl]')) el.hidden = false;
  const nums = $$('[data-dl-count]');
  const fmt = v => Math.round(v).toLocaleString('en-US');
  // a short roll up to the new number; the first load and reduced motion just set it
  if (reducedMotion || from === 0) { for (const el of nums) el.textContent = fmt(n); return; }
  const t0 = performance.now();
  const step = t => { const k = smooth(clamp((t - t0) / 600)); for (const el of nums) el.textContent = fmt(from + (n - from) * k); if (k < 1) requestAnimationFrame(step); };
  requestAnimationFrame(step);
}

async function api() {
  return countApi ??= (await (await fetch('cosmetics/service.json')).json()).api;
}

async function refreshCount() {
  try {
    showCount((await (await fetch(`${await api()}/v1/downloads`)).json()).count);
  } catch { /* the page reads fine without the number */ }
}

function initDownloadCount() {
  if (new URLSearchParams(location.search).has('me')) store.set(COUNT_KEYS.me);
  refreshCount();
  // live: re-read every 30 s while the tab is in front, and at once on coming back
  setInterval(() => { if (!document.hidden) refreshCount(); }, 30_000);
  document.addEventListener('visibilitychange', () => { if (!document.hidden) refreshCount(); });
  if (!DOWNLOAD.live) return;
  let sending = false;
  // one listener for every download link, including the list initGet builds later
  document.addEventListener('click', async e => {
    if (!e.target.closest?.('a[href*="/releases/latest/download/"]')) return;
    if (sending || store.get(COUNT_KEYS.counted) || store.get(COUNT_KEYS.me)) return;
    sending = true;
    try {
      // keepalive: the request outlives the page if the download navigates away
      const r = await (await fetch(`${await api()}/v1/downloads`, { method: 'POST', keepalive: true })).json();
      store.set(COUNT_KEYS.counted);   // only once the service has it, so a failed send tries again next click
      showCount(r.count);
    } catch { /* not counted; the download itself is unaffected */ }
    sending = false;
  });
}

// Every download Origin has. `os` is the system it is for, `id` names the file so the big
// button can pick it; `badge` marks the Mac beta.
function allDownloads() {
  const list = [{ os: 'win', id: 'win', label: 'Windows', note: 'Windows 10 & 11', href: DOWNLOAD.url }];
  if (DOWNLOAD.mac.live) {
    list.push({ os: 'mac', id: 'mac', label: 'Mac', badge: 'Beta', note: 'Apple Silicon', href: DOWNLOAD.mac.appleSilicon },
      { os: 'mac', id: 'macIntel', label: 'Mac', badge: 'Beta', note: 'Intel', href: DOWNLOAD.mac.intel });
  }
  DOWNLOAD.linux.forEach((d, i) => list.push({ os: 'linux', id: i ? 'linux ' + d.label : 'linux', label: 'Linux ' + d.label, note: d.note, href: RELEASE_FILE(d.file) }));
  return list;
}

// For each kind of visitor: the file the big button is (`file`, an allDownloads id), what it
// says, and the lines around it. The Windows installer is small and fetches the rest itself,
// so no size is quoted (one would drift with every release).
const MAC_NOTE = 'Free for Mac as a beta, on macOS 15 or newer. The first open takes one extra step, shown below, and Origin keeps itself up to date.';
// `hero` is the hero's own line under its button, `also` the quiet link to the other systems.
const GET_COPY = {
  win: {
    file: 'win', button: 'Download for Windows', sub: 'Windows 10 &amp; 11 · <code>OriginLauncher-Setup.exe</code>',
    note: 'Free for Windows 10 and 11. A small installer that fetches the rest. Origin keeps itself up to date.',
    hero: 'Free · Windows 10 & 11', also: 'Also for Mac <span class="badge">Beta</span> and Linux',
  },
  mac: { file: 'mac', button: 'Download for Mac', sub: 'macOS 15 or newer · Apple Silicon (M1 and later)', note: MAC_NOTE,
    hero: 'Free · macOS 15+ · Apple Silicon', also: 'Also for Windows and Linux' },
  macIntel: { file: 'macIntel', button: 'Download for Mac', sub: 'macOS 15 or newer · Intel Mac', note: MAC_NOTE,
    hero: 'Free · macOS 15+ · Intel', also: 'Also for Windows and Linux' },
  linux: {
    file: 'linux', button: 'Download for Linux', sub: 'AppImage · any 64-bit distro',
    note: 'Free for Linux on 64-bit PCs. Make the AppImage executable and open it, and Origin keeps itself up to date.',
    hero: 'Free · AppImage · any 64-bit distro', also: 'Other Linux files, Windows and Mac <span class="badge">Beta</span>',
  },
  // Linux on a Chromebook installs from the .deb (64-bit Intel/AMD only, like every Linux build).
  chromeos: {
    file: 'linux .deb', button: 'Download for Chromebook', sub: '.deb · Chromebooks with an Intel or AMD chip',
    note: 'Turn on Linux in your Chromebook’s settings (under Developers), then open the download to install Origin.',
    hero: 'Free · .deb · Intel or AMD Chromebooks', also: 'Other systems',
  },
  // A phone or tablet has nothing to download, so the big button shares the page to open on a computer.
  phone: {
    file: null, button: 'Share this page', sub: '',
    note: 'Origin runs on Windows, Mac and Linux computers. Open originclient.org on one to download it.',
    hero: 'Free · for Windows, Mac Beta and Linux PCs', also: '', heroButton: 'Get it on your computer',
  },
};
// The small download glyph at the end of each "other systems" row.
const DOWN_GLYPH = '<svg viewBox="0 0 20 20" aria-hidden="true"><path d="M10 3v10M5.5 9 10 13.5 14.5 9M4 17h12"/></svg>';

function initGet(kind) {
  const all = allDownloads();
  const copy = GET_COPY[kind];
  const main = all.find(d => d.id === copy.file) || null;
  const badge = d => d.badge ? ` <span class="badge">${d.badge}</span>` : '';
  const mac = main?.os === 'mac';

  // Header and hero buttons: straight to the file on Windows and Linux. A Mac visitor goes to
  // the download section instead, because the first open needs the Open Anyway steps there,
  // and so does a phone, which has nothing to download.
  for (const a of $$('[data-download]')) if (!a.closest('#get')) a.href = main && !mac ? main.href : '#get';
  $('[data-hero-label]').innerHTML = (copy.heroButton || copy.button) + (main?.badge ? badge(main) : '');
  $('[data-hero-sub]').textContent = copy.hero;
  const also = $('[data-hero-also]');
  also.innerHTML = copy.also;
  also.hidden = !copy.also;
  const big = $('[data-get-main]');
  big.innerHTML = copy.button + (main ? badge(main) : '');
  if (main) big.href = main.href;
  else {
    big.href = location.href.split('#')[0];
    big.addEventListener('click', sharePage);
  }
  const sub = $('[data-get-sub]');
  sub.innerHTML = copy.sub;   // our own strings (a file name is marked up as data)
  sub.hidden = !copy.sub;
  $('[data-get-note]').textContent = copy.note;

  // Every other download under the big button: the rest of this system's files first.
  // A phone gets no list: every file is for a computer.
  if (main) {
    const others = all.filter(d => d !== main && d.os === main.os).concat(all.filter(d => d.os !== main.os));
    const row = $('[data-other-downloads]');
    row.innerHTML = others.map(d => `<a href="${d.href}"><span>${d.label}${badge(d)}</span><small>${d.note}</small>${DOWN_GLYPH}</a>`).join('');
    row.hidden = false;
    $('[data-others-wrap]').hidden = false;
  }

  // A phone's panel stays short (the note already names the systems), so at the end of the page
  // the island still has the band above it.
  $('.specs').hidden = !main;
  if (!DOWNLOAD.mac.live) return;
  for (const el of $$('[data-mac]')) el.hidden = false;
  if (mac) $('.get__steps').open = true;
  if (!main) $('.get__steps').hidden = true;   // a phone opens nothing, so no first-open steps
}

// The phone's big button: the system share sheet where there is one, else the link is copied.
async function sharePage(e) {
  e.preventDefault();
  const url = location.href.split('#')[0], sub = $('[data-get-sub]');
  try {
    if (navigator.share) { await navigator.share({ title: 'Origin Client', url }); return; }
    await navigator.clipboard.writeText(url);
    sub.textContent = 'Link copied. Paste it into a browser on your computer.';
  } catch (err) {
    if (err?.name === 'AbortError') return;   // the share sheet was closed
    sub.textContent = url;
  }
  sub.hidden = false;
}

// Every link above names a file on GitHub's "latest" release. A release appears with its Windows
// (and Linux) files first; the Mac disk images are added minutes later by a separate job, and a
// failed Mac or Linux job leaves a release without them. During that window /latest/download/<file>
// is GitHub's 404 page. So: one look at the releases list, and any file the newest release doesn't
// have links to the newest release that does. On any failure (offline, rate limit) the links stay
// as they are. The release workflow and the launchers' self-updates are untouched by this.
const RELEASES_API = 'https://api.github.com/repos/dozeyy/originclient/releases?per_page=15';
const LATEST_PREFIX = 'https://github.com/dozeyy/originclient/releases/latest/download/';

async function pinMissingDownloads() {
  const links = $$('a[href^="' + LATEST_PREFIX + '"]');
  if (!links.length) return;
  let releases;
  try {
    const res = await fetch(RELEASES_API, { headers: { Accept: 'application/vnd.github+json' } });
    if (!res.ok) return;
    releases = await res.json();
  } catch { return; }
  // launcher-v releases, newest version first (the workflow keeps Latest on the newest version).
  const version = r => (/^launcher-v(\d+)\.(\d+)\.(\d+)$/.exec(r.tag_name) || []).slice(1).map(Number);
  const list = (Array.isArray(releases) ? releases : [])
    .filter(r => !r.draft && !r.prerelease && version(r).length === 3)
    .sort((a, b) => { const x = version(a), y = version(b); return y[0] - x[0] || y[1] - x[1] || y[2] - x[2]; });
  if (!list.length) return;
  const fileUrl = (r, name) => ((r.assets || []).find(a => a.name === name) || {}).browser_download_url;
  for (const a of links) {
    const name = decodeURIComponent(a.getAttribute('href').slice(LATEST_PREFIX.length));
    if (fileUrl(list[0], name)) continue;
    const older = list.find(r => fileUrl(r, name));
    if (older) a.href = fileUrl(older, name);
  }
}

// The versions list: one row per family, newest first, straight from VERSION_GROUPS.
function initVersions() {
  $('[data-vrows]').innerHTML = VERSION_GROUPS.map(g => `<li class="vrow">`
    + `<span class="vrow-name">${g.title}</span>`
    + `<span class="vrow-tag">${g.tag}</span>`
    + `<span class="vrow-rel">${g.versions.map(v => `<span>${v}</span>`).join('')}</span>`
    + `<span class="vrow-n" title="${g.versions.length} ${g.versions.length > 1 ? 'releases' : 'release'}">${g.versions.length}</span></li>`).join('');
  const count = VERSION_GROUPS.reduce((n, g) => n + g.versions.length, 0);
  for (const el of $$('[data-version-count]')) el.textContent = count;
}

// Phone menu: a sheet under the bar. Esc, a link inside it or a tap outside closes it; focus
// goes into it on open and back to the button on close.
function initMenu() {
  const btn = $('[data-menu-btn]'), sheet = $('[data-menu]');
  if (!btn || !sheet) return;
  const set = open => {
    btn.setAttribute('aria-expanded', String(open));
    sheet.hidden = !open;
    document.body.classList.toggle('menu-open', open);
    if (open) sheet.querySelector('a')?.focus();
  };
  btn.addEventListener('click', () => set(sheet.hidden));
  sheet.addEventListener('click', e => { if (e.target.closest('a')) set(false); });
  addEventListener('keydown', e => { if (e.key === 'Escape' && !sheet.hidden) { set(false); btn.focus(); } });
  addEventListener('pointerdown', e => { if (!sheet.hidden && !sheet.contains(e.target) && !btn.contains(e.target)) set(false); });
  // grown past the phone layout: the sheet has no button any more
  matchMedia('(min-width: 901px)').addEventListener('change', e => { if (e.matches) set(false); });
}

// ---------------------------------------------------------------- motion
// The same language as willhenry.me: the giant word tips up letter by letter, the statement rises
// word by word, sections fade up as they come into view, and the hero light leans to the pointer.
// Reduced motion: everything is simply in place. Phones scroll natively with nothing per frame.
const fine = matchMedia('(hover: hover) and (pointer: fine)');
const deep = matchMedia('(min-width: 761px) and (hover: hover) and (pointer: fine)');
let lenis = null;

function splitText() {
  for (const el of $$('[data-chars]')) {
    const target = $('.giant-fit', el) || el;
    const label = target.textContent.trim();
    target.textContent = '';
    let i = 0;
    label.split(/\s+/).forEach((word, n) => {
      if (n) { const sp = document.createElement('span'); sp.className = 'ch sp'; sp.textContent = ' '; target.append(sp); i++; }
      const gw = document.createElement('span');
      gw.className = 'gw';
      gw.setAttribute('aria-hidden', 'true');
      for (const c of word) {
        const s = document.createElement('span');
        s.className = 'ch';
        s.style.setProperty('--i', i++);
        s.textContent = c;
        gw.append(s);
      }
      target.append(gw);
    });
    if (!el.hasAttribute('aria-hidden')) el.setAttribute('aria-label', label);
  }
  for (const el of $$('[data-words]')) {
    let i = 0;
    const frag = document.createDocumentFragment();
    el.textContent.trim().split(/(\s+)/).forEach(part => {
      if (/^\s+$/.test(part)) { frag.append(part); return; }
      const w = document.createElement('span');
      w.className = 'w';
      w.style.setProperty('--i', i++);
      w.textContent = part;
      frag.append(w);
    });
    el.textContent = '';
    el.append(frag);
  }
}

// The giant word fills its column exactly, whatever the screen.
function fitGiants() {
  for (const g of $$('.giant')) {
    const inner = $('.giant-fit', g);
    g.style.fontSize = '';
    const cs = getComputedStyle(g);
    const avail = g.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
    const w = inner.getBoundingClientRect().width;
    if (!w) continue;
    g.style.fontSize = `${Math.floor(parseFloat(cs.fontSize) * avail * .995 / w * 100) / 100}px`;
  }
}

function initReveals() {
  const footWord = $('.giant-foot');
  const targets = [...$$('[data-reveal], [data-words]'), footWord].filter(Boolean);
  if (reducedMotion || !('IntersectionObserver' in window)) {
    targets.forEach(el => el.classList.add('in'));
    footWord?.classList.add('settled');
    return;
  }
  const io = new IntersectionObserver(entries => entries.forEach(e => {
    if (!e.isIntersecting) return;
    e.target.classList.add('in');
    io.unobserve(e.target);
    if (e.target === footWord) setTimeout(() => footWord.classList.add('settled'), 1500);
  }), { rootMargin: '0px 0px -10% 0px' });
  targets.forEach(el => io.observe(el));
}

// In-page links glide (through Lenis when it runs) and move keyboard focus with them.
function initAnchors() {
  document.addEventListener('click', e => {
    const a = e.target.closest('a[href^="#"]');
    if (!a || e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey) return;
    const id = a.getAttribute('href').slice(1);
    const target = document.getElementById(id);
    if (!target) return;
    e.preventDefault();
    const offset = id === 'top' ? 0 : 1 - (parseFloat(getComputedStyle(root).getPropertyValue('--top-h')) || 64);
    if (lenis) lenis.scrollTo(id === 'top' ? 0 : target, { offset: id === 'top' ? 0 : offset });
    else scrollTo({ top: id === 'top' ? 0 : target.getBoundingClientRect().top + scrollY + offset, behavior: reducedMotion ? 'auto' : 'smooth' });
    if (!target.hasAttribute('tabindex')) target.setAttribute('tabindex', '-1');
    target.focus({ preventScroll: true });
    history.replaceState(null, '', id === 'top' ? location.pathname + location.search : '#' + id);
  });
}

// The hero light leans toward the pointer.
function initGlow() {
  const hero = $('#top'), glow = $('.hero-glow span');
  if (!hero || !glow) return;
  hero.addEventListener('pointermove', e => {
    if (!fine.matches || reducedMotion) return;
    const r = hero.getBoundingClientRect();
    glow.style.setProperty('--bx', `${((e.clientX - r.left) / r.width - .7) * 70}px`);
    glow.style.setProperty('--by', `${((e.clientY - r.top) / r.height - .3) * 60}px`);
  });
}

// Scroll: the progress hairline, the header turning solid, the word sinking, the launcher shot drifting.
const topBar = $('[data-top]'), progress = $('#progress'), heroFoot = $('[data-drift]'), heroEl = $('#top'), shot = $('[data-parallax]');
const navLinks = $$('.top__nav a[href^="#"]').map(a => [a, document.getElementById(a.getAttribute('href').slice(1))]).filter(([, s]) => s);
let queued = false;
function onScroll() {
  queued = false;
  const vh = innerHeight, y = scrollY, max = root.scrollHeight - vh;
  progress?.style.setProperty('--p', max > 0 ? clamp(y / max).toFixed(4) : 0);
  topBar?.classList.toggle('is-scrolled', y > 24);
  for (const [a, s] of navLinks) {
    const r = s.getBoundingClientRect();
    a.classList.toggle('is-on', r.top < vh * .5 && r.bottom > vh * .5);
  }
  if (reducedMotion || !deep.matches) {
    heroFoot?.style.removeProperty('--drift');
    heroFoot?.style.removeProperty('opacity');
    shot?.style.removeProperty('--py');
    return;
  }
  // The word sinks a little slower than the page and fades as it goes.
  if (heroFoot && heroEl) {
    const hh = heroEl.offsetHeight, yy = Math.min(y, hh * 1.2);
    heroFoot.style.setProperty('--drift', `${(yy * .28).toFixed(1)}px`);
    heroFoot.style.opacity = clamp(1 - yy / (hh * .6)).toFixed(3);
  }
  if (shot) {
    const r = shot.parentElement.getBoundingClientRect();
    if (r.bottom > 0 && r.top < vh) shot.style.setProperty('--py', `${((clamp((vh - r.top) / (vh + r.height)) - .5) * -r.height * .09).toFixed(1)}px`);
  }
}
const queueScroll = () => { if (!queued) { queued = true; requestAnimationFrame(onScroll); } };

// ------------------------------------------------------------------ boot
function boot() {
  root.classList.add('motion');   // nav.js drops .js if this never arrives, so nothing stays hidden
  for (const el of $$('[data-year]')) el.textContent = String(new Date().getFullYear());
  initDownload();
  initDownloadCount();
  initVersions();
  initMenu();
  splitText();
  fitGiants();
  initReveals();
  initAnchors();
  initGlow();
  // Lenis is a deferred classic script, and a module runs after those, so it is ready here.
  if (!reducedMotion && deep.matches && window.Lenis) lenis = new window.Lenis({ autoRaf: true, lerp: 0.1 });
  addEventListener('scroll', queueScroll, { passive: true });
  addEventListener('resize', queueScroll);
  let fitTimer;
  addEventListener('resize', () => { clearTimeout(fitTimer); fitTimer = setTimeout(fitGiants, 80); });
  onScroll();
  // No loading screen: as soon as the fonts are in (or after 700 ms), the word tips up into place.
  Promise.race([document.fonts?.ready || Promise.resolve(), new Promise(r => setTimeout(r, 700))]).then(() => requestAnimationFrame(() => {
    fitGiants();
    root.classList.add('ready');
    requestAnimationFrame(() => $('#hero-title')?.classList.add('in'));
  }));
}
boot();
