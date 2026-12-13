/* Campus Canteen - front-end logic (vanilla JavaScript). Talks to the Java REST API under /api/ */
const API = (window.API_BASE || '').replace(/\/$/, '');
const $ = s => document.querySelector(s);
const $$ = s => [...document.querySelectorAll(s)];
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const money = n => '₹' + Number(n).toLocaleString('en-IN', { maximumFractionDigits: 2 });
const sleep = ms => new Promise(r => setTimeout(r, ms));
const STEPS = ['PLACED', 'PREPARING', 'READY', 'COMPLETED'];
const LABEL = { PLACED: 'Placed', PREPARING: 'Preparing', READY: 'Ready', COMPLETED: 'Completed', CANCELLED: 'Cancelled' };
const PAY = { GPAY: ['Google Pay', 'GP'], PHONEPE: ['PhonePe', 'PP'], PAYTM: ['Paytm', 'PT'], BHIM: ['BHIM UPI', 'BH'], UPI: ['Other UPI ID', '@'], CASH: ['Cash at counter', '₹'] };
const UPI_TYPES = ['GPAY', 'PHONEPE', 'PAYTM', 'BHIM', 'UPI'];
const NAVS = { STUDENT: [['menu', 'Menu'], ['orders', 'My orders']], STAFF: [['queue', 'Order queue'], ['manage', 'Manage menu'], ['report', 'Reports']] };
const NEXT = { PLACED: ['PREPARING', 'Start preparing'], PREPARING: ['READY', 'Mark ready'], READY: ['COMPLETED', 'Hand over'] };

const S = {
  token: localStorage.getItem('tk'), user: JSON.parse(localStorage.getItem('us') || 'null'),
  menu: [], cart: {}, cat: 'All', q: '', view: 'menu', mode: 'login', orders: [], ordersJson: '', queue: null, queueJson: ''
};

/* ---------- helpers ---------- */
async function api(path, method = 'GET', body) {
  let r;
  try {
    r = await fetch(API + '/api/' + path, {
      method, headers: { 'Content-Type': 'application/json', ...(S.token ? { Authorization: S.token } : {}) },
      body: body ? JSON.stringify(body) : undefined
    });
  } catch (e) { throw new Error('Cannot reach the server. Please check that it is running.'); }
  const d = await r.json().catch(() => ({}));
  if (!r.ok) {
    if (r.status === 401 && S.token) { clearSession(); boot(); }
    throw new Error(d.error || 'Something went wrong');
  }
  return d;
}
const run = fn => async (...a) => { try { await fn(...a); } catch (e) { toast(e.message, true); } };
function toast(msg, err) {
  const t = $('#toast'); t.textContent = msg; t.className = 'show' + (err ? ' err' : '');
  clearTimeout(toast.t); toast.t = setTimeout(() => t.className = '', 3000);
}
function fmtTime(iso) { return new Date(iso).toLocaleString([], { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }); }
function qr(el, text, size) {
  el.innerHTML = '';
  if (window.QRCode) new QRCode(el, { text, width: size, height: size });
  else el.textContent = text;
}
function openModal(html) { $('#modalBox').innerHTML = html; $('#modal').hidden = false; }
function closeModal() { $('#modal').hidden = true; }
$('#modal').onclick = e => { if (e.target.id === 'modal') closeModal(); };
const payBadge = o => `<span class="badge b-${o.payment_status}">${esc(o.payment_status)}</span>`;

/* ---------- theme ---------- */
function applyTheme(t) {
  document.documentElement.dataset.theme = t; localStorage.setItem('theme', t);
  $('#themeBtn').textContent = t === 'dark' ? 'Light mode' : 'Dark mode';
}
$('#themeBtn').onclick = () => applyTheme(document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark');
applyTheme(localStorage.getItem('theme') || 'light');

/* ---------- auth ---------- */
function setMode(m) {
  S.mode = m; const reg = m === 'register';
  $('#nameWrap').hidden = !reg;
  $('#authTitle').textContent = reg ? 'Create account' : 'Sign in';
  $('#authSub').textContent = reg ? 'Register as a student to start ordering.' : 'Welcome back. Enter your details to continue.';
  $('#authBtn').textContent = reg ? 'Create account' : 'Sign in';
  $('#switchText').textContent = reg ? 'Already registered?' : 'New student?';
  $('#switchLink').textContent = reg ? 'Sign in' : 'Create an account';
}
$('#switchLink').onclick = e => { e.preventDefault(); setMode(S.mode === 'login' ? 'register' : 'login'); };
$('#authForm').onsubmit = run(async e => {
  e.preventDefault();
  const body = { email: $('#aEmail').value, password: $('#aPass').value };
  if (S.mode === 'register') body.name = $('#aName').value;
  const d = await api(S.mode, 'POST', body);
  S.token = d.token; S.user = { name: d.name, role: d.role };
  localStorage.setItem('tk', S.token); localStorage.setItem('us', JSON.stringify(S.user));
  S.view = NAVS[d.role][0][0]; $('#authForm').reset();
  boot();
});
function clearSession() { S.token = null; S.user = null; S.cart = {}; localStorage.removeItem('tk'); localStorage.removeItem('us'); }
$('#logout').onclick = async () => { try { await api('logout', 'POST', {}); } catch (e) {} clearSession(); boot(); };

/* ---------- navigation ---------- */
function boot() {
  const logged = !!S.user;
  $('#auth').hidden = logged; $('#app').hidden = !logged;
  if (!logged) return;
  const nav = NAVS[S.user.role] || NAVS.STUDENT;
  if (!nav.some(n => n[0] === S.view)) S.view = nav[0][0];
  $('#userName').textContent = S.user.name;
  $('#nav').innerHTML = nav.map(([v, t]) => `<button data-view="${v}">${t}</button>`).join('');
  $$('#nav button').forEach(b => b.onclick = () => { S.view = b.dataset.view; showView(); });
  showView();
}
function showView() {
  $$('#nav button').forEach(b => b.classList.toggle('active', b.dataset.view === S.view));
  $$('.view').forEach(v => v.hidden = v.id !== 'v-' + S.view);
  refresh(true);
}
const LOADERS = { menu: () => loadMenu(), orders: f => loadOrders(f), queue: f => loadQueue(f), manage: () => loadManage(), report: () => loadReport() };
const refresh = run(async force => { if (S.user) await LOADERS[S.view](force); });

/* ---------- student: menu and cart ---------- */
async function loadMenu() { S.menu = await api('menu'); renderMenu(); renderCart(); }
function renderMenu() {
  const cats = ['All', ...new Set(S.menu.map(m => m.category))];
  $('#cats').innerHTML = cats.map(c => `<button class="chip ${c === S.cat ? 'active' : ''}" data-c="${esc(c)}">${esc(c)}</button>`).join('');
  $$('#cats .chip').forEach(b => b.onclick = () => { S.cat = b.dataset.c; renderMenu(); });
  const list = S.menu.filter(m => (S.cat === 'All' || m.category === S.cat) && m.name.toLowerCase().includes(S.q));
  $('#grid').innerHTML = list.length ? list.map(m => {
    const ok = !!m.available;
    return `<div class="card ${ok ? '' : 'out'}"><span class="cat">${esc(m.category)}</span><h4>${esc(m.name)}</h4>
      <span class="prep">Preparation time: about ${m.prep_minutes} min</span>
      <div class="row"><span class="price">${money(m.price)}</span>${ok ? `<button class="btn primary sm" data-add="${m.id}">Add</button>` : '<span class="tag-out">Sold out</span>'}</div></div>`;
  }).join('') : '<p class="empty">No dishes found.</p>';
  $$('[data-add]').forEach(b => b.onclick = () => { S.cart[b.dataset.add] = Math.min(10, (S.cart[b.dataset.add] || 0) + 1); renderCart(); });
}
$('#search').oninput = e => { S.q = e.target.value.toLowerCase(); renderMenu(); };

const cartLines = () => Object.keys(S.cart).map(id => ({ m: S.menu.find(x => x.id == id), q: S.cart[id] })).filter(l => l.m);
const cartTotal = () => cartLines().reduce((s, l) => s + l.m.price * l.q, 0);
function renderCart() {
  const lines = cartLines();
  $('#cartItems').innerHTML = lines.length ? lines.map(({ m, q }) => `<div class="ci"><div class="nm">${esc(m.name)}<small>${money(m.price)} each</small></div>
    <div class="qty"><button data-d="-1" data-id="${m.id}">-</button><b>${q}</b><button data-d="1" data-id="${m.id}">+</button></div></div>`).join('')
    : '<p class="empty">Your order is empty.<br>Add dishes from the menu.</p>';
  $('#cartTotal').textContent = money(cartTotal());
  $('#cartEta').textContent = lines.length ? '~' + Math.max(...lines.map(l => l.m.prep_minutes)) + ' min (excluding queue)' : '-';
  $('#placeBtn').disabled = !lines.length;
  $$('#cartItems [data-d]').forEach(b => b.onclick = () => {
    const id = b.dataset.id; S.cart[id] = Math.min(10, S.cart[id] + +b.dataset.d);
    if (S.cart[id] < 1) delete S.cart[id];
    renderCart();
  });
}

/* ---------- payment (demo) ---------- */
$('#placeBtn').onclick = () => openPay();
function openPay() {
  const total = cartTotal(); let method = 'GPAY';
  openModal(`<h3>Payment</h3><p class="muted">Amount payable</p><div class="amt">${money(total)}</div>
    <div class="methods">${Object.entries(PAY).map(([k, [n, b]]) => `<label class="method"><input type="radio" name="pm" value="${k}" ${k === method ? 'checked' : ''}><span class="mk">${b}</span><span>${n}</span></label>`).join('')}</div>
    <div id="upiBox"><label>UPI ID<input id="upiId" placeholder="yourname@bank" autocomplete="off"></label>
      <div class="qrline"><div class="qrbox" id="upiQr"></div><span>Or scan this QR with any UPI app.</span></div></div>
    <p class="note">Demo payment: this project simulates the payment flow. No real money is charged.</p>
    <div class="mrow"><button class="btn ghost" id="payBack">Back</button><button class="btn primary" id="payGo"></button></div>`);
  const upd = () => {
    method = $('input[name="pm"]:checked').value;
    $('#upiBox').hidden = method === 'CASH';
    $('#payGo').textContent = method === 'CASH' ? 'Place order' : 'Pay ' + money(total);
    if (method !== 'CASH') qr($('#upiQr'), `upi://pay?pa=campuscanteen@upi&pn=Campus%20Canteen&am=${total}&cu=INR&tn=Canteen%20order`, 100);
  };
  $$('input[name="pm"]').forEach(r => r.onchange = upd); upd();
  $('#payBack').onclick = closeModal;
  $('#payGo').onclick = run(async () => {
    const upi = $('#upiId').value.trim();
    if (UPI_TYPES.includes(method) && !/^[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}$/.test(upi)) throw new Error('Enter a valid UPI ID, for example name@bank');
    const btn = $('#payGo'); btn.disabled = true; btn.textContent = method === 'CASH' ? 'Placing order...' : 'Processing payment...';
    try {
      if (method !== 'CASH') await sleep(1200);
      const items = Object.entries(S.cart).map(([id, qty]) => ({ id: +id, qty }));
      const o = await api('orders', 'POST', { items, method, upi });
      S.cart = {}; renderCart(); showSuccess(o);
    } catch (e) { btn.disabled = false; upd(); throw e; }
  });
}
function showSuccess(o) {
  openModal(`<div class="center"><h3>Order confirmed</h3><p class="muted">Your token</p><div class="big-token">${esc(o.token)}</div><div class="qrbox" id="tokQr" style="margin:10px auto;width:120px;height:120px"></div></div>
    <div class="sum"><div><span>Estimated ready in</span><b>about ${o.eta} min</b></div><div><span>Orders ahead of you</span><b>${o.ahead}</b></div>
      <div><span>Total</span><b>${money(o.total)}</b></div><div><span>Payment</span><b>${esc(PAY[o.payment_method][0])} (${esc(o.payment_status)})</b></div>${o.txn_id ? `<div><span>Transaction ID</span><b>${esc(o.txn_id)}</b></div>` : '<div><span>Pay at counter</span><b>' + money(o.total) + '</b></div>'}</div>
    <button class="btn primary wide" id="mOk">Track my order</button>`);
  qr($('#tokQr'), `CANTEEN|${o.token}|${o.id}`, 110);
  $('#mOk').onclick = () => { closeModal(); S.view = 'orders'; showView(); };
}

/* ---------- student: my orders ---------- */
async function loadOrders(force) {
  const list = await api('orders'); const j = JSON.stringify(list);
  if (!force && j === S.ordersJson) return;
  if (!force && document.activeElement && document.activeElement.closest && document.activeElement.closest('#orderList')) return; // do not disturb typing
  S.orders = list; S.ordersJson = j; renderOrders();
}
function renderOrders() {
  const q = $('#oSearch').value.toLowerCase().trim(), st = $('#oStatus').value;
  const list = S.orders.filter(o => (!st || o.status === st) && (!q || o.token.toLowerCase().includes(q) || o.items.some(i => i.name.toLowerCase().includes(q))));
  $('#orderList').innerHTML = list.length ? list.map(orderCard).join('') : '<p class="empty">No orders to show.</p>';
  $$('#orderList .qrbox').forEach(el => qr(el, el.dataset.q, 64));
}
$('#oSearch').oninput = renderOrders; $('#oStatus').onchange = renderOrders;
function orderCard(o) {
  const idx = STEPS.indexOf(o.status), canc = o.status === 'CANCELLED', act = ['PLACED', 'PREPARING', 'READY'].includes(o.status);
  const stepper = canc ? '' : `<div class="stepper">${STEPS.map((s, i) => `<div class="step ${i <= idx ? 'done' : ''}">${LABEL[s]}</div>`).join('')}</div>`;
  const eta = o.status === 'READY' ? `<div class="eta ready">Ready for pickup. Show token ${esc(o.token)} at the counter.</div>`
    : o.status === 'PREPARING' ? `<div class="eta">Being prepared. Ready in about ${o.eta} min.</div>`
    : o.status === 'PLACED' ? `<div class="eta">Estimated ready in about ${o.eta} min. ${o.ahead} order(s) ahead of you.</div>` : '';
  const rate = o.status !== 'COMPLETED' ? '' : o.rating ? `<div class="rate">Your rating: <span class="shown-stars">${'★'.repeat(o.rating)}${'☆'.repeat(5 - o.rating)}</span></div>`
    : `<div class="rate" data-id="${o.id}"><div class="stars">${[1, 2, 3, 4, 5].map(n => `<button class="star" data-n="${n}" title="${n} star">★</button>`).join('')}</div><textarea placeholder="Share your feedback (optional)" maxlength="300"></textarea><button class="btn primary sm" data-fb="${o.id}">Submit rating</button></div>`;
  return `<div class="order"><div class="top"><div class="token"><small>TOKEN</small><b>${esc(o.token)}</b><div style="margin-top:6px"><span class="badge b-${o.status}">${LABEL[o.status]}</span></div></div>
      ${act ? `<div class="qrbox" data-q="CANTEEN|${esc(o.token)}|${o.id}"></div>` : ''}</div>
    <div class="items">${o.items.map(i => `<div><span>${esc(i.name)} × ${i.qty}</span><span>${money(i.price * i.qty)}</span></div>`).join('')}</div>
    ${stepper}${eta}
    <div class="pay">${payBadge(o)} <span>${esc(PAY[o.payment_method] ? PAY[o.payment_method][0] : o.payment_method)}</span>${o.txn_id ? `<span>· ${esc(o.txn_id)}</span>` : ''}</div>
    <div class="meta"><span>${fmtTime(o.created_at)}</span><b>${money(o.total)}</b></div>
    <div class="acts">${o.status === 'PLACED' ? `<button class="btn danger sm" data-cancel="${o.id}">Cancel order</button>` : ''}
      <button class="btn ghost sm" data-reorder="${o.id}">Reorder</button>${canc ? '' : `<button class="btn ghost sm" data-print="${o.id}">Print bill</button>`}</div>${rate}</div>`;
}
$('#orderList').onclick = run(async e => {
  const t = e.target, id = +(t.dataset.cancel || t.dataset.reorder || t.dataset.print || t.dataset.fb || 0);
  if (t.classList.contains('star')) {
    const box = t.closest('.rate'); box.dataset.r = t.dataset.n;
    box.querySelectorAll('.star').forEach(s => s.classList.toggle('on', +s.dataset.n <= +t.dataset.n));
  } else if (t.dataset.fb) {
    const box = t.closest('.rate'), rating = +(box.dataset.r || 0);
    if (!rating) throw new Error('Tap the stars to choose a rating');
    await api('feedback', 'POST', { id, rating, comment: box.querySelector('textarea').value });
    toast('Thank you for your feedback'); await loadOrders(true);
  } else if (t.dataset.cancel) {
    if (!confirm('Cancel this order?')) return;
    await api('cancel', 'POST', { id }); toast('Order cancelled'); await loadOrders(true);
  } else if (t.dataset.reorder) {
    if (!S.menu.length) S.menu = await api('menu');
    const o = S.orders.find(x => x.id === id); let added = 0, skipped = 0;
    o.items.forEach(i => { const m = S.menu.find(x => x.id === i.item_id); if (m && m.available) { S.cart[m.id] = Math.min(10, (S.cart[m.id] || 0) + i.qty); added++; } else skipped++; });
    toast(added ? `${added} item(s) added to your cart` + (skipped ? `, ${skipped} unavailable` : '') : 'These items are no longer available', !added);
    if (added) { S.view = 'menu'; showView(); }
  } else if (t.dataset.print) printBill(S.orders.find(x => x.id === id));
});
function printBill(o) {
  $('#bill').innerHTML = `<h2>Campus Canteen</h2><p class="c">Chitkara University, Punjab</p><p class="c">Token ${esc(o.token)} | ${fmtTime(o.created_at)}</p><p>Student: ${esc(S.user.name)}</p>
    <table><tr><th>Item</th><th>Qty</th><th>Amount</th></tr>${o.items.map(i => `<tr><td>${esc(i.name)}</td><td>${i.qty}</td><td>${money(i.price * i.qty)}</td></tr>`).join('')}</table>
    <p><b>Total: ${money(o.total)}</b></p><p>Payment: ${esc(PAY[o.payment_method][0])} (${esc(o.payment_status)})${o.txn_id ? ' | ' + esc(o.txn_id) : ''}</p><p class="c">Thank you for ordering with us.</p>`;
  window.print();
}

/* ---------- staff: queue ---------- */
async function loadQueue(force) {
  const d = await api('queue'); const j = JSON.stringify(d);
  if (!force && j === S.queueJson) return;
  S.queue = d; S.queueJson = j; renderQueue();
}
function renderQueue() {
  const q = S.queue; if (!q) return; const s = q.stats, f = $('#qSearch').value.toLowerCase().trim();
  $('#stats').innerHTML = [['Orders today', s.orders], ['In queue', q.orders.length], ['Completed', s.done], ['Revenue today', money(s.revenue)], ['Avg rating', Number(s.rating) ? s.rating + ' / 5' : '-']]
    .map(([k, v]) => `<div class="stat"><small>${k}</small><b>${v}</b></div>`).join('');
  const orders = q.orders.filter(o => !f || o.token.toLowerCase().includes(f) || o.student.toLowerCase().includes(f));
  $('#board').innerHTML = ['PLACED', 'PREPARING', 'READY'].map(st => {
    const items = orders.filter(o => o.status === st);
    return `<div class="col"><h4><span>${LABEL[st]}</span><span>${items.length}</span></h4>${items.map(o => `<div class="ticket">
      <div class="tk"><b>${esc(o.token)}</b><span>${money(o.total)}</span></div><p>${esc(o.student)} · ${fmtTime(o.created_at)}</p>
      <div class="items">${o.items.map(i => `<div><span>${esc(i.name)}</span><span>× ${i.qty}</span></div>`).join('')}</div>
      <div class="pay">${payBadge(o)}<span>${esc(PAY[o.payment_method] ? PAY[o.payment_method][0] : o.payment_method)}</span></div>
      ${st === 'READY' && o.payment_status === 'PENDING' ? `<p style="margin-top:8px"><b>Collect ${money(o.total)} cash at hand-over</b></p>` : ''}
      <div class="acts"><button class="btn primary sm" data-st="${NEXT[st][0]}" data-id="${o.id}">${NEXT[st][1]}</button>${st !== 'READY' ? `<button class="btn danger sm" data-st="CANCELLED" data-id="${o.id}">Cancel</button>` : ''}</div></div>`).join('') || '<p class="empty">No orders</p>'}</div>`;
  }).join('');
}
$('#qSearch').oninput = renderQueue;
$('#board').onclick = run(async e => {
  const b = e.target.closest('[data-st]'); if (!b) return;
  if (b.dataset.st === 'CANCELLED' && !confirm('Cancel this order? Paid orders are refunded.')) return;
  await api('status', 'POST', { id: +b.dataset.id, status: b.dataset.st }); await loadQueue(true);
});

/* ---------- staff: manage menu ---------- */
async function loadManage() { S.menu = await api('menu'); renderManage(); }
function renderManage() {
  $('#manageList').innerHTML = `<div class="trow head"><span>Dish</span><span>Category</span><span>Price</span><span>Prep</span><span>Status</span><span>Actions</span></div>` +
    S.menu.map(m => `<div class="trow"><span><b>${esc(m.name)}</b></span><span>${esc(m.category)}</span><span>${money(m.price)}</span><span>${m.prep_minutes} min</span>
      <span><span class="badge ${m.available ? 'b-READY' : 'b-CANCELLED'}">${m.available ? 'Available' : 'Sold out'}</span></span>
      <span class="acts"><button class="btn ghost sm" data-edit="${m.id}">Edit</button><button class="btn ghost sm" data-tg="${m.id}">${m.available ? 'Sold out' : 'Restock'}</button><button class="btn danger sm" data-del="${m.id}">Delete</button></span></div>`).join('');
}
function resetForm() { $('#itemForm').reset(); $('#fId').value = ''; $('#fSave').textContent = 'Add dish'; $('#fReset').hidden = true; }
$('#fReset').onclick = resetForm;
$('#itemForm').onsubmit = run(async e => {
  e.preventDefault();
  await api('menu/save', 'POST', { id: $('#fId').value ? +$('#fId').value : undefined, name: $('#fName').value, category: $('#fCat').value, price: String($('#fPrice').value), prep: +$('#fPrep').value });
  toast($('#fId').value ? 'Dish updated' : 'Dish added'); resetForm(); await loadManage();
});
$('#manageList').onclick = run(async e => {
  const t = e.target;
  if (t.dataset.edit) {
    const m = S.menu.find(x => x.id == t.dataset.edit);
    $('#fId').value = m.id; $('#fName').value = m.name; $('#fCat').value = m.category; $('#fPrice').value = m.price; $('#fPrep').value = m.prep_minutes;
    $('#fSave').textContent = 'Save changes'; $('#fReset').hidden = false; window.scrollTo({ top: 0, behavior: 'smooth' });
  } else if (t.dataset.tg) { await api('toggle', 'POST', { id: +t.dataset.tg }); await loadManage(); }
  else if (t.dataset.del) {
    if (!confirm('Delete this dish?')) return;
    const r = await api('menu/delete', 'POST', { id: +t.dataset.del });
    toast(r.result === 'hidden' ? 'Dish is used in past orders, so it was hidden instead' : 'Dish deleted'); await loadManage();
  }
});

/* ---------- staff: reports ---------- */
async function loadReport() {
  const r = await api('report'); const max = Math.max(1, ...r.days.map(d => Number(d.rev))), topMax = Math.max(1, ...r.top.map(t => Number(t.qty)));
  const payMax = Math.max(1, ...r.payments.map(p => Number(p.n)));
  const kpi = (k, v) => `<div class="stat"><small>${k}</small><b>${v}</b></div>`;
  $('#report').innerHTML = `<div class="kpis">${kpi('Orders today', r.today.orders)}${kpi('Revenue today', money(r.today.revenue))}${kpi('Average order', money(r.today.avg_order))}${kpi('Total revenue', money(r.overall.revenue))}</div>
    <div class="rgrid"><div>
      <div class="panel"><h3>Revenue, last 7 days</h3><div class="bars">${r.days.map(d => `<div class="bar"><b>${Number(d.rev) ? money(d.rev) : ''}</b><i style="height:${Math.round(Number(d.rev) / max * 140)}px"></i><span>${new Date(d.d + 'T00:00:00').toLocaleDateString([], { weekday: 'short' })}</span></div>`).join('')}</div></div>
      <div class="panel"><h3>Customer feedback ${Number(r.rating.n) ? `<span class="muted" style="font-weight:500">· ${r.rating.avg} / 5 from ${r.rating.n} review(s)</span>` : ''}</h3>
        ${r.reviews.length ? r.reviews.map(v => `<div class="review"><span class="shown-stars">${'★'.repeat(v.rating)}${'☆'.repeat(5 - v.rating)}</span> <b>${esc(v.name)}</b> <span class="muted">(${esc(v.token)})</span><br>${esc(v.comment || 'No comment')}</div>`).join('') : '<p class="empty">No feedback yet.</p>'}</div>
    </div><div>
      <div class="panel"><h3>Top dishes</h3>${r.top.length ? r.top.map(t => `<div class="hrow"><span>${esc(t.name)}</span><div class="hbar"><i style="width:${Number(t.qty) / topMax * 100}%"></i></div><b>${t.qty} sold</b></div>`).join('') : '<p class="empty">No sales yet.</p>'}</div>
      <div class="panel"><h3>Payment methods</h3>${r.payments.length ? r.payments.map(p => `<div class="hrow"><span>${esc(PAY[p.method] ? PAY[p.method][0] : p.method)}</span><div class="hbar"><i style="width:${Number(p.n) / payMax * 100}%"></i></div><b>${money(p.amount)}</b></div>`).join('') : '<p class="empty">No payments yet.</p>'}</div>
    </div></div>`;
}

/* live updates every 5 seconds */
setInterval(() => { if (S.user && (S.view === 'orders' || S.view === 'queue')) refresh(false); }, 5000);

setMode('login');
boot();
