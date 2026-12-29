import test from 'node:test';
import assert from 'node:assert';
import worker, { __clearCachesForTests } from '../worker.js';

const b64u = bytes => Buffer.from(bytes).toString('base64url');
const enc = value => b64u(Buffer.from(JSON.stringify(value), 'utf8'));
class MemoryKV {
  constructor() { this.map = new Map(); }
  async get(key, type) { const v = this.map.get(key); return type === 'json' && v ? JSON.parse(v) : v || null; }
  async put(key, value) { this.map.set(key, value); }
}
const SECRET = 'test-bot-sync-secret';

async function setup() {
  __clearCachesForTests();
  const keyPair = await crypto.subtle.generateKey(
    { name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' },
    true, ['sign', 'verify']);
  const jwk = await crypto.subtle.exportKey('jwk', keyPair.publicKey);
  const now = Math.floor(Date.now() / 1000);
  const unsigned = `${enc({ alg: 'RS256', kid: 'test-key', typ: 'JWT' })}.${enc({
    iss: 'https://oauth.telegram.org', aud: 8814155035, sub: 'opaque', id: 424242,
    name: 'Sync User', preferred_username: 'syncuser', picture: 'https://example.com/p.jpg',
    iat: now, exp: now + 3600,
  })}`;
  const sig = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', keyPair.privateKey, new TextEncoder().encode(unsigned));
  const token = `${unsigned}.${b64u(new Uint8Array(sig))}`;
  const env = { SESSION_SECRET: 'session-secret', ACCOUNT_KV: new MemoryKV(), BOT_DATA_SECRET: SECRET };
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async url => {
    const href = String(url);
    if (href.includes('jwks.json')) return Response.json({ keys: [{ ...jwk, kid: 'test-key', alg: 'RS256' }] });
    if (href.includes('api.venomtechwrld.name.ng/check/status')) {
      return Response.json({ ok: true, number: '+1234567890', country: 'NG', banStatus: 'active', full: { phone: { e164: '+1234567890', country: 'NG' }, result: { status: 'active', isBanned: false } } });
    }
    throw new Error(`unexpected fetch ${href}`);
  };
  const login = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/telegram', {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ id_token: token }),
  }), env);
  assert.equal(login.status, 200);
  const cookie = login.headers.get('set-cookie').split(';')[0];
  return { env, cookie, restore: () => { globalThis.fetch = originalFetch; } };
}
const botSync = (env, body, secret = SECRET, path = '/api/internal/bot-sync') => worker.fetch(
  new Request(`https://check.venomtechwrld.name.ng${path}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: `Bearer ${secret}` },
    body: JSON.stringify(body),
  }), env);
const snapshot = (over = {}) => ({
  telegramId: '424242',
  profile: { id: '424242', name: 'Sync User', username: 'syncuser', picture: '' },
  settings: { theme: 'gold', language: 'fr', notifyUnban: true, saveResults: true },
  history: [{ number: '+14155552671', status: 'banned', checkedAt: 1700000000000 }],
  totalSearches: 7,
  watches: [],
  ackEventIds: [],
  ...over,
});

test('bot-sync rejects wrong secret and bad telegram id', async () => {
  const { env, restore } = await setup();
  try {
    assert.equal((await botSync(env, snapshot(), 'wrong')).status, 401);
    assert.equal((await botSync(env, snapshot({ telegramId: 'abc' }))).status, 400);
  } finally { restore(); }
});

test('bot-sync alias route /api/bot-sync works and still requires secret', async () => {
  const { env, restore } = await setup();
  try {
    assert.equal((await botSync(env, snapshot(), 'wrong', '/api/bot-sync')).status, 401);
    const pushed = await botSync(env, snapshot(), SECRET, '/api/bot-sync');
    assert.equal(pushed.status, 200);
    assert.deepEqual((await pushed.json()).pendingEvents, []);
  } finally { restore(); }
});

test('bot snapshot shows on website: history, total, settings, picture kept', async () => {
  const { env, cookie, restore } = await setup();
  try {
    const pushed = await botSync(env, snapshot());
    assert.equal(pushed.status, 200);
    assert.deepEqual((await pushed.json()).pendingEvents, []);
    const me = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me.botAvailable, true);
    assert.equal(me.account.history.length, 1);
    assert.equal(me.account.history[0].number, '+14155552671');
    assert.equal(me.account.history[0].status, 'banned');
    assert.equal(me.account.totalSearches, 7);
    assert.equal(me.account.settings.language, 'fr');
    assert.equal(me.account.settings.notifyUnban, true);
    assert.equal(me.user.picture, 'https://example.com/p.jpg');
    assert.equal(me.account.sources.bot, true);
  } finally { restore(); }
});

test('website check queues for bot history, ack clears it, totals follow', async () => {
  const { env, cookie, restore } = await setup();
  try {
    await botSync(env, snapshot());
    const check = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/status-check', {
      method: 'POST', headers: { cookie, 'content-type': 'application/json' },
      body: JSON.stringify({ number: '+1234567890' }),
    }), env)).json();
    assert.equal(check.savedToAccount, true);
    assert.equal(check.botSyncQueued, true);

    const pull = await (await botSync(env, snapshot())).json();
    assert.equal(pull.pendingEvents.length, 1);
    assert.equal(pull.pendingEvents[0].type, 'check');
    assert.equal(pull.pendingEvents[0].entry.number, '+1234567890');
    assert.equal(pull.pendingEvents[0].entry.status, 'active');
    // Website history already shows both, total = bot 7 + 1 pending.
    const me = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me.account.history.length, 2);
    assert.equal(me.account.totalSearches, 8);
    assert.equal(me.account.sync.pendingBotEvents, 1);

    // Bot imports it (history now includes it, total 8) and acks.
    const acked = await (await botSync(env, snapshot({
      history: [
        { number: '+1234567890', status: 'active', checkedAt: pull.pendingEvents[0].entry.checkedAt },
        { number: '+14155552671', status: 'banned', checkedAt: 1700000000000 },
      ],
      totalSearches: 8,
      ackEventIds: [pull.pendingEvents[0].id],
    }))).json();
    assert.deepEqual(acked.pendingEvents, []);
    const me2 = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me2.account.history.length, 2); // deduped, not doubled
    assert.equal(me2.account.totalSearches, 8);
    assert.equal(me2.account.sync.pendingBotEvents, 0);
  } finally { restore(); }
});

test('website settings queue wins until bot acks, then bot settings sync back', async () => {
  const { env, cookie, restore } = await setup();
  try {
    await botSync(env, snapshot());
    const saved = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/account/settings', {
      method: 'POST', headers: { cookie, 'content-type': 'application/json' },
      body: JSON.stringify({ settings: { theme: 'rose', language: 'es', notifyUnban: false, saveResults: true } }),
    }), env)).json();
    assert.equal(saved.botSyncQueued, true);

    // Bot pushes its older settings; queued website change must not be lost.
    const pull = await (await botSync(env, snapshot())).json();
    assert.equal(pull.pendingEvents.length, 1);
    assert.equal(pull.pendingEvents[0].type, 'settings');
    assert.equal(pull.pendingEvents[0].settings.language, 'es');
    const me = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me.account.settings.language, 'es');
    assert.equal(me.account.settings.theme, 'dark'); // legacy Rose migrates to Dark

    // Bot applies + acks with the new settings in its snapshot.
    await botSync(env, snapshot({
      settings: { theme: 'rose', language: 'es', notifyUnban: false, saveResults: true },
      ackEventIds: [pull.pendingEvents[0].id],
    }));
    const me2 = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me2.account.settings.language, 'es');
    assert.equal(me2.account.settings.theme, 'dark');
    assert.equal(me2.account.sync.pendingBotEvents, 0);
  } finally { restore(); }
});

test('sync-requests queue requires secret and acks', async () => {
  __clearCachesForTests();
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: 'sync-secret', ACCOUNT_KV: new MemoryKV() };
  await env.ACCOUNT_KV.put('sync-requests', JSON.stringify([{ telegramId: '12345', requestedAt: Date.now() }]));
  const bad = await worker.fetch(new Request('https://x/api/internal/sync-requests'), env);
  assert.equal(bad.status, 401);
  const ok = await worker.fetch(new Request('https://x/api/internal/sync-requests', { headers: { authorization: 'Bearer sync-secret' } }), env);
  assert.equal((await ok.json()).requests.length, 1);
  const ack = await worker.fetch(new Request('https://x/api/internal/sync-requests', { method: 'POST', headers: { authorization: 'Bearer sync-secret', 'content-type': 'application/json' }, body: JSON.stringify({ ackIds: ['12345'] }) }), env);
  assert.equal((await ack.json()).requests.length, 0);
});


test('website check queues deduped owner notification; guest fallback too; ack clears', async () => {
  const { env, cookie, restore } = await setup();
  try {
    const headers = { 'content-type': 'application/json', cookie, 'user-agent': 'Mozilla/5.0 (Linux; Android 14) Chrome/120 Mobile Safari/537.36', 'accept-language': 'en-NG,en;q=0.9', referer: 'https://example.com/page?secret=1' };
    const body = JSON.stringify({ number: '+1234567890', eventId: 'website-check:test-1' });
    const checked = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/status-check', { method: 'POST', headers, body }), env);
    assert.equal(checked.status, 200);
    assert.equal((await checked.json()).ownerNotified, true);
    // Same event via check-record (direct fallback path) must not duplicate.
    const recorded = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/account/check-record', {
      method: 'POST', headers,
      body: JSON.stringify({ number: '+1234567890', eventId: 'website-check:test-1', data: { ok: true, number: '+1234567890', country: 'NG', banStatus: 'active' } }),
    }), env);
    assert.equal(recorded.status, 200);
    // Guest check-record queues its own notification.
    const guest = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/account/check-record', {
      method: 'POST', headers: { ...headers, cookie: '' },
      body: JSON.stringify({ number: '+14155552671', eventId: 'website-check:test-2', data: { ok: true, number: '+14155552671', country: 'US', banStatus: 'banned', banType: 'permanent', canAppeal: false } }),
    }), env);
    assert.equal(guest.status, 200);
    assert.equal((await guest.clone().json()).ownerNotified, true);
    const pull = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/owner-notifications', { headers: { authorization: `Bearer ${SECRET}` } }), env);
    const pulled = await pull.json();
    assert.equal(pulled.notifications.length, 2);
    assert.equal(pulled.notifications[0].user.username, 'syncuser');
    assert.equal(pulled.notifications[0].browser.os, 'Android');
    assert.equal(pulled.notifications[0].browser.referrer, 'https://example.com/page');
    assert.equal(pulled.notifications[1].user, null);
    assert.equal(pulled.notifications[1].banType, 'permanent');
    assert.equal(JSON.stringify(pulled).includes('secret=1'), false);
    const bad = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/owner-notifications', { headers: { authorization: 'Bearer wrong' } }), env);
    assert.equal(bad.status, 401);
    const ack = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/owner-notifications', {
      method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${SECRET}` },
      body: JSON.stringify({ ackIds: pulled.notifications.map(n => n.id) }),
    }), env);
    assert.deepEqual((await ack.json()).notifications, []);
  } finally { restore(); }
});

test('broken ACCOUNT_KV reports ownerNotifyError and internal pull 503, not 500', async () => {
  __clearCachesForTests();
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: SECRET, ACCOUNT_KV: { async get() { throw new Error('kv down'); }, async put() { throw new Error('kv down'); } } };
  const recorded = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/account/check-record', {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ number: '+1234567890', eventId: 'website-check:kv-1', data: { ok: true, number: '+1234567890', country: 'NG', banStatus: 'active' } }),
  }), env);
  const body = await recorded.json();
  assert.equal(body.ownerNotified, false);
  assert.equal(body.ownerNotifyError, 'account_storage_error');
  const pull = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/owner-notifications', { headers: { authorization: `Bearer ${SECRET}` } }), env);
  assert.equal(pull.status, 503);
  assert.equal((await pull.json()).error, 'account_storage_error');
});

test('corrupted KV values do not break sync; true total 791 preserved', async () => {
  const { env, cookie, restore } = await setup();
  try {
    env.ACCOUNT_KV.map.set('sync-requests', 'not-json{{{');
    env.ACCOUNT_KV.map.set('owner-notifications', 'broken');
    const history = Array.from({length:500},(_,i)=>({number:'+1234567890',status:'active',checkedAt:1700000000000+i}));
    const pushed = await botSync(env, snapshot({history,totalSearches:791}));
    assert.equal(pushed.status,200);
    const me = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me',{headers:{cookie}}),env)).json();
    assert.equal(me.account.totalSearches,791);
    assert.equal(me.account.history.length,10);
    const reqs = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/sync-requests',{headers:{authorization:`Bearer ${SECRET}`}}),env);
    assert.equal(reqs.status,200);
    const notes = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/owner-notifications',{headers:{authorization:`Bearer ${SECRET}`}}),env);
    assert.equal(notes.status,200);
  } finally { restore(); }
});

test('RATE KV is primary with prefixed keys when ACCOUNT_KV is broken', async () => {
  __clearCachesForTests();
  const broken = { async get() { throw new Error('kv down'); }, async put() { throw new Error('kv down'); } };
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: SECRET, ACCOUNT_KV: broken, RATE: new MemoryKV() };
  const recorded = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/account/check-record', {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ number: '+1234567890', eventId: 'website-check:rate-1', data: { ok: true, number: '+1234567890', country: 'NG', banStatus: 'active' } }),
  }), env);
  const body = await recorded.json();
  assert.equal(body.ownerNotified, true);
  assert.equal(body.ownerNotifyError, null);
  // Stored under a prefixed key so it cannot collide with rate-limit keys.
  assert.ok(env.RATE.map.has('venom-check:queues-v2'));
  assert.equal(env.RATE.map.has('owner-notifications'), false);
  const pull = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/owner-notifications', { headers: { authorization: `Bearer ${SECRET}` } }), env);
  assert.equal(pull.status, 200);
  assert.equal((await pull.json()).notifications.length, 1);
  const ack = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/internal/owner-notifications', {
    method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${SECRET}` },
    body: JSON.stringify({ ackIds: ['website-check:rate-1'] }),
  }), env);
  assert.deepEqual((await ack.json()).notifications, []);
});

test('bot-sync account/snapshot stored in RATE prefixed when ACCOUNT_KV broken', async () => {
  const { env, cookie, restore } = await setup();
  try {
    env.RATE = new MemoryKV();
    env.ACCOUNT_KV = { async get() { throw new Error('kv down'); }, async put() { throw new Error('kv down'); } };
    const pushed = await botSync(env, snapshot({ totalSearches: 791 }));
    assert.equal(pushed.status, 200);
    assert.ok(env.RATE.map.has('venom-check:account:424242'));
    const me = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me.storageAvailable, true);
    assert.equal(me.account.totalSearches, 791);
    assert.equal(me.account.history.length, 1);
  } finally { restore(); }
});

test('legacy ACCOUNT_KV account data still migrates via account read', async () => {
  const { env, cookie, restore } = await setup();
  try {
    // Account lives only in legacy ACCOUNT_KV; RATE starts empty.
    env.RATE = new MemoryKV();
    const me = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me.ok, true);
    assert.equal(me.user.username, 'syncuser');
  } finally { restore(); }
});

test('storage diagnostic detail is safe when both bindings throw', async () => {
  __clearCachesForTests();
  const broken = { async get() { throw new Error('boom Bearer abc123secret https://example.com/x?token=abc'); }, async put() { throw new Error('boom'); } };
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: SECRET, ACCOUNT_KV: broken, RATE: broken };
  const pull = await worker.fetch(new Request('https://x/api/internal/owner-notifications', { headers: { authorization: `Bearer ${SECRET}` } }), env);
  assert.equal(pull.status, 503);
  const body = await pull.json();
  assert.equal(body.error, 'account_storage_error');
  assert.match(body.detail, /RATE:/);
  assert.equal(body.detail.includes('ACCOUNT_KV:'), false); // no fallback double-read
  assert.equal(body.detail.includes('abc123secret'), false);
  assert.equal(body.detail.includes('example.com'), false);
});

class CountingKV extends MemoryKV {
  constructor() { super(); this.reads = 0; this.writes = 0; }
  async get(key, type) { this.reads += 1; return super.get(key, type); }
  async put(key, value) { this.writes += 1; return super.put(key, value); }
}

test('auth/me without session does zero KV reads', async () => {
  const kv = new CountingKV();
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: SECRET, RATE: kv, ACCOUNT_KV: kv };
  const res = await worker.fetch(new Request('https://x/api/auth/me'), env);
  assert.equal(res.status, 401);
  assert.equal(kv.reads, 0);
});

test('combined internal pull returns and acks both queues in one call', async () => {
  __clearCachesForTests();
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: SECRET, RATE: new MemoryKV(), ACCOUNT_KV: new MemoryKV() };
  await env.RATE.put('venom-check:sync-requests', JSON.stringify([{ telegramId: '12345', requestedAt: Date.now() }]));
  await env.RATE.put('venom-check:owner-notifications', JSON.stringify([{ id: 'n1', number: '+1234567890' }]));
  const bad = await worker.fetch(new Request('https://x/api/internal/pull'), env);
  assert.equal(bad.status, 401);
  const pull = await (await worker.fetch(new Request('https://x/api/internal/pull', { headers: { authorization: `Bearer ${SECRET}` } }), env)).json();
  assert.equal(pull.requests.length, 1);
  assert.equal(pull.notifications.length, 1);
  const ack = await (await worker.fetch(new Request('https://x/api/internal/pull', {
    method: 'POST', headers: { authorization: `Bearer ${SECRET}`, 'content-type': 'application/json' },
    body: JSON.stringify({ ackRequestIds: ['12345'], ackNotificationIds: ['n1'] }),
  }), env)).json();
  assert.deepEqual(ack.requests, []);
  assert.deepEqual(ack.notifications, []);
});

test('queue reads never double-read legacy ACCOUNT_KV when RATE reachable', async () => {
  __clearCachesForTests();
  const rate = new CountingKV(); const legacy = new CountingKV();
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: SECRET, RATE: rate, ACCOUNT_KV: legacy };
  const pull = await worker.fetch(new Request('https://x/api/internal/pull', { headers: { authorization: `Bearer ${SECRET}` } }), env);
  assert.equal(pull.status, 200);
  assert.equal(rate.reads, 3); // queues-v2 + one-time legacy migration (2 keys), then 1 read/pull
  assert.equal(legacy.reads, 0);
});

test('repeated auth/me is served from isolate cache (no extra KV reads)', async () => {
  const { env, cookie, restore } = await setup();
  try {
    await botSync(env, snapshot());
    const counting = new CountingKV();
    counting.map = env.ACCOUNT_KV.map;
    env.RATE = counting; delete env.ACCOUNT_KV;
    // First read populates cache (legacy fallback allowed once for account).
    const me1 = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
    assert.equal(me1.account.totalSearches, 7);
    const readsAfterFirst = counting.reads;
    for (let i = 0; i < 5; i++) {
      const me = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env)).json();
      assert.equal(me.account.totalSearches, 7);
    }
    assert.equal(counting.reads, readsAfterFirst);
  } finally { restore(); }
});

test('unchanged bot-sync snapshot costs zero KV writes', async () => {
  const { env, restore } = await setup();
  try {
    await botSync(env, snapshot());
    const counting = new CountingKV(); counting.map = env.ACCOUNT_KV.map; env.RATE = counting; delete env.ACCOUNT_KV;
    // Move account to RATE-prefixed key as live storage does.
    counting.map.set('venom-check:account:424242', counting.map.get('account:424242'));
    __clearCachesForTests();
    const res = await botSync(env, snapshot());
    assert.equal(res.status, 200);
    assert.equal(counting.writes, 0);
  } finally { restore(); }
});

test('CAPTCHA config/verify path uses zero KV operations', async () => {
  __clearCachesForTests();
  const kv = new CountingKV();
  const env = { SESSION_SECRET: 's', BOT_DATA_SECRET: SECRET, RATE: kv, ACCOUNT_KV: kv, TURNSTILE_SITE_KEY: 'site', TURNSTILE_SECRET: 'secret' };
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async url => String(url).includes('siteverify')
    ? Response.json({ success: true }) : Promise.reject(new Error('unexpected'));
  try {
    const config = await worker.fetch(new Request('https://x/api/config'), env);
    assert.equal(config.status, 200);
    const verify = await worker.fetch(new Request('https://x/api/antibot/verify', {
      method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ turnstileToken: 'token' }),
    }), env);
    assert.equal(verify.status, 200);
    assert.match(verify.headers.get('set-cookie') || '', /venom_antibot_passed=/);
    const cookie = (verify.headers.get('set-cookie') || '').split(';')[0];
    const config2 = await (await worker.fetch(new Request('https://x/api/config', { headers: { cookie } }), env)).json();
    assert.equal(config2.antiBotPassed, true);
    assert.equal(config2.turnstileSiteKey, '');
    assert.equal(kv.reads, 0);
    assert.equal(kv.writes, 0);
  } finally { globalThis.fetch = originalFetch; }
});
