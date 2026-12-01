// Chok L'Reb Yoel: catch up on Reb Yoel Lebovits' daily Chok L'Yisrael shiur.
// Shiurim come from the public podcast feed (the same one YouTube Music uses).
// In the APK, audio plays in the app's own player service (keeps going with the screen off);
// the window.Shiur bridge is in android/shiur/.../Bridge.java.
const VERSION = '0.2.0';
const FEED = 'https://anchor.fm/s/10b182c00/podcast/rss';
const SPEEDS = [1, 1.25, 1.5, 2];
const DAY = 86400000;

const $ = id => document.getElementById(id);
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const store = {
  get(k, d) { try { const v = localStorage.getItem(k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) {} },
};

// ---- Bridge (APK) or a stand-in for a normal browser ----
const S = window.Shiur || browserBridge();

function browserBridge() {
  const a = new Audio(); let cur = null, speed = 1;
  const m = () => store.get('shiur-marks', { pos: {}, dur: {}, done: {} });
  const save = x => store.set('shiur-marks', x);
  setInterval(() => { if (cur && !a.paused) { const x = m(); x.pos[cur] = a.currentTime * 1000; x.dur[cur] = (a.duration || 0) * 1000; save(x); } }, 3000);
  a.onended = () => { const x = m(); x.done[cur] = 1; delete x.pos[cur]; save(x); };
  return {
    loadFeed() {
      (window.TEST_FEED ? Promise.resolve(window.TEST_FEED) : fetch(FEED).then(r => r.text()))
        .then(t => window.onFeed(t)).catch(e => window.onFeedError(String(e)));
    },
    play(id, url) {
      if (cur !== id) { cur = id; a.src = url; const p = m().pos[id]; if (p) a.addEventListener('loadedmetadata', () => { a.currentTime = p / 1000; }, { once: true }); }
      a.playbackRate = speed; a.play().catch(() => {});
    },
    toggle() { a.paused ? a.play() : a.pause(); },
    skip(s) { a.currentTime = Math.max(0, a.currentTime + s); },
    seekTo(ms) { a.currentTime = ms / 1000; },
    setSpeed(s) { speed = s; a.playbackRate = s; },
    state() { return JSON.stringify({ id: cur, pos: a.currentTime * 1000 || 0, dur: (a.duration || 0) * 1000, playing: !a.paused, loading: !!cur && a.readyState < 2 && !a.paused, speed }); },
    marks() { return JSON.stringify(m()); },
    setDone(id, on) { const x = m(); if (on) { x.done[id] = 1; delete x.pos[id]; } else delete x.done[id]; save(x); },
    setDoneMany(ids) { const x = m(); JSON.parse(ids).forEach(i => { x.done[i] = 1; delete x.pos[i]; }); save(x); },
    reminder() { return JSON.stringify(store.get('shiur-rem', { on: false, h: 20, m: 0 })); },
    setReminder(on, h, mi) { store.set('shiur-rem', { on, h, m: mi }); },
    askNotify() {},
  };
}

// ---- State ----
let eps = store.get('shiur-eps', []);      // newest first
let marks = { pos: {}, dur: {}, done: {} };
let st = { id: null, pos: 0, dur: 0, playing: false, speed: 1 };
let shown = null;                            // episode shown in the player card
let picked = null;                           // just tapped, while the player starts
let speed = store.get('shiur-speed', 1);
let lastCheck = store.get('shiur-checked', 0);
let dragging = false;
let tab = 'todo';

// ---- Feed ----
function parseFeed(xml) {
  const doc = new DOMParser().parseFromString(xml, 'text/xml');
  const items = [...doc.getElementsByTagName('item')];
  const txt = (el, tag) => { const n = el.getElementsByTagName(tag)[0]; return n ? n.textContent.trim() : ''; };
  return items.map(it => {
    const title = txt(it, 'title');
    const enc = it.getElementsByTagName('enclosure')[0];
    const url = enc ? enc.getAttribute('url') : '';
    const m = title.match(/^[^:|]*:\s*(.*?)\s*(?:\|.*?)?(?:\(Ep\.?\s*(\d+)\))?\s*$/);
    const name = (m && m[1]) || title;
    const ep = (m && m[2]) || txt(it, 'itunes:episode');
    return {
      id: txt(it, 'guid') || url, title: name, full: title, ep: ep ? +ep : null,
      date: Date.parse(txt(it, 'pubDate')) || 0, url, dur: parseDur(txt(it, 'itunes:duration')) * 1000,
    };
  }).filter(e => e.url).sort((a, b) => b.date - a.date);
}
function parseDur(s) {
  if (!s) return 0; const p = s.split(':').map(Number);
  return p.reduce((t, n) => t * 60 + (n || 0), 0);
}
window.onFeed = xml => {
  const list = parseFeed(xml);
  if (!list.length) return window.onFeedError('empty');
  const before = eps.length && eps[0].id;
  eps = list; store.set('shiur-eps', eps);
  lastCheck = Date.now(); store.set('shiur-checked', lastCheck);
  if (before && before !== eps[0].id) toast('New shiur: ' + eps[0].title);
  if (!store.get('shiur-started', false)) openStart();
  render();
};
window.onFeedError = () => {
  if (!eps.length) { $('rows').innerHTML = '<div class="empty">Check the internet, then tap ⚙ › Check now.</div>'; $('p-label').textContent = 'No connection'; $('p-title').textContent = "Couldn't get the shiurim"; $('p-meta').textContent = 'Check the internet, then tap ⚙ › Check now.'; }
  else toast("Couldn't check for new shiurim. Showing the saved list.");
};
function checkFeed(force) { if (force || Date.now() - lastCheck > 3600000 || !eps.length) S.loadFeed(); }

// ---- Helpers ----
const byId = id => eps.find(e => e.id === id);
const isDone = e => !!marks.done[e.id];
const posOf = e => (st.id === e.id ? st.pos : marks.pos[e.id]) || 0;
const durOf = e => (st.id === e.id && st.dur ? st.dur : marks.dur[e.id] || e.dur) || 0;
function clock(ms) {
  const s = Math.max(0, Math.round(ms / 1000)), h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60, x = s % 60;
  return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(x).padStart(2, '0');
}
function long(ms) {
  const m = Math.round(ms / 60000); if (m < 60) return m + ' min';
  return Math.floor(m / 60) + ' hr' + (m % 60 ? ' ' + (m % 60) + ' min' : '');
}
function day(t) {
  const d = new Date(t), now = new Date();
  const diff = Math.round((new Date(now.toDateString()) - new Date(d.toDateString())) / DAY);
  if (diff === 0) return 'Today'; if (diff === 1) return 'Yesterday';
  return d.toLocaleDateString('en-US', { weekday: 'short', month: 'short', day: 'numeric' });
}
const isToday = e => new Date(e.date).toDateString() === new Date().toDateString();

// Today's shiur if it's out and not finished, else the oldest one not finished yet.
function topPick() {
  const newest = eps[0]; if (!newest) return null;
  if (isToday(newest) && !isDone(newest)) return { e: newest, label: "Today's shiur" };
  const todo = eps.filter(e => !isDone(e));
  return todo.length ? { e: todo[todo.length - 1], label: 'Next to catch up' } : null;
}
// What the player shows: what's playing, else today's shiur, else the oldest one not finished yet.
function pickTop() {
  const cur = st.id && byId(st.id);
  if (cur && (st.playing || st.loading || !isDone(cur))) return { e: cur, label: st.playing || st.loading ? 'Now playing' : 'Paused' };
  if (picked && Date.now() - picked.at < 4000 && byId(picked.id)) return { e: byId(picked.id), label: 'Now playing' };
  const newest = eps[0]; if (!newest) return null;
  if (isToday(newest) && !isDone(newest)) return { e: newest, label: "Today's shiur" };
  const todo = eps.filter(e => !isDone(e));
  if (todo.length) return { e: todo[todo.length - 1], label: 'Next to catch up' };
  return { e: newest, label: 'All caught up' };
}

// ---- Render ----
function render() {
  renderPlayer(); renderList();
}
function renderPlayer() {
  const t = pickTop(); if (!t) return;
  const e = t.e, pos = posOf(e), dur = durOf(e), on = st.id === e.id;
  $('p-label').textContent = t.label;
  $('p-title').textContent = e.title;
  $('p-meta').textContent = [e.ep ? 'Ep. ' + e.ep : '', day(e.date), dur ? long(dur) : ''].filter(Boolean).join(' · ');
  if (!dragging) $('p-seek').value = dur ? Math.round(pos / dur * 1000) : 0;
  $('p-pos').textContent = clock(pos); $('p-dur').textContent = dur ? clock(dur) : '';
  $('p-left').textContent = pos > 0 && dur ? clock((dur - pos) / speed) + ' left at ' + speed + 'x' : '';
  const play = $('p-play');
  play.textContent = on && st.playing ? '❚❚' : '▶';
  play.classList.toggle('loading', on && !!st.loading);
  play.setAttribute('aria-label', on && st.playing ? 'Pause' : 'Play');
  const done = isDone(e);
  $('p-done').textContent = done ? '✓ Finished · tap to undo' : '✓ Mark as finished';
  $('p-done').classList.toggle('done', done);
  [...$('speeds').children].forEach(b => b.classList.toggle('on', +b.dataset.s === speed));
  $('p-speedchip').textContent = speed + 'x';
  shown = { id: e.id, label: t.label };
}
// Weeks: shiurim of the same parsha in a row form one week (newest first).
const parsha = e => (e.title.split(',')[0] || e.title).trim();
function weeksOf(list) {
  const out = [];
  list.forEach(e => { const p = parsha(e), w = out[out.length - 1]; if (w && w.name === p) w.eps.push(e); else out.push({ name: p, eps: [e] }); });
  return out;
}
function weekLabel(w) {
  const sun = d => { const x = new Date(d); x.setHours(0, 0, 0, 0); x.setDate(x.getDate() - x.getDay()); return x; };
  const n = Math.round((sun(Date.now()) - sun(w.eps[0].date)) / (7 * DAY));
  return n <= 0 ? 'This week' : n === 1 ? 'Last week' : n + ' weeks ago';
}
let openWeeks = new Set(store.get('shiur-open', []));
function epCard(e, pick) {
  const fin = isDone(e), pos = posOf(e), dur = durOf(e), cur = st.id === e.id;
  const p = !fin && dur ? Math.min(1, pos / dur) : fin ? 1 : 0;
  let sub = [day(e.date), e.ep ? 'Ep. ' + e.ep : ''].filter(Boolean).join(' · ');
  sub += !fin && pos > 30000 && dur ? ` · <span class="left">${long(dur - pos)} left</span>` : dur ? ' · ' + long(dur) : '';
  const tag = pick ? `<div class="ep-tag">${pick.label}</div>` : cur ? '<div class="ep-tag">Now playing</div>' : '';
  return `<div class="ep${fin ? ' finished' : ''}${cur ? ' current' : ''}${pick ? ' pick' : ''}" data-id="${esc(e.id)}">
    <button class="ring" data-act="play" style="--p:${Math.round(p * 360)}deg" aria-label="Play"><span>${cur && st.playing ? '❚❚' : '▶'}</span></button>
    <button class="ep-main" data-act="play">${tag}<div class="ep-title">${esc(e.title)}</div><div class="ep-sub">${sub}</div></button>
    <button class="check${fin ? ' on' : ''}" data-act="check" aria-label="${fin ? 'Finished' : 'Mark finished'}">${fin ? '✓' : ''}</button>
  </div>`;
}
let showPrev = false, prevCount = 6;   // older weeks: hidden until asked for, then a few more each time you scroll down
function weekRow(w, show) {
  const key = w.name + w.eps[0].id, nDone = w.eps.filter(isDone).length, open = openWeeks.has(key);
  return `<div class="week${open ? ' open' : ''}">
    <button class="week-head" data-week="${esc(key)}"><span class="arrow">▸</span><span class="week-name serif">${esc(w.name)}</span>
      <span class="week-info">${weekLabel(w)} · ${nDone} of ${w.eps.length} done</span></button>
    ${open ? '<div class="week-body">' + show.map(e => epCard(e)).join('') + '</div>' : ''}
  </div>`;
}
function renderList() {
  const todo = eps.filter(e => !isDone(e)), done = eps.filter(isDone);
  $('n-todo').textContent = eps.length ? '· ' + todo.length : '';
  $('n-done').textContent = eps.length ? '· ' + done.length : '';
  [...$('tabs').children].forEach(b => b.classList.toggle('on', b.dataset.tab === tab));
  if (!eps.length) { $('rows').innerHTML = '<div class="empty">Getting the shiurim…</div>'; return; }
  const t = tab === 'todo' ? topPick() : null;
  const keep = e => (tab === 'todo' ? !isDone(e) : isDone(e)) && !(t && e === t.e);
  const [week, ...older] = weeksOf(eps);
  let html = t ? epCard(t.e, t) : '';
  // This week, always open.
  const now = week.eps.filter(keep);
  html += `<div class="week-title"><span class="serif">${esc(week.name)}</span><span>${weekLabel(week)} · ${week.eps.filter(isDone).length} of ${week.eps.length} done</span></div>`;
  html += now.length ? now.map(e => epCard(e)).join('') : `<div class="empty small">${tab === 'todo' ? 'Nothing left this week ✓' : 'Nothing finished this week yet'}</div>`;
  // Previous weeks, all the way back to the first shiur.
  const prev = older.map(w => [w, w.eps.filter(keep)]).filter(([, show]) => show.length);
  if (prev.length) {
    html += `<button class="prev-btn${showPrev ? ' open' : ''}" id="prev-btn"><span class="arrow">▸</span> Previous weeks <span class="m">${prev.length}</span></button>`;
    if (showPrev) {
      html += prev.slice(0, prevCount).map(([w, show]) => weekRow(w, show)).join('');
      if (prevCount < prev.length) html += '<div class="more" id="more">Loading more weeks…</div>';
      else html += `<div class="empty small">That's everything, back to the first shiur.</div>`;
    }
  }
  $('rows').innerHTML = html;
  const more = $('more'); if (more) moreWatch.observe(more);
}
const moreWatch = new IntersectionObserver(list => {
  if (list.some(x => x.isIntersecting)) { moreWatch.disconnect(); prevCount += 6; renderList(); }
}, { rootMargin: '300px' });
$('tabs').onclick = ev => { const b = ev.target.closest('button'); if (b) { tab = b.dataset.tab; renderList(); window.scrollTo({ top: 0 }); } };

// ---- Actions ----
function playEp(e) { S.play(e.id, e.url, e.title, (e.ep ? 'Ep. ' + e.ep + ' · ' : '') + "Chok L'Reb Yoel"); S.setSpeed(speed); picked = { id: e.id, at: Date.now() }; poll(); }
$('p-play').onclick = () => {
  const e = byId(shown && shown.id); if (!e) return;
  if (st.id === e.id) S.toggle(); else playEp(e);
  setTimeout(poll, 150);
};
$('p-back').onclick = () => { if (st.id) { S.skip(-15); setTimeout(poll, 100); } };
$('p-fwd').onclick = () => { if (st.id) { S.skip(15); setTimeout(poll, 100); } };
$('speeds').onclick = ev => {
  const b = ev.target.closest('button'); if (!b) return;
  speed = +b.dataset.s; store.set('shiur-speed', speed); S.setSpeed(speed); render();
};
$('p-seek').oninput = () => { dragging = true; const e = byId(shown && shown.id); if (e) $('p-pos').textContent = clock($('p-seek').value / 1000 * durOf(e)); };
$('p-seek').onchange = () => {
  dragging = false; const e = byId(shown && shown.id); if (!e) return;
  const ms = $('p-seek').value / 1000 * durOf(e);
  if (st.id === e.id) S.seekTo(Math.round(ms)); else { marks.pos[e.id] = ms; S.setDone(e.id, false); savePos(e.id, ms); playEp(e); }
  setTimeout(poll, 150);
};
function savePos(id, ms) { if (S.setPos) S.setPos(id, Math.round(ms)); }
// Phone: the player sheet opens full size from its handle or title, and closes the same way.
function openPlayer(on) { $('player').classList.toggle('open', on); }
$('p-handle').onclick = () => openPlayer(!$('player').classList.contains('open'));
$('p-title').onclick = () => { if (innerWidth < 860) openPlayer(true); };
$('p-speedchip').onclick = () => { speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.length]; store.set('shiur-speed', speed); S.setSpeed(speed); render(); };
$('p-done').onclick = () => { const e = byId(shown && shown.id); if (e) setDone(e, !isDone(e)); };
function setDone(e, on) {
  S.setDone(e.id, on); refreshMarks();
  if (on) toast('✓ ' + e.title + ' finished');
  render();
}
$('rows').onclick = ev => {
  if (ev.target.closest('#prev-btn')) { showPrev = !showPrev; prevCount = 6; renderList(); return; }
  const wk = ev.target.closest('[data-week]');
  if (wk) { const k = wk.dataset.week; openWeeks.has(k) ? openWeeks.delete(k) : openWeeks.add(k); store.set('shiur-open', [...openWeeks]); renderList(); return; }
  const b = ev.target.closest('[data-act]'); if (!b) return;
  const e = byId(b.closest('.ep').dataset.id); if (!e) return;
  if (b.dataset.act === 'check') setDone(e, !isDone(e));
  else { if (st.id === e.id) S.toggle(); else playEp(e); setTimeout(poll, 150); }
};

// ---- Where are you up to ----
function openStart() {
  const eightWeeks = Date.now() - 56 * DAY;
  let sug = eps.length - 1; eps.forEach((e, i) => { if (e.date >= eightWeeks) sug = i; });
  $('start-rows').innerHTML = eps.map((e, i) => `<div class="row${i === sug ? ' suggest' : ''}" data-i="${i}">
    <div class="row-main"><div class="row-title">${esc(e.title)}</div><div class="row-sub">${day(e.date)}${e.ep ? ' · Ep. ' + e.ep : ''}</div></div>
    <span class="pick">${i === sug ? 'About 8 weeks ago · ' : ''}Start here ›</span></div>`).join('');
  $('start').hidden = false;
  const s = $('start-rows').querySelector('.suggest'); if (s) setTimeout(() => s.scrollIntoView({ block: 'center' }), 50);
}
$('start-rows').onclick = ev => {
  const r = ev.target.closest('.row'); if (!r) return;
  const i = +r.dataset.i, e = eps[i], older = eps.slice(i + 1);
  ask(`Start from <b>${esc(e.title)}</b> (${day(e.date)})?<br><br>${older.length} older shiurim will get a checkmark.`, () => {
    S.setDoneMany(JSON.stringify(older.map(x => x.id)));
    store.set('shiur-started', true); $('start').hidden = true; refreshMarks(); shown = null; render();
    toast('Ready. ' + eps.filter(x => !isDone(x)).length + ' shiurim to catch up');
  });
};
$('start-none').onclick = () => { store.set('shiur-started', true); $('start').hidden = true; render(); };
$('set-start').onclick = () => { $('settings').hidden = true; openStart(); };

// ---- Settings ----
$('gear').onclick = () => { loadReminder(); $('settings').hidden = false; };
document.querySelectorAll('[data-close]').forEach(b => b.onclick = () => { b.closest('.sheet-bg').hidden = true; store.set('shiur-started', true); });
document.querySelectorAll('.sheet-bg').forEach(bg => bg.addEventListener('click', ev => { if (ev.target === bg && bg.id !== 'ask') { bg.hidden = true; store.set('shiur-started', true); } }));
function loadReminder() {
  const r = JSON.parse(S.reminder());
  $('rem-on').classList.toggle('on', !!r.on);
  $('rem-time').value = String(r.h).padStart(2, '0') + ':' + String(r.m).padStart(2, '0');
  $('rem-time-row').style.opacity = r.on ? 1 : .5;
  $('last-check').textContent = lastCheck ? 'Last checked ' + day(lastCheck).toLowerCase().replace(/^(\w)/, c => c) + ' at ' + new Date(lastCheck).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' }) : 'Checked automatically every day';
  $('about').textContent = "Chok L'Reb Yoel " + VERSION + ' · Shiurim come from the Chok L\'Yisrael podcast.';
}
function saveReminder(on) {
  const [h, m] = $('rem-time').value.split(':').map(Number);
  S.setReminder(on, h || 0, m || 0); loadReminder();
}
$('rem-on').onclick = () => {
  const on = !$('rem-on').classList.contains('on');
  if (on) S.askNotify();
  saveReminder(on);
  if (on) toast('Reminder set for ' + new Date(2000, 0, 1, ...$('rem-time').value.split(':').map(Number)).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' }) + ' every day');
};
$('rem-time').onchange = () => { if ($('rem-on').classList.contains('on')) { saveReminder(true); toast('Reminder time saved'); } };
$('refresh').onclick = () => { toast('Checking for new shiurim…'); checkFeed(true); };

// Android Back button: close an open box first (returns true if it did).
window.closeTop = () => {
  if ($('player').classList.contains('open')) { openPlayer(false); return true; }
  const open = [...document.querySelectorAll('.sheet-bg')].reverse().find(b => !b.hidden);
  if (!open) return false;
  open.hidden = true; if (open.id !== 'ask') store.set('shiur-started', true);
  return true;
};

// ---- Yes / no box ----
let askYes = null;
function ask(html, yes) { $('ask-text').innerHTML = html; askYes = yes; $('ask').hidden = false; }
$('ask-yes').onclick = () => { $('ask').hidden = true; if (askYes) askYes(); };
$('ask-no').onclick = () => { $('ask').hidden = true; };

let toastT;
function toast(t) { $('toast').textContent = t; $('toast').classList.add('show'); clearTimeout(toastT); toastT = setTimeout(() => $('toast').classList.remove('show'), 2600); }

// ---- Keep in step with the player ----
function refreshMarks() { try { marks = JSON.parse(S.marks()); } catch (e) {} }
let lastSig = '', lastErr = '';
function poll() {
  try { st = JSON.parse(S.state()); } catch (e) {}
  if (st.error && st.error !== lastErr) toast(st.error);
  lastErr = st.error || '';
  const sig = st.id + st.playing + Object.keys(marks.done).length;
  if (st.id && st.dur) marks.dur[st.id] = st.dur;
  renderPlayer();
  // The list only needs a rebuild when something visible in it changed.
  if (sig !== lastSig || (st.playing && Date.now() % 10000 < 500)) { refreshMarks(); renderList(); lastSig = sig; }
}
setInterval(() => { if (!document.hidden) poll(); }, 500);
document.addEventListener('visibilitychange', () => { if (!document.hidden) { refreshMarks(); poll(); renderList(); checkFeed(false); } });

// ---- Start ----
$('ver').textContent = 'v' + VERSION.replace(/\.0$/, '');
refreshMarks(); render(); checkFeed(true);
