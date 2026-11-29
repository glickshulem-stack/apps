// YT Family Pay — tracks whose turn it is to pay back the YouTube Music family plan.
const VERSION = '0.1.0';
const KEY = 'ytfamilypay';
const METHODS = ['Zelle', 'Cash', 'Venmo', 'Cash App', 'PayPal', 'Other'];
const CARDS = { turn: 'Whose turn now', members: 'Members', history: 'Month history' };

let S = load();

function load() {
  try { const s = JSON.parse(localStorage.getItem(KEY)); if (s && s.members) return s; } catch (e) {}
  return null;
}
function save() { try { localStorage.setItem(KEY, JSON.stringify(S)); } catch (e) {} }

// ---------- months ----------
const pad = n => String(n).padStart(2, '0');
function monthKey(d = new Date()) { return d.getFullYear() + '-' + pad(d.getMonth() + 1); }
function addMonths(k, n) { const [y, m] = k.split('-').map(Number); const d = new Date(y, m - 1 + n, 1); return monthKey(d); }
function diffMonths(a, b) { const [y1, m1] = a.split('-').map(Number); const [y2, m2] = b.split('-').map(Number); return (y2 - y1) * 12 + (m2 - m1); }
function monthName(k) { const [y, m] = k.split('-').map(Number); return new Date(y, m - 1, 1).toLocaleDateString('en-US', { month: 'long', year: 'numeric' }); }
function today() { const d = new Date(); return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()); }
function niceDate(s) { if (!s) return ''; const [y, m, d] = s.split('-').map(Number); return new Date(y, m - 1, d).toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' }); }
const money = n => '$' + Number(n).toFixed(2);
const esc = s => String(s ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

// ---------- turns ----------
function member(id) { return S.members.find(m => m.id === id); }
function whoFor(k) {
  const rec = S.payments[k];
  if (rec && rec.memberId && member(rec.memberId)) return member(rec.memberId);
  const n = S.members.length;
  const i = ((S.startIndex + diffMonths(S.startMonth, k)) % n + n) % n;
  return S.members[i];
}
function statusFor(k) {
  const m = whoFor(k), rec = S.payments[k] || {};
  if (m.isMe) return 'self';
  if (rec.paid) return 'paid';
  if (diffMonths(monthKey(), k) > 0) return 'up';
  return 'owed';
}
const PILL = { paid: 'Paid', owed: 'Owes', self: 'You pay', up: 'Upcoming' };
function pill(st) { return `<span class="pill ${st}">${PILL[st]}</span>`; }
function firstMonth() {
  const keys = Object.keys(S.payments).filter(k => S.payments[k].memberId || S.payments[k].paid);
  return [S.startMonth, ...keys].sort()[0];
}
function chargeText() { return S.chargeDay ? `Charged on day ${S.chargeDay} each month` : 'Charge day not set yet (Settings)'; }

// ---------- render ----------
const $ = id => document.getElementById(id);
function render() {
  $('ver').textContent = 'v' + VERSION;
  if (!S) return renderSetup();
  const html = S.cards.filter(c => c.on).map(c => ({ turn: cardTurn, members: cardMembers, history: cardHistory })[c.id]()).join('');
  $('app').innerHTML = html || '<div class="card muted">All cards are turned off. Turn some on in Settings → Home layout.</div>';
}

function cardTurn() {
  const k = monthKey(), m = whoFor(k), st = statusFor(k), rec = S.payments[k] || {};
  let owed = 0;
  for (let x = firstMonth(); x < k; x = addMonths(x, 1)) if (statusFor(x) === 'owed') owed++;
  let action = '';
  if (st === 'owed') action = `<button class="main" onclick="openPay('${k}')">Mark ${esc(m.name)} as paid</button>`;
  if (st === 'paid') action = `<p class="muted">Paid ${esc(rec.method || '')} on ${niceDate(rec.date)} · <a href="#" onclick="unpay('${k}');return false">undo</a></p>`;
  if (st === 'self') action = `<p class="muted">Your month — nobody owes you this time.</p>`;
  const nxt = whoFor(addMonths(k, 1));
  return `<div class="card"><h2>${monthName(k)}</h2>
    <div class="big">${esc(m.name)}${m.isMe ? ' (you)' : ''}</div>
    <div style="display:flex;gap:8px;align-items:center">${pill(st)}<span class="muted">${money(S.price)}</span></div>
    ${action}
    <p class="muted" style="margin:12px 0 0">Next month: <b>${esc(nxt.name)}</b> · ${chargeText()}</p>
    ${owed ? `<p class="muted" style="color:var(--warn)">${owed} earlier month${owed > 1 ? 's' : ''} still unpaid — see Month history.</p>` : ''}</div>`;
}

function cardMembers() {
  const k = monthKey();
  const rows = S.members.map(m => {
    let nextK = k; for (let i = 0; i < 60 && whoFor(nextK).id !== m.id; i++) nextK = addMonths(nextK, 1);
    const owes = [];
    for (let x = firstMonth(); x <= k; x = addMonths(x, 1)) if (whoFor(x).id === m.id && statusFor(x) === 'owed') owes.push(x);
    const paidKeys = Object.keys(S.payments).filter(x => S.payments[x].paid && whoFor(x).id === m.id).sort();
    const last = paidKeys.length ? `Last paid ${monthName(paidKeys.at(-1))}` : (m.isMe ? 'Plan owner' : 'No payment recorded');
    return `<div class="row"><div class="grow"><b>${esc(m.name)}${m.isMe ? ' (you)' : ''}</b><div class="muted">${esc(last)} · next turn ${monthName(nextK)}</div>
      ${m.email ? `<div class="muted">${esc(m.email)}</div>` : ''}</div>
      ${owes.length ? `<span class="pill owed">Owes ${money(owes.length * S.price)}</span>` : `<span class="pill paid">All good</span>`}</div>`;
  }).join('');
  return `<div class="card"><h2>Members</h2>${rows}</div>`;
}

function cardHistory() {
  const now = monthKey(), start = firstMonth();
  const end = addMonths(now, S.members.length - 1);
  const rows = [];
  for (let k = end; k >= start; k = addMonths(k, -1)) {
    const m = whoFor(k), st = statusFor(k), rec = S.payments[k] || {};
    const sub = st === 'paid' ? `${esc(rec.method || '')} · ${niceDate(rec.date)}` : (k === now ? 'This month' : '');
    rows.push(`<div class="row" onclick="openMonth('${k}')" style="cursor:pointer"><div class="grow"><b>${monthName(k)}</b><div class="muted">${esc(m.name)}${sub ? ' · ' + sub : ''}</div></div>${pill(st)}</div>`);
  }
  return `<div class="card"><h2>Month history</h2>${rows.join('')}
    <button class="sec" style="margin-top:10px" onclick="addPast()">+ Add an earlier month</button></div>`;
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
    <button class="main" onclick="savePay('${k}')">Save as paid</button>`);
}
function pickMethod(el, x) { payMethod = x; document.querySelectorAll('#methods .chip').forEach(c => c.classList.toggle('on', c === el)); }
function savePay(k) {
  S.payments[k] = Object.assign(S.payments[k] || {}, { paid: true, method: payMethod, date: $('pdate').value || today(), amount: Number($('pamt').value) || S.price });
  save(); closeSheet(); render();
}
function unpay(k) { if (!S.payments[k]) return; delete S.payments[k].paid; delete S.payments[k].method; delete S.payments[k].date; delete S.payments[k].amount; save(); closeSheet(); render(); }

function openMonth(k) {
  const m = whoFor(k), st = statusFor(k);
  sheet(`<h3>${monthName(k)}</h3>
    <label>Whose turn was this month?</label>
    <select id="mwho">${S.members.map(x => `<option value="${x.id}" ${x.id === m.id ? 'selected' : ''}>${esc(x.name)}${x.isMe ? ' (you)' : ''}</option>`).join('')}</select>
    <button class="sec" onclick="setWho('${k}')">Save who</button>
    ${m.isMe ? '' : st === 'paid'
      ? `<button class="main" style="background:var(--chip);color:var(--text)" onclick="unpay('${k}')">Mark as NOT paid</button>`
      : `<button class="main" onclick="openPay('${k}')">Mark as paid</button>`}`);
}
function setWho(k) { S.payments[k] = Object.assign(S.payments[k] || {}, { memberId: $('mwho').value }); save(); closeSheet(); render(); }
function addPast() {
  const k = addMonths(firstMonth(), -1);
  S.payments[k] = Object.assign(S.payments[k] || {}, { memberId: whoFor(k).id });
  save(); render(); openMonth(k);
}

// ---------- setup ----------
function friendBox(f, i) {
  return `<div class="friend"><label>Friend ${i + 1} name</label><input id="fn${i}" value="${esc(f.name)}" placeholder="Name">
    <label>Email (the one on the family plan)</label><input id="fe${i}" type="email" value="${esc(f.email)}" placeholder="name@gmail.com">
    <label>Phone (for reminders later)</label><input id="fp${i}" type="tel" value="${esc(f.phone)}" placeholder="Optional"></div>`;
}
function renderSetup() {
  const blank = { name: '', email: '', phone: '' };
  $('app').innerHTML = `<div class="card"><h2>Welcome</h2><p>Set up your YouTube Music family plan. You can change all of this later in Settings.</p>
    <div class="two"><div><label>Monthly price</label><input id="sprice" type="number" step="0.01" value="18.99"></div>
    <div><label>Charge day (1–31, optional)</label><input id="sday" type="number" min="1" max="31" placeholder="Don't know"></div></div>
    <label>Your name</label><input id="sme" value="Shulem"><label>Your email</label><input id="smail" type="email" placeholder="Optional"></div>
    <div class="card"><h2>Your 4 friends</h2>${[0, 1, 2, 3].map(i => friendBox(blank, i)).join('')}</div>
    <div class="card"><h2>Where are we now?</h2><p class="muted">Pick whose turn it is for ${monthName(monthKey())}. You can fill in past months after.</p>
    <select id="sturn"><option value="0">Me (Shulem)</option>${[1, 2, 3, 4].map(i => `<option value="${i}">Friend ${i}</option>`).join('')}</select>
    <button class="main" onclick="finishSetup()">Start</button></div>`;
}
function finishSetup() {
  const me = { id: 'me', name: $('sme').value.trim() || 'Me', email: $('smail').value.trim(), phone: '', isMe: true };
  const friends = [0, 1, 2, 3].map(i => ({ id: 'f' + Date.now().toString(36) + i, name: $('fn' + i).value.trim() || 'Friend ' + (i + 1), email: $('fe' + i).value.trim(), phone: $('fp' + i).value.trim() }));
  const day = parseInt($('sday').value);
  S = { price: Number($('sprice').value) || 18.99, chargeDay: day >= 1 && day <= 31 ? day : null, members: [me, ...friends],
    startMonth: monthKey(), startIndex: Number($('sturn').value), payments: {},
    cards: Object.keys(CARDS).map(id => ({ id, on: true })) };
  save(); render();
}

// ---------- settings ----------
function openSettings() {
  if (!S) return;
  const layout = S.cards.map((c, i) => `<div class="layoutrow"><button class="switch ${c.on ? 'on' : ''}" onclick="toggleCard(${i})"></button>
    <span style="flex:1">${CARDS[c.id]}</span><button class="iconbtn" onclick="moveCard(${i},-1)">↑</button><button class="iconbtn" onclick="moveCard(${i},1)">↓</button></div>`).join('');
  const people = S.members.map((m, i) => `<div class="friend"><label>${m.isMe ? 'You' : 'Member'} name</label><input id="mn${i}" value="${esc(m.name)}">
    <label>Email</label><input id="me${i}" type="email" value="${esc(m.email)}"><label>Phone</label><input id="mp${i}" type="tel" value="${esc(m.phone)}"></div>`).join('');
  sheet(`<h3>Settings</h3>
    <label>Home layout (switch cards on/off, move up/down)</label>${layout}
    <div class="two" style="margin-top:14px"><div><label>Monthly price</label><input id="xprice" type="number" step="0.01" value="${S.price}"></div>
    <div><label>Charge day</label><input id="xday" type="number" min="1" max="31" value="${S.chargeDay ?? ''}" placeholder="Not set"></div></div>
    <label>Whose turn is ${monthName(monthKey())}?</label>
    <select id="xturn">${S.members.map(m => `<option value="${m.id}" ${whoFor(monthKey()).id === m.id ? 'selected' : ''}>${esc(m.name)}</option>`).join('')}</select>
    <label>Members (order = payment order)</label>${people}
    <button class="main" onclick="saveSettings()">Save</button>
    <button class="sec" style="margin-top:16px;width:100%" onclick="resetAll()">Start over (erase everything)</button>`);
}
function toggleCard(i) { S.cards[i].on = !S.cards[i].on; save(); render(); openSettings(); }
function moveCard(i, d) { const j = i + d; if (j < 0 || j >= S.cards.length) return; [S.cards[i], S.cards[j]] = [S.cards[j], S.cards[i]]; save(); render(); openSettings(); }
function saveSettings() {
  S.members.forEach((m, i) => { m.name = $('mn' + i).value.trim() || m.name; m.email = $('me' + i).value.trim(); m.phone = $('mp' + i).value.trim(); });
  S.price = Number($('xprice').value) || S.price;
  const d = parseInt($('xday').value); S.chargeDay = d >= 1 && d <= 31 ? d : null;
  const turnId = $('xturn').value;
  if (whoFor(monthKey()).id !== turnId) {
    // Re-anchor the rotation: this month = chosen person, past months keep who they were.
    for (let k = firstMonth(); k < monthKey(); k = addMonths(k, 1)) S.payments[k] = Object.assign(S.payments[k] || {}, { memberId: whoFor(k).id });
    S.startMonth = monthKey(); S.startIndex = S.members.findIndex(m => m.id === turnId);
    if (S.payments[S.startMonth]) delete S.payments[S.startMonth].memberId;
  }
  save(); closeSheet(); render();
}
function resetAll() { if (!confirm('Erase all members and payments?')) return; S = null; try { localStorage.removeItem(KEY); } catch (e) {} closeSheet(); render(); }

$('gear').onclick = openSettings;
render();
