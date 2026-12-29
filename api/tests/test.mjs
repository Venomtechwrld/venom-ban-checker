import assert from 'node:assert';
import worker, { normalizeNumber, validE164 } from '../dist/worker.js';

let upstreamCalls = 0; let resendCalls = 0; let lastEmail = null;
globalThis.fetch = async (url, opts = {}) => {
  const u = String(url);
  if (u.startsWith('https://api.resend.com/')) { resendCalls++; lastEmail = JSON.parse(opts.body); return new Response(JSON.stringify({ id: 'test' }), { status: 200 }); }
  if (u.startsWith('https://oauth2.googleapis.com/token')) return new Response(JSON.stringify({ access_token: 'test-token' }), { status: 200 });
  if (u.startsWith('https://openidconnect.googleapis.com/')) return new Response(JSON.stringify({ sub: '123', email: 'dev@example.com', email_verified: true, name: 'Dev User' }), { status: 200 });
  upstreamCalls++;
  const body = JSON.parse(opts.body);
  return new Response(JSON.stringify({
    ok: true,
    phone: { number: body.number, country: 'United States' },
    result: { status: 'not_banned', isBanned: false, isNeedOfficialWa: false },
  }), { status: 200, headers: { 'content-type': 'application/json' } });
};

const env = { IP_BURST_LIMIT: '5', NUMBER_BURST_LIMIT: '10', KEY_BURST_LIMIT: '50', SESSION_SECRET: 'test-secret-not-real', GOOGLE_CLIENT_ID: 'test-client-id', GOOGLE_CLIENT_SECRET: 'test-client-secret', RESEND_API_KEY: 'test-resend-key' };
const req = (path, opts = {}) => new Request('https://api.venomtechwrld.name.ng' + path, opts);
const post = (path, body, headers = {}) => req(path, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
let passed = 0;
const ok = (name, cond) => { assert(cond, name); passed++; console.log('ok -', name); };

// docs / health / openapi — completely free, no API key
let r = await worker.fetch(req('/'), env);
let html = await r.text();
ok('docs 200 html', r.status === 200 && html.includes('Ban Checker API'));
ok('docs free optional key', html.includes('completely free') && html.includes('No key required') && html.includes('free API key') && html.includes('/dashboard') && !html.includes('api_key_required'));
ok('docs only current api link', html.includes('https://api.venomtechwrld.name.ng/check/status') && !html.includes('manus') && !html.includes('catalog') && !html.includes('700 endpoints'));
ok('docs synced emails', html.includes('api@venomtechwrld.name.ng') && html.includes('support@venomtechwrld.name.ng'));
r = await worker.fetch(req('/health'), env);
ok('health free', r.status === 200 && (await r.json()).ok === true);
r = await worker.fetch(req('/openapi.json'), env);
const spec = await r.json();
ok('openapi check+health, optional key security', r.status === 200 && Object.keys(spec.paths).length === 2 && JSON.stringify(spec).includes('freeApiKey'));

// old 700 catalog + key minting routes gone
for (const p of ['/catalog', '/catalog.json', '/ai/advanced?text=hi', '/search/lyrics', '/download/tiktok', '/nope']) {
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

// dashboard sign-in page (signed out)
r = await worker.fetch(req('/dashboard'), env);
html = await r.text();
ok('dashboard sign-in google+email', r.status === 200 && html.includes('Continue with Google') && html.includes('6-digit code') && html.includes('#2563eb'));

// google oauth start redirect + state cookie
r = await worker.fetch(req('/auth/google'), env);
ok('google start 302', r.status === 302 && r.headers.get('location').includes('accounts.google.com') && r.headers.get('location').includes(encodeURIComponent('https://api.venomtechwrld.name.ng/auth/google/callback')));
const stateCookie = r.headers.get('set-cookie').split(';')[0];
const state = decodeURIComponent(stateCookie.split('=')[1]);
r = await worker.fetch(req('/auth/google/callback?code=test-code&state=' + encodeURIComponent(state), { headers: { cookie: stateCookie } }), env);
ok('google callback session+dashboard redirect', r.status === 302 && r.headers.get('location') === '/dashboard' && r.headers.get('set-cookie').includes('vbc_session=') && r.headers.get('set-cookie').includes('HttpOnly'));
const googleCookie = r.headers.get('set-cookie').split(';')[0];
r = await worker.fetch(req('/api/me', { headers: { cookie: googleCookie } }), env);
d = await r.json();
ok('api/me free key', r.status === 200 && d.email === 'dev@example.com' && d.apiKey.startsWith('vbc_free_'));
const apiKey = d.apiKey;
r = await worker.fetch(req('/dashboard', { headers: { cookie: googleCookie } }), env);
html = await r.text();
ok('dashboard signed in key+usage', html.includes('Your free API key') && html.includes(apiKey) && html.includes('checks today'));

// key check works with higher limit header; invalid key 401; regenerate changes key
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { authorization: 'Bearer ' + apiKey }), env);
ok('free-key check higher limit', r.status === 200 && r.headers.get('x-ratelimit-limit') === '50');
r = await worker.fetch(post('/check/status', { number: '+1234567890' }, { authorization: 'Bearer vbc_free_invalid.invalid' }), env);
ok('invalid key 401', r.status === 401 && (await r.json()).code === 'invalid_api_key');
r = await worker.fetch(req('/api/keys/regenerate', { method: 'POST', headers: { cookie: googleCookie } }), env);
d = await r.json();
ok('regenerate new key', r.status === 200 && d.apiKey.startsWith('vbc_free_') && d.apiKey !== apiKey);

// email code via Resend (mocked): send, wrong code, right code, session
r = await worker.fetch(post('/auth/email', { email: 'user@example.com' }), env);
d = await r.json();
ok('email code sent via resend', r.status === 200 && d.ok === true && d.challenge && resendCalls === 1 && lastEmail.from.includes('noreply@venomtechwrld.name.ng') && lastEmail.reply_to === 'support@venomtechwrld.name.ng');
const sentCode = lastEmail.subject.match(/\d{6}/)[0];
r = await worker.fetch(post('/auth/email/verify', { email: 'user@example.com', code: '000000', challenge: d.challenge }), env);
ok('wrong email code rejected', r.status === 400);
r = await worker.fetch(post('/auth/email/verify', { email: 'user@example.com', code: sentCode, challenge: d.challenge }), env);
ok('email verify session cookie', r.status === 200 && r.headers.get('set-cookie').includes('vbc_session='));
const emailCookie = r.headers.get('set-cookie').split(';')[0];
r = await worker.fetch(req('/api/me', { headers: { cookie: emailCookie } }), env);
d = await r.json();
ok('email user free key', r.status === 200 && d.provider === 'email' && d.apiKey.startsWith('vbc_free_'));
r = await worker.fetch(req('/auth/logout', { method: 'POST', headers: { cookie: emailCookie } }), env);
ok('logout clears cookie', r.status === 200 && r.headers.get('set-cookie').includes('Max-Age=0'));
r = await worker.fetch(req('/api/me'), env);
ok('me signed out 401', r.status === 401);

console.log(`\n${passed} tests passed`);
