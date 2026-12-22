// Chok L'Reb Yoel: catch up on Reb Yoel Lebovits' daily Chok L'Yisrael shiur.
// Shiurim come from the public podcast feed (the same one YouTube Music uses).
// In the APK, audio plays in the app's own player service (keeps going with the screen off);
// the window.Shiur bridge is in android/shiur/.../Bridge.java.
const VERSION = '0.9.9';
const FEED = 'https://anchor.fm/s/10b182c00/podcast/rss';
const SPEEDS = [1, 1.25, 1.5, 2];
const SPEED_LIST = [0.75, 1, 1.25, 1.5, 1.75, 2];   // tablet: speed button opens this list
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
    reminder() { return JSON.stringify(Object.assign({ on: false, h: 20, m: 0, days: 63, onlyNew: false }, store.get('shiur-rem', {}))); },
    setRemDays(days, onlyNew) { store.set('shiur-rem', Object.assign(store.get('shiur-rem', {}), { days, onlyNew })); },
    setReminder(on, h, mi) { store.set('shiur-rem', Object.assign(store.get('shiur-rem', {}), { on, h, m: mi })); },
    askNotify() {},
    setNames() {},
    prep() {},
    setPos(id, ms) { const x = m(); x.pos[id] = ms; save(x); },
    ytTitle(id) { fetch('https://www.youtube.com/oembed?format=json&url=' + encodeURIComponent('https://www.youtube.com/watch?v=' + id)).then(r => r.json()).then(j => window.onYtTitle(id, j.title)).catch(() => window.onYtTitle(id, '')); },
    openUrl(u) { window.open(u, '_blank'); },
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
let playerMode = store.get('shiur-player', 'bar');   // phone player: bar | page | top (Settings)
let miniClosed = false;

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
// Same shiur in Yiddish and English (Su 2026-12-20): one row, the English one hangs on it as e.alt.
const isEn = e => /english/i.test(e.full || e.title);
const heWords = e => new Set(((e.full || e.title).match(/[\u05d0-\u05ea]{3,}/g) || []));
function groupLangs(list) {
  const out = list.filter(e => !isEn(e));
  list.filter(isEn).forEach(en => {
    const w = heWords(en);
    const mate = out.find(o => !o.alt && Math.abs(o.date - en.date) < 1.5 * DAY && [...heWords(o)].some(x => w.has(x)));
    if (mate) mate.alt = en; else out.push(en);
  });
  return out.sort((a, b) => b.date - a.date);
}
const pickLang = e => (e.alt && store.get('shiur-lang', 'yi') === 'en') ? e.alt : e;
const isCur = e => st.id === e.id || (e.alt && st.id === e.alt.id);
const langBtns = e => e.alt ? `<span class="lang">${[['yi', 'אידיש', e], ['en', 'English', e.alt]].map(([l, n, v]) =>
  `<button data-act="lang" data-l="${l}" class="${pickLang(e) === v ? 'on' : ''}">${n}</button>`).join('')}</span>` : '';
function parseDur(s) {
  if (!s) return 0; const p = s.split(':').map(Number);
  return p.reduce((t, n) => t * 60 + (n || 0), 0);
}
window.onFeed = xml => {
  // The daily reminder (Android) reads the feed itself; it needs the parsha names in Hebrew letters.
  try { S.setNames && S.setNames(JSON.stringify(PARSHA_HE)); } catch (x) {}
  const list = groupLangs(parseFeed(xml));
  if (!list.length) return window.onFeedError('empty');
  const before = eps.length && eps[0].id;
  eps = list; store.set('shiur-eps', eps);
  lastCheck = Date.now(); store.set('shiur-checked', lastCheck);
  if (before && before !== eps[0].id) toast('נייער שיעור: ' + plainTitle(eps[0]));
  if (!store.get('shiur-started', false)) openStart();
  render();
};
window.onFeedError = () => {
  if (!eps.length) { $('rows').innerHTML = '<div class="empty">קוקט אויף די אינטערנעט, און דריקט ⚙ ‹ קוק יעצט.</div>'; $('p-label').textContent = 'קיין אינטערנעט'; $('p-title').textContent = 'מ׳האט נישט געקענט ברענגען די שיעורים'; $('p-meta').textContent = 'קוקט אויף די אינטערנעט, און דריקט ⚙ ‹ קוק יעצט.'; }
  else toast('מ׳האט נישט געקענט קוקן פאר נייע שיעורים. מ׳ווייזט די אפגעהיטענע ליסטע.');
};
function checkFeed(force) { if (force || Date.now() - lastCheck > 3600000 || !eps.length) S.loadFeed(); }


// Parsha names in Hebrew letters (Su: even in the English app). Keys are the English spelling, simplified.
const PARSHA_HE = (() => {
  const list = [
    ['bereishis bereshis bereishit bereshit', 'בראשית'], ['noach noah', 'נח'], ['lechlecha lechlicha lechleche', 'לך לך'], ['vayeira vayera vayeirah', 'וירא'],
    ['chayeisarah chayeisara chayesarah chayeisorah', 'חיי שרה'], ['toldos toldot toldois', 'תולדות'], ['vayeitzei vayetzei vayeitze vayetze', 'ויצא'], ['vayishlach', 'וישלח'],
    ['vayeishev vayeshev vayeishiv', 'וישב'], ['mikeitz miketz mikeitz mikets', 'מקץ'], ['vayigash', 'ויגש'], ['vayechi vayichi', 'ויחי'],
    ['shemos shemot shmos shmot', 'שמות'], ['vaeira vaera vaeirah', 'וארא'], ['bo', 'בא'], ['beshalach beshalach bshalach', 'בשלח'], ['yisro yitro', 'יתרו'],
    ['mishpatim', 'משפטים'], ['terumah truma teruma', 'תרומה'], ['tetzaveh tetzave titzaveh', 'תצוה'], ['kisisa kitisa kisissa', 'כי תשא'], ['vayakhel', 'ויקהל'], ['pekudei pikudei', 'פקודי'],
    ['vayikra', 'ויקרא'], ['tzav', 'צו'], ['shemini shmini', 'שמיני'], ['tazria sazria', 'תזריע'], ['metzora metzorah', 'מצורע'], ['achareimos acharei achareimot', 'אחרי מות'],
    ['kedoshim', 'קדושים'], ['emor', 'אמור'], ['behar', 'בהר'], ['bechukosai bechukotai bechukosay', 'בחוקותי'],
    ['bamidbar', 'במדבר'], ['naso nasso', 'נשא'], ['behaaloscha behaalotecha behaaloscho', 'בהעלותך'], ['shelach shlach shelachlecha', 'שלח'], ['korach', 'קרח'],
    ['chukas chukat', 'חקת'], ['balak', 'בלק'], ['pinchas', 'פינחס'], ['matos matot', 'מטות'], ['masei masai', 'מסעי'],
    ['devarim dvarim', 'דברים'], ['vaeschanan vaetchanan', 'ואתחנן'], ['eikev ekev', 'עקב'], ['reeh re eh', 'ראה'], ['shoftim', 'שופטים'], ['kiseitzei kitetze kiseitze kiseize', 'כי תצא'],
    ['kisavo kitavo kisovo', 'כי תבוא'], ['nitzavim', 'נצבים'], ['vayeilech vayelech', 'וילך'], ['haazinu', 'האזינו'], ['vezoshabracha vezothabracha', 'וזאת הברכה'],
  ];
  const m = {}; list.forEach(([keys, he]) => keys.split(' ').forEach(k => { m[k] = he; })); return m;
})();
const simple = s => s.toLowerCase().replace(/[^a-z]/g, '');
// Spelling-proof key: no vowels, no h, no doubled letters ("Behaloscha" = "Behaaloscha").
const skel = s => simple(s).replace(/[aeiouyh]/g, '').replace(/(.)\1+/g, '$1');
const PARSHA_SKEL = (() => { const m = {}; Object.keys(PARSHA_HE).forEach(k => { const x = skel(k); if (x.length > 1 && !(x in m)) m[x] = PARSHA_HE[k]; }); return m; })();
const heName = p => PARSHA_HE[simple(p)] || PARSHA_SKEL[skel(p)] || null;
const HE_PART = ['', 'א׳', 'ב׳', 'ג׳'];
// Splits a title into parsha, part and the rest, whatever the punctuation:
// "Vayeishev, Day 3" / "Naso I Day 5" / "Naso II, Day 2" / "Shoftim, Leil Shishi" / "Vayakhel-Pekudei Day 1".
function splitTitle(title) {
  let name = title, rest = '';
  const c = title.indexOf(',');
  if (c >= 0) { name = title.slice(0, c); rest = title.slice(c + 1); }
  else { const m = title.match(/^(.*?)\s+((?:Day|Leil|Erev|Motzei|Shabbos|Shabbat)\b.*)$/i); if (m) { name = m[1]; rest = m[2]; } }
  name = name.replace(/[\s\-–—|:.]+$/, '').trim(); rest = rest.trim(); let part = 0;
  const pm = name.match(/^(.*?)[\s,]+(I{1,3}|1|2|3)$/i);
  if (pm) { name = pm[1].trim(); part = { i: 1, ii: 2, iii: 3 }[pm[2].toLowerCase()] || +pm[2]; }
  return { name, part, rest };
}
// Everything in Hebrew letters (Su: no English): "Leil Shishi" -> "ליל שישי", "Day 3" -> "יום ג׳".
const HE_WORDS = [[/\bleil\s+shishi\b/i, 'ליל שישי'], [/\bleil\s+shabb?(?:os|at)\b/i, 'ליל שבת'], [/\berev\s+shabb?(?:os|at)\b/i, 'ערב שבת'],
  [/\bmotzei\s+shabb?(?:os|at)\b/i, 'מוצאי שבת'], [/\bshabb?(?:os|at)(?:\s+kodesh)?\b/i, 'שבת'], [/\bleil\b/i, 'ליל'], [/\bshishi\b/i, 'שישי']];
const HE_DAY = ['', 'א׳', 'ב׳', 'ג׳', 'ד׳', 'ה׳', 'ו׳', 'ז׳'];
const heRest = r => HE_WORDS.reduce((t, [re, he]) => t.replace(re, he), r).replace(/\bDay\s*(\d)\b/gi, (m, n) => 'יום ' + (HE_DAY[n] || n));
// Special shiurim (not a regular day). Known titles in Hebrew letters; they stay inside the week they came out in.
const SPECIAL_HE = [[/tu\s*b'?i?\s*sh?vat/i, 'ט״ו בשבט פארברענגען'], [/parsh[ao][st]\s+ha\s*-?\s*m[ao]nn?\b/i, 'פרשת המן'],
  [/va'?ani\s+niggun/i, 'ניגון ואני'], [/gratitude/i, 'הכרת הטוב דורך חק לישראל']];
const specialHe = t => { const x = SPECIAL_HE.find(([re]) => re.test(t)); return x ? x[1] : null; };
// "Vayeishev, Day 3" -> { he: 'וישב', rest: 'Day 3' }. Double parshas ("Vayakhel-Pekudei") become "ויקהל-פקודי"; "Naso II" becomes "נשא ב׳".
function hebrewTitle(title, full) {
  const t = splitTitle(title);
  let parts = t.name.split(/\s*[-–—&\/]\s*/).filter(Boolean).map(heName);
  if (!parts.length || !parts.every(Boolean)) {
    // "Vayishlach – something else": the parsha is the part before the dash
    const first = heName(t.name.split(/\s+[-–—|]\s+/)[0]); if (!first) return null; parts = [first];
  }
  let rest = t.rest;
  if (!/\bday\s*\d|leil|shabb|erev|motzei/i.test(rest)) { const d = (full || title).match(/\bDay\s*(\d)\b/i); rest = d ? 'Day ' + d[1] : ''; }
  return { he: parts.join('-') + (t.part ? ' ' + HE_PART[t.part] : ''), rest: heRest(rest) };
}

const showTitle = e => { const h = hebrewTitle(e.title, e.full), sp = !h && specialHe(e.full || e.title);
  return h ? `<span class="he" dir="rtl">${h.he}${h.rest ? ' · ' + esc(h.rest) : ''}</span>` : sp ? `<span class="he" dir="rtl">${sp}</span>` : esc(e.title); };
const plainTitle = e => { const h = hebrewTitle(e.title, e.full); return h ? h.he + (h.rest ? ' · ' + h.rest : '') : specialHe(e.full || e.title) || e.title; };
const weekName = w => /[\u0590-\u05ff]/.test(w.name) ? `<span class="he" dir="rtl">${esc(w.name)}</span>` : esc(w.name);
// ---- Helpers ----
const byId = id => eps.find(e => e.id === id) || eps.map(e => e.alt).find(a => a && a.id === id);
const isDone = e => !!marks.done[e.id];
const posOf = e => (st.id === e.id ? st.pos : marks.pos[e.id]) || 0;
const durOf = e => (st.id === e.id && st.dur ? st.dur : marks.dur[e.id] || e.dur) || 0;
function clock(ms) {
  const s = Math.max(0, Math.round(ms / 1000)), h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60, x = s % 60;
  return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(x).padStart(2, '0');
}
function long(ms) {
  const m = Math.round(ms / 60000); if (m < 60) return m + ' מינוט';
  return Math.floor(m / 60) + ' שעה' + (m % 60 ? ' ' + (m % 60) + ' מינוט' : '');
}
function day(t) {
  const d = new Date(t), now = new Date();
  const diff = Math.round((new Date(now.toDateString()) - new Date(d.toDateString())) / DAY);
  if (diff === 0) return 'היינט'; if (diff === 1) return 'נעכטן';
  return YI_DAYS[d.getDay()] + ' ' + heDate(d, false);
}
// The weekday from the title ("יום א׳" = Sunday = 0), since the feed posts Sunday's shiur on Saturday night.
const dayIdx = e => { const i = 'אבגדהוז'.indexOf(dayLetter(e)); return i < 0 ? null : i; };
const isToday = e => { const i = dayIdx(e), now = new Date();
  return i === null ? new Date(e.date).toDateString() === now.toDateString() : i === now.getDay() && now - new Date(e.date) < 2 * DAY; };

// Today's shiur if it's out and not finished, else the oldest one not finished yet.
function topPick() { return pins()[0] || null; }
// Pinned on top: today's shiur (until finished), then "Up next" = the oldest one not finished yet.
function pins() {
  const out = [], newest = eps[0]; if (!newest) return out;
  if (isToday(newest) && !isDone(newest)) out.push({ e: newest, label: 'היינטיגער שיעור' });
  const todo = eps.filter(e => !isDone(e) && !(out[0] && out[0].e === e));
  if (todo.length) out.push({ e: todo[todo.length - 1], label: 'ווייטער · דער עלטסטער וואס איז נישט פארטיג' });
  return out;
}
// What the player shows: what's playing, else today's shiur, else the oldest one not finished yet.
function pickTop() {
  if (vid) return { e: vid.e, label: '🎬 וידעא' };
  const cur = st.id && byId(st.id);
  // paused in the middle stays on top even if it was marked done before (Su 2026-12-21)
  const mid = cur && posOf(cur) > 0 && (!durOf(cur) || posOf(cur) < durOf(cur) - 5000);
  if (cur && (st.playing || st.loading || mid || !isDone(cur))) return { e: cur, label: st.playing || st.loading ? 'שפילט יעצט' : 'אפגעשטעלט' };
  // the last shiur played, paused in the middle, comes back after the app restarts (Su 2026-12-21)
  const last = !st.id && lastPlayed && byId(lastPlayed);
  if (last && posOf(last) > 0 && (!durOf(last) || posOf(last) < durOf(last) - 5000)) return { e: last, label: 'אפגעשטעלט' };
  if (picked && Date.now() - picked.at < 4000 && byId(picked.id)) return { e: byId(picked.id), label: 'שפילט יעצט' };
  const t = topPick(); if (t) return t;
  return eps[0] ? { e: eps[0], label: 'אלעס נאכגעכאפט ✓' } : null;
}

// ---- Render ----
function render() {
  renderPlayer(); renderList();
}
function renderPlayer() {
  const t = pickTop(); if (!t) return;
  const e = t.e, v = vid && vid.e === e;
  const pos = v ? vidTime() : posOf(e), dur = v ? (vidDur() || durOf(e)) : durOf(e), on = v || st.id === e.id;
  const playing = v ? vidPlaying() : st.playing;
  $('p-label').textContent = t.label;
  $('p-title').innerHTML = showTitle(e);
  $('p-meta').textContent = [e.ep ? 'שיעור ' + e.ep : '', day(e.date), dur ? long(dur) : ''].filter(Boolean).join(' · ');
  if (!dragging) $('p-seek').value = dur ? Math.round(pos / dur * 1000) : 0;
  $('p-pos').textContent = clock(pos); $('p-dur').textContent = dur ? clock(dur) : '';
  $('p-left').textContent = pos > 0 && dur ? 'נאך ' + clock((dur - pos) / speed) + ' ביי ' + speed + 'x' : '';
  const play = $('p-play');
  play.textContent = on && playing ? '❚❚' : '▶';
  play.classList.toggle('loading', !v && on && !!st.loading);
  play.setAttribute('aria-label', on && playing ? 'Pause' : 'Play');
  if (v) $('p-video').classList.toggle('paused', !playing);
  [...$('speeds').children].forEach(b => b.classList.toggle('on', +b.dataset.s === speed));
  $('p-speedchip').textContent = speed + 'x'; $('p-speedbtn').textContent = '▾ ' + speed + 'x';
  if (!phone()) $('p-meta').textContent = e.ep ? 'שיעור ' + e.ep : '';
  shown = { id: e.id, label: t.label };
  checkVideo(e);
}
// Weeks: shiurim of the same parsha in a row form one week (newest first).
// Same Hebrew name = same week, however the English is spelled ("Re'eh" / "Reeh").
const parsha = e => { const t = splitTitle(e.title), h = hebrewTitle(e.title, e.full); return h ? h.he : t.name + (t.part ? ' ' + 'I'.repeat(t.part) : ''); };
const weekStart = t => { const d = new Date(t + 6 * 3600000); d.setHours(0, 0, 0, 0); d.setDate(d.getDate() - d.getDay()); return +d; };
// Today's parsha: if a new week began and its first shiur isn't out yet, it's the next parsha (0.8.7).
const todayParsha = w => (w && weekStart(Date.now()) > weekStart(w.eps[0].date) && nextParsha(w.name)) || (w && w.name);
const PARSHA_ORDER = [...new Set(Object.values(PARSHA_HE))];
const nextParsha = he => { const i = PARSHA_ORDER.indexOf(he.split('-').pop()); return i >= 0 ? PARSHA_ORDER[(i + 1) % PARSHA_ORDER.length] : null; };
function weeksOf(list) {
  const out = [];
  // A special shiur (no parsha in its title) stays in the week it came out in.
  // A title with no known parsha (e.g. "ואני אין איך יעקב") is special too, not a week name (0.8.6).
  let wait = [];
  list.forEach(e => { const h = hebrewTitle(e.title, e.full), p = parsha(e), w = out[out.length - 1];
    if (!h) { if (w) w.eps.push(e); else wait.push(e); return; }
    if (w && w.name === p) w.eps.push(e);
    else {
      // Specials from a newer week (Saturday night counts as Sunday) get the next parsha's week, not last week's (0.8.7).
      const newer = wait.filter(x => weekStart(x.date) > weekStart(e.date));
      if (newer.length) out.push({ name: nextParsha(p) || parsha(newer[0]), eps: newer });
      out.push({ name: p, eps: [...wait.filter(x => !newer.includes(x)), e] }); wait = [];
    } });
  if (wait.length) out.push({ name: parsha(wait[0]), eps: wait });
  return out;
}
function weekLabel(w) {
  const sun = d => { const x = new Date(d); x.setHours(0, 0, 0, 0); x.setDate(x.getDate() - x.getDay()); return x; };
  const n = Math.round((sun(Date.now()) - sun(w.eps[0].date)) / (7 * DAY));
  return n <= 0 ? 'די וואך' : n === 1 ? 'פארגאנגענע וואך' : n + ' וואכן צוריק';
}
let openWeeks = new Set(store.get('shiur-open', []));
function epCard(e, pick) {
  const fin = isDone(e), pos = posOf(e), dur = durOf(e), cur = isCur(e);
  const p = !fin && dur ? Math.min(1, pos / dur) : fin ? 1 : 0;
  let sub = [day(e.date), e.ep ? 'שיעור ' + e.ep : ''].filter(Boolean).join(' · ');
  sub += !fin && pos > 30000 && dur ? ` · <span class="left">נאך ${long(dur - pos)}</span>` : dur ? ' · ' + long(dur) : '';
  const tag = pick ? `<div class="ep-tag">${pick.label}</div>` : cur ? '<div class="ep-tag">שפילט יעצט</div>' : '';
  return `<div class="ep${fin ? ' finished' : ''}${cur ? ' current' : ''}${pick ? ' pick' : ''}" data-id="${esc(e.id)}">
    <button class="ring" data-act="play" style="--p:${Math.round(p * 360)}deg" aria-label="שפילן"><span>${cur && st.playing ? '❚❚' : '▶'}</span></button>
    <button class="ep-main" data-act="play">${tag}<div class="ep-title">${showTitle(e)}</div><div class="ep-sub">${sub}</div></button>
    ${langBtns(e)}<button class="check${fin ? ' on' : ''}" data-act="check" aria-label="${fin ? 'פארטיג' : 'צייכענען פארטיג'}">${fin ? '✓' : ''}</button>
  </div>`;
}
let showPrev = false, prevCount = 6;   // older weeks: hidden until asked for, then a few more each time you scroll down
// Week progress: Su picked a gold ring that fills, with 4/7 inside; a full week gets a gold ✓. (Other styles kept: pie, pieces, dots.)
const WEEK_STYLE = 'ring';
function weekRing(w) {
  const t = w.eps.length, n = w.eps.filter(isDone).length;
  if (WEEK_STYLE === 'dots') return `<span class="wk-dots">${w.eps.slice().reverse().map(e => `<i class="${isDone(e) ? 'on' : ''}"></i>`).join('')}</span>`;
  if (n === t) return '<span class="wk-ring full">✓</span>';
  if (WEEK_STYLE === 'ring') return `<span class="wk-ring fill" style="--p:${n / t * 360}deg"><b>${n}/${t}</b></span>`;
  if (WEEK_STYLE === 'pie') return `<span class="wk-ring pie" style="--p:${n / t * 360}deg"></span>`;
  // pieces: one arc per shiur, oldest first going around from the top
  const r = 16, gap = t > 1 ? 9 : 0, pt = a => (20 + r * Math.cos(a * Math.PI / 180)).toFixed(2) + ' ' + (20 + r * Math.sin(a * Math.PI / 180)).toFixed(2);
  const arcs = w.eps.slice().reverse().map((e, i) => {
    if (t === 1) return `<circle cx="20" cy="20" r="${r}" fill="none" stroke-width="5" class="${isDone(e) ? 'on' : ''}"/>`;
    const a0 = -90 + i * 360 / t + gap / 2, a1 = -90 + (i + 1) * 360 / t - gap / 2;
    return `<path d="M${pt(a0)} A${r} ${r} 0 0 1 ${pt(a1)}" class="${isDone(e) ? 'on' : ''}"/>`;
  }).join('');
  return `<span class="wk-ring pieces"><svg viewBox="0 0 40 40">${arcs}</svg><b>${n}</b></span>`;
}
function weekRow(w, show) {
  const key = w.name + w.eps[0].id, nDone = w.eps.filter(isDone).length, open = openWeeks.has(key);
  return `<div class="week${open ? ' open' : ''}">
    <button class="week-head" data-week="${esc(key)}"><span class="arrow">◂</span><span class="week-name serif">${weekName(w)}</span>
      <span class="week-info">${weekLabel(w)} · ${nDone} פון ${w.eps.length} פארטיג</span>${weekRing(w)}</button>
    ${open ? '<div class="week-body">' + show.map(e => epCard(e)).join('') + '</div>' : ''}
  </div>`;
}
// Hebrew numbers: 21 -> כ״א, 787 -> תשפ״ז
function gematria(n) {
  const ones = ['', 'א', 'ב', 'ג', 'ד', 'ה', 'ו', 'ז', 'ח', 'ט'], tens = ['', 'י', 'כ', 'ל', 'מ', 'נ', 'ס', 'ע', 'פ', 'צ'], hund = ['', 'ק', 'ר', 'ש', 'ת', 'תק', 'תר', 'תש', 'תת', 'תתק'];
  let s = hund[Math.floor(n / 100)] || ''; n %= 100;
  if (n === 15) s += 'טו'; else if (n === 16) s += 'טז'; else s += tens[Math.floor(n / 10)] + ones[n % 10];
  return s.length > 1 ? s.slice(0, -1) + '״' + s.slice(-1) : s + '׳';
}
const YI_DAYS = ['זונטאג', 'מאנטאג', 'דינסטאג', 'מיטוואך', 'דאנערשטאג', 'פרייטאג', 'שבת קודש'];
const YI_MONTHS = ['יאנואר', 'פעברואר', 'מערץ', 'אפריל', 'מאי', 'יוני', 'יולי', 'אויגוסט', 'סעפטעמבער', 'אקטאבער', 'נאוועמבער', 'דעצעמבער'];
// Hebrew date: "כ״א כסלו" (with the year: "כ״א כסלו תשפ״ז")
function heDate(d, year) {
  try {
    const parts = new Intl.DateTimeFormat('en-u-ca-hebrew', { day: 'numeric', month: 'numeric', year: 'numeric' }).formatToParts(d);
    const get = t => +parts.find(p => p.type === t).value;
    const month = new Intl.DateTimeFormat('he-u-ca-hebrew', { month: 'long' }).format(d);
    return gematria(get('day')) + ' ' + month + (year ? ' ' + gematria(get('year') % 1000) : '');
  } catch (e) { return d.getDate() + ' ' + YI_MONTHS[d.getMonth()]; }
}
const hhmm = d => d.getHours() + ':' + String(d.getMinutes()).padStart(2, '0');
// Big heading: today's day, this week's parsha and the date (also the Hebrew date).
function renderToday() {
  const now = new Date(), wd = now.getDay();
  const dayName = YI_DAYS[now.getDay()];
  const w = eps.length ? weeksOf(eps)[0] : null, tp = todayParsha(w), h = tp && /[\u0590-\u05ff]/.test(tp) ? { he: tp } : null;
  const dayNo = wd === 6 ? 'שבת קודש' : 'יום ' + HE_DAY[wd + 1];
  let heb = ''; try {
    const parts = new Intl.DateTimeFormat('en-u-ca-hebrew', { day: 'numeric', month: 'numeric', year: 'numeric' }).formatToParts(now);
    const get = t => +((parts.find(p => p.type === t) || {}).value || 0);
    const month = new Intl.DateTimeFormat('he-u-ca-hebrew', { month: 'long' }).format(now);
    heb = gematria(get('day')) + ' ' + month + ' ' + gematria(get('year') % 1000);
  } catch (e) {}
  $('today').innerHTML = `<div class="today-day serif">${dayName}</div>
    <div class="today-week">${h ? `<span class="he" dir="rtl">פרשת ${h.he}</span>` : w ? esc(w.name) : ''}${w ? ' · ' : ''}${dayNo}</div>
    <div class="today-date">${heb ? `<span dir="rtl">${heb}</span> · ` : ''}${now.getDate()} ${YI_MONTHS[now.getMonth()]} ${now.getFullYear()}</div>`;
}
function renderList() {
  if (!phone()) return renderLib();
  renderToday();
  const todo = eps.filter(e => !isDone(e)), done = eps.filter(isDone);
  $('n-todo').textContent = eps.length ? '· ' + todo.length : '';
  $('n-done').textContent = eps.length ? '· ' + done.length : '';
  $('n-all').textContent = eps.length ? '· ' + eps.length : '';
  [...$('tabs').children].forEach(b => b.classList.toggle('on', b.dataset.tab === tab));
  if (!eps.length) { $('rows').innerHTML = '<div class="empty">מ׳ברענגט די שיעורים…</div>'; return; }
  const pinned = tab === 'todo' ? pins() : [];
  const keep = e => (tab === 'all' || (tab === 'todo' ? !isDone(e) : isDone(e))) && !pinned.some(p => p.e === e);
  const [week, ...older] = weeksOf(eps);
  let html = pinned.map(p => epCard(p.e, p)).join('');
  // This week, always open.
  const now = week.eps.filter(keep);
  html += `<div class="week-title"><span class="serif">${weekName(week)}</span><span class="wt-info">${weekLabel(week)} · ${week.eps.filter(isDone).length} פון ${week.eps.length} פארטיג ${weekRing(week)}</span></div>`;
  html += now.length ? now.map(e => epCard(e)).join('') : `<div class="empty small">${tab === 'todo' ? 'די וואך איז אלעס פארטיג ✓' : 'די וואך איז נאך גארנישט פארטיג'}</div>`;
  // Previous weeks, all the way back to the first shiur.
  const prev = older.map(w => [w, w.eps.filter(keep)]).filter(([, show]) => show.length);
  if (prev.length) {
    html += `<button class="prev-btn${showPrev ? ' open' : ''}" id="prev-btn"><span class="arrow">◂</span> פריערדיגע וואכן <span class="m">${prev.length}</span></button>`;
    if (showPrev) {
      html += prev.slice(0, prevCount).map(([w, show]) => weekRow(w, show)).join('');
      if (prevCount < prev.length) html += '<div class="more" id="more">לאדנט נאך וואכן…</div>';
      else html += `<div class="empty small">דאס איז אלעס, ביזן ערשטן שיעור.</div>`;
    }
  }
  $('rows').innerHTML = html;
  const more = $('more'); if (more) moreWatch.observe(more);
}
// ---- Tablet: "Library" (Su picked 2026-12-01): weeks on the side, the chosen week's days in the middle ----
let selWeek = null;
const wkKey = w => w.name + '|' + w.eps[w.eps.length - 1].id;
// "כ׳–כ״ה כסלו" (one month) or "כ״ט חשון–ד׳ כסלו"
function weekRange(w) {
  const a = heDate(new Date(w.eps[w.eps.length - 1].date), false), b = heDate(new Date(w.eps[0].date), false);
  if (a === b) return a;
  const [ad, ...am] = a.split(' '), [bd, ...bm] = b.split(' ');
  return am.join(' ') === bm.join(' ') ? ad + '–' + bd + ' ' + bm.join(' ') : a + '–' + b;
}
// The day's letter: "יום ב׳" -> ב, "ליל שישי" -> ו
function dayLetter(e) {
  const h = hebrewTitle(e.title, e.full), r = h ? h.rest : '';
  const m = r.match(/יום\s+([א-ז])/); if (m) return m[1];
  if (/שישי/.test(r)) return 'ו'; if (/שבת/.test(r)) return 'ז';
  return '★';
}
function libRow(e) {
  const fin = isDone(e), pos = posOf(e), dur = durOf(e), cur = vid ? (vid.e.id === e.id || (e.alt && vid.e.id === e.alt.id)) : isCur(e);
  const h = hebrewTitle(e.title, e.full), di = dayIdx(e), wd = YI_DAYS[di === null ? new Date(e.date).getDay() : di];
  const title = h && h.rest ? `<span class="he" dir="rtl">${esc(h.rest)}</span> · ${wd}` : showTitle(e);
  let sub = [e.ep ? 'שיעור ' + e.ep : '', dur ? long(dur) : ''].filter(Boolean).join(' · ');
  if (!fin && dur && (pos > 30000 || cur)) sub += ` · <b class="left">נאך ${long(dur - pos)}</b>`;
  const p = !fin && dur ? Math.min(100, pos / dur * 100) : 0;
  return `<div class="ep lib${fin ? ' finished' : ''}${cur ? ' current' : ''}" data-id="${esc(e.id)}">
    <button class="num" data-act="play" aria-label="שפילן">${dayLetter(e)}</button>
    <button class="ep-main" data-act="play"><div class="ep-title">${title}</div><div class="ep-sub">${sub}</div></button>
    ${isToday(e) ? '<span class="today-tag">היינט</span>' : ''}
    ${langBtns(e)}<button class="check${fin ? ' on' : ''}" data-act="check" aria-label="${fin ? 'פארטיג' : 'צייכענען פארטיג'}">${fin ? '✓' : ''}</button>
    ${p > 0 ? `<i class="pline" style="width:${p}%"></i>` : ''}
  </div>`;
}
function renderLib() {
  if (!eps.length) { $('rows').innerHTML = '<div class="empty">מ׳ברענגט די שיעורים…</div>'; $('wk-list').innerHTML = ''; return; }
  const weeks = weeksOf(eps), w = weeks.find(x => wkKey(x) === selWeek) || weeks[0];
  const list = $('wk-list'), keep = list.scrollTop;
  list.innerHTML = weeks.map(x => `<button class="wk-row${x === w ? ' on' : ''}" data-wk="${esc(wkKey(x))}">${weekRing(x)}<span class="wk-t"><span class="wk-n serif">${weekName(x)}</span><span class="wk-d">${weekRange(x)}</span></span></button>`).join('');
  list.scrollTop = keep;
  const now = new Date(), wd = now.getDay(), dayNo = wd === 6 ? 'שבת קודש' : 'יום ' + HE_DAY[wd + 1];
  const nDone = w.eps.filter(isDone).length, first = w === weeks[0];
  let heb = ''; try { heb = heDate(now, true); } catch (e) {}
  $('today-card').innerHTML = `<div class="lt-day serif">${YI_DAYS[wd]}</div>
    <div class="lt-week"><span class="serif he" dir="rtl">פרשת ${esc(todayParsha(weeks[0]))}</span> · ${dayNo}</div>
    <div class="lt-date">${heb ? `<span dir="rtl">${heb}</span> · ` : ''}${now.getDate()} ${YI_MONTHS[now.getMonth()]} ${now.getFullYear()}</div>`;
  const html = `<div class="lib-title">
      <div class="lt-day serif">פרשת ${weekName(w)}</div>
      <div class="lt-date">${weekLabel(w)} · ${weekRange(w)} · ${nDone} פון ${w.eps.length} פארטיג</div>
    </div>` + w.eps.map(libRow).join('');
  $('rows').innerHTML = html;
}
$('wk-list').onclick = ev => { const b = ev.target.closest('[data-wk]'); if (!b) return; selWeek = b.dataset.wk; renderLib(); $('list').scrollTop = 0; };
const moreWatch = new IntersectionObserver(list => {
  if (list.some(x => x.isIntersecting)) { moreWatch.disconnect(); prevCount += 6; renderList(); }
}, { rootMargin: '300px' });
$('tabs').onclick = ev => { const b = ev.target.closest('button'); if (b) { tab = b.dataset.tab; renderList(); window.scrollTo({ top: 0 }); } };

// ---- Actions ----
function playEp(e, audioOnly) {
  // Tablet: opens the way you used last time (video or audio).
  if (!audioOnly && !vid && !phone() && !document.hidden && store.get('shiur-mode', 'audio') === 'video') {
    if (st.playing) S.toggle();
    shown = { id: e.id }; picked = { id: e.id, at: Date.now() }; startVideo().then(ok => { if (!ok) playEp(e, true); }); return;
  }
  // A video is open and another day is picked: switch the video to that day (audio only if it has no video).
  if (vid && vid.e.id !== e.id && !document.hidden) { stopVideo(false); shown = { id: e.id }; picked = { id: e.id, at: Date.now() }; startVideo().then(ok => { if (!ok) playEp(e, true); }); return; }
  S.play(e.id, e.url, plainTitle(e), (e.ep ? 'שיעור ' + e.ep + ' · ' : '') + 'חק לרבי יואל'); S.setSpeed(speed); picked = { id: e.id, at: Date.now() }; miniClosed = false; if (playerMode === 'page' && phone()) openPlayer(true); poll(); }
$('p-play').onclick = () => {
  const e = byId(shown && shown.id); if (!e) return;
  if (vid) { vidToggle(); return; }
  if (st.id === e.id) S.toggle(); else playEp(e);
  setTimeout(poll, 150);
};
$('p-back').onclick = () => { if (vid) return vidSkip(-15); if (st.id) { S.skip(-15); setTimeout(poll, 100); } };
$('p-fwd').onclick = () => { if (vid) return vidSkip(15); if (st.id) { S.skip(15); setTimeout(poll, 100); } };
$('speeds').onclick = ev => {
  const b = ev.target.closest('button'); if (!b) return;
  speed = +b.dataset.s; store.set('shiur-speed', speed); S.setSpeed(speed); vidSpeed(); render();
};
$('p-seek').oninput = () => { dragging = true; const e = byId(shown && shown.id); if (e) $('p-pos').textContent = clock($('p-seek').value / 1000 * durOf(e)); };
$('p-seek').onchange = () => {
  dragging = false; const e = byId(shown && shown.id); if (!e) return;
  if (vid) { try { ytPlayer.seekTo($('p-seek').value / 1000 * vidDur() / 1000, true); } catch (err) {} setTimeout(poll, 150); return; }
  const ms = $('p-seek').value / 1000 * durOf(e);
  if (st.id === e.id) S.seekTo(Math.round(ms)); else { marks.pos[e.id] = ms; S.setDone(e.id, false); savePos(e.id, ms); playEp(e); }
  setTimeout(poll, 150);
};
function savePos(id, ms) { if (S.setPos) S.setPos(id, Math.round(ms)); }
// Phone player: full-size player opens from the small bar, a tapped shiur, or the title; closes from its handle.
const phone = () => innerWidth < 860;
function openPlayer(on) { if (!on && vid) stopVideo(false); $('player').classList.toggle('open', on); renderMini(); }
function setMode(m) { playerMode = m; store.set('shiur-player', m); document.body.dataset.player = m; [...$('player-mode').children].forEach(b => b.classList.toggle('on', b.dataset.m === m)); renderMini(); }
$('player-mode').onclick = ev => { const b = ev.target.closest('button'); if (b) { setMode(b.dataset.m); toast('שפילער: ' + b.textContent); } };
$('p-handle').onclick = () => {
  if ($('player').classList.contains('open')) return openPlayer(false);
  if (playerMode === 'top') { const slim = !$('player').classList.contains('slim'); $('player').classList.toggle('slim', slim); store.set('shiur-slim', slim); }
};
$('p-title').onclick = () => { if (phone() && !$('player').classList.contains('open')) openPlayer(true); };
// Bottom bar with the shiur you played last, in every player style, also when paused (Su 2026-12-21)
const miniEp = () => { if (st.id && byId(st.id)) return byId(st.id); const l = lastPlayed && byId(lastPlayed); return l && posOf(l) > 0 && (!durOf(l) || posOf(l) < durOf(l) - 5000) ? l : null; };
function renderMini() {
  const e = miniEp();
  $('mini').hidden = !(e && !miniClosed && !vid && !$('player').classList.contains('open'));
  if (!e) return;
  $('m-title').innerHTML = showTitle(e);
  $('m-play').textContent = st.id === e.id && st.playing ? '❚❚' : '▶';
  const d = durOf(e); $('m-bar').style.width = d ? Math.min(100, posOf(e) / d * 100) + '%' : '0';
}
$('m-play').onclick = () => { const e = miniEp(); if (e && st.id !== e.id) playEp(e); else S.toggle(); setTimeout(poll, 150); };
$('m-fwd').onclick = () => { if (st.id) S.skip(15); setTimeout(poll, 100); };
$('m-open').onclick = () => openPlayer(true);
$('m-close').onclick = () => { miniClosed = true; renderMini(); };
function setSpeed(x) { speed = x; store.set('shiur-speed', speed); S.setSpeed(speed); vidSpeed(); render(); }
$('p-speedbtn').onclick = ev => {
  ev.stopPropagation(); const pop = $('speed-pop');
  if (!pop.hidden) { pop.hidden = true; return; }
  pop.innerHTML = '<div class="sp-h">גיכקייט</div>' + SPEED_LIST.map(x => `<button data-s="${x}" class="${x === speed ? 'on' : ''}">${x}x${x === speed ? '<span>✓</span>' : ''}</button>`).join('');
  pop.hidden = false;
};
$('speed-pop').onclick = ev => { ev.stopPropagation(); const b = ev.target.closest('button'); if (!b) return; setSpeed(+b.dataset.s); $('speed-pop').hidden = true; };
document.addEventListener('click', () => { $('speed-pop').hidden = true; });
$('p-speedchip').onclick = () => { speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.length]; store.set('shiur-speed', speed); S.setSpeed(speed); vidSpeed(); render(); };
function setDone(e, on) {
  S.setDone(e.id, on); cheered(e.id); refreshMarks();
  if (on) toast('✓ ' + plainTitle(e) + ' פארטיג');
  render();
}
$('rows').onclick = ev => {
  if (ev.target.closest('#prev-btn')) { showPrev = !showPrev; prevCount = 6; renderList(); return; }
  const wk = ev.target.closest('[data-week]');
  if (wk) { const k = wk.dataset.week; openWeeks.has(k) ? openWeeks.delete(k) : openWeeks.add(k); store.set('shiur-open', [...openWeeks]); renderList(); return; }
  const b = ev.target.closest('[data-act]'); if (!b) return;
  const e = byId(b.closest('.ep').dataset.id); if (!e) return;
  if (b.dataset.act === 'check') { setDone(e, !isDone(e)); return; }
  if (b.dataset.act === 'lang') { store.set('shiur-lang', b.dataset.l); const v = pickLang(e); if (st.id !== v.id) { playEp(v); setTimeout(poll, 150); } renderList(); return; }
  const v = pickLang(e);
  if (vid && (vid.e.id === e.id || vid.e.id === v.id)) vidToggle();
  else if (st.id === v.id) { if (playerMode === 'page' && phone() && b.classList.contains('ep-main')) openPlayer(true); else S.toggle(); setTimeout(poll, 150); }
  else { playEp(v); setTimeout(poll, 150); }
};

// ---- Where are you up to ----
function openStart() {
  const eightWeeks = Date.now() - 56 * DAY;
  let sug = eps.length - 1; eps.forEach((e, i) => { if (e.date >= eightWeeks) sug = i; });
  $('start-rows').innerHTML = eps.map((e, i) => `<div class="row${i === sug ? ' suggest' : ''}" data-i="${i}">
    <div class="row-main"><div class="row-title">${showTitle(e)}</div><div class="row-sub">${day(e.date)}${e.ep ? ' · שיעור ' + e.ep : ''}</div></div>
    <span class="pick">${i === sug ? 'בערך 8 וואכן צוריק · ' : ''}אנהייבן דא ‹</span></div>`).join('');
  $('start').hidden = false;
  const s = $('start-rows').querySelector('.suggest'); if (s) setTimeout(() => s.scrollIntoView({ block: 'center' }), 50);
}
$('start-rows').onclick = ev => {
  const r = ev.target.closest('.row'); if (!r) return;
  const i = +r.dataset.i, e = eps[i], older = eps.slice(i + 1);
  ask(`אנהייבן פון <b>${showTitle(e)}</b> (${day(e.date)})?<br><br>${older.length} עלטערע שיעורים וועלן באקומען א ✓.`, () => {
    S.setDoneMany(JSON.stringify(older.map(x => x.id)));
    store.set('shiur-started', true); $('start').hidden = true; refreshMarks(); shown = null; render();
    toast('גרייט. ' + eps.filter(x => !isDone(x)).length + ' שיעורים נאכצוכאפן');
  });
};
$('start-none').onclick = () => { store.set('shiur-started', true); $('start').hidden = true; render(); };

// ---- Settings ----
$('gear').onclick = $('gear2').onclick = () => { loadReminder(); $('settings').hidden = false; };
document.querySelectorAll('[data-close]').forEach(b => b.onclick = () => { b.closest('.sheet-bg').hidden = true; store.set('shiur-started', true); });
document.querySelectorAll('.sheet-bg').forEach(bg => bg.addEventListener('click', ev => { if (ev.target === bg && bg.id !== 'ask') { bg.hidden = true; store.set('shiur-started', true); } }));
function loadReminder() {
  const r = JSON.parse(S.reminder());
  $('rem-on').classList.toggle('on', !!r.on);
  $('rem-time').value = String(r.h).padStart(2, '0') + ':' + String(r.m).padStart(2, '0');
  $('rem-time-row').style.opacity = r.on ? 1 : .5;
  const days = r.days === undefined ? 63 : r.days;
  document.querySelectorAll('#rem-days button').forEach(b => b.classList.toggle('on', !!(days & (1 << b.dataset.d))));
  $('rem-new').classList.toggle('on', !!r.onlyNew);
  $('rem-days-row').style.opacity = r.on ? 1 : .5;
  $('last-check').textContent = lastCheck ? 'לעצט געקוקט ' + day(lastCheck) + ' ' + hhmm(new Date(lastCheck)) : 'ווערט געקוקט אליין יעדן טאג';
  $('about').textContent = 'חק לרבי יואל · v' + VERSION;
}
function saveReminder(on) {
  const [h, m] = $('rem-time').value.split(':').map(Number);
  S.setReminder(on, h || 0, m || 0); loadReminder();
}
$('rem-on').onclick = () => {
  const on = !$('rem-on').classList.contains('on');
  if (on) S.askNotify();
  saveReminder(on);
  if (on) toast('א דערמאנונג ' + hhmm(new Date(2000, 0, 1, ...$('rem-time').value.split(':').map(Number))));
};
$('rem-time').onchange = () => { if ($('rem-on').classList.contains('on')) { saveReminder(true); toast('די צייט איז אפגעהיט'); } };
// Reminder days: a bit per weekday (Sunday = 1), and "only when there's a new shiur".
function saveDays() {
  let d = 0; document.querySelectorAll('#rem-days button.on').forEach(b => { d |= 1 << b.dataset.d; });
  if (S.setRemDays) S.setRemDays(d, $('rem-new').classList.contains('on'));
}
$('rem-days').onclick = ev => { const b = ev.target.closest('button'); if (!b) return; b.classList.toggle('on'); saveDays(); };
$('rem-new').onclick = () => { $('rem-new').classList.toggle('on'); saveDays(); };
$('refresh').onclick = () => { toast('מ׳קוקט פאר נייע שיעורים…'); checkFeed(true); };

// Android Back button: close an open box first (returns true if it did).
window.closeTop = () => {
  if ($('player').classList.contains('open')) { openPlayer(false); return true; }
  const open = [...document.querySelectorAll('.sheet-bg')].reverse().find(b => !b.hidden);
  if (!open) return false;
  open.hidden = true; if (open.id !== 'ask') store.set('shiur-started', true);
  return true;
};

// A different good word each time a shiur is finished.
const CHEERS = [
  ['מזל טוב!', 'נאך א טאג לערנען, פארטיג. איר קענט זיין שטאלץ.'],
  ['האלט אזוי ווייטער!', 'יעדער שיעור וואס איר ענדיגט איז א טריט פאראויס.'],
  ['וואונדערליך!', 'איר זענט היינט געקומען, און דאס איז וואס ציילט.'],
  ['שיין געטון!', 'טאג נאך טאג בויט איר עפעס גרויס.'],
  ['איר האט עס געטון!', 'נאך א שיעור, ביזן סוף.'],
  ['אויסגעצייכנט!', 'אייער התמדה איז ממש באוואונדערנסווערט.'],
  ['פרעכטיג!', 'קליינע טריט יעדן טאג קומען זיך צוזאם צו א סאך.'],
  ['פאנטאסטיש!', 'איר האט היינט געמאכט פאר א טאג פון לערנען.'],
  ['אזוי גייט מען!', 'איר קומט נענטער צו זיין אינגאנצן נאכגעכאפט.'],
  ['שיין!', 'וואס איר האט היינט געלערנט בלייבט מיט אייך אויף אייביג.'],
  ['הערליך!', 'ענדיגן איז דער שווערסטער טייל, און איר האט עס געטון.'],
  ['בראווא!', 'אייער מי היינט איז טאקע חשוב.'],
  ['גלענצנד!', 'האלט דאס אזוי, און גארנישט קען אייך אפשטעלן.'],
  ['ערשטקלאסיק!', 'נאך א שיעור פארטיג. ווייטער צום קומענדיגן!'],
  ['מיר זענען שטאלץ מיט אייך!', 'איר האט געמאכט צייט פאר וואס איז וויכטיג.'],
  ['גייט ווייטער מיט כח!', 'היינט זענט איר נאך א ביסל געוואקסן.'],
  ['אומגלויבליך!', 'יעדע מינוט וואס איר האט צוגעהערט איז געווען כדאי.'],
  ['פיין!', 'איר זענט איין שיעור נענטער צו אייער ציל.'],
  ['זייער שיין!', 'א געשמאקער אופן אויסצונוצן די צייט.'],
  ['א מחיה!', 'אייער לערנען וואקסט און וואקסט.'],
];
// ---- Congratulations: a shiur played to the end (it gets its checkmark by itself) ----
let lastPlayed = store.get('shiur-last', null);
const cheered = id => { const c = store.get('shiur-cheered', []); if (!c.includes(id)) { c.push(id); store.set('shiur-cheered', c.slice(-50)); } };
function checkCheer() {
  if (st.id && st.id !== lastPlayed) { lastPlayed = st.id; store.set('shiur-last', lastPlayed); }
  const e = lastPlayed && byId(lastPlayed);
  if (!e || !isDone(e) || store.get('shiur-cheered', []).includes(e.id)) return;
  cheered(e.id);
  const [big, word] = CHEERS[Math.floor(Math.random() * CHEERS.length)];
  $('cheer-big').textContent = big; $('cheer-word').textContent = word;
  const next = topPick(), left = eps.filter(x => !isDone(x)).length;
  $('cheer-title').innerHTML = showTitle(e);
  $('cheer-left').textContent = left ? 'נאך ' + left + (left === 1 ? ' שיעור' : ' שיעורים') + ' נאכצוכאפן' : 'איר האט אלעס נאכגעכאפט! ✓';
  $('cheer-next').hidden = !next;
  if (next) { $('cheer-next').innerHTML = '▶ ווייטער: ' + showTitle(next.e); $('cheer-next').onclick = () => { $('cheer').hidden = true; playEp(next.e); }; }
  $('confetti').innerHTML = Array.from({ length: 40 }, (_, i) => `<i style="left:${Math.random() * 100}%;animation-delay:${Math.random() * .8}s;animation-duration:${2 + Math.random() * 1.5}s;transform:rotate(${Math.random() * 360}deg)"></i>`).join('');
  $('cheer').hidden = false; openPlayer(false);
}
$('cheer-close').onclick = () => { $('cheer').hidden = true; };

// ---- Yes / no box ----
let askYes = null;
function ask(html, yes) { $('ask-text').innerHTML = html; askYes = yes; $('ask').hidden = false; }
$('ask-yes').onclick = () => { $('ask').hidden = true; if (askYes) askYes(); };
$('ask-no').onclick = () => { $('ask').hidden = true; };

let toastT;
function toast(t) { $('toast').textContent = t; $('toast').classList.add('show'); clearTimeout(toastT); toastT = setTimeout(() => $('toast').classList.remove('show'), 2600); }

// ---- Video (YouTube) while the screen is on; the audio takes over when the screen goes off ----
const YT_LIST = 'PLkqsieKju8FWJMES7La9-yR-4DiiLVLNQ';   // "Chok L'Reb Yoel" playlist on Reb Yoely Lebovits' channel
let ytMap = store.get('shiur-ytmap', {});      // episode number -> video id
let ytIds = store.get('shiur-ytids', null);    // { at, ids } the playlist, read once a day
let ytApi = null, ytPlayer = null, vid = null, vidResume = false, vidFor = null;
const ytTitles = {}, ytWait = {};
window.onYtTitle = (id, title) => { ytTitles[id] = title || ''; (ytWait[id] || []).forEach(f => f(title || '')); delete ytWait[id]; };
const ytTitle = id => new Promise(res => {
  if (id in ytTitles) return res(ytTitles[id]);
  (ytWait[id] = ytWait[id] || []).push(res);
  if (S.ytTitle) S.ytTitle(id); else window.onYtTitle(id, '');
});
const epOf = t => { const m = String(t).match(/\(\s*Ep\.?\s*(\d+)\s*\)/i) || String(t).match(/\bEp(?:isode)?\.?\s*#?\s*(\d+)/i) || String(t).match(/#(\d+)\b/); return m ? +m[1] : null; };
function loadYtApi() {
  if (ytApi) return ytApi;
  return ytApi = new Promise((res, rej) => {
    if (window.YT && YT.Player) return res(YT);
    window.onYouTubeIframeAPIReady = () => res(window.YT);
    const s = document.createElement('script'); s.src = 'https://www.youtube.com/iframe_api';
    s.onerror = () => { ytApi = null; rej(new Error('no youtube')); };
    document.head.appendChild(s);
  });
}
// The playlist's video ids, read with a hidden YouTube player.
async function ytList() {
  if (ytIds && Date.now() - ytIds.at < DAY && ytIds.ids.length) return ytIds.ids;
  const YT = await loadYtApi();
  return new Promise(res => {
    const box = document.createElement('div'); box.style.cssText = 'position:fixed;width:2px;height:2px;left:0;top:0;opacity:0;pointer-events:none;overflow:hidden';
    const d = document.createElement('div'); box.appendChild(d); document.body.appendChild(box);
    let done = false, p = null;
    const fin = ids => {
      if (done) return; done = true; try { p && p.destroy(); } catch (e) {} box.remove();
      if (ids && ids.length) { ytIds = { at: Date.now(), ids: ids.slice() }; store.set('shiur-ytids', ytIds); }
      res((ids && ids.length ? ids : ytIds && ytIds.ids) || []);
    };
    p = new YT.Player(d, { width: 2, height: 2, playerVars: { listType: 'playlist', list: YT_LIST, origin: location.origin }, events: {
      onReady: () => { let n = 0; const t = setInterval(() => { const ids = p.getPlaylist && p.getPlaylist(); if ((ids && ids.length) || ++n > 30) { clearInterval(t); fin(ids); } }, 300); },
      onError: () => fin(null) } });
    setTimeout(() => fin(null), 20000);
  });
}
// YouTube search on the device: old shiurim are past the 200 videos the playlist player gives (0.9.0)
const ytSWait = {};
window.onYtSearch = (k, list) => { (ytSWait[k] || []).forEach(f => f(list || [])); delete ytSWait[k]; };
const ytSearch = q => new Promise(res => { if (!S.ytSearch) return res([]); const k = 'q' + Math.random(); ytSWait[k] = [res]; S.ytSearch(k, q); setTimeout(() => window.onYtSearch(k, []), 20000); });
const isOld = e => Date.now() - new Date(e.date) > 200 * DAY;
async function searchEp(n) {
  const r = await ytSearch('Reb Yoel Lebovits Chok Ep. ' + n);
  const hit = r.find(v => epOf(v.title) === n); if (hit) { ytMap[n] = hit.id; store.set('shiur-ytmap', ytMap); }
  return hit ? hit.id : null;
}
// Words that say something about a special (Hebrew 3+ letters, English 4+), without the show's own name
const COMMON = /^(chok|yisrael|yisroel|lyisrael|lyisroel|lebovits|yoel|english|subtitles|with|from|that|this|the|and|for|יואל|חק|לר|תשפ|לרבי)$/i;
const keyWords = t => new Set((String(t).toLowerCase().replace(/['’]/g, '').match(/[\u05d0-\u05ea]{3,}|[a-z]{4,}/g) || []).filter(x => !COMMON.test(x)));
async function searchName(e) {
  const w = keyWords(e.full || e.title), en = isEn(e), old = isOld(e);
  if (!w.size) return null;
  const r = await ytSearch([...w].slice(0, 6).join(' ') + ' Reb Yoel Lebovits');
  const score = v => [...keyWords(v.title)].filter(x => w.has(x)).length;
  const ok = r.filter(v => score(v) >= Math.min(2, w.size)).sort((x, y) => score(y) - score(x));
  const hit = ok.find(v => /year/i.test(v.ago) === old && /english/i.test(v.title) === en) || ok.find(v => /year/i.test(v.ago) === old) || ok[0] || null;
  if (hit) { ytMap['n:' + e.id] = hit.id; store.set('shiur-ytmap', ytMap); }
  return hit ? hit.id : null;
}
// A shiur's video, found by its episode number: guess its place in the playlist, read that video's title, step until the number matches.
const finding = {};
// A special shiur has no number: look for a recent playlist video sharing a Hebrew word of its title (0.8.6).
async function findByName(e) {
  if (ytMap['n:' + e.id]) return ytMap['n:' + e.id];
  const w = heWords(e); if (!w.size || isOld(e)) return searchName(e);
  const ids = await ytList(); const en = isEn(e);
  for (let i = 0; i < Math.min(10, ids.length); i++) {
    const t = await ytTitle(ids[i]); if (!t || /english/i.test(t) !== en) continue;
    if ((t.match(/[\u05d0-\u05ea]{3,}/g) || []).some(x => w.has(x))) { ytMap['n:' + e.id] = ids[i]; store.set('shiur-ytmap', ytMap); return ids[i]; }
  }
  return searchName(e);
}
function findVideo(e) {
  if (e && !e.ep) return findByName(e).catch(() => null);
  if (!e) return Promise.resolve(null);
  if (ytMap[e.ep]) return Promise.resolve(ytMap[e.ep]);
  if (finding[e.ep]) return finding[e.ep];
  return finding[e.ep] = (async () => {
    try {
      const ids = await ytList(); if (!ids.length) return await searchEp(e.ep);
      const num = async i => { const n = epOf(await ytTitle(ids[i])); if (n && !ytMap[n]) { ytMap[n] = ids[i]; store.set('shiur-ytmap', ytMap); } return n; };
      // The ends of the playlist can be special videos with no "(Ep. N)" (0.8.5 fix): step inward to a numbered one.
      let ia = 0, ib = ids.length - 1, a = null, b = null;
      for (; ia <= ib && ia < 8 && !(a = await num(ia)); ia++);
      for (; ib >= ia && ids.length - 1 - ib < 8 && !(b = await num(ib)); ib--);
      if (!a) return null; if (!b) { b = a; ib = ia; }
      const up = b >= a; let i = ia + (up ? e.ep - a : a - e.ep);
      for (let k = 0; k < 8 && !ytMap[e.ep]; k++) {
        i = Math.max(0, Math.min(ids.length - 1, i));
        let n = await num(i);
        for (let j = 1; !n && j < 4; j++) { const t = Math.min(ids.length - 1, i + j); n = await num(t); if (n) i = t; }
        if (!n) break;
        if (n === e.ep) break;
        const next = i + (up ? e.ep - n : n - e.ep); if (next === i) break; i = next;
      }
      return ytMap[e.ep] || await searchEp(e.ep);
    } catch (err) { return null; } finally { delete finding[e.ep]; }
  })();
}
// Shows the 🎬 button when the shiur in the player has a video.
function checkVideo(e) {
  if (vid || !e || vidFor === e.id) return;
  vidFor = e.id; $('p-vid').hidden = true;
  findVideo(e).then(id => { if (id && S.loudVideo) S.loudVideo(e.id, id); if (vidFor === e.id && !vid) { $('p-vid').hidden = $('p-novid').hidden = !id; avMark(); } });
}
const vidTime = () => { try { return ytPlayer.getCurrentTime() * 1000; } catch (e) { return 0; } };
const vidPlaying = () => { try { return ytPlayer.getPlayerState() === 1; } catch (e) { return false; } };
let vidQuiet = 0, vidBack = 0;   // right after start / screen on, YouTube may jump back to 1x by itself: ignore that and put our speed back
const vidSpeed = () => { try { ytPlayer && ytPlayer.setPlaybackRate(speed); } catch (e) {} };
// YouTube can play at 1x while still reporting our speed, so a plain setPlaybackRate(speed) does nothing.
// Nudge: go to another speed for a moment, then back, which makes YouTube really apply it.
const vidNudge = () => { if (!ytPlayer || speed === 1) return; vidQuiet = Math.max(vidQuiet, Date.now() + 3000); try { ytPlayer.setPlaybackRate(1); } catch (e) {} setTimeout(vidSpeed, 250); };
// Speed changed with YouTube's own ⚙ button: remember it, so screen off/on and the audio keep it.
function vidRate(r) {
  if (!r || r === speed) return;
  if (Date.now() < vidQuiet || (r === 1 && Date.now() < vidBack + 30000)) { vidSpeed(); return; }
  speed = r; store.set('shiur-speed', speed); S.setSpeed(speed); render();
}
const vidDur = () => { try { return ytPlayer.getDuration() * 1000; } catch (e) { return 0; } };
function vidToggle() { try { if (vidPlaying()) ytPlayer.pauseVideo(); else { ytPlayer.playVideo(); vidSpeed(); } } catch (e) {} setTimeout(poll, 150); }
function vidSkip(sec) { try { ytPlayer.seekTo(Math.max(0, ytPlayer.getCurrentTime() + sec), true); } catch (e) {} setTimeout(poll, 150); }
// While the video plays, the audio waits ready (paused) at the same spot, so the screen-off switch is quick.
const vidPrep = () => { if (vid && S.prep) S.prep(vid.e.id, vid.e.url, plainTitle(vid.e), (vid.e.ep ? 'שיעור ' + vid.e.ep + ' · ' : '') + 'חק לרבי יואל', Math.round(vidTime())); };
async function startVideo() {
  const e = byId(shown && shown.id); if (!e) return false;
  const id = await findVideo(e); if (!id) return false;
  const YT = await loadYtApi().catch(() => null); if (!YT) { toast('מ׳קען נישט עפענען דעם וידעא'); return false; }
  try { st = JSON.parse(S.state()); } catch (err) {}
  if (st.id === e.id && st.playing) S.toggle();
  const from = (st.id === e.id ? st.pos : posOf(e)) || 0;
  vid = { e, id }; lastPlayed = e.id; store.set('shiur-mode', 'video'); store.set('shiur-last', e.id);
  document.body.classList.add('video-on'); $('p-video').hidden = false; $('p-video').innerHTML = '<div id="yt"></div>';   // YouTube's own look and buttons (Su prefers it)
  $('p-vid').hidden = false; $('p-novid').hidden = false; avMark();
  if (phone()) openPlayer(true);
  ytPlayer = new YT.Player('yt', { videoId: id, playerVars: { start: Math.floor(from / 1000), autoplay: 1, playsinline: 1, rel: 0, iv_load_policy: 3, origin: location.origin }, events: {
    onReady: ev => { vidQuiet = Date.now() + 4000; vidSpeed(); ev.target.playVideo(); },
    onPlaybackRateChange: ev => vidRate(ev.data),
    onStateChange: ev => { if (S.vidPlaying && ev.data >= 0 && ev.data <= 3) S.vidPlaying(ev.data === 1 || ev.data === 3); if (ev.data === 1 || ev.data === 3) vidQuiet = Math.max(vidQuiet, Date.now() + 3000); if (ev.data === 1) { vidSpeed(); setTimeout(vidSpeed, 1000); if (!vid.prepped) { vid.prepped = true; vidPrep(); } } poll(); if (ev.data === 0) { S.setDone(e.id, true); refreshMarks(); stopVideo(true); poll(); } },
    onError: ev => {
      const t = Math.floor(from / 1000); stopVideo(false);
      if (ev.data === 101 || ev.data === 150 || ev.data >= 152) { toast('דער וידעא עפנט זיך אין YouTube'); if (S.openUrl) S.openUrl('https://www.youtube.com/watch?v=' + id + '&t=' + t + 's'); }
      else toast('מ׳קען נישט שפילן דעם וידעא');
    } } });
  render(); return true;
}
function stopVideo(ended) {
  if (S.vidPlaying) S.vidPlaying(false);
  if (!vid) return;
  if (!ended) { const t = vidTime(); if (t > 0) { savePos(vid.e.id, t); marks.pos[vid.e.id] = t; } }
  try { ytPlayer.destroy(); } catch (e) {}
  ytPlayer = null; vid = null; vidResume = false; vidFor = null;
  document.body.classList.remove('video-on'); $('p-video').hidden = true; $('p-video').innerHTML = ''; avMark();
  render();
}
// Video / audio as two buttons, gold = the one you're on (Su 2026-12-20).
function avMark() { $('p-vid').classList.toggle('on', !!vid); $('p-novid').classList.toggle('on', !vid); }
$('p-vid').onclick = () => { if (!vid) startVideo(); };
// Audio only: the audio goes on from the same spot without stopping.
$('p-novid').onclick = () => { if (!vid) return;
  if (!vid) return; const e = vid.e, t = vidTime(), on = vidPlaying(); store.set('shiur-mode', 'audio');
  stopVideo(false);
  if (on) { S.seekTo(Math.round(t)); playEp(e, true); }
};
// The video's place is saved every few seconds, so the audio can go on from the same spot.
// Watchdog: when YouTube starts, buffers or comes back after the screen was off, it may drop to 1x by itself; put our speed back.
setInterval(() => {
  if (!vid || !ytPlayer || document.hidden) return;
  try { const r = ytPlayer.getPlaybackRate(); if (r && r !== speed && (Date.now() < vidQuiet || (r === 1 && Date.now() < vidBack + 30000))) ytPlayer.setPlaybackRate(speed); } catch (e) {}
  // Check the real pace: if the video moves at 1x while it should be faster, nudge it (up to 60 s after screen on).
  if (speed === 1 || Date.now() > vidBack + 60000 || !vidPlaying()) { vidMeter = null; return; }
  const now = Date.now(), t = vidTime();
  if (!vidMeter) { vidMeter = { now, t }; return; }
  const wall = now - vidMeter.now; if (wall < 2800) return;
  const pace = (t - vidMeter.t) / wall; vidMeter = { now, t };
  if (pace > 0.5 && pace < (1 + speed) / 2) vidNudge();
}, 700);
let vidMeter = null;
let prepTick = 0;
setInterval(() => { if (vid && vidPlaying()) { const t = vidTime(); savePos(vid.e.id, t); marks.pos[vid.e.id] = t; if (++prepTick % 5 === 0) vidPrep(); } }, 3000);
// Screen off (or leaving the app): the audio continues where the video was. Back on: the video continues where the audio got to.
document.addEventListener('visibilitychange', () => {
  if (!vid) return;
  if (document.hidden) {
    if (!vidPlaying()) return;
    const t = vidTime(); try { ytPlayer.pauseVideo(); } catch (e) {}
    savePos(vid.e.id, t); S.seekTo(Math.round(t)); playEp(vid.e, true); vidResume = true;
  } else if (vidResume) {
    vidResume = false; vidBack = Date.now();
    try { st = JSON.parse(S.state()); } catch (e) {}
    const t = st.id === vid.e.id ? st.pos : vidTime();
    if (st.playing) S.toggle();
    try { ytPlayer.seekTo(t / 1000, true); ytPlayer.playVideo(); } catch (e) {}
    vidQuiet = Date.now() + 15000; vidSpeed(); [400, 1000, 2000, 4000, 7000].forEach(ms => setTimeout(vidSpeed, ms)); [1500, 5000].forEach(ms => setTimeout(vidNudge, ms)); vidMeter = null;
  }
});

// ---- Keep in step with the player ----
function refreshMarks() { try { marks = JSON.parse(S.marks()); } catch (e) {} }
let lastSig = '', lastErr = '';
function poll() {
  try { st = JSON.parse(S.state()); } catch (e) {}
  if (st.error && st.error !== lastErr) toast(st.error);
  lastErr = st.error || '';
  const sig = st.id + st.playing + Object.keys(marks.done).length;
  if (st.id && st.dur) marks.dur[st.id] = st.dur;
  renderPlayer(); renderMini();
  if (st.id || lastPlayed) { refreshMarks(); checkCheer(); }
  // The list only needs a rebuild when something visible in it changed.
  if (sig !== lastSig || (st.playing && Date.now() % 10000 < 500)) { refreshMarks(); renderList(); lastSig = sig; }
}
setInterval(() => { if (!document.hidden) poll(); }, 500);
document.addEventListener('visibilitychange', () => { if (!document.hidden) { refreshMarks(); poll(); renderList(); checkFeed(false); } });

// ---- Start ----
setMode(playerMode); $('player').classList.toggle('slim', !!store.get('shiur-slim', false));
const setTop = () => document.documentElement.style.setProperty('--hdr', document.querySelector('.top').offsetHeight + 'px');
setTop(); addEventListener('resize', () => { setTop(); render(); });
$('ver').textContent = $('ver2').textContent = 'v' + VERSION.replace(/\.0$/, '');
refreshMarks(); render(); checkFeed(true);

// ---- Search with scroll wheels: parsha, day, year (Su 2026-12-20) ----
const yearOf = e => { try { const y = +new Intl.DateTimeFormat('en-u-ca-hebrew', { year: 'numeric' }).formatToParts(new Date(e.date)).find(x => x.type === 'year').value; return gematria(y % 1000); } catch (x) { return ''; } };
let wheelData = null;
function fillWheel(id, items) {
  const el = $(id); el.innerHTML = items.map(t => `<div>${esc(t)}</div>`).join('');
  let tm; el.onscroll = () => { clearTimeout(tm); tm = setTimeout(findPick, 120); };
}
function wheelVal(id) {
  const el = $(id), i = Math.round(el.scrollTop / 46), kids = el.children;
  [...kids].forEach((k, j) => k.classList.toggle('sel', j === i));
  return kids[i] ? kids[i].textContent : '';
}
// Day label of one shiur: "יום ב׳", "ליל שישי", or the special's own name
function dayLabel(e) {
  const h = hebrewTitle(e.title, e.full), r = h ? h.rest : '';
  if (/ליל\s*שישי/.test(r)) return 'ליל שישי';
  const m = r.match(/יום\s+([א-ז])/); if (m) return 'יום ' + m[1] + '׳';
  return '★ ' + (r || plainTitle(e)).split(' - ')[0].split(/\s+/)[0].slice(0, 12);
}
const dayRank = t => t === 'ליל שישי' ? 4.5 : t[0] === '★' ? 9 : 'אבגדהוז'.indexOf(t.split(' ')[1].charAt(0));
let wheelCur = {};
function setWheel(id, items, keep) {
  const old = wheelCur[id]; fillWheel(id, items); wheelCur[id + 'list'] = items.join('|');
  const i = Math.max(0, items.indexOf(keep !== undefined ? keep : old));
  $(id).scrollTop = i * 46; wheelCur[id] = items[i] || '';
}
// Everything that really exists for the chosen year / parsha (Su 2026-12-20)
const weekEps = (P, Y) => wheelData.ws.filter(w => w.name === P).flatMap(w => w.eps).filter(e => yearOf(e) === Y);
function parshasOf(Y) {
  // Newest week on top, by the real dates (so האזינו from Tishrei sits at the bottom of the year) (Su 2026-12-20)
  return [...new Set(wheelData.ws.filter(w => /[\u0590-\u05ff]/.test(w.name) && w.eps.some(e => yearOf(e) === Y)).map(w => w.name))];
}
const daysOf = (P, Y) => [...new Set(weekEps(P, Y).map(dayLabel))].sort((x, y) => dayRank(x) - dayRank(y));
function openFind() {
  const years = [...new Set(eps.map(yearOf).filter(Boolean))];
  wheelData = { ws: weeksOf(eps) }; wheelCur = {};
  const t = eps[0], Y = t ? yearOf(t) : years[0], P = wheelData.ws[0] ? wheelData.ws[0].name : '';
  $('search').hidden = false;
  setWheel('w-y', years, Y);
  setWheel('w-p', parshasOf(Y), P);
  setWheel('w-d', daysOf(wheelCur['w-p'], Y), t ? dayLabel(t) : undefined);
  setTimeout(findPick, 50);
}
function findPick() {
  if (!wheelData) return;
  const Y = wheelVal('w-y');
  if (Y !== wheelCur['w-y']) { wheelCur['w-y'] = Y; const l = parshasOf(Y); if (l.join('|') !== wheelCur['w-plist']) setWheel('w-p', l); }
  const P = wheelVal('w-p');
  if (P !== wheelCur['w-p'] || Y !== wheelCur.lastY) { wheelCur['w-p'] = P; wheelCur.lastY = Y; const l = daysOf(P, Y); if (l.join('|') !== wheelCur['w-dlist']) setWheel('w-d', l); }
  const D = wheelVal('w-d'); wheelCur['w-d'] = D;
  const hits = weekEps(P, Y).filter(e => dayLabel(e) === D);
  $('find-res').innerHTML = hits.length ? hits.map(libRow).join('') : '<div class="muted" style="text-align:center;margin-top:14px">קיין שיעור</div>';
}
$('find').onclick = $('find2').onclick = openFind;
$('find-res').onclick = ev => {
  const b = ev.target.closest('[data-act]'); if (!b) return;
  const e = byId(b.closest('.ep').dataset.id); if (!e) return;
  if (b.dataset.act === 'check') { setDone(e, !isDone(e)); findPick(); return; }
  if (b.dataset.act === 'lang') store.set('shiur-lang', b.dataset.l);
  playEp(pickLang(e)); setTimeout(poll, 150); $('search').hidden = true;
  // Show that shiur's week in the middle and on the weeks list (Su 2026-12-20)
  const w = weeksOf(eps).find(x => x.eps.some(y => y.id === e.id || (y.alt && y.alt.id === e.id)));
  if (w) { selWeek = wkKey(w); render(); $('list').scrollTop = 0; const r = document.querySelector('#wk-list .wk-row.on'); if (r) r.scrollIntoView({ block: 'center' }); }
};
