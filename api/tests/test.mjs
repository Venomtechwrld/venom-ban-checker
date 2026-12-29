import assert from 'node:assert';
import worker, { normalizeNumber, validE164 } from '../dist/worker.js';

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

const env = { IP_BURST_LIMIT: '5', NUMBER_BURST_LIMIT: '10' };
const req = (path, opts = {}) => new Request('https://api.venomtechwrld.name.ng' + path, opts);
const post = (path, body, headers = {}) => req(path, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
let passed = 0;
const ok = (name, cond) => { assert(cond, name); passed++; console.log('ok -', name); };

// docs / health / openapi — completely free, no API key
let r = await worker.fetch(req('/'), env);
let html = await r.text();
ok('docs 200 html', r.status === 200 && html.includes('Ban Checker API'));
ok('docs free no api key', html.includes('completely free') && html.includes('No API key') && !html.includes('YOUR_API_KEY') && !html.includes('x-api-key') && !html.includes('api_key_required'));
ok('docs only current api link', html.includes('https://api.venomtechwrld.name.ng/check/status') && !html.includes('manus') && !html.includes('catalog') && !html.includes('700 endpoints'));
ok('docs synced emails', html.includes('api@venomtechwrld.name.ng') && html.includes('support@venomtechwrld.name.ng'));
r = await worker.fetch(req('/health'), env);
ok('health free', r.status === 200 && (await r.json()).ok === true);
r = await worker.fetch(req('/openapi.json'), env);
const spec = await r.json();
ok('openapi only check+health, no security', r.status === 200 && Object.keys(spec.paths).length === 2 && !JSON.stringify(spec).includes('apiKey') && !JSON.stringify(spec).includes('security'));

// old 700 catalog + key minting routes gone
for (const p of ['/catalog', '/catalog.json', '/ai/advanced?text=hi', '/search/lyrics', '/download/tiktok', '/internal/keys', '/nope']) {
  r = await worker.fetch(req(p), env);
  const d = await r.json();
  ok(`404 JSON ${p}`, r.status === 404 && d.ok === false && d.code === 'not_found');
}

// check with NO key at all — POST and GET
r = await worker.fetch(post('/check/status', { number: '+1 (234) 801-2345' }), env);
let d = await r.json();
ok('no-key POST check free', r.status === 200 && d.ok === true && d.banStatus === 'not_banned' && 'full' in d);
ok('rate headers', r.headers.get('x-ratelimit-limit') === '5' && r.headers.get('x-ratelimit-remaining') === '4');
r = await worker.fetch(req('/check/status?number=%2B1234567890'), env);
ok('no-key GET check free', r.status === 200);
r = await worker.fetch(post('/check/status', { number: '123' }), env);
ok('invalid number 400', r.status === 400 && (await r.json()).code === 'invalid_number');

// per-IP fair-use limit = 5/min (3 used incl. invalid? invalid returns before limit; 2 used)
for (let i = 0; i < 3; i++) {
  r = await worker.fetch(post('/check/status', { number: '+1234567890' }), env);
  assert(r.status === 200, 'within ip limit ' + i);
}
ok('within per-IP limit', true);
r = await worker.fetch(post('/check/status', { number: '+1234567890' }), env);
d = await r.json();
ok('per-IP limit 429', r.status === 429 && d.code === 'rate_limited' && r.headers.get('retry-after'));

// different IP still free; per-number limit applies across IPs
r = await worker.fetch(post('/check/status', { number: '+19876543210' }, { 'cf-connecting-ip': '203.0.113.9' }), env);
ok('other IP free', r.status === 200);

// method + helpers
r = await worker.fetch(req('/check/status', { method: 'DELETE' }), env);
ok('DELETE 405', r.status === 405);
ok('normalize', normalizeNumber('00 234 801 234 5678') === '+2348012345678' && validE164('+1234567890') && !validE164('123'));
ok('upstream called only for real checks', upstreamCalls === 6);

console.log(`\n${passed} tests passed`);
