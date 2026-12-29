// 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — Ban Checker API (slim, single-product)
// Public: GET / (docs), GET /health, GET /openapi.json — no key.
// Check:  GET|POST /check/status — free API key required for external developers.
//         Internal surfaces (check website) use the INTERNAL_API_KEY secret header.
// Keys:   stateless HMAC-signed free keys (vbc_free_…), minted server-side via
//         POST /internal/keys (internal key only) for Telegram/website/email issuance.
// Limits: free 100/day + 10/min burst per key (memory, per isolate — no KV writes).
// Everything else (the old 700-endpoint catalog) is gone: unknown paths are 404 JSON.

const DOCS_HTML = "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>Ban Checker API — 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 | VENOM TECH WRLD</title>\n<meta name=\"description\" content=\"Official 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API. Check WhatsApp account ban status with a free API key. 100 free checks per day.\">\n<link rel=\"canonical\" href=\"https://api.venomtechwrld.name.ng/\">\n<meta property=\"og:title\" content=\"Ban Checker API — 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑\">\n<meta property=\"og:description\" content=\"Check WhatsApp account ban status from your own app or bot. Free API key, 100 checks per day.\">\n<meta property=\"og:image\" content=\"https://app.venomtechwrld.name.ng/assets/logo.jpg\">\n<style>\n:root{--blue:#2563eb;--bg:#fff;--card:#f6f8ff;--text:#0b1220;--muted:#5b6b82;--border:#dbe4f5;--code:#0b1220;--code-text:#e6efff}\n@media(prefers-color-scheme:dark){:root{--bg:#000;--card:#0a0f1c;--text:#f4f7ff;--muted:#9db0cc;--border:#1c2a47;--code:#0a0f1c}}\n*{box-sizing:border-box}body{margin:0;font-family:-apple-system,BlinkMacSystemFont,\"Segoe UI\",Roboto,Helvetica,Arial,sans-serif;background:var(--bg);color:var(--text);line-height:1.55}\na{color:var(--blue);text-decoration:none}a:hover{text-decoration:underline}\n.wrap{max-width:920px;margin:0 auto;padding:24px 18px 64px}\nheader{display:flex;align-items:center;gap:14px;padding:10px 0 22px;border-bottom:1px solid var(--border)}\nheader img{width:56px;height:56px;border-radius:14px;object-fit:cover}\n.brand{font-weight:800;font-size:20px}.sub{color:var(--muted);font-size:14px}\n.hero{padding:38px 0 8px}.hero h1{font-size:clamp(30px,6vw,46px);margin:0 0 10px;line-height:1.12}\n.hero p{color:var(--muted);font-size:17px;max-width:680px}\n.pills{display:flex;flex-wrap:wrap;gap:8px;margin:18px 0}\n.pill{border:1px solid var(--border);background:var(--card);border-radius:999px;padding:6px 14px;font-size:14px;font-weight:600}\n.btns{display:flex;flex-wrap:wrap;gap:10px;margin:20px 0 6px}\n.btn{background:var(--blue);color:#fff;border-radius:12px;padding:12px 20px;font-weight:700}\n.btn.ghost{background:transparent;color:var(--blue);border:1px solid var(--blue)}\nh2{margin:40px 0 10px;font-size:24px}h3{margin:26px 0 8px;font-size:18px}\n.card{background:var(--card);border:1px solid var(--border);border-radius:16px;padding:18px;margin:14px 0}\ntable{width:100%;border-collapse:collapse;font-size:15px}th,td{text-align:left;padding:10px 8px;border-bottom:1px solid var(--border);vertical-align:top}\ncode{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:14px}\npre{background:var(--code);color:var(--code-text);border-radius:14px;padding:16px;overflow-x:auto;font-size:13.5px;line-height:1.6}\n.method{font-weight:800;color:var(--blue)}\n.muted{color:var(--muted)}footer{margin-top:52px;padding-top:20px;border-top:1px solid var(--border);color:var(--muted);font-size:14px}\n</style>\n</head>\n<body>\n<div class=\"wrap\">\n<header>\n<img src=\"https://app.venomtechwrld.name.ng/assets/logo.jpg\" alt=\"VENOM TECH WRLD logo\">\n<div><div class=\"brand\">𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑</div><div class=\"sub\">Ban Checker API · VENOM TECH WRLD</div></div>\n</header>\n\n<section class=\"hero\">\n<h1>WhatsApp Ban Checker API</h1>\n<p>Check the ban status of a WhatsApp number from your own app, bot or website. One focused endpoint, a free API key, and clear results: banned or not, ban type, violation, and whether an appeal is available.</p>\n<div class=\"pills\"><span class=\"pill\">Free API key</span><span class=\"pill\">100 free checks / day</span><span class=\"pill\">GET &amp; POST</span><span class=\"pill\">JSON response</span></div>\n<div class=\"btns\">\n<a class=\"btn\" href=\"mailto:api@venomtechwrld.name.ng?subject=Free%20Ban%20Checker%20API%20key\">Get a free API key</a>\n<a class=\"btn ghost\" href=\"https://check.venomtechwrld.name.ng/\">Try the checker</a>\n<a class=\"btn ghost\" href=\"https://t.me/venom_mod_bot/check\">Open Mini App</a>\n</div>\n</section>\n\n<h2>Base URL</h2>\n<div class=\"card\"><code>https://api.venomtechwrld.name.ng</code></div>\n\n<h2>Authentication</h2>\n<p>Send your free API key with every check request, in the <code>x-api-key</code> header (or as <code>Authorization: Bearer YOUR_API_KEY</code>). Keep your key private — never put it in public code or a browser page.</p>\n<p class=\"muted\">Free keys are issued for developers through our Telegram and website login. To request yours now, email <a href=\"mailto:api@venomtechwrld.name.ng\">api@venomtechwrld.name.ng</a>.</p>\n\n<h2>Check a number</h2>\n<div class=\"card\"><span class=\"method\">POST</span> <code>/check/status</code> &nbsp;·&nbsp; <span class=\"method\">GET</span> <code>/check/status?number=+1234567890</code></div>\n<table>\n<tr><th>Parameter</th><th>Required</th><th>Description</th></tr>\n<tr><td><code>number</code></td><td>Yes</td><td>Full international number with country code, for example <code>+1234567890</code>. Spaces, brackets and dashes are cleaned automatically.</td></tr>\n</table>\n\n<h3>Example — cURL</h3>\n<pre>curl -X POST https://api.venomtechwrld.name.ng/check/status \\\n  -H \"content-type: application/json\" \\\n  -H \"x-api-key: YOUR_API_KEY\" \\\n  -d '{\"number\":\"+1234567890\"}'</pre>\n\n<h3>Example — JavaScript</h3>\n<pre>const res = await fetch(\"https://api.venomtechwrld.name.ng/check/status\", {\n  method: \"POST\",\n  headers: { \"content-type\": \"application/json\", \"x-api-key\": \"YOUR_API_KEY\" },\n  body: JSON.stringify({ number: \"+1234567890\" })\n});\nconst data = await res.json();</pre>\n\n<h3>Example — Python</h3>\n<pre>import requests\nres = requests.post(\n    \"https://api.venomtechwrld.name.ng/check/status\",\n    headers={\"x-api-key\": \"YOUR_API_KEY\"},\n    json={\"number\": \"+1234567890\"},\n)\nprint(res.json())</pre>\n\n<h3>Response</h3>\n<pre>{\n  \"ok\": true,\n  \"number\": \"+1234567890\",\n  \"country\": \"United States\",\n  \"banStatus\": \"not_banned\",\n  \"isBanned\": false,\n  \"officialWhatsApp\": false,\n  \"banType\": null,\n  \"violation\": null,\n  \"canAppeal\": null,\n  \"appealStatus\": null,\n  \"appealCreated\": null,\n  \"full\": { }\n}</pre>\n<p class=\"muted\">The <code>full</code> field carries the complete result data. Fields that do not apply to a number are returned as <code>null</code>.</p>\n\n<h2>Limits</h2>\n<table>\n<tr><th>Plan</th><th>Daily checks</th><th>Burst</th></tr>\n<tr><td>Free</td><td>100 / day</td><td>10 / minute</td></tr>\n</table>\n<p class=\"muted\">Need more? Email <a href=\"mailto:api@venomtechwrld.name.ng\">api@venomtechwrld.name.ng</a>. Rate-limit headers (<code>X-RateLimit-Limit</code>, <code>X-RateLimit-Remaining</code>, <code>X-RateLimit-Reset</code>) are included in check responses.</p>\n\n<h2>Errors</h2>\n<table>\n<tr><th>Status</th><th>Code</th><th>Meaning</th></tr>\n<tr><td>400</td><td><code>invalid_number</code></td><td>A valid international number is required.</td></tr>\n<tr><td>401</td><td><code>api_key_required</code></td><td>No API key was sent.</td></tr>\n<tr><td>403</td><td><code>api_key_invalid</code></td><td>The API key is not valid or has expired.</td></tr>\n<tr><td>404</td><td><code>not_found</code></td><td>Unknown endpoint.</td></tr>\n<tr><td>429</td><td><code>rate_limited</code></td><td>Too many requests — wait and try again.</td></tr>\n<tr><td>502</td><td><code>checker_unavailable</code></td><td>The checker is temporarily unavailable.</td></tr>\n</table>\n\n<h2>Health</h2>\n<div class=\"card\"><span class=\"method\">GET</span> <code>/health</code> — no key required.</div>\n\n<h2>More from VENOM TECH WRLD</h2>\n<div class=\"btns\">\n<a class=\"btn ghost\" href=\"https://t.me/venom_mod_bot\">Telegram Bot</a>\n<a class=\"btn ghost\" href=\"https://check.venomtechwrld.name.ng/\">Check Website</a>\n<a class=\"btn ghost\" href=\"https://app.venomtechwrld.name.ng/\">Android App</a>\n<a class=\"btn ghost\" href=\"https://app.venomtechwrld.name.ng/privacy/\">Privacy Policy</a>\n</div>\n\n<footer>\n<p><strong>VENOM TECH WRLD</strong> · API support: <a href=\"mailto:api@venomtechwrld.name.ng\">api@venomtechwrld.name.ng</a> · General support: <a href=\"mailto:support@venomtechwrld.name.ng\">support@venomtechwrld.name.ng</a></p>\n<p>This service is not affiliated with WhatsApp or Meta.</p>\n</footer>\n</div>\n</body>\n</html>\n";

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
