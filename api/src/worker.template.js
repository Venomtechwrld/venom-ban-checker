// 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — Ban Checker API (slim, single-product)
// Completely free, no API key: GET / (docs), GET /health, GET /openapi.json,
//         GET|POST /check/status — anyone can check, no key, no signup.
// Limits: fair-use rate limits per IP and per number only (memory, per
//         isolate — no KV writes), to prevent abuse.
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

async function checkStatus(req, env) {

  const url = new URL(req.url);
  let raw = url.searchParams.get('number');
  if (req.method === 'POST') {
    const body = await req.json().catch(() => ({}));
    raw = body.number ?? body.phone ?? raw;
  }
  const number = normalizeNumber(raw);
  if (!validE164(number)) return err('valid international number required, for example +1234567890', 400, 'invalid_number');

  const ip = req.headers.get('cf-connecting-ip') || req.headers.get('x-forwarded-for')?.split(',')[0]?.trim() || 'unknown';
  const ipLimit = Number(env.IP_BURST_LIMIT || 30);
  const ipHit = hit(`ip:${ip}`, ipLimit, 60000);
  const numHit = hit(`num:${number}`, Number(env.NUMBER_BURST_LIMIT || 10), 60000);
  const rateHeaders = {
    'x-ratelimit-limit': String(ipLimit),
    'x-ratelimit-remaining': String(ipHit.remaining),
    'x-ratelimit-reset': String(Math.floor(ipHit.reset / 1000)),
  };
  if (ipHit.limited || numHit.limited) {
    const reset = Math.max(ipHit.reset, numHit.reset);
    return err('too many requests, please wait a minute', 429, 'rate_limited', {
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

const OPENAPI = {
  openapi: '3.1.0',
  info: { title: '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API', version: '1.0.0', contact: { email: 'api@venomtechwrld.name.ng' } },
  servers: [{ url: 'https://api.venomtechwrld.name.ng' }],
  paths: {
    '/health': { get: { summary: 'Health check (free, no API key)', responses: { 200: { description: 'OK' } } } },
    '/check/status': {
      get: { summary: 'Check WhatsApp ban status (free, no API key)', parameters: [{ name: 'number', in: 'query', required: true, schema: { type: 'string', example: '+1234567890' } }], responses: { 200: { description: 'Check result' }, 429: { description: 'Rate limited' } } },
      post: { summary: 'Check WhatsApp ban status (free, no API key)', requestBody: { required: true, content: { 'application/json': { schema: { type: 'object', required: ['number'], properties: { number: { type: 'string', example: '+1234567890' } } } } } }, responses: { 200: { description: 'Check result' }, 429: { description: 'Rate limited' } } },
    },
  },
};

export default {
  async fetch(req, env = {}) {
    const url = new URL(req.url);
    const p = url.pathname.replace(/\/$/, '') || '/';
    if (req.method === 'OPTIONS') {
      return new Response(null, { headers: { 'access-control-allow-origin': '*', 'access-control-allow-methods': 'GET,POST,OPTIONS', 'access-control-allow-headers': 'content-type' } });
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
    return err('not found', 404, 'not_found');
  },
};
