import assert from 'node:assert';
import worker, { mintFreeKey, normalizeNumber, validE164 } from '../dist/worker.js';

let upstreamCalls = 0;
globalThis.fetch = async (url, opts) => {
  upstreamCalls++;
  const body = JSON.parse(opts.body);
  return new Response(JSON.stringify({
    ok: true,
    phone: { number: body.number, country: 'United States' },
    result: { status: 'not_banned', isBanned: false, isNeedOfficialWa: false },
  }), { status: 200, headers: { 'content-type': 'application/json' } });
};

const env = { INTERNAL_API_KEY: 'test-internal', API_KEY_SECRET: 'test-secret', FREE_DAILY_LIMIT: '3', FREE_BURST_LIMIT: '10' };
const req = (path, opts = {}) => new Request('https://api.venomtechwrld.name.ng' + path, opts);
const post = (path, body, headers = {}) => req(path, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
let passed = 0;
const ok = (name, cond) => { assert(cond, name); passed++; console.log('ok -', name); };

// docs / health / openapi, no key
let r = await worker.fetch(req('/'), env);
let html = await r.text();
ok('docs 200 html', r.status === 200 && html.includes('Ban Checker API'));
ok('docs only current api link', html.includes('https://api.venomtechwrld.name.ng/check/status') && !html.includes('manus') && !html.includes('catalog') && !html.includes('700 endpoints'));
ok('docs synced emails', html.includes('api@venomtechwrld.name.ng') && html.includes('support@venomtechwrld.name.ng'));
r = await worker.fetch(req('/health'), env);
ok('health no key', r.status === 200 && (await r.json()).ok === true);
r = await worker.fetch(req('/openapi.json'), env);
ok('openapi only check+health', r.status === 200 && Object.keys((await r.json()).paths).length === 2);

// old 700 catalog routes gone
for (const p of ['/catalog', '/catalog.json', '/ai/advanced?text=hi', '/search/lyrics', '/download/tiktok', '/nope']) {
  r = await worker.fetch(req(p), env);
  const d = await r.json();
  ok(`404 JSON ${p}`, r.status === 404 && d.ok === false && d.code === 'not_found');
}

// auth gates
r = await worker.fetch(post('/check/status', { number: '+1234567890' }), env);
ok('no key 401', r.status === 401 && (await r.json()).code === 'api_key_required');
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-api-key': 'vbc_free_bad.bad' }), env);
ok('bad key 403', r.status === 403 && (await r.json()).code === 'api_key_invalid');
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-venom-internal-key': 'wrong' }), env);
ok('bad internal 403', r.status === 403);

// mint via internal endpoint, then check with free key
r = await worker.fetch(post('/internal/keys', { subject: 'tg:123' }), env);
ok('mint without internal 404', r.status === 404);
r = await worker.fetch(post('/internal/keys', { subject: 'tg:123' }, { 'x-venom-internal-key': 'test-internal' }), env);
const minted = await r.json();
ok('mint free key', r.status === 200 && minted.apiKey.startsWith('vbc_free_') && minted.dailyLimit === 3);

r = await worker.fetch(post('/check/status', { number: '+1 (234) 801-2345' }, { 'x-api-key': minted.apiKey }), env);
let d = await r.json();
ok('free key POST check', r.status === 200 && d.ok === true && d.banStatus === 'not_banned' && 'full' in d);
ok('rate headers', r.headers.get('x-ratelimit-limit') === '3' && r.headers.get('x-ratelimit-remaining') === '2');
r = await worker.fetch(req('/check/status?number=%2B1234567890', { headers: { authorization: 'Bearer ' + minted.apiKey } }), env);
ok('free key GET bearer check', r.status === 200);
r = await worker.fetch(post('/check/status', { number: '123' }, { 'x-api-key': minted.apiKey }), env);
ok('invalid number 400', r.status === 400 && (await r.json()).code === 'invalid_number');

// daily limit = 3 successful checks for this key (2 used, 1 more, then 429)
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-api-key': minted.apiKey }), env);
ok('third check ok', r.status === 200);
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-api-key': minted.apiKey }), env);
d = await r.json();
ok('daily limit 429', r.status === 429 && d.code === 'rate_limited' && r.headers.get('retry-after'));

// internal bypass: no daily limit, website path
for (let i = 0; i < 5; i++) {
  r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-venom-internal-key': 'test-internal' }), env);
  assert(r.status === 200, 'internal check ' + i);
}
ok('internal unlimited daily', true);

// expired + revoked keys
const expired = await mintFreeKey(env, { subject: 'old', days: 1 });
const envRevoked = { ...env, REVOKED_KEY_IDS: 'old' };
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-api-key': expired.apiKey }), envRevoked);
ok('revoked key 403', r.status === 403);

// unconfigured secret fails closed for external, internal still works
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-api-key': minted.apiKey }), { INTERNAL_API_KEY: 'test-internal' });
ok('no secret 503 external', r.status === 503);
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { 'x-venom-internal-key': 'test-internal' }), { INTERNAL_API_KEY: 'test-internal' });
ok('no secret internal ok', r.status === 200);

// method + helpers
r = await worker.fetch(req('/check/status', { method: 'DELETE' }), env);
ok('DELETE 405', r.status === 405);
ok('normalize', normalizeNumber('00 234 801 234 5678') === '+1234567890' && validE164('+1234567890') && !validE164('123'));
ok('upstream called only for real checks', upstreamCalls === 3 + 5 + 1);

console.log(`\n${passed} tests passed`);
