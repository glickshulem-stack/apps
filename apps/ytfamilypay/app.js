// YT Family Pay — tracks whose turn it is to pay back the YouTube Music family plan.
const VERSION = '0.2.2';
const KEY = 'ytfamilypay';
const METHODS = ['Zelle', 'Cash', 'Venmo', 'Cash App', 'PayPal', 'Other'];
const CARDS = { turn: 'This month', upnext: 'Up next', recent: 'Recent payments' };
const COLORS = ['#ff0033', '#7c4dff', '#00b8d4', '#ff6d00', '#00c853', '#f50057', '#2979ff', '#ffab00'];

let S = load();
let tab = 'home';

function load() {
  try {
    const s = JSON.parse(localStorage.getItem(KEY));
    if (s && s.members) {
      // 0.1 → 0.2: new home sections
      if (!s.cards || s.cards.some(c => !CARDS[c.id])) s.cards = Object.keys(CARDS).map(id => ({ id, on: true }));
      return s;
    }
  } catch (e) {}
  return null;
}
function save() { try { localStorage.setItem(KEY, JSON.stringify(S)); } catch (e) {} }

// ---------- dates ----------
const pad = n => String(n).padStart(2, '0');
function monthKey(d = new Date()) { return d.getFullYear() + '-' + pad(d.getMonth() + 1); }
function addMonths(k, n) { const [y, m] = k.split('-').map(Number); return monthKey(new Date(y, m - 1 + n, 1)); }
function diffMonths(a, b) { const [y1, m1] = a.split('-').map(Number); const [y2, m2] = b.split('-').map(Number); return (y2 - y1) * 12 + (m2 - m1); }
function monthName(k, short) { const [y, m] = k.split('-').map(Number); return new Date(y, m - 1, 1).toLocaleDateString('en-US', short ? { month: 'short', year: 'numeric' } : { month: 'long', year: 'numeric' }); }
function today() { const d = new Date(); return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()); }
function niceDate(s) { if (!s) return ''; const [y, m, d] = s.split('-').map(Number); return new Date(y, m - 1, d).toLocaleDateString('en-US', { month: 'short', day: 'numeric' }); }
const money = n => '$' + Number(n).toFixed(2);
const esc = s => String(s ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

// Billing: the app stores the day of the month YouTube charges the card.
function nextCharge() {
  if (!S.chargeDay) return null;
  const now = new Date(); now.setHours(0, 0, 0, 0);
  for (let i = 0; i < 3; i++) {
    const y = now.getFullYear(), m = now.getMonth() + i;
    const last = new Date(y, m + 1, 0).getDate();
    const d = new Date(y, m, Math.min(S.chargeDay, last));
    if (d >= now) return { date: d, days: Math.round((d - now) / 864e5) };
  }
}

// ---------- turns ----------
function member(id) { return S.members.find(m => m.id === id) || (S.gone || []).find(m => m.id === id); }
function color(m) { const i = S.members.indexOf(m); return i < 0 ? '#555' : COLORS[i % COLORS.length]; }
function avatar(m) { return `<div class="av" style="--c:${color(m)}">${esc((m.name || '?').trim()[0] || '?').toUpperCase()}</div>`; }
function whoFor(k) {
  const rec = S.payments[k];
  if (rec && rec.memberId && member(rec.memberId)) return member(rec.memberId);
  const n = S.members.length;
  return S.members[((S.startIndex + diffMonths(S.startMonth, k)) % n + n) % n];
}
function statusFor(k) {
  const m = whoFor(k), rec = S.payments[k] || {};
  if (m.isMe) return 'self';
  if (rec.paid) return 'paid';
  if (diffMonths(monthKey(), k) > 0) return 'up';
  return 'owed';
}
const PILL = { paid: 'Paid', owed: 'Owes', self: 'Your month', up: 'Upcoming' };
const pill = st => `<span class="dot ${st}">${PILL[st]}</span>`;
function firstMonth() {
  const keys = Object.keys(S.payments).filter(k => S.payments[k].memberId || S.payments[k].paid);
  return [S.startMonth, ...keys].sort()[0];
}
function owedMonths(m) {
  const out = [];
  for (let x = firstMonth(); x <= monthKey(); x = addMonths(x, 1)) if (statusFor(x) === 'owed' && (!m || whoFor(x).id === m.id)) out.push(x);
  return out;
}

// ---------- render ----------
const $ = id => document.getElementById(id);
function render() {
  $('ver').textContent = 'v' + VERSION;
  if (!S) { $('nav').style.display = 'none'; return renderSetup(); }
  $('nav').style.display = '';
  $('nav').innerHTML = [['home', '⌂', 'Home'], ['members', '👥', 'Members'], ['history', '☰', 'History']]
    .map(([id, i, t]) => `<button class="${tab === id ? 'on' : ''}" onclick="go('${id}')"><span class="i">${i}</span>${t}</button>`).join('');
  const html = tab === 'home' ? viewHome() : tab === 'members' ? viewMembers() : viewHistory();
  $('app').innerHTML = `<div class="view">${html}</div>`;
}
function go(t) { tab = t; render(); window.scrollTo(0, 0); }

function viewHome() {
  const parts = S.cards.filter(c => c.on).map(c => ({ turn: heroCard, upnext: upNext, recent: recentList })[c.id]());
  const late = owedMonths().filter(k => k !== monthKey());
  const alert = late.length ? `<div class="alert" onclick="go('history')">⚠ ${late.length} earlier month${late.length > 1 ? 's' : ''} still unpaid (${money(late.length * S.price)}) — tap to see</div>` : '';
  return alert + (parts.join('') || '<p class="muted">All home sections are off. Turn them on in ⚙ Settings.</p>');
}

function heroCard() {
  const k = monthKey(), m = whoFor(k), st = statusFor(k), rec = S.payments[k] || {};
  let action;
  if (st === 'owed') action = `<button class="playbtn" onclick="openPay('${k}')">✓&nbsp; Mark as paid</button>`;
  else if (st === 'paid') action = `<div class="done"><span class="tick">✓</span>Paid by ${esc(rec.method)} · ${niceDate(rec.date)}<a href="#" onclick="unpay('${k}');return false">Undo</a></div>`;
  else action = `<div class="done"><span class="tick" style="background:#fff">♪</span>Your month — nobody owes you</div>`;
  const nc = nextCharge();
  const charge = nc
    ? `<div class="charge"><div class="cal"><small>${nc.date.toLocaleDateString('en-US', { month: 'short' })}</small><b>${nc.date.getDate()}</b></div>
        <div class="t"><b>Next charge ${nc.days === 0 ? 'today' : nc.days === 1 ? 'tomorrow' : 'in ' + nc.days + ' days'}</b>${money(S.price)} on your card</div></div>`
    : `<div class="charge"><div class="cal"><small>?</small><b>–</b></div><div class="t"><b>Billing date not set</b>Set it to see when YouTube charges you</div>
        <button class="chipbtn" onclick="openBilling()">Set</button></div>`;
  return `<div class="hero" style="--hue:${color(m)}"><div class="lbl">${monthName(k)} · Whose turn</div>
    <div class="top">${avatar(m)}<div><div class="name">${esc(m.name)}${m.isMe ? ' (you)' : ''}</div><div class="amt">${money(S.price)} ${m.isMe ? 'paid by you' : st === 'paid' ? 'paid to you' : 'owed to you'}</div></div></div>
    ${action}${charge}</div>`;
}

function upNext() {
  const tiles = [1, 2, 3, 4].map(i => { const k = addMonths(monthKey(), i), m = whoFor(k); return `<div class="tile">${avatar(m)}<div class="t1">${esc(m.name)}</div><div class="t2">${monthName(k, true)}</div></div>`; }).join('');
  return `<h2 class="sec">Up next</h2><div class="shelf">${tiles}</div>`;
}

function recentList() {
  const keys = Object.keys(S.payments).filter(k => S.payments[k].paid).sort().reverse().slice(0, 4);
  const rows = keys.map(k => { const m = whoFor(k), r = S.payments[k]; return `<div class="item" onclick="openMonth('${k}')">${avatar(m)}<div class="grow"><div class="t1">${esc(m.name)}</div><div class="t2">${monthName(k)} · ${esc(r.method)} · ${niceDate(r.date)}</div></div>${pill('paid')}</div>`; }).join('');
  return `<h2 class="sec">Recent payments</h2>${rows ? `<div class="list">${rows}</div>` : '<p class="muted">No payments marked yet.</p>'}`;
}

function viewMembers() {
  const k = monthKey();
  const rows = S.members.map(m => {
    let nextK = k; for (let i = 0; i < 60 && whoFor(nextK).id !== m.id; i++) nextK = addMonths(nextK, 1);
    const owes = owedMonths(m);
    const when = nextK === k ? 'This month' : 'Next turn ' + monthName(nextK, true);
    const right = m.isMe ? pill('self') : owes.length ? `<span class="dot owed">Owes ${money(owes.length * S.price)}</span>` : `<span class="dot paid">All good</span>`;
    return `<div class="item">${avatar(m)}<div class="grow"><div class="t1">${esc(m.name)}${m.isMe ? ' (you)' : ''}</div><div class="t2">${when}${m.email ? ' · ' + esc(m.email) : ''}</div></div>${right}</div>`;
  }).join('');
  return `<h2 class="sec" style="margin-top:4px">Family members</h2><p class="muted" style="margin-top:-6px">${S.members.length} people · ${money(S.price)}/month · each pays every ${S.members.length} months</p><div class="list">${rows}</div>`;
}

function viewHistory() {
  const now = monthKey(), rows = [];
  for (let k = addMonths(now, S.members.length - 1); k >= firstMonth(); k = addMonths(k, -1)) {
    const m = whoFor(k), st = statusFor(k), rec = S.payments[k] || {};
    const sub = st === 'paid' ? `${esc(rec.method)} · ${niceDate(rec.date)}` : k === now ? 'This month' : monthName(k);
    rows.push(`<div class="item" onclick="openMonth('${k}')">${avatar(m)}<div class="grow"><div class="t1">${monthName(k)}</div><div class="t2">${esc(m.name)}${st === 'paid' || k === now ? ' · ' + sub : ''}</div></div>${pill(st)}</div>`);
  }
  return `<h2 class="sec" style="margin-top:4px">Month history</h2><div class="list">${rows.join('')}</div>
    <button class="ghost" onclick="addPast()">+ Add an earlier month</button>`;
}

// ---------- sheets ----------
function sheet(html) { $('sheet').innerHTML = `<div class="sheet" onclick="if(event.target===this)closeSheet()"><div>${html}</div></div>`; }
function closeSheet() { $('sheet').innerHTML = ''; }

let payMethod = 'Zelle';
function openPay(k) {
  const m = whoFor(k), rec = S.payments[k] || {};
  payMethod = rec.method || 'Zelle';
  sheet(`<h3>${esc(m.name)} paid for ${monthName(k)}</h3>
    <label>How did they pay?</label>
    <div class="chips" id="methods">${METHODS.map(x => `<button class="chip ${x === payMethod ? 'on' : ''}" onclick="pickMethod(this,'${x}')">${x}</button>`).join('')}</div>
    <label>Date paid</label><input type="date" id="pdate" value="${rec.date || today()}">
    <label>Amount</label><input type="number" step="0.01" id="pamt" value="${rec.amount ?? S.price}">
    <button class="playbtn red" onclick="savePay('${k}')">Save as paid</button>`);
}
function pickMethod(el, x) { payMethod = x; document.querySelectorAll('#methods .chip').forEach(c => c.classList.toggle('on', c === el)); }
function savePay(k) {
  S.payments[k] = Object.assign(S.payments[k] || {}, { paid: true, method: payMethod, date: $('pdate').value || today(), amount: Number($('pamt').value) || S.price });
  save(); closeSheet(); render();
}
function unpay(k) { const r = S.payments[k]; if (!r) return; ['paid', 'method', 'date', 'amount'].forEach(f => delete r[f]); save(); closeSheet(); render(); }

function openMonth(k) {
  const m = whoFor(k), st = statusFor(k);
  sheet(`<h3>${monthName(k)}</h3>
    <label>Whose turn was this month?</label>
    <select id="mwho" onchange="setWho('${k}')">${S.members.map(x => `<option value="${x.id}" ${x.id === m.id ? 'selected' : ''}>${esc(x.name)}${x.isMe ? ' (you)' : ''}</option>`).join('')}</select>
    ${m.isMe ? '<p class="muted">Your own month — nothing to collect.</p>' : st === 'paid'
      ? `<button class="playbtn" onclick="unpay('${k}')">Mark as NOT paid</button>`
      : `<button class="playbtn red" onclick="openPay('${k}')">✓&nbsp; Mark as paid</button>`}`);
}
function setWho(k) { S.payments[k] = Object.assign(S.payments[k] || {}, { memberId: $('mwho').value }); save(); render(); openMonth(k); }
function addPast() {
  const k = addMonths(firstMonth(), -1);
  S.payments[k] = Object.assign(S.payments[k] || {}, { memberId: whoFor(k).id });
  save(); render(); openMonth(k);
}

function billingInput(id) {
  const v = S && S.chargeDay ? (() => { const d = new Date(); d.setDate(1); return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(Math.min(S.chargeDay, 28)); })() : '';
  return `<label>When did YouTube last charge your card? (check your card statement)</label><input type="date" id="${id}" value="${v}">`;
}
function readBilling(id) { const v = $(id).value; return v ? Number(v.split('-')[2]) : null; }
function openBilling() {
  sheet(`<h3>Billing date</h3>${billingInput('bdate')}
    <p class="muted" style="margin-top:-4px">YouTube charges the same day every month, so one past charge is enough.</p>
    <button class="playbtn red" onclick="S.chargeDay=readBilling('bdate');save();closeSheet();render()">Save</button>`);
}

// In-app yes/no box (instead of the browser's confirm, which some phones block).
let askYes = null;
function ask(title, text, yes, fn) {
  askYes = fn;
  sheet(`<h3>${title}</h3><p class="muted">${text}</p><button class="playbtn red" onclick="const f=askYes;closeSheet();f()">${yes}</button>
    <button class="ghost" style="width:100%" onclick="closeSheet();if(S)openSettings()">Cancel</button>`);
}
// Show any error on screen so it can be reported.
window.onerror = (msg, src, line) => { const d = document.createElement('div'); d.style.cssText = 'position:fixed;left:12px;right:12px;top:70px;z-index:99;background:#b00020;color:#fff;padding:12px;border-radius:12px;font-size:13px';
  d.textContent = 'Error: ' + msg + ' (line ' + line + ') — tap to close'; d.onclick = () => d.remove(); document.body.appendChild(d); };

// ---------- setup ----------
function friendBox(i) {
  return `<div class="box"><label>Friend ${i + 1} name</label><input class="fn" placeholder="Name">
    <label>Email (the one on the family plan)</label><input class="fe" type="email" placeholder="name@gmail.com">
    <label>Phone (for reminders later)</label><input class="fp" type="tel" placeholder="Optional"></div>`;
}
function renderSetup() {
  $('app').innerHTML = `<div class="view"><div class="hero"><div class="lbl">Welcome</div><div class="name" style="margin-top:10px">Set up your family plan</div>
    <div class="amt">You can change all of this later in Settings.</div></div>
    <label>Monthly price</label><input id="sprice" type="number" step="0.01" value="18.99">
    ${billingInput('sbill')}<p class="muted" style="margin-top:-6px">Don't know? Leave it empty and set it later.</p>
    <label>Your name</label><input id="sme" value="Shulem"><label>Your email</label><input id="smail" type="email" placeholder="Optional">
    <h2 class="sec" id="fcount"></h2><div id="friends">${[0, 1, 2, 3, 4].map(friendBox).join('')}</div>
    <div style="display:flex;gap:10px"><button class="ghost" onclick="setupFriends(1)">+ Add friend</button><button class="ghost" onclick="setupFriends(-1)">− Remove last</button></div>
    <h2 class="sec">Whose turn is ${monthName(monthKey())}?</h2><select id="sturn"></select>
    <p class="muted" style="margin-top:-4px" id="cycle"></p>
    <button class="playbtn red" onclick="finishSetup()">Start</button></div>`;
  setupFriends(0);
}
function setupFriends(d) {
  const box = $('friends'), n = box.children.length;
  if (d > 0) box.insertAdjacentHTML('beforeend', friendBox(n));
  if (d < 0 && n > 1) box.lastElementChild.remove();
  const c = box.children.length, keep = $('sturn').value;
  $('fcount').textContent = `Your ${c} friend${c > 1 ? 's' : ''}`;
  $('sturn').innerHTML = '<option value="0">Me</option>' + Array.from({ length: c }, (_, i) => `<option value="${i + 1}">Friend ${i + 1}</option>`).join('');
  if (keep && Number(keep) <= c) $('sturn').value = keep;
  $('cycle').textContent = `${c + 1} people in total, so everyone pays once every ${c + 1} months.`;
}
function finishSetup() {
  const me = { id: 'me', name: $('sme').value.trim() || 'Me', email: $('smail').value.trim(), phone: '', isMe: true };
  const friends = [...document.querySelectorAll('#friends .box')].map((b, i) => ({ id: 'f' + Date.now().toString(36) + i,
    name: b.querySelector('.fn').value.trim() || 'Friend ' + (i + 1), email: b.querySelector('.fe').value.trim(), phone: b.querySelector('.fp').value.trim() }));
  S = { price: Number($('sprice').value) || 18.99, chargeDay: readBilling('sbill'), members: [me, ...friends],
    startMonth: monthKey(), startIndex: Number($('sturn').value), payments: {}, cards: Object.keys(CARDS).map(id => ({ id, on: true })) };
  save(); render();
}

// ---------- settings ----------
function openSettings() {
  if (!S) return;
  const layout = S.cards.map((c, i) => `<div class="layoutrow"><button class="switch ${c.on ? 'on' : ''}" onclick="toggleCard(${i})"></button>
    <span style="flex:1">${CARDS[c.id]}</span><button class="iconbtn" onclick="moveCard(${i},-1)">↑</button><button class="iconbtn" onclick="moveCard(${i},1)">↓</button></div>`).join('');
  const people = S.members.map((m, i) => `<div class="box"><div style="display:flex;align-items:center"><label style="flex:1">${m.isMe ? 'You' : 'Member ' + i}</label>
    ${m.isMe ? '' : `<button class="iconbtn" style="font-size:15px;color:var(--muted)" onclick="removeMember(${i})">✕ Remove</button>`}</div>
    <input id="mn${i}" value="${esc(m.name)}" placeholder="Name">
    <label>Email</label><input id="me${i}" type="email" value="${esc(m.email)}"><label>Phone</label><input id="mp${i}" type="tel" value="${esc(m.phone)}"></div>`).join('');
  sheet(`<h3>Settings</h3>
    <div class="box"><label>Home screen sections (on/off, move up/down)</label>${layout}</div>
    <label>Monthly price</label><input id="xprice" type="number" step="0.01" value="${S.price}">
    ${billingInput('xbill')}
    <label>Whose turn is ${monthName(monthKey())}?</label>
    <select id="xturn">${(S.members.includes(whoFor(monthKey())) ? S.members : [whoFor(monthKey()), ...S.members]).map(m => `<option value="${m.id}" ${whoFor(monthKey()).id === m.id ? 'selected' : ''}>${esc(m.name)}</option>`).join('')}</select>
    <label>Members (${S.members.length} people · each pays every ${S.members.length} months · order = payment order)</label>${people}
    <button class="ghost" style="width:100%;margin-bottom:14px" onclick="addMember()">+ Add member</button>
    <button class="playbtn red" onclick="saveSettings()">Save</button>
    <button class="ghost" style="width:100%;margin-top:16px" onclick="resetAll()">Start over (erase everything)</button>`);
}
function toggleCard(i) { S.cards[i].on = !S.cards[i].on; save(); render(); openSettings(); }
function moveCard(i, d) { const j = i + d; if (j < 0 || j >= S.cards.length) return; [S.cards[i], S.cards[j]] = [S.cards[j], S.cards[i]]; save(); render(); openSettings(); }
// Past months keep who they were; this month = turnId; the rotation continues from there.
function rebase(turnId) {
  for (let k = firstMonth(); k < monthKey(); k = addMonths(k, 1)) S.payments[k] = Object.assign(S.payments[k] || {}, { memberId: whoFor(k).id });
  S.startMonth = monthKey(); S.startIndex = Math.max(0, S.members.findIndex(m => m.id === turnId));
  if (S.payments[S.startMonth]) delete S.payments[S.startMonth].memberId;
}
function readFields() {
  S.members.forEach((m, i) => { if (!$('mn' + i)) return; m.name = $('mn' + i).value.trim() || m.name; m.email = $('me' + i).value.trim(); m.phone = $('mp' + i).value.trim(); });
  S.price = Number($('xprice').value) || S.price;
  S.chargeDay = readBilling('xbill');
}
function addMember() {
  readFields(); const cur = whoFor(monthKey()).id; rebase(cur);
  S.members.push({ id: 'f' + Date.now().toString(36), name: 'Friend ' + S.members.length, email: '', phone: '' });
  rebase(cur); save(); render(); openSettings();
}
function removeMember(i) {
  const m = S.members[i];
  readFields(); save();
  ask(`Remove ${esc(m.name)}?`, 'Past months they paid stay in the history.', 'Remove', () => doRemove(i));
}
function doRemove(i) {
  const m = S.members[i]; let cur = whoFor(monthKey()).id; rebase(cur);
  S.gone = (S.gone || []).concat(S.members.splice(i, 1));
  if (cur === m.id) {
    // Their month stays theirs; the rotation picks up next month with the person after them.
    const nxt = S.members[i % S.members.length].id, now = monthKey();
    S.payments[now] = Object.assign(S.payments[now] || {}, { memberId: m.id });
    S.startMonth = addMonths(now, 1); S.startIndex = S.members.findIndex(x => x.id === nxt);
  } else rebase(cur);
  save(); render(); openSettings();
}
function saveSettings() {
  readFields();
  const turnId = $('xturn').value;
  if (whoFor(monthKey()).id !== turnId) rebase(turnId);
  save(); closeSheet(); render();
}
function resetAll() { ask('Start over?', 'This erases all members and payments.', 'Erase everything', doReset); }
function doReset() { S = null; try { localStorage.removeItem(KEY); } catch (e) {} closeSheet(); render(); }

$('gear').onclick = openSettings;
render();
