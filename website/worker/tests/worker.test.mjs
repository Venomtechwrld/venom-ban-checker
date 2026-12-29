import test from 'node:test';
import assert from 'node:assert';
import worker, { verifyTelegram, profileFromClaims } from '../worker.js';

const b64u = bytes => Buffer.from(bytes).toString('base64url');
const enc = value => b64u(Buffer.from(JSON.stringify(value), 'utf8'));

async function makeToken({ alg = 'RS256', claims = {}, keyPair } = {}) {
  const now = Math.floor(Date.now() / 1000);
  const header = { alg, kid: 'test-key', typ: 'JWT' };
  const payload = {
    iss: 'https://oauth.telegram.org', aud: 8814155035, sub: 'opaque-sub',
    id: 123456789, name: '𝐕𝐄𝐍𝐎𝐌༞𝐓𝐄𝐂𝐇-𝐖𝐑𝐋𝐃', preferred_username: 'venom',
    iat: now, exp: now + 3600, ...claims,
  };
  const unsigned = `${enc(header)}.${enc(payload)}`;
  let signature;
  if (alg === 'RS256') {
    signature = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', keyPair.privateKey, new TextEncoder().encode(unsigned));
  } else if (alg === 'ES256') {
    signature = await crypto.subtle.sign({ name: 'ECDSA', hash: 'SHA-256' }, keyPair.privateKey, new TextEncoder().encode(unsigned));
  } else if (alg === 'EdDSA') {
    signature = await crypto.subtle.sign('Ed25519', keyPair.privateKey, new TextEncoder().encode(unsigned));
  }
  return `${unsigned}.${b64u(new Uint8Array(signature))}`;
}
async function jwksFetch(publicKey, alg) {
  const jwk = await crypto.subtle.exportKey('jwk', publicKey);
  return async () => Response.json({ keys: [{ ...jwk, kid: 'test-key', alg, use: 'sig' }] });
}
class MemoryKV {
  constructor() { this.map = new Map(); }
  async get(key, type) { const value = this.map.get(key); return type === 'json' && value ? JSON.parse(value) : value || null; }
  async put(key, value) { this.map.set(key, value); }
}

test('config exposes no secret', async () => {
  const r = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/config'), { SESSION_SECRET: 'secret' });
  const d = await r.json();
  assert.deepEqual(d, { ok: true, telegramClientId: '8814155035', antiBotPassed: false, turnstileSiteKey: '' });
  assert.equal(JSON.stringify(d).includes('secret'), false);
});

test('profile uses Telegram id before opaque sub', () => {
  assert.equal(profileFromClaims({ id: 123, sub: 'opaque' }).id, '123');
  assert.equal(profileFromClaims({ sub: 'opaque' }).id, 'opaque');
});

test('RS256 token with numeric aud and unicode name verifies', async () => {
  const keyPair = await crypto.subtle.generateKey({ name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify']);
  const token = await makeToken({ keyPair });
  const claims = await verifyTelegram(token, await jwksFetch(keyPair.publicKey, 'RS256'));
  assert.equal(claims.id, 123456789);
});

test('ES256 and EdDSA tokens verify when WebCrypto supports them', async () => {
  const ec = await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
  assert.equal((await verifyTelegram(await makeToken({ alg: 'ES256', keyPair: ec }), await jwksFetch(ec.publicKey, 'ES256'))).aud, 8814155035);
  const ed = await crypto.subtle.generateKey({ name: 'Ed25519' }, true, ['sign', 'verify']);
  assert.equal((await verifyTelegram(await makeToken({ alg: 'EdDSA', keyPair: ed }), await jwksFetch(ed.publicKey, 'EdDSA'))).aud, 8814155035);
});

test('expired and wrong-audience tokens return distinct codes', async () => {
  const keyPair = await crypto.subtle.generateKey({ name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify']);
  const fetchImpl = await jwksFetch(keyPair.publicKey, 'RS256');
  await assert.rejects(verifyTelegram(await makeToken({ keyPair, claims: { exp: 1 } }), fetchImpl), error => error.code === 'telegram_token_expired');
  await assert.rejects(verifyTelegram(await makeToken({ keyPair, claims: { aud: '999' } }), fetchImpl), error => error.code === 'telegram_audience_invalid');
});

test('ES256K returns distinct unsupported code', async () => {
  const token = `${enc({ alg: 'ES256K', kid: 'oidc-es256k-1' })}.${enc({ iss: 'https://oauth.telegram.org', aud: '8814155035', sub: '1', exp: Math.floor(Date.now() / 1000) + 3600 })}.AAAA`;
  const fetchImpl = async () => Response.json({ keys: [{ kid: 'oidc-es256k-1', alg: 'ES256K', kty: 'EC', crv: 'secp256k1', x: 'AAAA', y: 'AAAA' }] });
  await assert.rejects(verifyTelegram(token, fetchImpl), error => error.code === 'telegram_algorithm_unsupported' && /RS256/.test(error.message));
});

test('check works without any anti-bot token', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async url => {
    assert.equal(String(url).includes('siteverify'), false);
    return Response.json({ ok: true, number: '+1234567890', country: 'NG', banStatus: 'active' });
  };
  try {
    const r = await worker.fetch(new Request('https://x/api/status-check', {
      method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ number: '+1234567890' }),
    }), {});
    assert.equal(r.status, 200);
    assert.equal((await r.json()).ok, true);
  } finally { globalThis.fetch = originalFetch; }
});

test('first-visit anti-bot pass is remembered by cookie, no repeat challenge', async () => {
  const originalFetch = globalThis.fetch;
  let siteverifyCalls = 0;
  globalThis.fetch = async url => {
    const href = String(url);
    if (href.includes('siteverify')) { siteverifyCalls++; return Response.json({ success: true }); }
    if (href.includes('api.venomtechwrld.name.ng/check/status')) return Response.json({ ok: true, number: '+1234567890', country: 'NG', banStatus: 'active' });
    throw new Error('unexpected fetch ' + href);
  };
  // TURNSTILE_SECRET is the name created in the dashboard; both must work.
  const env = { SESSION_SECRET: 'session-secret', TURNSTILE_SITE_KEY: 'site-key', TURNSTILE_SECRET: 'turnstile-secret' };
  try {
    // New browser: config offers the challenge.
    const cfg1 = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/config'), env)).json();
    assert.equal(cfg1.antiBotPassed, false);
    assert.equal(cfg1.turnstileSiteKey, 'site-key');
    // Check without passing is refused.
    const refused = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/status-check', {
      method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ number: '+1234567890' }),
    }), env);
    assert.equal(refused.status, 403);
    // First-visit pass sets the remember cookie.
    const verify = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/antibot/verify', {
      method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ turnstileToken: 'token-1' }),
    }), env);
    assert.equal(verify.status, 200);
    const setCookie = verify.headers.get('set-cookie') || '';
    assert.match(setCookie, /^venom_antibot_passed=/);
    assert.match(setCookie, /HttpOnly; Secure; SameSite=Lax; Path=\/; Max-Age=15552000/);
    const cookie = setCookie.split(';')[0];
    // Later visits: config hides the challenge, checks need no token,
    // and Turnstile is never asked again.
    const cfg2 = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/config', { headers: { cookie } }), env)).json();
    assert.equal(cfg2.antiBotPassed, true);
    assert.equal(cfg2.turnstileSiteKey, '');
    const check = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/status-check', {
      method: 'POST', headers: { cookie, 'content-type': 'application/json' }, body: JSON.stringify({ number: '+1234567890' }),
    }), env);
    assert.equal(check.status, 200);
    assert.equal(siteverifyCalls, 1);
    // A forged cookie does not pass.
    const forged = await (await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/config', {
      headers: { cookie: 'venom_antibot_passed=9999999999.forged' },
    }), env)).json();
    assert.equal(forged.antiBotPassed, false);
    assert.equal(forged.turnstileSiteKey, 'site-key');
    // Logging out must not clear the anti-bot remember cookie.
    const logout = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/logout', { method: 'POST', headers: { cookie } }), env);
    assert.equal((logout.headers.get('set-cookie') || '').includes('venom_antibot_passed'), false);
  } finally { globalThis.fetch = originalFetch; }
});

test('me unauthorized', async () => {
  const r = await worker.fetch(new Request('https://x/api/auth/me'), { SESSION_SECRET: 'x' });
  assert.equal(r.status, 401);
  assert.equal((await r.json()).error, 'not_signed_in');
});

test('login session persists, settings/history save in KV, check saves result', async () => {
  const originalFetch = globalThis.fetch;
  const keyPair = await crypto.subtle.generateKey({ name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify']);
  const jwk = await crypto.subtle.exportKey('jwk', keyPair.publicKey);
  globalThis.fetch = async (url, options) => {
    const href = String(url);
    if (href.includes('jwks.json')) return Response.json({ keys: [{ ...jwk, kid: 'test-key', alg: 'RS256' }] });
    if (href.includes('api.venomtechwrld.name.ng/check/status')) {
      return Response.json({ ok: true, number: '+1234567890', country: 'NG', banStatus: 'active', full: { phone: { e164: '+1234567890', country: 'NG' }, result: { status: 'active', isBanned: false } } });
    }
    return originalFetch(url, options);
  };
  try {
    const env = { SESSION_SECRET: 'test-session-secret', ACCOUNT_KV: new MemoryKV() };
    const token = await makeToken({ keyPair });
    const login = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/telegram', {
      method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ id_token: token }),
    }), env);
    assert.equal(login.status, 200);
    const cookie = login.headers.get('set-cookie').split(';')[0];
    const loginData = await login.json();
    assert.equal(loginData.user.id, '123456789');
    assert.equal(loginData.accountAvailable, true);

    const me = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/auth/me', { headers: { cookie } }), env);
    assert.equal(me.status, 200);
    assert.equal((await me.json()).user.name, '𝐕𝐄𝐍𝐎𝐌༞𝐓𝐄𝐂𝐇-𝐖𝐑𝐋𝐃');

    const settings = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/account/settings', {
      method: 'POST', headers: { cookie, 'content-type': 'application/json' },
      body: JSON.stringify({ settings: { theme: 'gold', language: 'en', notifyUnban: true, saveResults: true } }),
    }), env);
    const settingsData = await settings.json();
    assert.equal(settingsData.saved, true);
    assert.equal(settingsData.settings.theme, 'dark'); // legacy Gold migrates to Dark

    const check = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/status-check', {
      method: 'POST', headers: { cookie, 'content-type': 'application/json' },
      body: JSON.stringify({ number: '+1234567890' }),
    }), env);
    assert.equal((await check.json()).savedToAccount, true);

    const history = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/api/account/history', { headers: { cookie } }), env);
    const historyData = await history.json();
    assert.equal(historyData.history.length, 1);
    assert.equal(historyData.history[0].number, '+1234567890');
    assert.equal(historyData.totalSearches, 1);
  } finally {
    globalThis.fetch = originalFetch;
  }
});


test('download streams the app on the same domain with no redirect', async () => {
  const originalFetch = globalThis.fetch;
  let upstreamUrl = '';
  globalThis.fetch = async (url, options = {}) => {
    upstreamUrl = String(url);
    assert.equal(options.method, 'GET');
    assert.equal(options.redirect, 'follow');
    return new Response('apk-bytes', {
      status: 200,
      headers: {
        'content-type': 'application/octet-stream',
        'content-length': '9',
        'accept-ranges': 'bytes',
        etag: '"test-etag"',
      },
    });
  };
  try {
    const r = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/download'), {});
    assert.equal(r.status, 200);
    assert.equal(r.headers.get('location'), null);
    assert.equal(r.headers.get('content-type'), 'application/vnd.android.package-archive');
    assert.equal(r.headers.get('content-disposition'), 'attachment; filename="venom-ban-checker.apk"');
    assert.equal(r.headers.get('content-length'), '9');
    assert.equal(await r.text(), 'apk-bytes');
    assert.equal(upstreamUrl, 'https://app8814155035.tgcloud.ai/venom-ban-checker.bin');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('download with trailing slash supports HEAD and range', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url, options = {}) => {
    assert.equal(options.method, 'HEAD');
    assert.equal(new Headers(options.headers).get('range'), 'bytes=0-3');
    return new Response(null, {
      status: 206,
      headers: { 'content-length': '4', 'content-range': 'bytes 0-3/9' },
    });
  };
  try {
    const r = await worker.fetch(new Request('https://check.venomtechwrld.name.ng/download/', {
      method: 'HEAD',
      headers: { range: 'bytes=0-3' },
    }), {});
    assert.equal(r.status, 206);
    assert.equal(r.headers.get('location'), null);
    assert.equal(r.headers.get('content-range'), 'bytes 0-3/9');
  } finally {
    globalThis.fetch = originalFetch;
  }
});
