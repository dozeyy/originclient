// Runs the real Worker code against a real SQLite database (Node's built-in
// node:sqlite, wrapped to look like Cloudflare D1), with Stripe faked and
// Mojang's signatures made by test/mojang.mjs. `npm test` (node --test) — no packages to install.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { handle, slotOf } from '../src/index.js';
import { CATALOG, PLUS_MANAGE_URL, forSale, verifySignature } from '../src/stripe.js';
import { d1 } from './d1.mjs';   // D1 stand-in with every migration applied
import { authBody, seedKeys } from './mojang.mjs';

// What a player wears with nothing on, slot by slot (cosmetics/FORMAT.md).
const BARE = { cape: null, head: null, face: null, back: null, theme: null };

const UUID = '069a79f444e94726a5befca90e38aaf5';
const DASHED = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const WHSEC = 'whsec_test';
let env, calls, routes;

// Fake network: route by URL prefix; records every call.
function fakeFetch() {
  globalThis.fetch = async (url, init = {}) => {
    calls.push({ url: String(url), method: init.method || 'GET', headers: init.headers || {}, body: init.body });
    for (const [prefix, reply] of routes) {
      if (String(url).startsWith(prefix)) {
        const { status = 200, body } = typeof reply === 'function' ? reply(String(url)) : reply;
        return new Response(body === undefined ? null : JSON.stringify(body), { status });
      }
    }
    throw new Error(`unexpected fetch ${url}`);
  };
}

beforeEach(() => {
  env = { DB: d1(), STRIPE_SECRET_KEY: 'sk_test_x', STRIPE_WEBHOOK_SECRET: WHSEC, STRIPE_TEST_PLAYERS: DASHED };
  seedKeys(env);
  calls = [];
  routes = [];
  fakeFetch();
});

const api = (method, path, body, token) => handle(new Request(`https://svc.test${path}`, {
  method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
  body: body && JSON.stringify(body),
}), env);

// A webhook call signed the way Stripe signs them.
function sign(raw, secret = WHSEC, t = Math.floor(Date.now() / 1000)) {
  return `t=${t},v1=${createHmac('sha256', secret).update(`${t}.${raw}`).digest('hex')}`;
}
function stripeEvent(type, object, signature, created = Math.floor(Date.now() / 1000)) {
  const raw = JSON.stringify({ id: 'evt_1', type, created, data: { object } });
  return handle(new Request('https://svc.test/v1/stripe/webhook', {
    method: 'POST', headers: { 'Stripe-Signature': signature ?? sign(raw) }, body: raw,
  }), env);
}
const paid = (items, pi = 'pi_1', uuid = UUID) => stripeEvent('checkout.session.completed', {
  id: 'cs_1', payment_status: 'paid', payment_intent: pi, metadata: { uuid, name: 'Will', items: items.join(',') },
});
const ownedNow = async () => (await (await api('GET', `/v1/players/${UUID}`)).json()).owned;

test('items: slots by id', () => {
  assert.equal(slotOf('crown-pixel'), 'head');
  assert.equal(slotOf('cape-void'), 'cape');
  assert.equal(slotOf('sword-of-doom'), null);
  for (const id of Object.keys(CATALOG)) assert.ok(slotOf(id), id);   // everything on sale can be worn
});

test('catalog: the store page sells exactly what the service charges for, at the same list prices', () => {
  const page = readFileSync(new URL('../../../website/js/store.js', import.meta.url), 'utf8');
  const items = [...page.matchAll(/\{ id: '([a-z0-9-]+)', name: '([^']+)',.*?price: ([\d.]+) \}/g)]
    .map(([, id, name, price]) => [id, { name, cents: Math.round(Number(price) * 100) }]);
  const sold = Object.entries(CATALOG).filter(([id]) => forSale(id)).map(([id, c]) => [id, { name: c.name, cents: c.cents }]);
  assert.deepEqual(Object.fromEntries(items), Object.fromEntries(sold));
});

test('catalog: every item and its price, and whether checkout is open', async () => {
  let c = await (await api('GET', '/v1/store/catalog')).json();
  assert.equal(c.open, true);
  assert.equal(c.currency, 'USD');
  assert.deepEqual(c.items['cape-orbit'], { name: 'Orbit Cape', price: 9.99, memberPrice: 7.99 });
  assert.deepEqual(c.plus, { month: 4.99, year: 39.99, percentOff: 20, manageUrl: PLUS_MANAGE_URL });
  for (const { price } of Object.values(c.items)) assert.ok(price >= 5 && price <= 10);   // Will: $5-$10
  delete env.STRIPE_SECRET_KEY;
  c = await (await api('GET', '/v1/store/catalog')).json();
  assert.equal(c.open, false);
});

test('checkout: makes a Stripe Checkout with our prices, the player on it, and tax on', async () => {
  routes.push(['https://api.stripe.com/v1/checkout/sessions', { body: { id: 'cs_1', url: 'https://checkout.stripe.com/c/pay/cs_1' } }]);
  const r = await api('POST', '/v1/store/checkout', { uuid: DASHED, name: 'Will', items: ['cape-orbit', 'halo-gold', 'cape-orbit'] });
  assert.equal(r.status, 200);
  assert.equal((await r.json()).url, 'https://checkout.stripe.com/c/pay/cs_1');
  const sent = new URLSearchParams(calls[0].body.toString());
  assert.equal(calls[0].headers.Authorization, 'Bearer sk_test_x');
  assert.equal(sent.get('mode'), 'payment');
  assert.equal(sent.get('automatic_tax[enabled]'), 'true');
  assert.equal(sent.get('line_items[0][price_data][product_data][tax_code]'), 'txcd_10201000');
  assert.equal(sent.get('line_items[0][price_data][unit_amount]'), '999');      // the server's price, never the page's
  assert.equal(sent.get('line_items[1][price_data][product_data][name]'), 'Golden Halo');
  assert.equal(sent.get('line_items[2][quantity]'), null);                       // duplicate in the bag dropped
  assert.equal(sent.get('metadata[uuid]'), UUID);
  assert.ok(Number(sent.get('expires_at')) >= Date.now() / 1000 + 31 * 60);   // Stripe refuses < 30 min on arrival
  assert.equal(sent.get('metadata[items]'), 'cape-orbit,halo-gold');
  assert.equal(sent.get('payment_intent_data[metadata][uuid]'), UUID);
  assert.match(sent.get('success_url'), /store\?purchase=done$/);
});

test('checkout: refuses bad input, things already owned, and a closed store; Stripe errors say nothing was charged', async () => {
  for (const body of [null, { uuid: 'nope', name: 'Will', items: ['cape-orbit'] }, { uuid: UUID, name: 'bad name!', items: ['cape-orbit'] },
    { uuid: UUID, name: 'Will', items: [] }, { uuid: UUID, name: 'Will', items: ['sword-of-doom'] },
    { uuid: UUID, name: 'Will', items: [['cape-orbit'], ['cape-orbit']] }, { uuid: UUID, name: 'Will', items: ['cape-orbit', { toString: 1 }] }]) {
    assert.equal((await api('POST', '/v1/store/checkout', body)).status, 400, JSON.stringify(body));
  }
  await paid(['cape-void']);
  const r = await api('POST', '/v1/store/checkout', { uuid: UUID, name: 'Will', items: ['cape-orbit', 'cape-void'] });
  assert.equal(r.status, 409);
  assert.match((await r.json()).error, /already owns the Void Cape/);

  routes.push(['https://api.stripe.com/', { status: 400, body: { error: { message: 'Stripe Tax is not active' } } }]);
  const bad = await api('POST', '/v1/store/checkout', { uuid: UUID, name: 'Will', items: ['cape-orbit'] });
  assert.equal(bad.status, 502);
  assert.match((await bad.json()).error, /Nothing was charged/);

  delete env.STRIPE_SECRET_KEY;
  assert.equal((await api('POST', '/v1/store/checkout', { uuid: UUID, name: 'Will', items: ['cape-orbit'] })).status, 503);
  assert.equal(calls.length, 1);   // only the one Stripe call above
});

test('test mode: only listed testers can check out or be given anything; a live key sells to everyone', async () => {
  const OTHER = 'f'.repeat(32);
  routes.push(['https://api.stripe.com/v1/checkout/sessions', { body: { id: 'cs_1', url: 'https://checkout.stripe.com/c/pay/cs_1' } }]);
  const buy = uuid => api('POST', '/v1/store/checkout', { uuid, name: 'Alex', items: ['halo-gold'] });
  assert.equal((await buy(OTHER)).status, 403);
  assert.equal((await buy(UUID)).status, 200);
  await paid(['halo-gold'], 'pi_t', OTHER);
  assert.deepEqual((await (await api('GET', `/v1/players/${OTHER}`)).json()).owned, []);

  env.STRIPE_SECRET_KEY = 'rk_live_x';
  assert.equal((await buy(OTHER)).status, 200);
  const raw = JSON.stringify({ id: 'evt_2', type: 'checkout.session.completed', livemode: true,
    data: { object: { id: 'cs_2', payment_status: 'paid', payment_intent: 'pi_l', metadata: { uuid: OTHER, items: 'halo-gold' } } } });
  await handle(new Request('https://svc.test/v1/stripe/webhook', { method: 'POST', headers: { 'Stripe-Signature': sign(raw) }, body: raw }), env);
  assert.deepEqual((await (await api('GET', `/v1/players/${OTHER}`)).json()).owned, ['halo-gold']);
});

// Mojang refuses every request from a Cloudflare Worker, so a listed NAME is
// matched against Origin's own verified sign-ins (the names table), never Mojang.
test('test mode: a tester listed by NAME can buy only as the account Origin verified with that name', async () => {
  const OTHER = 'f'.repeat(32), RENAMED = '1'.repeat(32);
  env.STRIPE_TEST_PLAYERS = 'Dozeyy, bxlt';
  routes.push(['https://api.stripe.com/v1/checkout/sessions', { body: { id: 'cs_1', url: 'https://checkout.stripe.com/c/pay/cs_1' } }]);
  const signedIn = env.DB.raw.prepare('INSERT INTO names (uuid, name, name_lower, updated) VALUES (?, ?, ?, ?)');
  signedIn.run(RENAMED, 'dozeyy', 'dozeyy', 1);             // held the name long ago
  signedIn.run(UUID, 'dozeyy', 'dozeyy', 2);                // holds it now (latest sign-in)
  const buy = (uuid, name) => api('POST', '/v1/store/checkout', { uuid, name, items: ['halo-gold'] });
  assert.equal((await buy(UUID, 'dozeyy')).status, 200);
  assert.equal((await buy(OTHER, 'dozeyy')).status, 403);   // borrowing a tester's name
  assert.equal((await buy(RENAMED, 'dozeyy')).status, 403); // its old holder
  assert.equal((await buy(OTHER, 'Alex')).status, 403);
  assert.equal((await buy(OTHER, 'bxlt')).status, 403);     // never signed in to Origin: no
  assert.ok(!calls.some(c => c.url.includes('mojang.com')));
  await paid(['halo-gold'], 'pi_n');                          // metadata name 'Will' isn't listed
  assert.deepEqual(await ownedNow(), []);
  env.STRIPE_TEST_PLAYERS = 'will';
  await paid(['halo-gold'], 'pi_n2');
  assert.deepEqual(await ownedNow(), ['halo-gold']);
});

test('webhook: a paid checkout gives the items once, however often Stripe repeats it', async () => {
  assert.equal((await paid(['cape-orbit', 'halo-gold'])).status, 200);
  assert.equal((await paid(['cape-orbit', 'halo-gold'])).status, 200);
  assert.deepEqual((await ownedNow()).sort(), ['cape-orbit', 'halo-gold']);
  assert.equal(calls.length, 0);   // the webhook never calls out
});

test('webhook: unpaid sessions wait for the late payment; unknown items and events are ignored', async () => {
  const session = { id: 'cs_2', payment_status: 'unpaid', payment_intent: 'pi_2', metadata: { uuid: UUID, name: 'Will', items: 'cape-frost,sword-of-doom' } };
  await stripeEvent('checkout.session.completed', session);
  assert.deepEqual(await ownedNow(), []);
  await stripeEvent('checkout.session.async_payment_succeeded', { ...session, payment_status: 'paid' });
  assert.deepEqual(await ownedNow(), ['cape-frost']);
  assert.equal((await stripeEvent('customer.created', { id: 'cus_1' })).status, 200);
  assert.equal((await stripeEvent('checkout.session.completed', { id: 'cs_3', payment_status: 'paid', metadata: {} })).status, 200);
});

test('webhook: refuses forged, wrongly signed and stale calls', async () => {
  const raw = JSON.stringify({ type: 'checkout.session.completed', data: { object: {} } });
  assert.equal((await stripeEvent('checkout.session.completed', {}, 'garbage')).status, 400);
  assert.equal((await stripeEvent('checkout.session.completed', {}, sign(raw, 'whsec_other'))).status, 400);
  assert.equal(await verifySignature(WHSEC, sign(raw, WHSEC, Math.floor(Date.now() / 1000) - 600), raw), false);   // 10 min old
  assert.equal(await verifySignature(WHSEC, sign(raw), raw), true);
  assert.equal(await verifySignature(WHSEC, sign(raw), raw + ' '), false);                                          // body changed
  delete env.STRIPE_WEBHOOK_SECRET;
  assert.equal((await paid(['cape-orbit'])).status, 400);
  assert.deepEqual(await ownedNow(), []);
});

test('refunds and chargebacks take that payment\'s items back and off; partial refunds and other payments stay', async () => {
  await paid(['cape-orbit', 'halo-gold'], 'pi_a');
  await paid(['cape-void'], 'pi_b');
  await api('POST', '/v1/equip', { cape: 'cape-orbit', head: 'halo-gold' }, await signIn());

  await stripeEvent('charge.refunded', { id: 'ch_a', payment_intent: 'pi_a', refunded: false });   // partial
  assert.equal((await ownedNow()).length, 3);
  await stripeEvent('charge.refunded', { id: 'ch_a', payment_intent: 'pi_a', refunded: true });
  const view = await (await api('GET', `/v1/players/${UUID}`)).json();
  assert.deepEqual(view.owned, ['cape-void']);
  assert.deepEqual(view.equipped, BARE);

  await stripeEvent('charge.dispute.created', { id: 'dp_1', payment_intent: 'pi_b' });
  assert.deepEqual(await ownedNow(), []);
});

test('a refund or chargeback for an item that has left the catalog still takes it back (SEC-5)', async () => {
  await paid(['cape-orbit', 'cape-void'], 'pi_gone');
  await paid(['halo-gold'], 'pi_gone2');
  const orbit = CATALOG['cape-orbit'], halo = CATALOG['halo-gold'];
  delete CATALOG['cape-orbit'];            // its folder was removed from cosmetics/items
  delete CATALOG['halo-gold'];
  try {
    const refund = await stripeEvent('charge.refunded', { id: 'ch_g', payment_intent: 'pi_gone', refunded: true });
    assert.equal(refund.status, 200);
    const dispute = await stripeEvent('charge.dispute.created', { id: 'dp_g', payment_intent: 'pi_gone2' });
    assert.equal(dispute.status, 200);
  } finally {
    CATALOG['cape-orbit'] = orbit;
    CATALOG['halo-gold'] = halo;
  }
  assert.deepEqual(await ownedNow(), []);
});

test('a "paid" event Stripe retries after the refund gives nothing back; paying twice for one item is flagged', async () => {
  await stripeEvent('charge.refunded', { id: 'ch_c', payment_intent: 'pi_c', refunded: true });   // refund seen first
  await paid(['cape-orbit'], 'pi_c');
  assert.deepEqual(await ownedNow(), []);

  const logged = [], error = console.error;
  console.error = (...a) => logged.push(a.join(' '));
  try {
    await paid(['cape-void'], 'pi_d');
    await paid(['cape-void'], 'pi_d');          // a repeat of the same payment: fine, silent
    assert.equal(logged.length, 0);
    await paid(['cape-void'], 'pi_e');          // a second payment for the same cape
  } finally { console.error = error; }
  assert.match(logged.join('\n'), /REFUND NEEDED.*cape-void.*pi_d.*pi_e/);
  assert.deepEqual(await ownedNow(), ['cape-void']);
});

async function signIn() {
  const r = await api('POST', '/v1/auth', authBody({ name: 'Will', uuid: UUID, now: Date.now() }));
  assert.equal(r.status, 200);
  return (await r.json()).token;
}
async function own(...items) {
  await paid(items);
}

test('equip: wear owned items, signed in with an Origin token', async () => {
  await own('cape-orbit', 'halo-gold');
  const token = await signIn();
  const r = await api('POST', '/v1/equip', { cape: 'cape-orbit', head: 'halo-gold' }, token);
  assert.equal(r.status, 200);
  assert.deepEqual((await r.json()).equipped, { ...BARE, cape: 'cape-orbit', head: 'halo-gold' });

  const batch = await (await api('POST', '/v1/players/equipped', { uuids: [DASHED, 'not-a-uuid', 'f'.repeat(32)] })).json();
  assert.deepEqual(batch.players, { [UUID]: { ...BARE, cape: 'cape-orbit', head: 'halo-gold', plus: false, origin: false } });
  assert.equal(calls.length, 0);   // nothing asked of Mojang (or anyone)
});

test('equip: height tweaks are saved per slot, clamped to 0.5 px steps, and kept when a request leaves them out', async () => {
  await own('cape-orbit', 'halo-gold');
  const token = await signIn();
  const wear = async body => (await (await api('POST', '/v1/equip', body, token)).json());
  let r = await wear({ cape: 'cape-orbit', head: 'halo-gold', adjust: { head: 1.26, cape: -9, theme: 3, back: 'x', face: 0 } });
  assert.deepEqual(r.adjust, { head: 1.5, cape: -4 });               // rounded, clamped, junk + theme + zero dropped
  r = await wear({ head: null });                                      // an older mod sends no adjust: kept
  assert.deepEqual(r.adjust, { head: 1.5, cape: -4 });
  const batch = await (await api('POST', '/v1/players/equipped', { uuids: [UUID] })).json();
  assert.deepEqual(batch.players[UUID].adjust, { head: 1.5, cape: -4 });
  r = await wear({ adjust: {} });                                      // all back to default
  assert.deepEqual(r.adjust, {});
  assert.equal('adjust' in (await (await api('POST', '/v1/players/equipped', { uuids: [UUID] })).json()).players[UUID], false);
});

test('equip: head and face items also move sideways and forward; other slots only up / down', async () => {
  await own('halo-gold');
  const token = await signIn();
  const wear = async body => (await (await api('POST', '/v1/equip', body, token)).json());
  const r = await wear({ head: 'halo-gold', adjust: { headX: -1.24, headZ: 7, faceX: 0.5, faceZ: 0, backX: 2, capeZ: 1 } });
  assert.deepEqual(r.adjust, { headX: -1, headZ: 4, faceX: 0.5 });  // rounded, clamped; no sideways / forward for back or cape
  const batch = await (await api('POST', '/v1/players/equipped', { uuids: [UUID] })).json();
  assert.deepEqual(batch.players[UUID].adjust, { headX: -1, headZ: 4, faceX: 0.5 });
});

test('equipped: players in game on Origin lately are listed (for the name badge), even wearing nothing', async () => {
  const other = 'b'.repeat(32), stale = 'c'.repeat(32), launcherOnly = 'd'.repeat(32);
  const now = Date.now();
  const put = env.DB.raw.prepare('INSERT INTO presence (uuid, client, activity, server, version, at) VALUES (?, ?, ?, NULL, NULL, ?)');
  put.run(other, 'game', 'menu', now - 60_000);
  put.run(stale, 'game', 'menu', now - 60 * 60_000);
  put.run(launcherOnly, 'launcher', null, now);
  const batch = await (await api('POST', '/v1/players/equipped', { uuids: [other, stale, launcherOnly] })).json();
  assert.deepEqual(batch.players, { [other]: { ...BARE, plus: false, origin: true } });
});

// The route is public: polling it must not tell anyone when an invisible player plays.
test('equipped: a player who appears offline never shows as in game on Origin', async () => {
  const hidden = 'e'.repeat(32), shown = 'b'.repeat(32), now = Date.now();
  const put = env.DB.raw.prepare('INSERT INTO presence (uuid, client, activity, server, version, at) VALUES (?, ?, ?, NULL, NULL, ?)');
  put.run(hidden, 'game', 'menu', now - 60_000);
  put.run(shown, 'game', 'menu', now - 60_000);
  env.DB.raw.prepare('INSERT INTO settings (uuid, appear_offline, offline_since, at) VALUES (?, 1, ?, ?)').run(hidden, now, now);
  const batch = await (await api('POST', '/v1/players/equipped', { uuids: [hidden, shown] })).json();
  assert.deepEqual(batch.players, { [shown]: { ...BARE, plus: false, origin: true } });
});

// The mod asks about up to 100 players at once (a busy server's tab list). D1 caps
// a statement at 100 bound values, so one 100-player IN-list plus its time value
// failed the whole lookup and nobody saw anyone's cosmetics (2026-11-02).
test('equipped: a full 100-player lookup answers, the last player included', async () => {
  await own('cape-orbit');
  const token = await signIn();
  await api('POST', '/v1/equip', { cape: 'cape-orbit' }, token);
  const late = 'e'.repeat(32);
  env.DB.raw.prepare('INSERT INTO presence (uuid, client, activity, server, version, at) VALUES (?, ?, ?, NULL, NULL, ?)').run(late, 'game', 'menu', Date.now());
  const others = Array.from({ length: 98 }, (_, i) => (i + 1).toString(16).padStart(32, '0'));
  const r = await api('POST', '/v1/players/equipped', { uuids: [...others, UUID, late] });
  assert.equal(r.status, 200);
  const { players } = await r.json();
  assert.equal(players[UUID].cape, 'cape-orbit');
  assert.equal(players[late].origin, true);   // 100th in the list, past the first slice
});

test('equip: a slot the request leaves out stays on (older mods only know some slots); null takes it off', async () => {
  await own('cape-orbit', 'halo-gold');
  const token = await signIn();
  const wear = async body => (await (await api('POST', '/v1/equip', body, token)).json()).equipped;
  assert.deepEqual(await wear({ cape: 'cape-orbit' }), { ...BARE, cape: 'cape-orbit' });
  assert.deepEqual(await wear({ head: 'halo-gold' }), { ...BARE, cape: 'cape-orbit', head: 'halo-gold' });
  assert.deepEqual(await wear({ cape: null }), { ...BARE, head: 'halo-gold' });
  assert.equal((await api('POST', '/v1/equip', { back: 'cape-orbit' }, token)).status, 403);   // a cape isn't worn on the back
  assert.deepEqual(await wear({}), { ...BARE, head: 'halo-gold' });
});

test('equip: refuses items you do not own, wrong slots, missing/bad tokens and old mods', async () => {
  await own('cape-orbit');
  const token = await signIn();
  assert.equal((await api('POST', '/v1/equip', { cape: 'cape-void', head: null }, token)).status, 403);
  assert.equal((await api('POST', '/v1/equip', { cape: null, head: 'cape-orbit' }, token)).status, 403);
  assert.equal((await api('POST', '/v1/equip', { cape: 'cape-orbit', head: null }, token)).status, 200);
  assert.equal((await api('POST', '/v1/equip', { cape: 'cape-orbit', head: null }, token)).status, 200);   // repeatable

  let r = await api('POST', '/v1/equip', { cape: null, head: null });                     // no token
  assert.equal(r.status, 401);
  assert.ok((await r.json()).error.length > 0);
  assert.equal((await api('POST', '/v1/equip', { cape: null, head: null }, 'f'.repeat(64))).status, 401);

  // A mod from before identity v2 still sends Mojang's server-join proof.
  r = await api('POST', '/v1/equip', { name: 'Will', serverId: 'a'.repeat(40), cape: null, head: null });
  assert.equal(r.status, 400);
  assert.match((await r.json()).error, /update Origin to change cosmetics/);
  assert.equal((await api('POST', '/v1/equip', { serverId: 'a'.repeat(40), cape: null, head: null }, token)).status, 400);
});

test('api: CORS preflight, bad uuid, unknown path', async () => {
  assert.equal((await api('OPTIONS', '/v1/equip')).status, 204);
  assert.equal((await api('GET', '/v1/players/nope')).status, 400);
  assert.equal((await api('GET', '/v2/whatever')).status, 404);
  assert.equal((await api('GET', '/v1/players/' + UUID)).headers.get('Access-Control-Allow-Origin'), '*');
});

// ------------------------------------------------------------------ Origin+
const DAY = 24 * 3600;
const nowS = () => Math.floor(Date.now() / 1000);
// A subscription the way Stripe's events carry it (period on the item, as in
// newer API versions; older ones put it on the subscription itself).
const sub = (status, { id = 'sub_1', uuid = UUID, periodEnd = nowS() + 30 * DAY, product = 'origin-plus', name = 'Will' } = {}) => ({
  id, object: 'subscription', status, customer: 'cus_1', metadata: { uuid, name, plan: 'month' },
  items: { data: [{ current_period_end: periodEnd, price: { product, recurring: { interval: 'month' } } }] },
});
const subEvent = (type, s, created = nowS()) => stripeEvent(type, s, undefined, created);
const me = async () => (await (await api('GET', `/v1/players/${UUID}`)).json());

test('origin+ checkout: a Stripe subscription at our price, the player on the subscription, tax on', async () => {
  routes.push(['https://api.stripe.com/v1/checkout/sessions', { body: { id: 'cs_2', url: 'https://checkout.stripe.com/c/pay/cs_2' } }]);
  const r = await api('POST', '/v1/plus/checkout', { uuid: DASHED, name: 'Will', plan: 'year' });
  assert.equal(r.status, 200);
  assert.equal((await r.json()).url, 'https://checkout.stripe.com/c/pay/cs_2');
  const sent = new URLSearchParams(calls[0].body.toString());
  assert.equal(sent.get('mode'), 'subscription');
  assert.equal(sent.get('automatic_tax[enabled]'), 'true');
  assert.equal(sent.get('line_items[0][price_data][unit_amount]'), '3999');
  assert.equal(sent.get('line_items[0][price_data][recurring][interval]'), 'year');
  assert.equal(sent.get('line_items[0][price_data][product]'), 'origin-plus');
  assert.equal(sent.get('subscription_data[metadata][uuid]'), UUID);
  assert.equal(sent.get('subscription_data[metadata][name]'), 'Will');
  assert.match(sent.get('success_url'), /store\?plus=done$/);
  assert.equal(sent.get('payment_intent_data[metadata][uuid]'), null);   // not allowed in subscription mode
});

test('origin+ checkout: refuses bad input, a closed store, non-testers on a test key, and existing members', async () => {
  routes.push(['https://api.stripe.com/v1/checkout/sessions', { body: { id: 'cs_2', url: 'https://checkout.stripe.com/c/pay/cs_2' } }]);
  assert.equal((await api('POST', '/v1/plus/checkout', { uuid: DASHED, name: 'Will', plan: 'week' })).status, 400);
  assert.equal((await api('POST', '/v1/plus/checkout', { uuid: DASHED, name: 'Will', plan: 'toString' })).status, 400);
  assert.equal((await api('POST', '/v1/plus/checkout', { uuid: 'nope', name: 'Will', plan: 'month' })).status, 400);
  assert.equal((await api('POST', '/v1/plus/checkout', { uuid: 'f'.repeat(32), name: 'Someone', plan: 'month' })).status, 403);
  await subEvent('customer.subscription.created', sub('active'));
  const r = await api('POST', '/v1/plus/checkout', { uuid: DASHED, name: 'Will', plan: 'month' });
  assert.equal(r.status, 409);
  assert.match((await r.json()).error, /already an Origin\+ member/);
  delete env.STRIPE_SECRET_KEY;
  assert.equal((await api('POST', '/v1/plus/checkout', { uuid: DASHED, name: 'Will', plan: 'month' })).status, 503);
  assert.equal(calls.length, 0);   // no Stripe call for any of these
});

test('origin+ webhook: a member once paid, through renewals, until it ends; out-of-order events change nothing', async () => {
  await subEvent('customer.subscription.created', sub('incomplete'), 100);   // card not through yet
  assert.equal((await me()).plus, false);
  await subEvent('customer.subscription.updated', sub('active'), 101);
  let m = await me();
  assert.equal(m.plus, true);
  assert.ok(m.owned.includes('cape-plus'));
  await subEvent('customer.subscription.updated', sub('incomplete'), 100);   // a stale event arriving late
  assert.equal((await me()).plus, true);
  await subEvent('customer.subscription.updated', sub('past_due'), 102);     // renewal failed, Stripe retrying
  assert.equal((await me()).plus, true);
  await subEvent('customer.subscription.deleted', sub('canceled'), 103);
  m = await me();
  assert.equal(m.plus, false);
  assert.ok(!m.owned.includes('cape-plus'));
  await subEvent('customer.subscription.updated', sub('active'), 104);       // an ended membership stays ended
  assert.equal((await me()).plus, false);
});

test('origin+ webhook: "paid" and "created" stamped the same second, in either order, leave a member', async () => {
  await subEvent('customer.subscription.updated', sub('active'), 200);
  await subEvent('customer.subscription.created', sub('incomplete'), 200);
  assert.equal((await me()).plus, true);
});

test('origin+ webhook: perks stop a little after an unrenewed period; other products, non-testers and old API shapes', async () => {
  await subEvent('customer.subscription.created', sub('active', { periodEnd: nowS() - 3 * DAY }));
  assert.equal((await me()).plus, false);                                    // past the 2-day grace
  await subEvent('customer.subscription.updated', sub('active', { periodEnd: nowS() - DAY }));
  assert.equal((await me()).plus, true);                                     // inside it
  await subEvent('customer.subscription.created', sub('active', { id: 'sub_x', product: 'something-else', uuid: 'a'.repeat(32) }));
  await subEvent('customer.subscription.created', sub('active', { id: 'sub_y', uuid: 'b'.repeat(32), name: 'Someone' }));   // test mode, not a tester
  assert.equal(env.DB.raw.prepare('SELECT COUNT(*) n FROM plus').get().n, 1);
  // Older Stripe API versions: the period on the subscription, the product expanded.
  const old = { ...sub('active', { id: 'sub_2' }), current_period_end: nowS() + 30 * DAY };
  old.items = { data: [{ price: { product: { id: 'origin-plus' } } }] };
  await subEvent('customer.subscription.created', old);
  assert.equal(env.DB.raw.prepare("SELECT period_end > 0 ok FROM plus WHERE subscription = 'sub_2'").get().ok, 1);
});

test('origin+ checkout completion grants nothing by itself; the subscription events do', async () => {
  await stripeEvent('checkout.session.completed', { id: 'cs_2', mode: 'subscription', payment_status: 'paid', metadata: { uuid: UUID, name: 'Will', plan: 'month' } });
  const m = await me();
  assert.equal(m.plus, false);
  assert.deepEqual(m.owned, []);
});

test('origin+: members pay 20% less in the store, worked out by the service', async () => {
  routes.push(['https://api.stripe.com/v1/checkout/sessions', { body: { id: 'cs_1', url: 'https://checkout.stripe.com/c/pay/cs_1' } }]);
  await subEvent('customer.subscription.created', sub('active'));
  await api('POST', '/v1/store/checkout', { uuid: DASHED, name: 'Will', items: ['cape-orbit', 'cape-origin'] });
  const sent = new URLSearchParams(calls[0].body.toString());
  assert.equal(sent.get('line_items[0][price_data][unit_amount]'), '799');   // 9.99 -> 7.99
  assert.equal(sent.get('line_items[1][price_data][unit_amount]'), '479');   // 5.99 -> 4.79
  assert.equal(sent.get('metadata[plus]'), '1');
  assert.match(sent.get('line_items[0][price_data][product_data][description]'), /Origin\+ 20% off/);
});

test('origin+ cape and badge: members wear the cape and show up for their badge; it hides when the membership ends', async () => {
  await subEvent('customer.subscription.created', sub('active'), 100);
  const token = await signIn();
  let r = await api('POST', '/v1/equip', { cape: 'cape-plus', head: null }, token);
  assert.equal(r.status, 200);
  assert.deepEqual((await r.json()).equipped, { ...BARE, cape: 'cape-plus' });
  const other = 'c'.repeat(32);
  env.STRIPE_TEST_PLAYERS += `,${other}`;
  await subEvent('customer.subscription.created', sub('active', { id: 'sub_3', uuid: other }));   // a member wearing nothing
  let batch = await (await api('POST', '/v1/players/equipped', { uuids: [UUID, other] })).json();
  assert.deepEqual(batch.players, {
    [UUID]: { ...BARE, cape: 'cape-plus', plus: true, origin: false },
    [other]: { ...BARE, plus: true, origin: false },
  });

  await subEvent('customer.subscription.deleted', sub('canceled'), 101);
  batch = await (await api('POST', '/v1/players/equipped', { uuids: [UUID] })).json();
  assert.deepEqual(batch.players, {});                                       // no cape shown, no badge
  assert.deepEqual((await me()).equipped, BARE);
  assert.equal((await api('POST', '/v1/equip', { cape: 'cape-plus', head: null }, token)).status, 403);
  // Joining again brings the saved cape straight back.
  await subEvent('customer.subscription.created', sub('active', { id: 'sub_4' }));
  assert.deepEqual((await me()).equipped, { ...BARE, cape: 'cape-plus' });
});

test('origin+ menu themes: members unlock every theme, nobody can buy one, and it hides when the membership ends', async () => {
  const themes = Object.keys((await import('../src/catalog.gen.js')).CATALOG).filter(id => id.startsWith('theme-'));
  assert.ok(themes.length >= 4);
  const c = await (await api('GET', '/v1/store/catalog')).json();
  for (const id of themes) assert.equal(c.items[id], undefined);              // not in the store's price list
  const token = await signIn();
  assert.equal((await api('POST', '/v1/equip', { theme: themes[0] }, token)).status, 403);
  await subEvent('customer.subscription.created', sub('active', { id: 'sub_th' }), 100);
  const m = await me();
  for (const id of themes) assert.ok(m.owned.includes(id));
  assert.equal((await api('POST', '/v1/equip', { theme: themes[0] }, token)).status, 200);
  assert.equal((await me()).equipped.theme, themes[0]);
  await subEvent('customer.subscription.deleted', sub('canceled', { id: 'sub_th' }), 101);
  assert.equal((await me()).equipped.theme, null);
  assert.ok(!(await me()).owned.includes(themes[0]));
});

// A chargeback on an Origin+ renewal: no `owned` rows to take back, so the payment
// is looked up to find the customer, whose membership ends here and at Stripe.
test('dispute: a chargeback on an Origin+ payment ends the membership and cancels it at Stripe, logged', async () => {
  await subEvent('customer.subscription.created', sub('active'));
  assert.equal((await me()).plus, true);
  routes.push(['https://api.stripe.com/v1/payment_intents/pi_inv', { body: { id: 'pi_inv', customer: 'cus_1', metadata: {} } }]);
  routes.push(['https://api.stripe.com/v1/subscriptions/sub_1', { body: { id: 'sub_1', status: 'canceled' } }]);
  const logged = [], error = console.error;
  console.error = (...a) => logged.push(a.join(' '));
  try {
    await stripeEvent('charge.dispute.created', { id: 'dp_2', charge: 'ch_inv', payment_intent: 'pi_inv' });
  } finally { console.error = error; }
  assert.equal((await me()).plus, false);
  assert.ok(calls.some(c => c.method === 'DELETE' && c.url.endsWith('/subscriptions/sub_1')));
  assert.match(logged.join('\n'), /DISPUTE dp_2 .*Origin\+ ended for .*cancelled at Stripe/);
  // A later "active" event (out of order, or before Stripe's own cancel) can't revive it.
  await subEvent('customer.subscription.updated', sub('active'), nowS() + 10);
  assert.equal((await me()).plus, false);
});

test("dispute: when Stripe can't be read (key without the permission), a REVIEW line says what to do", async () => {
  await subEvent('customer.subscription.created', sub('active'));
  routes.push(['https://api.stripe.com/v1/payment_intents/', { status: 403, body: { error: { code: 'permission' } } }]);
  const logged = [], error = console.error;
  console.error = (...a) => logged.push(a.join(' '));
  try {
    await stripeEvent('charge.dispute.created', { id: 'dp_3', payment_intent: 'pi_x' });
    await stripeEvent('charge.dispute.created', { id: 'dp_4' });
  } finally { console.error = error; }
  assert.match(logged[0], /DISPUTE dp_3 on pi_x: REVIEW: couldn't read the payment \(Stripe 403\)/);
  assert.match(logged[1], /DISPUTE dp_4 .*REVIEW/);
});

test('dispute: a failed Stripe cancel still ends the perks and says the subscription is still billing', async () => {
  await subEvent('customer.subscription.created', sub('active'));
  routes.push(['https://api.stripe.com/v1/payment_intents/pi_inv', { body: { id: 'pi_inv', customer: 'cus_1', metadata: {} } }]);
  routes.push(['https://api.stripe.com/v1/subscriptions/', { status: 403, body: {} }]);
  const logged = [], error = console.error;
  console.error = (...a) => logged.push(a.join(' '));
  try {
    await stripeEvent('charge.dispute.created', { id: 'dp_5', payment_intent: 'pi_inv' });
  } finally { console.error = error; }
  assert.equal((await me()).plus, false);
  assert.match(logged.join('\n'), /REVIEW: cancel sub_1 in the Stripe dashboard, it is still billing \(Stripe 403\)/);
});

// Cloudflare's rate limiter, faked: `limit` per key, counted per binding.
function fakeLimiter(limit) {
  const seen = new Map();
  return { keys: seen, limit: async ({ key }) => { seen.set(key, (seen.get(key) ?? 0) + 1); return { success: seen.get(key) <= limit }; } };
}
const fromIp = (ip, method, path, body) => handle(new Request(`https://svc.test${path}`, {
  method, headers: { 'Content-Type': 'application/json', 'CF-Connecting-IP': ip }, body: body && JSON.stringify(body),
}), env);

test('rate limits: public routes are limited per caller IP with a 429 the page can show; the webhook never is', async () => {
  env.LIMIT_STORE = fakeLimiter(2);
  env.LIMIT_LOOKUP = fakeLimiter(3);
  env.LIMIT_AUTH = fakeLimiter(1);
  env.LIMIT_PUBLIC = fakeLimiter(3);
  routes.push(['https://api.stripe.com/v1/checkout/sessions', { body: { id: 'cs_1', url: 'https://checkout.stripe.com/c/pay/cs_1' } }]);
  const buy = ip => fromIp(ip, 'POST', '/v1/store/checkout', { uuid: UUID, name: 'Will', items: ['halo-gold'] });
  assert.equal((await buy('1.1.1.1')).status, 200);
  assert.equal((await fromIp('1.1.1.1', 'POST', '/v1/store/redeem', { code: 'X' })).status !== 429, true);
  const slow = await buy('1.1.1.1');
  assert.equal(slow.status, 429);
  assert.equal(slow.headers.get('Retry-After'), '60');
  assert.match((await slow.json()).error, /Wait a minute/);
  assert.equal((await buy('2.2.2.2')).status, 200);                      // another network is not affected
  assert.equal(calls.filter(c => c.url.includes('checkout/sessions')).length, 2);   // the limited call never reached Stripe

  for (let i = 0; i < 2; i++) assert.equal((await fromIp('1.1.1.1', 'GET', `/v1/players/${UUID}`)).status, 200);
  assert.equal((await fromIp('1.1.1.1', 'POST', '/v1/players/equipped', { uuids: [UUID] })).status, 200);
  assert.equal((await fromIp('1.1.1.1', 'POST', '/v1/players/equipped', { uuids: [UUID] })).status, 429);
  assert.equal((await fromIp('1.1.1.1', 'POST', '/v1/auth', {})).status, 400);   // the body is checked once let through
  assert.equal((await fromIp('1.1.1.1', 'POST', '/v1/auth', {})).status, 429);

  assert.equal((await fromIp('1.1.1.1', 'GET', '/v1/downloads')).status, 200);
  assert.equal((await fromIp('1.1.1.1', 'POST', '/v1/downloads')).status, 200);
  assert.equal((await fromIp('1.1.1.1', 'GET', '/v1/diag/keys')).status, 200);
  for (const [m, p] of [['GET', '/v1/downloads'], ['POST', '/v1/downloads'], ['GET', '/v1/diag/keys']]) {
    assert.equal((await fromIp('1.1.1.1', m, p)).status, 429, `${m} ${p}`);
  }
  for (let i = 0; i < 5; i++) assert.equal((await fromIp('1.1.1.1', 'GET', '/v1/stats/online')).status, 200);

  // Unlimited: the catalog, Stripe's webhook, and every route when the binding is missing or fails.
  for (let i = 0; i < 5; i++) assert.equal((await fromIp('1.1.1.1', 'GET', '/v1/store/catalog')).status, 200);
  for (let i = 0; i < 5; i++) assert.equal((await paid(['cape-orbit'], `pi_r${i}`)).status, 200);
  env.LIMIT_LOOKUP = { limit: async () => { throw new Error('limiter down'); } };
  const error = console.error;
  console.error = () => {};
  try { assert.equal((await fromIp('1.1.1.1', 'GET', `/v1/players/${UUID}`)).status, 200); } finally { console.error = error; }
  delete env.LIMIT_STORE;
  assert.equal((await buy('1.1.1.1')).status, 200);
});

test('rate limits: an IPv6 caller is counted by its /64, so hopping addresses inside it changes nothing', async () => {
  env.LIMIT_STORE = fakeLimiter(1);
  const redeem = ip => fromIp(ip, 'POST', '/v1/store/redeem', { code: 'X' });
  assert.notEqual((await redeem('2001:db8:aa:bb::1')).status, 429);
  assert.equal((await redeem('2001:db8:aa:bb:9:9:9:9')).status, 429);
  assert.notEqual((await redeem('2001:db8:aa:cc::1')).status, 429);   // the next connection along
  assert.deepEqual([...env.LIMIT_STORE.keys.keys()], ['2001:db8:aa:bb::/64', '2001:db8:aa:cc::/64']);
});

test('rate limits: equip is limited per account, whatever network it comes from, and refuses before reading or writing', async () => {
  await own('cape-orbit');
  const token = await signIn();
  env.LIMIT_EQUIP = fakeLimiter(2);
  const wear = (body, ip, bearer = token) => handle(new Request('https://svc.test/v1/equip', {
    method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${bearer}`, 'CF-Connecting-IP': ip }, body: JSON.stringify(body),
  }), env);
  assert.equal((await wear({ cape: null }, '1.1.1.1', 'f'.repeat(64))).status, 401);   // no account: nobody's share is used
  assert.equal((await wear({ cape: 'cape-orbit' }, '1.1.1.1')).status, 200);
  assert.equal((await wear({ cape: 'cape-orbit' }, '2.2.2.2')).status, 200);
  const slow = await wear({ cape: null }, '3.3.3.3');
  assert.equal(slow.status, 429);
  assert.equal(slow.headers.get('Retry-After'), '60');
  assert.match((await slow.json()).error, /Wait a minute/);
  assert.deepEqual([...env.LIMIT_EQUIP.keys.entries()], [[UUID, 3]]);
  assert.equal((await (await api('GET', `/v1/players/${UUID}`)).json()).equipped.cape, 'cape-orbit');   // the refused one saved nothing
  env.LIMIT_EQUIP = { limit: async () => { throw new Error('limiter down'); } };
  const error = console.error;
  console.error = () => {};
  try { assert.equal((await wear({ cape: null }, '1.1.1.1')).status, 200); } finally { console.error = error; }
});

test('equip: saving what is already saved answers the same but writes nothing', async () => {
  await own('cape-orbit', 'halo-gold');
  const token = await signIn();
  const look = { cape: 'cape-orbit', head: 'halo-gold', adjust: { head: 1 } };
  const first = await (await api('POST', '/v1/equip', look, token)).json();
  env.DB.raw.prepare('UPDATE equipped SET at = 1').run();
  const again = await api('POST', '/v1/equip', look, token);
  assert.equal(again.status, 200);
  assert.deepEqual(await again.json(), first);
  const at = () => env.DB.raw.prepare('SELECT at FROM equipped').get().at;
  assert.equal(at(), 1);
  await api('POST', '/v1/equip', { adjust: { head: 1.5 } }, token);   // only a nudge: still a change
  assert.notEqual(at(), 1);
});

test('rate limits: wrangler.toml binds the five limiters the code reads, with the documented limits', () => {
  const toml = readFileSync(new URL('../wrangler.toml', import.meta.url), 'utf8');
  const blocks = toml.split('[[ratelimits]]').slice(1).map(b => ({
    name: b.match(/name = "(\w+)"/)?.[1], limit: Number(b.match(/limit = (\d+)/)?.[1]), period: Number(b.match(/period = (\d+)/)?.[1]),
    ns: b.match(/namespace_id = "(\d+)"/)?.[1],
  }));
  assert.deepEqual(blocks.map(b => [b.name, b.limit, b.period]),
    [['LIMIT_STORE', 10, 60], ['LIMIT_LOOKUP', 120, 60], ['LIMIT_AUTH', 20, 60], ['LIMIT_PUBLIC', 120, 60], ['LIMIT_EQUIP', 60, 60]]);
  assert.equal(new Set(blocks.map(b => b.ns)).size, 5);   // separate counters
});

// wrangler runs with the Cloudflare API token: an exact version everywhere, the same one.
test('ci: every wrangler that gets the Cloudflare token is the same exact version', () => {
  const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
  const workflow = read('../../../.github/workflows/cosmetics-service.yml');
  const script = read('../scripts/store-mojang-keys.sh');
  const pinned = workflow.match(/^ {2}WRANGLER: (wrangler@\S+)$/m)?.[1];
  assert.match(pinned ?? '', /^wrangler@\d+\.\d+\.\d+$/);
  assert.ok(script.includes(`\${WRANGLER:-${pinned}}`));
  // Every npx call runs that pinned wrangler, never a bare or ranged one.
  const runs = [workflow, script].flatMap(text => [...text.matchAll(/npx --yes (\S+)/g)].map(m => m[1]));
  assert.ok(runs.length >= 4);
  for (const run of runs) assert.ok(run === '"$WRANGLER"' || run === `"\${WRANGLER:-${pinned}}"`, run);
});
