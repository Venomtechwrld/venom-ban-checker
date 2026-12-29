// 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — Ban Checker API (slim, single-product)
// Public: GET / (docs), GET /health, GET /openapi.json — no key.
// Check:  GET|POST /check/status — free API key required for external developers.
//         Internal surfaces (check website) use the INTERNAL_API_KEY secret header.
// Keys:   stateless HMAC-signed free keys (vbc_free_…), minted server-side via
//         POST /internal/keys (internal key only) for Telegram/website/email issuance.
// Limits: free 100/day + 10/min burst per key (memory, per isolate — no KV writes).
// Everything else (the old 700-endpoint catalog) is gone: unknown paths are 404 JSON.

const DOCS_HTML = __DOCS_HTML__;

const memoryRate = new Map();

function json(obj, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      'access-control-allow-origin': '*',
      'cache-control': 'no-store',
      ...extraHeaders,
    },
  });
}
function err(message, status = 400, code = 'error', extraHeaders = {}) {
  return json({ ok: false, error: message, code }, status, extraHeaders);
}

export function normalizeNumber(input) {
  let n = String(input ?? '').trim().replace(/[\s().-]/g, '');
  if (n.startsWith('00')) n = '+' + n.slice(2);
  return n;
}
export function validE164(n) { return /^\+[1-9]\d{6,14}$/.test(n); }

const pick = (...vals) => { for (const v of vals) if (v !== undefined && v !== null && v !== '') return v; return null; };

export function cleanCheckResult(payload, number) {
  const result = payload?.result && typeof payload.result === 'object' ? payload.result : (payload || {});
  const info = result.banInfo && typeof result.banInfo === 'object' ? result.banInfo : {};
  const phone = payload?.phone;
  const country = payload?.country || result.country || (phone && typeof phone === 'object' ? (phone.country || phone.countryCode || phone.region) : null);
  const status = String(pick(result.status, result.banStatus, 'unknown')).toLowerCase();
  const isBanned = typeof result.isBanned === 'boolean' ? result.isBanned : (status === 'banned' || status === 'blocked' ? status === 'banned' : null);
  return {
    ok: true,
    number: pick(result.number, phone && typeof phone === 'object' ? phone.number : phone, number),
    country: typeof country === 'object' ? pick(country.name, country.iso, country.code) : country,
    banStatus: status,
    isBanned,
    officialWhatsApp: typeof result.isNeedOfficialWa === 'boolean' ? result.isNeedOfficialWa : (typeof result.officialWhatsApp === 'boolean' ? result.officialWhatsApp : status === 'blocked'),
    banType: pick(info.banType, info.type, result.banType),
    violation: pick(info.violationType, info.violation, info.violationReason, info.reason, result.violation),
    canAppeal: typeof info.canAppeal === 'boolean' ? info.canAppeal : (typeof result.canAppeal === 'boolean' ? result.canAppeal : null),
    appealStatus: pick(info.appealStatus, result.appealStatus),
    appealCreated: pick(info.appealCreatedAt, info.appealCreated, result.appealCreatedAt, result.appealCreated),
    full: payload,
  };
}

// ---- signed free keys ----
const b64url = (bytes) => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const b64urlDecode = (s) => {
  const b = atob(s.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - (s.length % 4)) % 4));
  return Uint8Array.from(b, (c) => c.charCodeAt(0));
};
async function hmac(secret, data) {
  const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return crypto.subtle.sign('HMAC', key, new TextEncoder().encode(data));
}
function timingSafeEqual(a, b) {
  const x = new TextEncoder().encode(String(a || '')), y = new TextEncoder().encode(String(b || ''));
  if (x.length !== y.length || x.length === 0) return false;
  let diff = 0;
  for (let i = 0; i < x.length; i++) diff |= x[i] ^ y[i];
  return diff === 0;
}
export async function mintFreeKey(env, { subject, plan = 'free', days = 365 } = {}) {
  if (!env.API_KEY_SECRET) throw new Error('API_KEY_SECRET not configured');
  const now = Math.floor(Date.now() / 1000);
  const payload = {
    sub: String(subject || 'developer').slice(0, 80),
    plan,
    iat: now,
    exp: now + Math.max(1, Math.min(3650, Number(days) || 365)) * 86400,
    jti: b64url(crypto.getRandomValues(new Uint8Array(9))),
  };
  const body = b64url(new TextEncoder().encode(JSON.stringify(payload)));
  const sig = b64url(await hmac(env.API_KEY_SECRET, 'vbc_free_' + body));
  return { apiKey: `vbc_free_${body}.${sig}`, plan, expiresAt: new Date(payload.exp * 1000).toISOString(), subject: payload.sub };
}
async function verifyFreeKey(env, presented) {
  if (!env.API_KEY_SECRET) return { error: 'not_configured' };
  const m = /^vbc_free_([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)$/.exec(String(presented || '').trim());
  if (!m) return { error: 'invalid' };
  const expected = b64url(await hmac(env.API_KEY_SECRET, 'vbc_free_' + m[1]));
  if (!timingSafeEqual(expected, m[2])) return { error: 'invalid' };
  let payload;
  try { payload = JSON.parse(new TextDecoder().decode(b64urlDecode(m[1]))); } catch { return { error: 'invalid' }; }
  if (!payload || typeof payload !== 'object') return { error: 'invalid' };
  if (payload.exp && payload.exp < Math.floor(Date.now() / 1000)) return { error: 'expired' };
  const revoked = String(env.REVOKED_KEY_IDS || '').split(',').map((s) => s.trim()).filter(Boolean);
  if (revoked.includes(payload.jti) || revoked.includes(payload.sub)) return { error: 'revoked' };
  return { payload };
}

// ---- memory rate limiting (no KV: counters must not burn the daily KV write quota) ----
function hit(key, limit, windowMs, now = Date.now()) {
  const windowKey = Math.floor(now / windowMs);
  const full = `${key}:${windowKey}`;
  const count = memoryRate.get(full) || 0;
  if (memoryRate.size > 8000) for (const k of memoryRate.keys()) if (!k.endsWith(':' + windowKey)) memoryRate.delete(k);
  if (count >= limit) return { limited: true, remaining: 0, reset: (windowKey + 1) * windowMs };
  memoryRate.set(full, count + 1);
  return { limited: false, remaining: limit - count - 1, reset: (windowKey + 1) * windowMs };
}

function presentedKey(req) {
  const auth = req.headers.get('authorization') || '';
  if (/^Bearer\s+/i.test(auth)) return auth.replace(/^Bearer\s+/i, '').trim();
  return (req.headers.get('x-api-key') || '').trim();
}

async function authenticate(req, env) {
  const internal = (req.headers.get('x-venom-internal-key') || '').trim();
  if (internal) {
    if (env.INTERNAL_API_KEY && timingSafeEqual(internal, env.INTERNAL_API_KEY)) return { kind: 'internal', id: 'internal' };
    return { error: err('invalid internal key', 403, 'api_key_invalid') };
  }
  const key = presentedKey(req);
  if (key && env.INTERNAL_API_KEY && timingSafeEqual(key, env.INTERNAL_API_KEY)) return { kind: 'internal', id: 'internal' };
  if (!key) return { error: err('API key required. Get a free key: https://api.venomtechwrld.name.ng/ or api@venomtechwrld.name.ng', 401, 'api_key_required') };
  const verified = await verifyFreeKey(env, key);
  if (verified.error === 'not_configured') return { error: err('API keys are not configured yet, please try again later', 503, 'api_key_not_configured') };
  if (verified.error) return { error: err('API key is not valid or has expired', 403, 'api_key_invalid') };
  return { kind: 'free', id: verified.payload.jti || verified.payload.sub, payload: verified.payload };
}

async function checkStatus(req, env) {
  const auth = await authenticate(req, env);
  if (auth.error) return auth.error;

  const url = new URL(req.url);
  let raw = url.searchParams.get('number');
  if (req.method === 'POST') {
    const body = await req.json().catch(() => ({}));
    raw = body.number ?? body.phone ?? raw;
  }
  const number = normalizeNumber(raw);
  if (!validE164(number)) return err('valid international number required, for example +1234567890', 400, 'invalid_number');

  const ip = req.headers.get('cf-connecting-ip') || req.headers.get('x-forwarded-for')?.split(',')[0]?.trim() || 'unknown';
  const dailyLimit = auth.kind === 'internal' ? Infinity : Number(env.FREE_DAILY_LIMIT || 100);
  const burstLimit = auth.kind === 'internal' ? Number(env.INTERNAL_BURST_LIMIT || 120) : Number(env.FREE_BURST_LIMIT || 10);

  const burst = hit(`burst:${auth.id}`, burstLimit, 60000);
  const ipHit = hit(`ip:${ip}`, Number(env.IP_BURST_LIMIT || 60), 60000);
  const numHit = hit(`num:${number}`, Number(env.NUMBER_BURST_LIMIT || 20), 60000);
  let daily = { limited: false, remaining: dailyLimit, reset: Date.UTC(new Date().getUTCFullYear(), new Date().getUTCMonth(), new Date().getUTCDate() + 1) };
  if (auth.kind !== 'internal') daily = hit(`day:${auth.id}`, dailyLimit, 86400000);

  const rateHeaders = {
    'x-ratelimit-limit': String(dailyLimit === Infinity ? burstLimit : dailyLimit),
    'x-ratelimit-remaining': String(daily.remaining === Infinity ? burst.remaining : daily.remaining),
    'x-ratelimit-reset': String(Math.floor(daily.reset / 1000)),
  };
  if (burst.limited || ipHit.limited || numHit.limited || daily.limited) {
    const reset = daily.limited ? daily.reset : Math.max(burst.reset, ipHit.reset, numHit.reset);
    return err(daily.limited ? 'daily free limit reached, please try again tomorrow or contact api@venomtechwrld.name.ng' : 'too many requests, please wait a minute', 429, 'rate_limited', {
      ...rateHeaders,
      'retry-after': String(Math.max(1, Math.ceil((reset - Date.now()) / 1000))),
    });
  }

  const backend = String(env.CHECKER_BACKEND || 'https://checker-backend.example.com').replace(/\/$/, '');
  const endpoint = backend.endsWith('/v1/guest-status') ? backend : backend + '/v1/guest-status';
  let upstream;
  try {
    upstream = await fetch(endpoint, {
      method: 'POST',
      headers: { 'content-type': 'application/json', origin: 'https://app8814155035.tgcloud.ai', referer: 'https://app8814155035.tgcloud.ai/' },
      body: JSON.stringify({ number }),
      signal: AbortSignal.timeout(20000),
    });
  } catch { return err('checker unavailable, please try again', 502, 'checker_unavailable', rateHeaders); }
  const payload = await upstream.json().catch(() => null);
  if (!upstream.ok || !payload || payload.ok === false) return err(payload?.error?.message || payload?.error || 'checker unavailable, please try again', 502, 'checker_unavailable', rateHeaders);
  return json(cleanCheckResult(payload, number), 200, rateHeaders);
}

async function mintKeyEndpoint(req, env) {
  const internal = (req.headers.get('x-venom-internal-key') || '').trim();
  if (!env.INTERNAL_API_KEY || !timingSafeEqual(internal, env.INTERNAL_API_KEY)) return err('not found', 404, 'not_found');
  const body = await req.json().catch(() => ({}));
  if (!body.subject) return err('subject required (Telegram id, website account id, or email)', 400, 'subject_required');
  try {
    const minted = await mintFreeKey(env, { subject: body.subject, plan: body.plan === 'free' ? 'free' : 'free', days: body.days });
    return json({ ok: true, ...minted, dailyLimit: Number(env.FREE_DAILY_LIMIT || 100), burstLimit: Number(env.FREE_BURST_LIMIT || 10) });
  } catch {
    return err('API keys are not configured yet', 503, 'api_key_not_configured');
  }
}

const OPENAPI = {
  openapi: '3.1.0',
  info: { title: '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API', version: '1.0.0', contact: { email: 'api@venomtechwrld.name.ng' } },
  servers: [{ url: 'https://api.venomtechwrld.name.ng' }],
  paths: {
    '/health': { get: { summary: 'Health check (no key)', responses: { 200: { description: 'OK' } } } },
    '/check/status': {
      get: { summary: 'Check WhatsApp ban status', security: [{ apiKey: [] }], parameters: [{ name: 'number', in: 'query', required: true, schema: { type: 'string', example: '+1234567890' } }], responses: { 200: { description: 'Check result' }, 401: { description: 'API key required' }, 429: { description: 'Rate limited' } } },
      post: { summary: 'Check WhatsApp ban status', security: [{ apiKey: [] }], requestBody: { required: true, content: { 'application/json': { schema: { type: 'object', required: ['number'], properties: { number: { type: 'string', example: '+1234567890' } } } } } }, responses: { 200: { description: 'Check result' }, 401: { description: 'API key required' }, 429: { description: 'Rate limited' } } },
    },
  },
  components: { securitySchemes: { apiKey: { type: 'apiKey', in: 'header', name: 'x-api-key' } } },
};

export default {
  async fetch(req, env = {}) {
    const url = new URL(req.url);
    const p = url.pathname.replace(/\/$/, '') || '/';
    if (req.method === 'OPTIONS') {
      return new Response(null, { headers: { 'access-control-allow-origin': '*', 'access-control-allow-methods': 'GET,POST,OPTIONS', 'access-control-allow-headers': 'content-type,x-api-key,authorization' } });
    }
    if (p === '/' && req.method === 'GET') {
      return new Response(DOCS_HTML, { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'public, max-age=300' } });
    }
    if (p === '/health' && req.method === 'GET') {
      return json({ ok: true, service: '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API', status: 'healthy', docs: 'https://api.venomtechwrld.name.ng/', support: 'support@venomtechwrld.name.ng', apiSupport: 'api@venomtechwrld.name.ng' });
    }
    if (p === '/openapi.json' && req.method === 'GET') return json(OPENAPI);
    if (p === '/check/status') {
      if (req.method !== 'GET' && req.method !== 'POST') return err('method not allowed', 405, 'method_not_allowed');
      return checkStatus(req, env);
    }
    if (p === '/internal/keys' && req.method === 'POST') return mintKeyEndpoint(req, env);
    return err('not found', 404, 'not_found');
  },
};
