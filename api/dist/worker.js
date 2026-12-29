// 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — Ban Checker API (slim, single-product)
// Completely free: GET / (docs), GET /health, GET /openapi.json,
//         GET|POST /check/status — anyone can check with no key, no signup.
// Optional free API key: sign in at /dashboard (Google OAuth or email
//         6-digit code via Resend) for a higher limit. Sessions and keys
//         are stateless HMAC-signed tokens (SESSION_SECRET) — no KV writes,
//         no database required. D1 schema for exact usage/revocation is in
//         docs/d1-schema.sql (optional upgrade, not required to run).
// Limits: fair-use rate limits per IP / per key / per number (memory, per
//         isolate — no KV writes), to prevent abuse.
// Everything else (the old 700-endpoint catalog) is gone: unknown paths are 404 JSON.

const DOCS_HTML = "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>Ban Checker API — 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 | VENOM TECH WRLD</title>\n<meta name=\"description\" content=\"Official 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API. Check WhatsApp account ban status completely free. Optional free API key with Google or email sign-in.\">\n<link rel=\"canonical\" href=\"https://api.venomtechwrld.name.ng/\">\n<meta property=\"og:title\" content=\"Ban Checker API — 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑\">\n<meta property=\"og:description\" content=\"Check WhatsApp account ban status from your own app or bot. Completely free. Optional free API key.\">\n<meta property=\"og:image\" content=\"https://app.venomtechwrld.name.ng/assets/logo.jpg\">\n<style>\n:root{--blue:#2563eb;--bg:#fff;--card:#f6f8ff;--text:#0b1220;--muted:#5b6b82;--border:#dbe4f5;--code:#0b1220;--code-text:#e6efff}\n@media(prefers-color-scheme:dark){:root{--bg:#000;--card:#0a0f1c;--text:#f4f7ff;--muted:#9db0cc;--border:#1c2a47;--code:#0a0f1c}}\n*{box-sizing:border-box}body{margin:0;font-family:-apple-system,BlinkMacSystemFont,\"Segoe UI\",Roboto,Helvetica,Arial,sans-serif;background:var(--bg);color:var(--text);line-height:1.55}\na{color:var(--blue);text-decoration:none}a:hover{text-decoration:underline}\n.wrap{max-width:920px;margin:0 auto;padding:24px 18px 64px}\nheader{display:flex;align-items:center;gap:14px;padding:10px 0 22px;border-bottom:1px solid var(--border)}\nheader img{width:56px;height:56px;border-radius:14px;object-fit:cover}\n.brand{font-weight:800;font-size:20px}.sub{color:var(--muted);font-size:14px}\n.hero{padding:38px 0 8px}.hero h1{font-size:clamp(30px,6vw,46px);margin:0 0 10px;line-height:1.12}\n.hero p{color:var(--muted);font-size:17px;max-width:680px}\n.pills{display:flex;flex-wrap:wrap;gap:8px;margin:18px 0}\n.pill{border:1px solid var(--border);background:var(--card);border-radius:999px;padding:6px 14px;font-size:14px;font-weight:600}\n.btns{display:flex;flex-wrap:wrap;gap:10px;margin:20px 0 6px}\n.btn{background:var(--blue);color:#fff;border-radius:12px;padding:12px 20px;font-weight:700}\n.btn.ghost{background:transparent;color:var(--blue);border:1px solid var(--blue)}\nh2{margin:40px 0 10px;font-size:24px}h3{margin:26px 0 8px;font-size:18px}\n.card{background:var(--card);border:1px solid var(--border);border-radius:16px;padding:18px;margin:14px 0}\ntable{width:100%;border-collapse:collapse;font-size:15px}th,td{text-align:left;padding:10px 8px;border-bottom:1px solid var(--border);vertical-align:top}\ncode{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:14px}\npre{background:var(--code);color:var(--code-text);border-radius:14px;padding:16px;overflow-x:auto;font-size:13.5px;line-height:1.6}\n.method{font-weight:800;color:var(--blue)}\n.muted{color:var(--muted)}footer{margin-top:52px;padding-top:20px;border-top:1px solid var(--border);color:var(--muted);font-size:14px}\n</style>\n</head>\n<body>\n<div class=\"wrap\">\n<header>\n<img src=\"https://app.venomtechwrld.name.ng/assets/logo.jpg\" alt=\"VENOM TECH WRLD logo\">\n<div><div class=\"brand\">𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑</div><div class=\"sub\">Ban Checker API · VENOM TECH WRLD</div></div>\n</header>\n\n<section class=\"hero\">\n<h1>WhatsApp Ban Checker API</h1>\n<p>Check the ban status of a WhatsApp number from your own app, bot or website. One focused endpoint, completely free with no key required, and clear results: banned or not, ban type, violation, and whether an appeal is available.</p>\n<div class=\"pills\"><span class=\"pill\">Free</span><span class=\"pill\">No key required</span><span class=\"pill\">Optional free API key</span><span class=\"pill\">GET &amp; POST</span><span class=\"pill\">JSON response</span></div>\n<div class=\"btns\">\n<a class=\"btn\" href=\"#check\">Start checking — free</a>\n<a class=\"btn ghost\" href=\"/dashboard\">Get free API key</a>\n<a class=\"btn ghost\" href=\"https://check.venomtechwrld.name.ng/\">Try the checker</a>\n<a class=\"btn ghost\" href=\"https://t.me/venom_mod_bot/check\">Open Mini App</a>\n</div>\n</section>\n\n<h2>Base URL</h2>\n<div class=\"card\"><code>https://api.venomtechwrld.name.ng</code></div>\n\n<h2>Authentication</h2>\n<p><strong>None required. The API is completely free — no API key, no signup.</strong> Just send the number.</p>\n<p>Want a higher limit? <a href=\"/dashboard\"><strong>Sign in with Google or email</strong></a> to get a <strong>free API key</strong> and usage tracking. Send it as <code>Authorization: Bearer YOUR_FREE_KEY</code>.</p>\n\n<h2 id=\"check\">Check a number</h2>\n<div class=\"card\"><span class=\"method\">POST</span> <code>/check/status</code> &nbsp;·&nbsp; <span class=\"method\">GET</span> <code>/check/status?number=+1234567890</code></div>\n<table>\n<tr><th>Parameter</th><th>Required</th><th>Description</th></tr>\n<tr><td><code>number</code></td><td>Yes</td><td>Full international number with country code, for example <code>+1234567890</code>. Spaces, brackets and dashes are cleaned automatically.</td></tr>\n</table>\n\n<h3>Example — cURL</h3>\n<pre>curl -X POST https://api.venomtechwrld.name.ng/check/status \\\n  -H \"content-type: application/json\" \\\n  -d '{\"number\":\"+1234567890\"}'</pre>\n\n<h3>Example — JavaScript</h3>\n<pre>const res = await fetch(\"https://api.venomtechwrld.name.ng/check/status\", {\n  method: \"POST\",\n  headers: { \"content-type\": \"application/json\" },\n  body: JSON.stringify({ number: \"+1234567890\" })\n});\nconst data = await res.json();</pre>\n\n<h3>Example — Python</h3>\n<pre>import requests\nres = requests.post(\n    \"https://api.venomtechwrld.name.ng/check/status\",\n    json={\"number\": \"+1234567890\"},\n)\nprint(res.json())</pre>\n\n<h3>Response</h3>\n<pre>{\n  \"ok\": true,\n  \"number\": \"+1234567890\",\n  \"country\": \"United States\",\n  \"banStatus\": \"not_banned\",\n  \"isBanned\": false,\n  \"officialWhatsApp\": false,\n  \"banType\": null,\n  \"violation\": null,\n  \"canAppeal\": null,\n  \"appealStatus\": null,\n  \"appealCreated\": null,\n  \"full\": { }\n}</pre>\n<p class=\"muted\">The <code>full</code> field carries the complete result data. Fields that do not apply to a number are returned as <code>null</code>.</p>\n\n<h2>Limits</h2>\n<p>Completely free, with fair-use rate limits only to prevent abuse:</p>\n<table>\n<tr><th>Limit</th><th>Value</th></tr>\n<tr><td>Per IP address (no key)</td><td>30 requests / minute</td></tr>\n<tr><td>With free API key</td><td>120 requests / minute</td></tr>\n<tr><td>Per number checked</td><td>10 requests / minute</td></tr>\n</table>\n<p class=\"muted\">Rate-limit headers (<code>X-RateLimit-Limit</code>, <code>X-RateLimit-Remaining</code>, <code>X-RateLimit-Reset</code>) are included in check responses. Questions: <a href=\"mailto:api@venomtechwrld.name.ng\">api@venomtechwrld.name.ng</a>.</p>\n\n<h2>Errors</h2>\n<table>\n<tr><th>Status</th><th>Code</th><th>Meaning</th></tr>\n<tr><td>400</td><td><code>invalid_number</code></td><td>A valid international number is required.</td></tr>\n<tr><td>404</td><td><code>not_found</code></td><td>Unknown endpoint.</td></tr>\n<tr><td>429</td><td><code>rate_limited</code></td><td>Too many requests — wait and try again.</td></tr>\n<tr><td>502</td><td><code>checker_unavailable</code></td><td>The checker is temporarily unavailable.</td></tr>\n</table>\n\n<h2>Health</h2>\n<div class=\"card\"><span class=\"method\">GET</span> <code>/health</code> — free.</div>\n\n<h2>More from VENOM TECH WRLD</h2>\n<div class=\"btns\">\n<a class=\"btn ghost\" href=\"https://t.me/venom_mod_bot\">Telegram Bot</a>\n<a class=\"btn ghost\" href=\"https://check.venomtechwrld.name.ng/\">Check Website</a>\n<a class=\"btn ghost\" href=\"https://app.venomtechwrld.name.ng/\">Android App</a>\n<a class=\"btn ghost\" href=\"https://app.venomtechwrld.name.ng/privacy/\">Privacy Policy</a>\n<a class=\"btn ghost\" href=\"https://github.com/Venomtechwrld/venom-ban-checker\">Documentation on GitHub</a>\n<a class=\"btn ghost\" href=\"https://github.com/Venomtechwrld/whatsapp-ban-checker-api\">Checker API Repo</a>\n</div>\n\n<footer>\n<p><strong>VENOM TECH WRLD</strong> · API support: <a href=\"mailto:api@venomtechwrld.name.ng\">api@venomtechwrld.name.ng</a> · General support: <a href=\"mailto:support@venomtechwrld.name.ng\">support@venomtechwrld.name.ng</a></p>\n<p>This service is not affiliated with WhatsApp or Meta.</p>\n</footer>\n</div>\n</body>\n</html>\n";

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

// ---- stateless auth: HMAC-signed session cookie + signed API keys ----
// No KV/D1 writes: session, email-code challenge and API key are all
// signed tokens verified with SESSION_SECRET. Usage counters are memory
// approximations per isolate; exact counts/revocation need the optional
// D1 upgrade (docs/d1-schema.sql).
const usageMemory = new Map();
const enc = new TextEncoder();
const b64url = (buf) => btoa(String.fromCharCode(...new Uint8Array(buf))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const b64urlJson = (obj) => b64url(enc.encode(JSON.stringify(obj)));
function unb64urlJson(s) {
  try { return JSON.parse(atob(s.replace(/-/g, '+').replace(/_/g, '/'))); } catch { return null; }
}
async function hmac(secret, data) {
  const key = await crypto.subtle.importKey('raw', enc.encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return b64url(await crypto.subtle.sign('HMAC', key, enc.encode(data)));
}
function timingSafeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false;
  let diff = 0; for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}
async function signToken(env, payload) {
  const body = b64urlJson(payload);
  return body + '.' + await hmac(env.SESSION_SECRET, body);
}
async function verifyToken(env, token) {
  if (!env.SESSION_SECRET || !token || typeof token !== 'string') return null;
  const [body, sig] = token.split('.');
  if (!body || !sig) return null;
  if (!timingSafeEqual(sig, await hmac(env.SESSION_SECRET, body))) return null;
  const payload = unb64urlJson(body);
  if (!payload || (payload.exp && payload.exp < Math.floor(Date.now() / 1000))) return null;
  return payload;
}
function parseCookies(req) {
  const out = {};
  for (const part of (req.headers.get('cookie') || '').split(';')) {
    const i = part.indexOf('='); if (i > 0) out[part.slice(0, i).trim()] = decodeURIComponent(part.slice(i + 1).trim());
  }
  return out;
}
const SESSION_COOKIE = 'vbc_session';
function sessionCookie(token, maxAge = 2592000) {
  return `${SESSION_COOKIE}=${encodeURIComponent(token)}; Path=/; HttpOnly; Secure; SameSite=Lax; Max-Age=${maxAge}`;
}
async function getSession(req, env) {
  const payload = await verifyToken(env, parseCookies(req)[SESSION_COOKIE]);
  return payload && payload.typ === 'session' ? payload : null;
}
async function makeSession(env, user) {
  const now = Math.floor(Date.now() / 1000);
  return signToken(env, { typ: 'session', sub: user.sub, email: user.email, name: user.name || '', picture: user.picture || '', provider: user.provider, keyVer: user.keyVer || 1, iat: now, exp: now + 2592000 });
}
// API key: vbc_free_<signed payload>. Regenerate bumps keyVer in the
// session so the dashboard shows a new key; old signed keys stay valid
// until expiry unless revoked via the optional D1 upgrade / secret rotation.
async function makeApiKey(env, session) {
  const now = Math.floor(Date.now() / 1000);
  return 'vbc_free_' + await signToken(env, { typ: 'apikey', sub: session.sub, ver: session.keyVer || 1, iat: now, exp: now + 31536000 });
}
async function verifyApiKey(env, key) {
  if (!key || !key.startsWith('vbc_free_')) return null;
  const payload = await verifyToken(env, key.slice('vbc_free_'.length));
  return payload && payload.typ === 'apikey' ? payload : null;
}
function requireAuthConfig(env) {
  return env.SESSION_SECRET ? null : err('sign-in is not configured yet', 503, 'auth_not_configured');
}
const htmlEsc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

function dashboardHtml(session, apiKey, usage, limits) {
  const signedIn = !!session;
  return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Developer Dashboard — 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API</title>
<style>:root{--blue:#2563eb;--bg:#fff;--card:#f6f8ff;--text:#0b1220;--muted:#5b6b82;--border:#dbe4f5}
@media(prefers-color-scheme:dark){:root{--bg:#000;--card:#0a0f1c;--text:#f4f7ff;--muted:#9db0cc;--border:#1c2a47}}
*{box-sizing:border-box}body{margin:0;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;background:var(--bg);color:var(--text);line-height:1.55}
.wrap{max-width:760px;margin:0 auto;padding:24px 18px 64px}header{display:flex;gap:14px;align-items:center;padding:10px 0 22px;border-bottom:1px solid var(--border)}
header img{width:56px;height:56px;border-radius:14px}.brand{font-weight:800;font-size:20px}.sub{color:var(--muted);font-size:14px}
.card{background:var(--card);border:1px solid var(--border);border-radius:16px;padding:20px;margin:16px 0}
.btn{display:inline-block;background:var(--blue);color:#fff;border:0;border-radius:12px;padding:12px 20px;font-weight:700;cursor:pointer;font-size:15px}
.btn.ghost{background:transparent;color:var(--blue);border:1px solid var(--blue)}
input{width:100%;padding:12px;border:1px solid var(--border);border-radius:12px;background:var(--bg);color:var(--text);font-size:16px;margin:8px 0}
code{font-family:ui-monospace,Menlo,Consolas,monospace;word-break:break-all}.muted{color:var(--muted)}a{color:var(--blue);text-decoration:none}
.row{display:flex;flex-wrap:wrap;gap:10px;align-items:center}.big{font-size:30px;font-weight:800}</style></head>
<body><div class="wrap">
<header><img src="https://app.venomtechwrld.name.ng/assets/logo.jpg" alt="VENOM TECH WRLD logo">
<div><div class="brand">𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑</div><div class="sub">Ban Checker API · Developer Dashboard</div></div></header>
${signedIn ? `
<h1>Welcome${session.name ? ', ' + htmlEsc(session.name) : ''}</h1>
<p class="muted">Signed in as ${htmlEsc(session.email)} (${htmlEsc(session.provider)}). Your API key is free.</p>
<div class="card"><h2>Your free API key</h2><p><code id="key">${htmlEsc(apiKey)}</code></p>
<div class="row"><button class="btn" onclick="navigator.clipboard.writeText(document.getElementById('key').textContent);this.textContent='Copied'">Copy key</button>
<button class="btn ghost" onclick="fetch('/api/keys/regenerate',{method:'POST'}).then(r=>r.json()).then(d=>{if(d.apiKey)document.getElementById('key').textContent=d.apiKey})">Regenerate</button></div>
<p class="muted">Send it as <code>Authorization: Bearer YOUR_KEY</code>. Checking without a key stays free too.</p></div>
<div class="card"><h2>Usage</h2><p class="big">${usage} <span class="muted" style="font-size:15px">checks today (approx.)</span></p>
<p class="muted">With key: ${limits.key}/minute · Without key: ${limits.ip}/minute per IP · Per number: ${limits.number}/minute</p></div>
<div class="row"><a class="btn ghost" href="/">API docs</a>
<button class="btn ghost" onclick="fetch('/auth/logout',{method:'POST'}).then(()=>location.reload())">Sign out</button></div>`
: `
<h1>Get your free API key</h1>
<p class="muted">The Ban Checker API is completely free with no key. Sign in only if you want a free API key with a higher limit and usage tracking.</p>
<div class="card"><h2>Sign in</h2>
<p><a class="btn" href="/auth/google">Continue with Google</a></p>
<p class="muted">or sign in with email — we send a 6-digit code from noreply@venomtechwrld.name.ng</p>
<input id="email" type="email" placeholder="you@example.com" autocomplete="email">
<button class="btn" onclick="sendCode()">Send code</button>
<div id="codeBox" style="display:none"><input id="code" inputmode="numeric" maxlength="6" placeholder="6-digit code">
<button class="btn" onclick="verifyCode()">Verify &amp; sign in</button></div>
<p id="msg" class="muted"></p></div>
<p><a href="/">← Back to API docs</a></p>
<script>let challenge='';
async function sendCode(){const email=document.getElementById('email').value.trim();
const r=await fetch('/auth/email',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({email})});
const d=await r.json();document.getElementById('msg').textContent=d.ok?'Code sent — check your email.':(d.error||'Could not send code.');
if(d.ok){challenge=d.challenge;document.getElementById('codeBox').style.display='block';}}
async function verifyCode(){const email=document.getElementById('email').value.trim();const code=document.getElementById('code').value.trim();
const r=await fetch('/auth/email/verify',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({email,code,challenge})});
const d=await r.json();if(d.ok)location.reload();else document.getElementById('msg').textContent=d.error||'Invalid code.';}</script>`}
</div></body></html>`;
}

async function dashboard(req, env) {
  const session = await getSession(req, env);
  const limits = { ip: Number(env.IP_BURST_LIMIT || 30), key: Number(env.KEY_BURST_LIMIT || 120), number: Number(env.NUMBER_BURST_LIMIT || 10) };
  const apiKey = session && env.SESSION_SECRET ? await makeApiKey(env, session) : '';
  const usage = session ? (usageMemory.get(session.sub + ':' + new Date().toISOString().slice(0, 10)) || 0) : 0;
  return new Response(dashboardHtml(session, apiKey, usage, limits), { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' } });
}

async function googleStart(req, env) {
  const bad = requireAuthConfig(env); if (bad) return bad;
  if (!env.GOOGLE_CLIENT_ID) return err('Google sign-in is not configured yet', 503, 'google_not_configured');
  const origin = new URL(req.url).origin;
  const state = await signToken(env, { typ: 'oauth_state', nonce: crypto.randomUUID(), exp: Math.floor(Date.now() / 1000) + 600 });
  const u = new URL('https://accounts.google.com/o/oauth2/v2/auth');
  u.searchParams.set('client_id', env.GOOGLE_CLIENT_ID);
  u.searchParams.set('redirect_uri', origin + '/auth/google/callback');
  u.searchParams.set('response_type', 'code');
  u.searchParams.set('scope', 'openid email profile');
  u.searchParams.set('state', state);
  u.searchParams.set('prompt', 'select_account');
  return new Response(null, { status: 302, headers: { location: u.toString(), 'set-cookie': `vbc_oauth_state=${encodeURIComponent(state)}; Path=/auth; HttpOnly; Secure; SameSite=Lax; Max-Age=600` } });
}

async function googleCallback(req, env) {
  const bad = requireAuthConfig(env); if (bad) return bad;
  if (!env.GOOGLE_CLIENT_ID || !env.GOOGLE_CLIENT_SECRET) return err('Google sign-in is not configured yet', 503, 'google_not_configured');
  const url = new URL(req.url);
  const code = url.searchParams.get('code');
  const state = url.searchParams.get('state');
  if (!code || !state || state !== parseCookies(req).vbc_oauth_state || !(await verifyToken(env, state))) {
    return err('invalid sign-in state, please try again', 400, 'invalid_state');
  }
  const tokenRes = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ code, client_id: env.GOOGLE_CLIENT_ID, client_secret: env.GOOGLE_CLIENT_SECRET, redirect_uri: url.origin + '/auth/google/callback', grant_type: 'authorization_code' }),
  });
  const token = await tokenRes.json().catch(() => null);
  if (!tokenRes.ok || !token?.access_token) return err('Google sign-in failed, please try again', 502, 'google_failed');
  const infoRes = await fetch('https://openidconnect.googleapis.com/v1/userinfo', { headers: { authorization: 'Bearer ' + token.access_token } });
  const info = await infoRes.json().catch(() => null);
  if (!infoRes.ok || !info?.email || info.email_verified === false) return err('Google account email could not be verified', 400, 'email_unverified');
  const session = await makeSession(env, { sub: 'google:' + info.sub, email: info.email, name: info.name, picture: info.picture, provider: 'google' });
  return new Response(null, { status: 302, headers: { location: '/dashboard', 'set-cookie': sessionCookie(session) } });
}

const validEmail = (e) => /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(String(e || '').trim());

async function emailStart(req, env) {
  const bad = requireAuthConfig(env); if (bad) return bad;
  const body = await req.json().catch(() => ({}));
  const email = String(body.email || '').trim().toLowerCase();
  if (!validEmail(email)) return err('valid email required', 400, 'invalid_email');
  const ip = req.headers.get('cf-connecting-ip') || 'unknown';
  if (hit(`email-ip:${ip}`, 5, 600000).limited || hit(`email:${email}`, 3, 600000).limited) {
    return err('too many codes requested, please wait 10 minutes', 429, 'rate_limited');
  }
  const code = String(Math.floor(100000 + Math.random() * 900000));
  const exp = Math.floor(Date.now() / 1000) + 600;
  const codeHash = await hmac(env.SESSION_SECRET, `email-code:${email}:${code}:${exp}`);
  const challenge = await signToken(env, { typ: 'email_challenge', email, codeHash, exp });
  if (!env.RESEND_API_KEY) {
    if (env.EMAIL_DEV_MODE === 'true') return json({ ok: true, challenge, devCode: code });
    return err('email sign-in is not configured yet', 503, 'email_not_configured');
  }
  const res = await fetch('https://api.resend.com/emails', {
    method: 'POST',
    headers: { authorization: 'Bearer ' + env.RESEND_API_KEY, 'content-type': 'application/json' },
    body: JSON.stringify({
      from: env.EMAIL_FROM || 'VENOM TECH WRLD <noreply@venomtechwrld.name.ng>',
      reply_to: 'support@venomtechwrld.name.ng',
      to: [email],
      subject: code + ' is your 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API sign-in code',
      html: `<div style="font-family:Arial,sans-serif;max-width:520px;margin:auto"><h2 style="color:#2563eb">𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑</h2><p>Your sign-in code is:</p><p style="font-size:36px;font-weight:800;letter-spacing:6px;color:#2563eb">${code}</p><p>It expires in 10 minutes. If you did not request it, ignore this email.</p><p style="color:#5b6b82">VENOM TECH WRLD · support@venomtechwrld.name.ng</p></div>`,
      text: `Your 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API sign-in code is ${code}. It expires in 10 minutes.`,
    }),
  });
  if (!res.ok) return err('could not send the code, please try again', 502, 'email_send_failed');
  return json({ ok: true, challenge });
}

async function emailVerify(req, env) {
  const bad = requireAuthConfig(env); if (bad) return bad;
  const body = await req.json().catch(() => ({}));
  const email = String(body.email || '').trim().toLowerCase();
  const code = String(body.code || '').trim();
  const challenge = await verifyToken(env, body.challenge);
  if (!challenge || challenge.typ !== 'email_challenge' || challenge.email !== email || !/^\d{6}$/.test(code)) {
    return err('invalid or expired code', 400, 'invalid_code');
  }
  if (hit(`email-verify:${email}`, 5, 600000).limited) return err('too many attempts, request a new code', 429, 'rate_limited');
  const expected = await hmac(env.SESSION_SECRET, `email-code:${email}:${code}:${challenge.exp}`);
  if (!timingSafeEqual(expected, challenge.codeHash)) return err('invalid or expired code', 400, 'invalid_code');
  const session = await makeSession(env, { sub: 'email:' + email, email, provider: 'email' });
  return json({ ok: true }, 200, { 'set-cookie': sessionCookie(session) });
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
  // Optional free API key -> higher limit. No key stays completely free.
  const authHeader = req.headers.get('authorization') || '';
  const presentedKey = authHeader.startsWith('Bearer ') ? authHeader.slice(7).trim() : (req.headers.get('x-api-key') || '');
  let keyPayload = null;
  if (presentedKey) {
    keyPayload = await verifyApiKey(env, presentedKey);
    if (!keyPayload) return err('invalid API key — sign in at /dashboard for a free key, or check without a key', 401, 'invalid_api_key');
  }
  const ipLimit = keyPayload ? Number(env.KEY_BURST_LIMIT || 120) : Number(env.IP_BURST_LIMIT || 30);
  const ipHit = hit(keyPayload ? `key:${keyPayload.sub}` : `ip:${ip}`, ipLimit, 60000);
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
  if (keyPayload) {
    const dayKey = keyPayload.sub + ':' + new Date().toISOString().slice(0, 10);
    usageMemory.set(dayKey, (usageMemory.get(dayKey) || 0) + 1);
  }
  return json(cleanCheckResult(payload, number), 200, rateHeaders);
}

const OPENAPI = {
  openapi: '3.1.0',
  info: { title: '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 API', version: '1.0.0', contact: { email: 'api@venomtechwrld.name.ng' } },
  servers: [{ url: 'https://api.venomtechwrld.name.ng' }],
  components: { securitySchemes: { freeApiKey: { type: 'http', scheme: 'bearer', description: 'Optional free API key from /dashboard (Google or email sign-in) for a higher limit. No key also works, completely free.' } } },
  paths: {
    '/health': { get: { summary: 'Health check (free)', responses: { 200: { description: 'OK' } } } },
    '/check/status': {
      get: { summary: 'Check WhatsApp ban status (free; optional free API key for higher limit)', security: [{}, { freeApiKey: [] }], parameters: [{ name: 'number', in: 'query', required: true, schema: { type: 'string', example: '+1234567890' } }], responses: { 200: { description: 'Check result' }, 401: { description: 'Invalid API key' }, 429: { description: 'Rate limited' } } },
      post: { summary: 'Check WhatsApp ban status (free; optional free API key for higher limit)', security: [{}, { freeApiKey: [] }], requestBody: { required: true, content: { 'application/json': { schema: { type: 'object', required: ['number'], properties: { number: { type: 'string', example: '+1234567890' } } } } } }, responses: { 200: { description: 'Check result' }, 401: { description: 'Invalid API key' }, 429: { description: 'Rate limited' } } },
    },
  },
};

export default {
  async fetch(req, env = {}) {
    const url = new URL(req.url);
    const p = url.pathname.replace(/\/$/, '') || '/';
    if (req.method === 'OPTIONS') {
      return new Response(null, { headers: { 'access-control-allow-origin': '*', 'access-control-allow-methods': 'GET,POST,OPTIONS', 'access-control-allow-headers': 'content-type,authorization,x-api-key' } });
    }
    if (p === '/dashboard' && req.method === 'GET') return dashboard(req, env);
    if (p === '/auth/google' && req.method === 'GET') return googleStart(req, env);
    if (p === '/auth/google/callback' && req.method === 'GET') return googleCallback(req, env);
    if (p === '/auth/email' && req.method === 'POST') return emailStart(req, env);
    if (p === '/auth/email/verify' && req.method === 'POST') return emailVerify(req, env);
    if (p === '/auth/logout' && req.method === 'POST') return json({ ok: true }, 200, { 'set-cookie': sessionCookie('', 0) });
    if (p === '/api/me' && req.method === 'GET') {
      const session = await getSession(req, env);
      if (!session) return err('not signed in', 401, 'not_signed_in');
      return json({ ok: true, email: session.email, name: session.name, provider: session.provider, apiKey: await makeApiKey(env, session), usageTodayApprox: usageMemory.get(session.sub + ':' + new Date().toISOString().slice(0, 10)) || 0 });
    }
    if (p === '/api/keys/regenerate' && req.method === 'POST') {
      const bad = requireAuthConfig(env); if (bad) return bad;
      const session = await getSession(req, env);
      if (!session) return err('not signed in', 401, 'not_signed_in');
      const renewed = { ...session, keyVer: (session.keyVer || 1) + 1 };
      const token = await makeSession(env, renewed);
      return json({ ok: true, apiKey: await makeApiKey(env, renewed) }, 200, { 'set-cookie': sessionCookie(token) });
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
