const ISS = 'https://oauth.telegram.org';
const AUD = '8814155035';
const SESSION_COOKIE = 'venom_session';
const SESSION_MAX_AGE = 7 * 86400;
// First-visit anti-bot pass: once a browser passes Turnstile on the check
// website, this signed cookie remembers it so the challenge is not shown
// again on later visits (until it expires or cookies are cleared). It is
// separate from the Telegram session, so logging out does not remove it.
const ANTIBOT_COOKIE = 'venom_antibot_passed';
const ANTIBOT_MAX_AGE = 180 * 86400;
// The app file is streamed through check.venomtechwrld.name.ng/download
// so visitors download it on this same website with no redirect.
const APP_DOWNLOAD_UPSTREAM = 'https://app8814155035.tgcloud.ai/venom-ban-checker.bin';
const APP_DOWNLOAD_FILENAME = 'venom-ban-checker.apk';

class ApiError extends Error {
  constructor(code, status = 400, message = code, detail = '') {
    super(message);
    this.code = code;
    this.status = status;
    this.detail = detail;
  }
}

function b64uToBytes(value) {
  const clean = String(value || '').replace(/-/g, '+').replace(/_/g, '/');
  const padded = clean + '='.repeat((4 - (clean.length % 4)) % 4);
  return Uint8Array.from(atob(padded), c => c.charCodeAt(0));
}
function bytesToB64u(bytes) {
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}
function encodeJson(value) {
  return bytesToB64u(new TextEncoder().encode(JSON.stringify(value)));
}
function decodeJsonPart(value) {
  return JSON.parse(new TextDecoder().decode(b64uToBytes(value)));
}
function safeString(value, max = 300) {
  return typeof value === 'string' ? value.slice(0, max) : '';
}
function cleanName(value, username = '') {
  let name = value;
  if (name && typeof name === 'object') name = name.name || [name.first_name || name.given_name, name.last_name || name.family_name].filter(Boolean).join(' ');
  name = String(name || '').replace(/\{[^}]*\}/g, ' ').replace(/["'`;]/g, ' ').replace(/\s+/g, ' ').replace(/^[\s\u00b7\u2022|\-]+|[\s\u00b7\u2022|\-]+$/g, '').trim();
  if (!name || /^[\{\[]/.test(name)) name = username ? '@' + String(username).replace(/^@/, '') : 'Telegram user';
  return name.slice(0, 75);
}
function telegramUserId(claims) {
  const id = claims?.id ?? claims?.sub;
  return id === undefined || id === null || id === '' ? '' : String(id);
}
function profileFromClaims(claims) {
  return {
    id: telegramUserId(claims),
    sub: safeString(String(claims?.sub || ''), 128),
    name: cleanName(claims?.name || [claims?.given_name, claims?.family_name].filter(Boolean).join(' '), claims?.preferred_username || claims?.username || ''),
    username: safeString(claims?.preferred_username || claims?.username || '', 64).replace(/^@/, ''),
    picture: safeString(claims?.picture || '', 1000),
  };
}

async function verifyTelegram(token, fetchImpl = fetch) {
  if (!token || typeof token !== 'string') throw new ApiError('telegram_token_missing', 401, 'Telegram login did not return a token. Try again.');
  const parts = token.split('.');
  if (parts.length !== 3 || parts.some(part => !part)) throw new ApiError('telegram_token_malformed', 401, 'Telegram login token was incomplete. Try again.');
  let header, claims;
  try {
    header = decodeJsonPart(parts[0]);
    claims = decodeJsonPart(parts[1]);
  } catch {
    throw new ApiError('telegram_token_malformed', 401, 'Telegram login token could not be read. Try again.');
  }
  if (claims.iss !== ISS) throw new ApiError('telegram_issuer_invalid', 401, 'Telegram login came from an unexpected issuer.');
  const audiences = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
  if (!audiences.some(aud => String(aud) === AUD)) throw new ApiError('telegram_audience_invalid', 401, 'Telegram login was issued for a different app.');
  const now = Math.floor(Date.now() / 1000);
  if (!Number.isFinite(Number(claims.exp))) throw new ApiError('telegram_expiry_missing', 401, 'Telegram login token has no expiry.');
  if (Number(claims.exp) <= now - 60) throw new ApiError('telegram_token_expired', 401, 'Telegram login expired. Try again.');
  if (claims.iat && Number(claims.iat) > now + 300) throw new ApiError('telegram_token_not_yet_valid', 401, 'Telegram login time is not valid yet. Try again.');
  if (!telegramUserId(claims)) throw new ApiError('telegram_user_missing', 401, 'Telegram login did not include your account ID.');

  let jwks;
  try {
    const response = await fetchImpl(`${ISS}/.well-known/jwks.json`, { headers: { accept: 'application/json' } });
    if (!response.ok) throw new Error(`jwks_${response.status}`);
    jwks = await response.json();
  } catch {
    throw new ApiError('telegram_keys_unavailable', 502, 'Telegram login keys could not be loaded. Try again.');
  }
  const keys = Array.isArray(jwks?.keys) ? jwks.keys : [];
  const jwk = keys.find(key => key.kid === header.kid) || (header.kid ? null : keys.find(key => key.alg === header.alg));
  if (!jwk) throw new ApiError('telegram_key_unknown', 401, 'Telegram login signing key was not recognized.');

  const algorithms = {
    RS256: { import: { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, verify: { name: 'RSASSA-PKCS1-v1_5' } },
    ES256: { import: { name: 'ECDSA', namedCurve: 'P-256' }, verify: { name: 'ECDSA', hash: 'SHA-256' } },
    EdDSA: { import: { name: 'Ed25519' }, verify: { name: 'Ed25519' } },
    // WebCrypto does not support secp256k1 in Cloudflare Workers. Return a
    // distinct, actionable code instead of a generic login failure.
    ES256K: null,
  };
  if (!(header.alg in algorithms)) throw new ApiError('telegram_algorithm_unsupported', 401, `Telegram login algorithm ${safeString(header.alg, 20) || 'unknown'} is not supported.`);
  const algorithm = algorithms[header.alg];
  if (!algorithm) throw new ApiError('telegram_algorithm_unsupported', 401, 'Telegram login is using ES256K. Change Login Widget signing algorithm to RS256 in BotFather, then try again.');
  if (jwk.alg && jwk.alg !== header.alg) throw new ApiError('telegram_key_algorithm_mismatch', 401, 'Telegram login key does not match its token.');

  let valid = false;
  try {
    const key = await crypto.subtle.importKey('jwk', jwk, algorithm.import, false, ['verify']);
    valid = await crypto.subtle.verify(
      algorithm.verify,
      key,
      b64uToBytes(parts[2]),
      new TextEncoder().encode(`${parts[0]}.${parts[1]}`),
    );
  } catch {
    throw new ApiError('telegram_signature_check_failed', 401, 'Telegram login signature could not be checked.');
  }
  if (!valid) throw new ApiError('telegram_signature_invalid', 401, 'Telegram login signature was invalid.');
  return claims;
}

async function hmacKey(secret, usages) {
  return crypto.subtle.importKey('raw', new TextEncoder().encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, usages);
}
async function createSession(env, profile) {
  const header = encodeJson({ alg: 'HS256', typ: 'JWT' });
  const payload = encodeJson({
    sub: profile.id,
    telegramSub: profile.sub,
    name: profile.name,
    username: profile.username,
    picture: profile.picture,
    iat: Math.floor(Date.now() / 1000),
    exp: Math.floor(Date.now() / 1000) + SESSION_MAX_AGE,
  });
  const key = await hmacKey(env.SESSION_SECRET, ['sign']);
  const signature = await crypto.subtle.sign('HMAC', key, new TextEncoder().encode(`${header}.${payload}`));
  return `${header}.${payload}.${bytesToB64u(new Uint8Array(signature))}`;
}
async function readSession(env, request) {
  if (!env.SESSION_SECRET) return null;
  const match = (request.headers.get('cookie') || '').match(new RegExp(`(?:^|;\\s*)${SESSION_COOKIE}=([^;]+)`));
  if (!match) return null;
  try {
    const [header, payload, signature] = decodeURIComponent(match[1]).split('.');
    if (!header || !payload || !signature) return null;
    const key = await hmacKey(env.SESSION_SECRET, ['verify']);
    const valid = await crypto.subtle.verify('HMAC', key, b64uToBytes(signature), new TextEncoder().encode(`${header}.${payload}`));
    if (!valid) return null;
    const claims = decodeJsonPart(payload);
    if (!claims.sub || Number(claims.exp) * 1000 <= Date.now()) return null;
    return {
      id: String(claims.sub),
      sub: safeString(claims.telegramSub || '', 128),
      name: cleanName(claims.name || '', claims.username || ''),
      username: safeString(claims.username || '', 64),
      picture: safeString(claims.picture || '', 1000),
    };
  } catch {
    return null;
  }
}
function sessionCookie(value, maxAge = SESSION_MAX_AGE) {
  return `${SESSION_COOKIE}=${encodeURIComponent(value)}; HttpOnly; Secure; SameSite=Lax; Path=/; Max-Age=${maxAge}`;
}

const defaultSettings = () => ({ theme: 'auto', language: 'en', notifyUnban: false, saveResults: true });
function cleanSettings(input = {}, base = defaultSettings()) {
  const themes = ['auto', 'light', 'dark'];
  const migrateTheme = value => ['gold', 'emerald', 'royal', 'rose'].includes(value) ? 'dark' : value;
  return {
    theme: themes.includes(migrateTheme(input.theme)) ? migrateTheme(input.theme)
      : themes.includes(migrateTheme(base.theme)) ? migrateTheme(base.theme) : 'auto',
    language: /^[a-z]{2}(?:-[A-Z]{2})?$/.test(input.language || '') ? input.language : base.language,
    notifyUnban: typeof input.notifyUnban === 'boolean' ? input.notifyUnban : base.notifyUnban,
    saveResults: typeof input.saveResults === 'boolean' ? input.saveResults : base.saveResults,
    themeUpdatedAt: Number(input.themeUpdatedAt) || Number(base.themeUpdatedAt) || 0,
    updatedAt: Number(input.updatedAt) || Number(base.updatedAt) || 0,
  };
}
function cleanHistoryEntry(entry = {}) {
  const number = String(entry.number || entry.phone || '').replace(/[^\d+]/g, '').slice(0, 16);
  if (!number) return null;
  const status = safeString(entry.status || entry.result?.status || entry.banStatus || 'unknown', 40).toLowerCase();
  return {
    number: number.startsWith('+') ? number : `+${number}`,
    country: safeString(entry.country || entry.countryCode || '', 80),
    status,
    checkedAt: Number(entry.checkedAt) || Date.parse(entry.checkedAt || '') || Date.now(),
    result: entry.result && typeof entry.result === 'object' ? entry.result : undefined,
  };
}
function accountKey(userId) { return `account:${userId}`; }
// Storage: RATE is the primary KV binding (keys prefixed so account/sync
// data never collides with rate-limit keys in that namespace). ACCOUNT_KV
// is a legacy fallback: reads fall through to its original unprefixed keys
// (so existing accounts/snapshots migrate on next write), and writes use it
// only if RATE is missing or throws. This keeps account/sync/owner queues
// working even when the ACCOUNT_KV binding is broken live.
const RATE_KEY_PREFIX = 'venom-check:';
// In-isolate caches cut KV reads drastically: repeated /api/auth/me polls
// and sync-queue checks are served from memory for a short TTL. Writes
// through this isolate refresh the cache; bot-sync pushes update it too,
// so a fresh snapshot is visible immediately on the isolate that got it
// and within the TTL elsewhere.
const ACCOUNT_CACHE_TTL_MS = 10 * 60 * 1000;
const SYNC_STALE_MS = 6 * 60 * 60 * 1000; // queue a bot sync at most ~4x/day/user, not every 5 min
const accountCache = new Map(); // telegramId -> { at, stored }
const syncQueuedAt = new Map(); // telegramId -> last queue time (this isolate)
const ownerSeenIds = new Set(); // dedupe without a KV read on repeat events
// Circuit breaker: once KV reports the daily limit, stop spending
// operations until the UTC reset. Memory + Cache API marker (no KV ops),
// so checker/CAPTCHA paths keep working while KV is blocked.
let kvBlockedUntil = 0;
const KV_BLOCKED_CACHE_KEY = 'https://kv-blocked.venom-check.internal/marker';
function nextUtcMidnight(){ const d=new Date(); return Date.UTC(d.getUTCFullYear(),d.getUTCMonth(),d.getUTCDate()+1); }
function isKvLimitError(e){ return /daily|limit|quota|429|too many/i.test(`${e?.name||''} ${e?.message||e||''}`); }
async function kvIsBlocked(){
  if (Date.now() < kvBlockedUntil) return true;
  try {
    const hit = await caches?.default?.match(KV_BLOCKED_CACHE_KEY);
    if (hit) { kvBlockedUntil = Number(await hit.text()) || nextUtcMidnight(); return Date.now() < kvBlockedUntil; }
  } catch {}
  return false;
}
async function markKvBlocked(){
  kvBlockedUntil = nextUtcMidnight();
  try {
    const ttl = Math.max(60, Math.floor((kvBlockedUntil - Date.now())/1000));
    await caches?.default?.put(KV_BLOCKED_CACHE_KEY, new Response(String(kvBlockedUntil), { headers:{'cache-control':`public, max-age=${ttl}`} }));
  } catch {}
}
function storageBackends(env) {
  return [
    { name: 'RATE', kv: env?.RATE, prefix: RATE_KEY_PREFIX },
    { name: 'ACCOUNT_KV', kv: env?.ACCOUNT_KV, prefix: '' },
  ].filter(backend => backend.kv && typeof backend.kv.get === 'function' && typeof backend.kv.put === 'function');
}
function hasStorage(env) { return storageBackends(env).length > 0; }
// Safe diagnostic: error name/message only, secrets/tokens/URLs stripped,
// length-capped. Never includes binding values or request data.
function safeStorageDetail(error) {
  const raw = `${error?.name || 'Error'}: ${error?.message || error || 'unknown error'}`;
  return raw
    .replace(/https?:\/\/\S+/gi, '[url]')
    .replace(/\b(bearer|token|secret|password|authorization)\b\s*[:=]?\s*\S+/gi, '$1=[redacted]')
    .replace(/[^\w .,:;()\-/[\]]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 180);
}
class StorageError extends Error {
  constructor(detail) { super(detail); this.name = 'StorageError'; this.detail = detail; }
}
// KV get(key,'json') throws on a corrupted/non-JSON stored value, so read
// text and parse safely. Corrupted values are treated as empty (falling
// through to the next backend) and overwritten on next put. Returns null
// when storage is reachable but the key is absent; throws StorageError
// only when no backend could be read at all.
async function kvGetJson(env, key, { legacyFallback = false } = {}) {
  if (await kvIsBlocked()) throw new StorageError('kv daily limit reached; operations paused until UTC reset');
  // KV read quota: when RATE is reachable, its answer (including absent)
  // is final -- never spend a second read on ACCOUNT_KV. The legacy
  // fallback read is only for one-off account migration reads.
  const all = storageBackends(env);
  const backends = legacyFallback || !all.some(b => b.name === 'RATE')
    ? all
    : all.filter(b => b.name === 'RATE');
  if (!backends.length) throw new StorageError('no KV binding configured (RATE/ACCOUNT_KV)');
  const errors = [];
  let reachable = false;
  for (const backend of backends) {
    let raw;
    try {
      raw = await backend.kv.get(backend.prefix + key);
      reachable = true;
    } catch (error) {
      if (isKvLimitError(error)) await markKvBlocked();
      errors.push(`${backend.name}: ${safeStorageDetail(error)}`);
      continue;
    }
    if (raw === null || raw === undefined || raw === '') continue;
    if (typeof raw !== 'string') return raw;
    try { return JSON.parse(raw); } catch { /* corrupted: try next backend */ }
  }
  if (reachable) return null;
  throw new StorageError(errors.join('; ').slice(0, 300));
}
async function kvPutJson(env, key, value) {
  if (await kvIsBlocked()) throw new StorageError('kv daily limit reached; operations paused until UTC reset');
  const all = storageBackends(env);
  // Primary only when RATE exists: a failed RATE put must not spend a
  // second write on ACCOUNT_KV (that doubled write-quota burn).
  const backends = all.some(b => b.name === 'RATE') ? all.filter(b => b.name === 'RATE') : all;
  if (!backends.length) throw new StorageError('no KV binding configured (RATE/ACCOUNT_KV)');
  const text = typeof value === 'string' ? value : JSON.stringify(value);
  const errors = [];
  for (const backend of backends) {
    try {
      await backend.kv.put(backend.prefix + key, text);
      return backend.name;
    } catch (error) {
      if (isKvLimitError(error)) await markKvBlocked();
      errors.push(`${backend.name}: ${safeStorageDetail(error)}`);
    }
  }
  throw new StorageError(errors.join('; ').slice(0, 300));
}
async function loadWebsiteAccount(env, profile) {
  const fallback = {
    profile,
    settings: defaultSettings(),
    history: [],
    totalSearches: 0,
    botSnapshot: null,
    pendingBotEvents: [],
    createdAt: Date.now(),
    updatedAt: Date.now(),
  };
  if (!hasStorage(env)) return { account: fallback, storageAvailable: false, storageDetail: 'no KV binding configured (RATE/ACCOUNT_KV)' };
  try {
    const cached = accountCache.get(profile.id);
    const stored = cached && Date.now() - cached.at < ACCOUNT_CACHE_TTL_MS
      ? cached.stored
      : await kvGetJson(env, accountKey(profile.id), { legacyFallback: true });
    if (!cached || Date.now() - cached.at >= ACCOUNT_CACHE_TTL_MS) {
      accountCache.set(profile.id, { at: Date.now(), stored: stored || null });
    }
    if (!stored) return { account: fallback, storageAvailable: true };
    return {
      storageAvailable: true,
      account: {
        ...fallback,
        ...stored,
        profile: {
          ...stored.profile,
          ...Object.fromEntries(Object.entries(profile).filter(([, v]) => v !== '' && v !== null && v !== undefined)),
          id: profile.id,
        },
        settings: cleanSettings(stored.settings || {}),
        history: Array.isArray(stored.history) ? stored.history.map(cleanHistoryEntry).filter(Boolean).slice(0, 500) : [],
        totalSearches: Number(stored.totalSearches) || (Array.isArray(stored.history) ? stored.history.length : 0),
        botSnapshot: stored.botSnapshot && typeof stored.botSnapshot === 'object' ? stored.botSnapshot : null,
        pendingBotEvents: Array.isArray(stored.pendingBotEvents) ? stored.pendingBotEvents.slice(0, 200) : [],
      },
    };
  } catch (error) {
    return { account: fallback, storageAvailable: false, storageDetail: error?.detail || safeStorageDetail(error) };
  }
}
async function saveWebsiteAccount(env, account) {
  if (!hasStorage(env)) return false;
  account.updatedAt = Date.now();
  account.history = (account.history || []).slice(0, 500);
  account.totalSearches = Math.max(Number(account.totalSearches) || 0, account.history.length);
  try {
    await kvPutJson(env, accountKey(account.profile.id), account);
    accountCache.set(String(account.profile.id), { at: Date.now(), stored: JSON.parse(JSON.stringify(account)) });
    return true;
  } catch { return false; }
}
async function loadBotAccount(env, profile) {
  if (!env.BOT_DATA_URL || !env.BOT_DATA_SECRET) return null;
  try {
    const response = await fetch(env.BOT_DATA_URL, {
      headers: { authorization: `Bearer ${env.BOT_DATA_SECRET}`, 'x-telegram-id': profile.id, accept: 'application/json' },
    });
    if (!response.ok) return null;
    const data = await response.json();
    return data?.account || data;
  } catch {
    return null;
  }
}
function mergeAccounts(website, bot) {
  const pending = Array.isArray(website.pendingBotEvents) ? website.pendingBotEvents : [];
  const pendingChecks = pending.filter(event => event?.type === 'check').length;
  const sync = {
    botSyncedAt: Number(bot?.syncedAt) || null,
    pendingBotEvents: pending.length,
  };
  if (!bot) return { ...website, history:(website.history||[]).slice(0,10), totalSearches: Math.max(Number(website.totalSearches)||0, (website.history||[]).length), botSnapshot: undefined, pendingBotEvents: undefined, sync, sources: { website: true, bot: false } };
  const botHistory = Array.isArray(bot.history) ? bot.history.map(cleanHistoryEntry).filter(Boolean) : [];
  const seen = new Set();
  const history = [...botHistory, ...(website.history || [])]
    .filter(entry => {
      const key = `${entry.number}|${entry.checkedAt}|${entry.status}`;
      if (seen.has(key)) return false;
      seen.add(key);
      return true;
    })
    .sort((a, b) => b.checkedAt - a.checkedAt)
    .slice(0, 500);
  const botProfile = {};
  for (const [key, value] of Object.entries(bot.profile || {})) {
    if (value !== '' && value !== null && value !== undefined && value !== 'Unknown') botProfile[key] = value;
  }
  // A queued website settings change wins until the bot imports it;
  // otherwise the bot/Mini App settings are the synced truth.
  const settingsPending = pending.some(event => event?.type === 'settings');
  return {
    ...website,
    botSnapshot: undefined,
    pendingBotEvents: undefined,
    profile: { ...botProfile, ...website.profile, id: website.profile.id },
    settings: settingsPending ? website.settings : cleanSettings(bot.settings || {}, website.settings),
    history: history.slice(0,10),
    totalSearches: Math.max((Number(bot.totalSearches) || 0) + pendingChecks, Number(website.totalSearches) || 0, history.length),
    watches: Array.isArray(bot.watches) ? bot.watches : [],
    sync,
    sources: { website: true, bot: true },
  };
}
function cleanBotSnapshot(body, telegramId) {
  const profile = body.profile && typeof body.profile === 'object' ? body.profile : {};
  return {
    profile: {
      id: telegramId,
      name: cleanName(profile.name || '', profile.username || ''),
      username: safeString(profile.username || '', 64).replace(/^@/, ''),
      picture: safeString(profile.picture || '', 1000),
    },
    settings: cleanSettings(body.settings || {}),
    history: (Array.isArray(body.history) ? body.history : []).map(cleanHistoryEntry).filter(Boolean).slice(0, 500),
    totalSearches: Math.max(0, Math.floor(Number(body.totalSearches) || 0)),
    watches: (Array.isArray(body.watches) ? body.watches : []).slice(0, 20).map(watch => ({
      number: String(watch?.number || '').replace(/\D/g, '').slice(0, 15),
      createdAt: Number(watch?.createdAt) || null,
      lastCheckedAt: Number(watch?.lastCheckedAt) || null,
      lastStatus: safeString(watch?.lastStatus || '', 40) || null,
      nextCheckAt: Number(watch?.nextCheckAt) || null,
      watchReason: safeString(watch?.watchReason || '', 40) || null,
      banType: safeString(watch?.banType || '', 80) || null,
      appealStatus: safeString(watch?.appealStatus || '', 80) || null,
      appealCreatedAt: Number(watch?.appealCreatedAt) || null,
    })).filter(watch => /^\d{7,15}$/.test(watch.number)),
    syncedAt: Date.now(),
  };
}
function secretMatches(provided, expected) {
  if (!provided || !expected || provided.length !== expected.length) return false;
  let diff = 0;
  for (let i = 0; i < provided.length; i++) diff |= provided.charCodeAt(i) ^ expected.charCodeAt(i);
  return diff === 0;
}
const SYNC_REQUESTS_KEY = 'sync-requests';
const OWNER_NOTIFICATIONS_KEY = 'owner-notifications';
const QUEUES_KEY = 'queues-v2'; // single key: pull = 1 read, ack = 1 write
let queuesCache = null; // { at, data }
async function loadQueues(env, { force = false } = {}) {
  if (!force && queuesCache && Date.now() - queuesCache.at < 10000) return JSON.parse(JSON.stringify(queuesCache.data));
  let data = await kvGetJson(env, QUEUES_KEY);
  if (!data || typeof data !== 'object') {
    // One-time legacy migration read; afterwards only queues-v2 is used.
    const [reqList, noteList] = await Promise.all([
      kvGetJson(env, SYNC_REQUESTS_KEY).catch(() => null),
      kvGetJson(env, OWNER_NOTIFICATIONS_KEY).catch(() => null),
    ]);
    data = { requests: Array.isArray(reqList) ? reqList : [], notifications: Array.isArray(noteList) ? noteList : [] };
    // Persist migration once so later pulls are a single queues-v2 read.
    try { await kvPutJson(env, QUEUES_KEY, data); } catch {}
  }
  data = { requests: Array.isArray(data.requests) ? data.requests : [], notifications: Array.isArray(data.notifications) ? data.notifications : [] };
  queuesCache = { at: Date.now(), data: JSON.parse(JSON.stringify(data)) };
  return data;
}
async function saveQueues(env, data) {
  await kvPutJson(env, QUEUES_KEY, data);
  queuesCache = { at: Date.now(), data: JSON.parse(JSON.stringify(data)) };
}
async function queueSyncRequest(env, telegramId) {
  if (!hasStorage(env)) return false;
  const last = syncQueuedAt.get(String(telegramId)) || 0;
  if (Date.now() - last < SYNC_STALE_MS) return true; // already queued recently: zero KV ops
  try {
    const queues = await loadQueues(env);
    const now = Date.now();
    if (queues.requests.some(r => String(r?.telegramId) === String(telegramId) && now - (Number(r.requestedAt)||0) < SYNC_STALE_MS)) { syncQueuedAt.set(String(telegramId), now); return true; }
    queues.requests = queues.requests.filter(r => r && String(r.telegramId) !== String(telegramId) && now - (Number(r.requestedAt)||0) < 86400000);
    queues.requests.push({ telegramId: String(telegramId), requestedAt: now });
    queues.requests = queues.requests.slice(-200);
    await saveQueues(env, queues);
    syncQueuedAt.set(String(telegramId), now);
    return true;
  } catch { return false; }
}

function browserDetails(request) {
  const ua = safeString(request.headers.get('user-agent') || '', 300);
  const browser = /Edg\//.test(ua) ? 'Edge' : /OPR\//.test(ua) ? 'Opera' : /Firefox\//.test(ua) ? 'Firefox' : /CriOS\//.test(ua) ? 'Chrome iOS' : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : 'Browser';
  const os = /Android/.test(ua) ? 'Android' : /iPhone|iPad|iPod/.test(ua) ? 'iOS' : /Windows/.test(ua) ? 'Windows' : /Mac OS/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : 'Unknown OS';
  const device = /iPad|Tablet/.test(ua) ? 'Tablet' : /Mobile|Android|iPhone/.test(ua) ? 'Phone' : 'Desktop';
  let referrer = '';
  try { const r = new URL(request.headers.get('referer') || ''); referrer = safeString(r.origin + r.pathname, 200); } catch {}
  return { browser, os, device, language: safeString((request.headers.get('accept-language') || '').split(',')[0], 35), referrer };
}
function ownerNotification(eventId, data, profile, request, fallbackNumber='') {
  const full = data?.full || {};
  const ban = full.result?.banInfo || {};
  const number = String(data?.number || full.phone?.e164 || fallbackNumber || '').replace(/[^\d+]/g,'').slice(0,16);
  if (!/^\+?\d{7,15}$/.test(number)) return null;
  return {
    id: safeString(String(eventId || ''), 120) || `website-check:${Date.now()}:${number.replace(/\D/g,'')}`,
    type: 'website-check', source: 'Website', checkedAt: Date.now(),
    number: number.startsWith('+') ? number : '+' + number,
    country: safeString(data?.country || full.phone?.country || '', 80),
    status: safeString(data?.banStatus || full.result?.status || 'unknown', 40),
    banType: safeString(data?.banType || ban.banType || '', 80),
    officialWhatsApp: typeof data?.officialWhatsApp === 'boolean' ? data.officialWhatsApp : (typeof full.result?.isNeedOfficialWa === 'boolean' ? full.result.isNeedOfficialWa : null),
    canAppeal: typeof data?.canAppeal === 'boolean' ? data.canAppeal : (typeof ban.canAppeal === 'boolean' ? ban.canAppeal : null),
    appealStatus: safeString(data?.appealStatus || ban.appealStatus || '', 80),
    user: profile ? { id: String(profile.id), name: cleanName(profile.name || '', profile.username || ''), username: safeString(profile.username || '', 64).replace(/^@/, '') } : null,
    browser: browserDetails(request),
  };
}
async function queueOwnerNotification(env, notification) {
  if (!notification) return { queued: false, error: 'invalid_notification', detail: '' };
  if (!hasStorage(env)) return { queued: false, error: 'account_storage_unavailable', detail: 'no KV binding configured (RATE/ACCOUNT_KV)' };
  if (ownerSeenIds.has(notification.id)) return { queued: true, error: null, detail: '' };
  try {
    const queues = await loadQueues(env);
    if (queues.notifications.some(item => String(item?.id) === notification.id)) { ownerSeenIds.add(notification.id); return { queued: true, error: null, detail: '' }; }
    queues.notifications.push(notification);
    queues.notifications = queues.notifications.slice(-200);
    await saveQueues(env, queues);
    ownerSeenIds.add(notification.id);
    if (ownerSeenIds.size > 500) ownerSeenIds.clear();
    return { queued: true, error: null, detail: '' };
  } catch (error) { return { queued: false, error: 'account_storage_error', detail: error?.detail || safeStorageDetail(error) }; }
}

async function accountFor(env, profile) {
  const { account, storageAvailable, storageDetail } = await loadWebsiteAccount(env, profile);
  const bot = await loadBotAccount(env, profile) || account.botSnapshot || null;
  const stale = !bot || Date.now() - (Number(bot.syncedAt) || 0) > SYNC_STALE_MS;
  let pendingSync = false;
  if (stale) pendingSync = await queueSyncRequest(env, profile.id);
  const merged = mergeAccounts(account, bot);
  merged.sync = { ...merged.sync, pendingSync };
  return { account: merged, websiteAccount: account, storageAvailable, storageDetail: storageDetail || '', botAvailable: Boolean(bot) };
}

function json(data, status = 200, headers = {}) {
  const responseHeaders = new Headers({ 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
  for (const [name, value] of Object.entries(headers)) {
    if (Array.isArray(value)) value.filter(Boolean).forEach(item => responseHeaders.append(name, item));
    else if (value) responseHeaders.set(name, value);
  }
  return new Response(JSON.stringify(data), { status, headers: responseHeaders });
}
function errorJson(error) {
  if (error instanceof ApiError) return json({ ok: false, error: error.code, message: error.message, ...(error.detail ? { detail: error.detail } : {}) }, error.status);
  return json({ ok: false, error: 'server_error', message: 'Something went wrong. Try again.' }, 500);
}
async function readJson(request) {
  try { return await request.json(); } catch { return {}; }
}
async function requireSession(env, request) {
  const profile = await readSession(env, request);
  if (!profile) throw new ApiError('not_signed_in', 401, 'Sign in with Telegram first.');
  return profile;
}

const websiteHits=new Map();
// The dashboard secret was created as TURNSTILE_SECRET; accept both names so
// verification is actually enforced whichever name is configured.
function turnstileSecret(env){ return String(env.TURNSTILE_SECRET_KEY || env.TURNSTILE_SECRET || '').trim(); }
function antiBotSigningSecret(env){ return env.SESSION_SECRET || turnstileSecret(env); }
async function createAntiBotCookie(env){
  const secret=antiBotSigningSecret(env); if(!secret) return '';
  const exp=Math.floor(Date.now()/1000)+ANTIBOT_MAX_AGE;
  const key=await hmacKey(secret,['sign']);
  const signature=await crypto.subtle.sign('HMAC',key,new TextEncoder().encode(`antibot.${exp}`));
  const value=`${exp}.${bytesToB64u(new Uint8Array(signature))}`;
  return `${ANTIBOT_COOKIE}=${encodeURIComponent(value)}; HttpOnly; Secure; SameSite=Lax; Path=/; Max-Age=${ANTIBOT_MAX_AGE}`;
}
async function hasAntiBotPass(env,request){
  const secret=antiBotSigningSecret(env); if(!secret) return false;
  const match=(request.headers.get('cookie')||'').match(new RegExp(`(?:^|;\\s*)${ANTIBOT_COOKIE}=([^;]+)`));
  if(!match) return false;
  try{
    const [exp,signature]=decodeURIComponent(match[1]).split('.');
    if(!exp||!signature||Number(exp)*1000<=Date.now()) return false;
    const key=await hmacKey(secret,['verify']);
    return await crypto.subtle.verify('HMAC',key,b64uToBytes(signature),new TextEncoder().encode(`antibot.${exp}`));
  }catch{ return false; }
}
// Website-only anti-bot. Public APIs (api.venomtechwrld.name.ng/check/status),
// auth, account, settings and internal bot-sync routes never call this.
// Returns a Set-Cookie value when this request newly passes, '' otherwise
// (already remembered, or Turnstile not configured).
async function verifyWebsiteAntiBot(env,request,body){
  const ip=request.headers.get('cf-connecting-ip')||'unknown'; const now=Date.now();
  const hits=(websiteHits.get(ip)||[]).filter(t=>now-t<60000); hits.push(now); websiteHits.set(ip,hits);
  if(hits.length>30) throw new ApiError('rate_limited',429,'Too many checks. Wait a minute and try again.');
  if(await hasAntiBotPass(env,request)) return '';
  const secret=turnstileSecret(env);
  if(!secret) return '';
  const token=String(body?.turnstileToken||body?.['cf-turnstile-response']||'').trim();
  if(!token) throw new ApiError('security_check_required',403,'Complete the security check and try again.');
  // No remoteip: it is optional, and a carrier/proxy address change between
  // the widget and this request must not reject a genuine pass.
  const form=new FormData(); form.append('secret',secret); form.append('response',token);
  const r=await fetch('https://challenges.cloudflare.com/turnstile/v0/siteverify',{method:'POST',body:form});
  const d=await r.json().catch(()=>null);
  if(!d?.success){
    // Surface Cloudflare's error codes (never the secret/token) so a
    // site-key/secret mismatch is diagnosable instead of a generic failure:
    // invalid-input-secret = secret does not belong to the site key in use,
    // invalid-input-response = bad/expired token,
    // timeout-or-duplicate = token already used or older than 5 minutes.
    const codes=Array.isArray(d?.['error-codes'])?d['error-codes'].join(','):'siteverify-unreachable';
    throw new ApiError('security_check_failed',403,'Security check failed. Try again.',codes);
  }
  return createAntiBotCookie(env);
}

async function serveAppDownload(request) {
  if (!['GET', 'HEAD'].includes(request.method)) {
    throw new ApiError('method_not_allowed', 405, 'Method not allowed.');
  }
  const upstreamHeaders = new Headers({ accept: 'application/vnd.android.package-archive, application/octet-stream' });
  for (const name of ['range', 'if-range', 'if-none-match', 'if-modified-since']) {
    const value = request.headers.get(name);
    if (value) upstreamHeaders.set(name, value);
  }
  let upstream;
  try {
    upstream = await fetch(APP_DOWNLOAD_UPSTREAM, {
      method: request.method,
      headers: upstreamHeaders,
      redirect: 'follow',
    });
  } catch {
    throw new ApiError('download_unavailable', 502, 'The app download is unavailable right now. Try again.');
  }
  if (!upstream.ok && upstream.status !== 304) {
    throw new ApiError('download_unavailable', 502, 'The app download is unavailable right now. Try again.');
  }
  const headers = new Headers({
    'content-type': 'application/vnd.android.package-archive',
    'content-disposition': `attachment; filename="${APP_DOWNLOAD_FILENAME}"`,
    'cache-control': 'public, max-age=0, must-revalidate',
    'x-content-type-options': 'nosniff',
  });
  for (const name of ['content-length', 'content-range', 'accept-ranges', 'etag', 'last-modified']) {
    const value = upstream.headers.get(name);
    if (value) headers.set(name, value);
  }
  const body = request.method === 'HEAD' || upstream.status === 304 ? null : upstream.body;
  return new Response(body, { status: upstream.status, headers });
}
export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    try {
      if (url.pathname === '/download' || url.pathname === '/download/') {
        return serveAppDownload(request);
      }
      if (url.pathname === '/api/config' && request.method === 'GET') {
        // A browser that already passed gets no site key, so the frontend
        // never renders the challenge again for it.
        const antiBotPassed = await hasAntiBotPass(env, request);
        return json({ ok: true, telegramClientId: AUD, antiBotPassed, turnstileSiteKey: antiBotPassed ? '' : String(env.TURNSTILE_SITE_KEY || '').trim() });
      }

      // First-visit pass: the website verifies its Turnstile token here once
      // and receives the remember cookie. This gates nothing else.
      if (url.pathname === '/api/antibot/verify' && request.method === 'POST') {
        const body = await readJson(request);
        const antiBotCookie = await verifyWebsiteAntiBot(env, request, body);
        return json({ ok: true, antiBotPassed: true }, 200, antiBotCookie ? { 'set-cookie': antiBotCookie } : {});
      }

      if (url.pathname === '/api/auth/telegram' && request.method === 'POST') {
        if (!env.SESSION_SECRET) throw new ApiError('session_not_configured', 503, 'Website sign-in is not configured yet.');
        const body = await readJson(request);
        const claims = await verifyTelegram(body.id_token || body.idToken || '');
        const profile = profileFromClaims(claims);
        const { account, websiteAccount, storageAvailable, storageDetail, botAvailable } = await accountFor(env, profile);
        const profileChanged = JSON.stringify(websiteAccount.profile || {}) !== JSON.stringify(profile);
        websiteAccount.profile = profile;
        if (storageAvailable && profileChanged) await saveWebsiteAccount(env, websiteAccount);
        const session = await createSession(env, profile);
        return json(
          { ok: true, user: profile, account, accountAvailable: true, storageAvailable, storageDetail, botAvailable },
          200,
          { 'set-cookie': sessionCookie(session) },
        );
      }

      if (url.pathname === '/api/auth/me' && request.method === 'GET') {
        const profile = await requireSession(env, request);
        const { account, storageAvailable, storageDetail, botAvailable } = await accountFor(env, profile);
        return json({ ok: true, user: account.profile, account, accountAvailable: true, storageAvailable, storageDetail, botAvailable });
      }

      if (url.pathname === '/api/auth/logout' && request.method === 'POST') {
        return json({ ok: true }, 200, { 'set-cookie': sessionCookie('', 0) });
      }

      if (url.pathname === '/api/account/history' && request.method === 'GET') {
        const profile = await requireSession(env, request);
        const { account, storageAvailable, storageDetail, botAvailable } = await accountFor(env, profile);
        return json({ ok: true, history: account.history, totalSearches: account.totalSearches, storageAvailable, storageDetail, botAvailable });
      }

      if (url.pathname === '/api/account/settings' && request.method === 'GET') {
        const profile = await requireSession(env, request);
        const { account, storageAvailable, storageDetail, botAvailable } = await accountFor(env, profile);
        return json({ ok: true, settings: account.settings, storageAvailable, storageDetail, botAvailable });
      }

      if (url.pathname === '/api/account/settings' && ['POST', 'PUT', 'PATCH'].includes(request.method)) {
        const profile = await requireSession(env, request);
        const body = await readJson(request);
        const { account, websiteAccount, storageAvailable } = await accountFor(env, profile);
        const nextSettings = cleanSettings(body.settings || body, account.settings);
        const settingsChanged = JSON.stringify(nextSettings) !== JSON.stringify(websiteAccount.settings);
        websiteAccount.settings = nextSettings;
        websiteAccount.pendingBotEvents = [
          ...(websiteAccount.pendingBotEvents || []).filter(event => event?.type !== 'settings'),
          { id: `settings:${Date.now()}`, type: 'settings', settings: websiteAccount.settings, createdAt: Date.now() },
        ].slice(-200);
        const saved = storageAvailable && (settingsChanged ? await saveWebsiteAccount(env, websiteAccount) : true);
        return json({ ok: true, settings: websiteAccount.settings, storageAvailable, saved, botSyncQueued: Boolean(saved) });
      }


      // Combined internal pull: single queues-v2 key = 1 KV read,
      // ack = 1 KV write (was 2 reads + up to 2 writes).
      if (url.pathname === '/api/internal/pull' && ['GET','POST'].includes(request.method)) {
        const auth = request.headers.get('authorization') || '';
        const provided = auth.startsWith('Bearer ') ? auth.slice(7) : '';
        if (!env.BOT_DATA_SECRET || !secretMatches(provided, env.BOT_DATA_SECRET)) throw new ApiError('bot_sync_unauthorized', 401, 'Bot sync is not authorized.');
        if (!hasStorage(env)) throw new ApiError('account_storage_unavailable', 503, 'Account storage is not configured.', 'no KV binding configured (RATE/ACCOUNT_KV)');
        let queues;
        try { queues = await loadQueues(env, { force: request.method === 'POST' }); }
        catch (error) { throw new ApiError('account_storage_error', 503, 'Account storage is unavailable.', error?.detail || safeStorageDetail(error)); }
        let requests = queues.requests.filter(r => /^\d{1,16}$/.test(String(r?.telegramId || '')));
        let notifications = queues.notifications;
        if (request.method === 'POST') {
          const body = await readJson(request);
          const ackRequests = new Set((Array.isArray(body.ackRequestIds) ? body.ackRequestIds : []).map(String));
          const ackNotifications = new Set((Array.isArray(body.ackNotificationIds) ? body.ackNotificationIds : []).map(String));
          if (ackRequests.size || ackNotifications.size) {
            requests = requests.filter(r => !ackRequests.has(String(r.telegramId)));
            notifications = notifications.filter(item => !ackNotifications.has(String(item?.id)));
            try { await saveQueues(env, { requests, notifications }); } catch (error) { throw new ApiError('account_storage_error', 503, 'Account storage is unavailable.', error?.detail || safeStorageDetail(error)); }
          }
        }
        return json({ ok: true, requests: requests.slice(0, 50), notifications: notifications.slice(0, 50) });
      }

      if (url.pathname === '/api/internal/sync-requests' && ['GET','POST'].includes(request.method)) {
        const auth = request.headers.get('authorization') || '';
        const provided = auth.startsWith('Bearer ') ? auth.slice(7) : '';
        if (!env.BOT_DATA_SECRET || !secretMatches(provided, env.BOT_DATA_SECRET)) {
          throw new ApiError('bot_sync_unauthorized', 401, 'Bot sync is not authorized.');
        }
        if (!hasStorage(env)) throw new ApiError('account_storage_unavailable', 503, 'Account storage is not configured.', 'no KV binding configured (RATE/ACCOUNT_KV)');
        let list;
        try { list = (await loadQueues(env, { force: request.method === 'POST' })).requests; }
        catch (error) { throw new ApiError('account_storage_error', 503, 'Account storage is unavailable.', error?.detail || safeStorageDetail(error)); }
        let requests = Array.isArray(list) ? list.filter(r => /^\d{1,16}$/.test(String(r?.telegramId || ''))) : [];
        if (request.method === 'POST') {
          const body = await readJson(request);
          const ack = new Set((Array.isArray(body.ackIds) ? body.ackIds : []).map(String));
          requests = requests.filter(r => !ack.has(String(r.telegramId)));
          try { const q = await loadQueues(env); q.requests = requests; await saveQueues(env, q); } catch (error) { throw new ApiError('account_storage_error', 503, 'Account storage is unavailable.', error?.detail || safeStorageDetail(error)); }
        }
        return json({ ok: true, requests: requests.slice(0, 50) });
      }


      if (url.pathname === '/api/internal/owner-notifications' && ['GET','POST'].includes(request.method)) {
        const auth = request.headers.get('authorization') || '';
        const provided = auth.startsWith('Bearer ') ? auth.slice(7) : '';
        if (!env.BOT_DATA_SECRET || !secretMatches(provided, env.BOT_DATA_SECRET)) throw new ApiError('bot_sync_unauthorized', 401, 'Bot sync is not authorized.');
        if (!hasStorage(env)) throw new ApiError('account_storage_unavailable', 503, 'Account storage is not configured.', 'no KV binding configured (RATE/ACCOUNT_KV)');
        let list;
        try { list = (await loadQueues(env, { force: request.method === 'POST' })).notifications; }
        catch (error) { throw new ApiError('account_storage_error', 503, 'Account storage is unavailable.', error?.detail || safeStorageDetail(error)); }
        let notifications = Array.isArray(list) ? list : [];
        if (request.method === 'POST') {
          const body = await readJson(request);
          const ack = new Set((Array.isArray(body.ackIds) ? body.ackIds : []).map(String));
          notifications = notifications.filter(item => !ack.has(String(item?.id)));
          try { const q = await loadQueues(env); q.notifications = notifications; await saveQueues(env, q); } catch (error) { throw new ApiError('account_storage_error', 503, 'Account storage is unavailable.', error?.detail || safeStorageDetail(error)); }
        }
        return json({ ok: true, notifications: notifications.slice(0, 50) });
      }

      // Bot/Mini App -> website sync hub. TGCloud endpoints cannot be called
      // server-to-server (initData required), so tgcloud/lib/website-sync.js
      // pushes the bot snapshot here and pulls queued website events.
      if ((url.pathname === '/api/internal/bot-sync' || url.pathname === '/api/bot-sync') && request.method === 'POST') {
        const auth = request.headers.get('authorization') || '';
        const provided = auth.startsWith('Bearer ') ? auth.slice(7) : '';
        if (!env.BOT_DATA_SECRET || !secretMatches(provided, env.BOT_DATA_SECRET)) {
          throw new ApiError('bot_sync_unauthorized', 401, 'Bot sync is not authorized.');
        }
        if (!hasStorage(env)) throw new ApiError('account_storage_unavailable', 503, 'Account storage is not configured.', 'no KV binding configured (RATE/ACCOUNT_KV)');
        const body = await readJson(request);
        const telegramId = String(body.telegramId || body.profile?.id || '');
        if (!/^\d{1,16}$/.test(telegramId)) throw new ApiError('telegram_id_invalid', 400, 'A valid Telegram ID is required.');
        const snapshot = cleanBotSnapshot(body, telegramId);
        const { account: websiteAccount, storageAvailable, storageDetail } = await loadWebsiteAccount(env, snapshot.profile);
        if (!storageAvailable) throw new ApiError('account_storage_unavailable', 503, 'Account storage is unavailable.', storageDetail || '');
        const ack = new Set((Array.isArray(body.ackEventIds) ? body.ackEventIds : []).map(String));
        websiteAccount.pendingBotEvents = (websiteAccount.pendingBotEvents || [])
          .filter(event => !ack.has(String(event?.id)));
        const priorSnapshot = websiteAccount.botSnapshot;
        websiteAccount.botSnapshot = snapshot;
        // Adopt bot settings unless a website settings change is still queued.
        if (!websiteAccount.pendingBotEvents.some(event => event?.type === 'settings') &&
            !(Number(websiteAccount.settings?.themeUpdatedAt) > Number(snapshot.settings?.themeUpdatedAt || 0))) {
          websiteAccount.settings = snapshot.settings;
        }
        if (!websiteAccount.profile?.username && snapshot.profile.username) {
          websiteAccount.profile = { ...snapshot.profile, ...websiteAccount.profile };
        }
        // Skip the KV write when the snapshot is unchanged and nothing
        // was acked: Mini App opens / repeated syncs then cost 1 read,
        // 0 writes (this was a major daily write-quota drain).
        const stripSync = v => { const c = { ...(v || {}) }; delete c.syncedAt; return JSON.stringify(c); };
        const unchanged = !ack.size && priorSnapshot
          && stripSync(priorSnapshot) === stripSync(snapshot);
        if (!unchanged && !await saveWebsiteAccount(env, websiteAccount)) throw new ApiError('account_storage_error', 503, 'Account storage is unavailable.');
        syncQueuedAt.delete(telegramId); // queue entry acked by the scheduled combined pull; no extra KV read/write here
        return json({
          ok: true,
          pendingEvents: websiteAccount.pendingBotEvents,
          account: mergeAccounts(websiteAccount, snapshot),
          botAvailable: true,
        });
      }

      if (url.pathname === '/api/account/check-record' && request.method === 'POST') {
        const profile = await readSession(env, request);
        const body = await readJson(request);
        const antiBotCookie = await verifyWebsiteAntiBot(env, request, body);
        const antiBotHeaders = antiBotCookie ? { 'set-cookie': antiBotCookie } : {};
        const data = body.data || body;
        const full = data.full || {};
        let ownerNotify = { queued: false, error: null, detail: '' };
        if (data?.ok === true) ownerNotify = await queueOwnerNotification(env, ownerNotification(body.eventId, data, profile, request, body.number));
        const ownerNotified = ownerNotify.queued;
        if (!profile) return json({ ok: true, savedToAccount: false, botSyncQueued: false, ownerNotified, ownerNotifyError: ownerNotify.error, ownerNotifyDetail: ownerNotify.detail || '' }, 200, antiBotHeaders);
        const { websiteAccount, storageAvailable } = await accountFor(env, profile);
        let savedToAccount = false;
        if (websiteAccount.settings.saveResults !== false && data?.ok === true) {
          const entry = cleanHistoryEntry({
            number: data.number || full.phone?.e164 || body.number,
            country: data.country || full.phone?.country || '',
            status: data.banStatus || full.result?.status || '',
            checkedAt: Date.now(),
            result: full.result || data,
          });
          if (entry && storageAvailable) {
            websiteAccount.history = [entry, ...(websiteAccount.history || [])].slice(0, 500);
            websiteAccount.totalSearches = (Number(websiteAccount.totalSearches) || 0) + 1;
            websiteAccount.pendingBotEvents = [
              ...(websiteAccount.pendingBotEvents || []),
              { id: `check:${entry.checkedAt}:${entry.number.replace(/\D/g, '')}`, type: 'check', entry: { number: entry.number, country: entry.country, status: entry.status, checkedAt: entry.checkedAt }, createdAt: Date.now() },
            ].slice(-200);
            savedToAccount = await saveWebsiteAccount(env, websiteAccount);
          }
        }
        return json({ ok: true, savedToAccount, botSyncQueued: savedToAccount, ownerNotified, ownerNotifyError: ownerNotify.error, ownerNotifyDetail: ownerNotify.detail || '' }, 200, antiBotHeaders);
      }

      if ((url.pathname === '/api/status-check' || url.pathname === '/api/check') && request.method === 'POST') {
        const body = await readJson(request);
        const antiBotCookie = await verifyWebsiteAntiBot(env, request, body);
        const antiBotHeaders = antiBotCookie ? { 'set-cookie': antiBotCookie } : {};
        const response = await fetch('https://api.venomtechwrld.name.ng/check/status', {
          method: 'POST',
          headers: { 'content-type': 'application/json', ...(env.INTERNAL_API_KEY ? { 'x-venom-internal-key': env.INTERNAL_API_KEY } : {}) },
          body: JSON.stringify({ number: body.number }),
        });
        const text = await response.text();
        let data;
        try { data = JSON.parse(text); } catch {}
        const profile = await readSession(env, request);
        let ownerNotify = { queued: false, error: null, detail: '' };
        if (response.ok && data?.ok === true) ownerNotify = await queueOwnerNotification(env, ownerNotification(body.eventId, data, profile, request, body.number));
        const ownerNotified = ownerNotify.queued;
        let savedToAccount = false;
        if (profile && response.ok && data?.ok === true) {
          const { websiteAccount, storageAvailable } = await accountFor(env, profile);
          if (websiteAccount.settings.saveResults !== false) {
            const full = data.full || {};
            const entry = cleanHistoryEntry({
              number: data.number || full.phone?.e164 || body.number,
              country: data.country || full.phone?.country || '',
              status: data.banStatus || full.result?.status || '',
              checkedAt: Date.now(),
              result: full.result || data,
            });
            if (entry && storageAvailable) {
              websiteAccount.history = [entry, ...(websiteAccount.history || [])].slice(0, 500);
              websiteAccount.totalSearches = (Number(websiteAccount.totalSearches) || 0) + 1;
              // Queue for import into bot/Mini App history on next sync.
              websiteAccount.pendingBotEvents = [
                ...(websiteAccount.pendingBotEvents || []),
                { id: `check:${entry.checkedAt}:${entry.number.replace(/\D/g, '')}`, type: 'check', entry: { number: entry.number, country: entry.country, status: entry.status, checkedAt: entry.checkedAt }, createdAt: Date.now() },
              ].slice(-200);
              savedToAccount = await saveWebsiteAccount(env, websiteAccount);
            }
          }
        }
        if (data && typeof data === 'object') {
          return json({ ...data, savedToAccount, botSyncQueued: savedToAccount, ownerNotified, ownerNotifyError: ownerNotify.error, ownerNotifyDetail: ownerNotify.detail || '' }, response.status, antiBotHeaders);
        }
        const responseHeaders = new Headers({ 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
        if (antiBotCookie) responseHeaders.append('set-cookie', antiBotCookie);
        return new Response(text, { status: response.status, headers: responseHeaders });
      }

      return json({ ok: false, error: 'not_found', message: 'Not found.' }, 404);
    } catch (error) {
      return errorJson(error);
    }
  },
};

export { verifyTelegram, profileFromClaims, cleanSettings, cleanHistoryEntry, hasAntiBotPass };
export function __clearCachesForTests() { accountCache.clear(); syncQueuedAt.clear(); ownerSeenIds.clear(); websiteHits.clear(); queuesCache = null; kvBlockedUntil = 0; }
