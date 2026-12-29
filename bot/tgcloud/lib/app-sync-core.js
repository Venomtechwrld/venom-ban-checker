// Pure core for direct Android app <-> Telegram login/sync (no Cloudflare).
//
// Transport is the existing encrypted ntfy relay (lib/apk-relay.js):
//   app -> server : encrypted events on APK_REPORTS_TOPIC (polled every
//                   minute by tasks/apkReports.js)
//   server -> app : encrypted response chunks on a per-session topic
//                   derived from the session token hash (see
//                   responseTopicForTokenHash), so account data never goes
//                   to the shared stats topic.
// Login: the app generates a one-time code + a session token, sends an
// `app_login_request` relay event carrying only SHA-256 hashes of both,
// then opens t.me/<bot>?start=app_<code>. The bot handler confirms the
// Telegram user against the code hash and creates a session keyed by the
// session token hash. The raw session token is never stored server-side;
// later events present it inside the encrypted envelope and the server
// compares its hash. See docs/app-telegram-link.md for the full contract.
//
// This module is pure (no sdk imports) so tests can import it in Node.
// State/DB/ntfy wiring lives in lib/app-sync.js.

import {
  APK_NTFY_BASE, base64Encode, encryptApkEnvelope, utf8Encode,
} from './apk-relay.js';

export const APP_SYNC_VERSION = 1;
export const APP_EVENT_TYPES = [
  'app_login_request', 'app_widget_login', 'app_sync_push', 'app_sync_pull',
  'app_disconnect',
];
export const LOGIN_CODE_TTL_MS = 10 * 60 * 1000;
export const SESSION_TTL_MS = 180 * 24 * 60 * 60 * 1000;
export const MAX_HISTORY_PER_PUSH = 25;
export const MAX_FAVORITES_PER_PUSH = 100;
export const MAX_WATCHES_PER_PUSH = 25;
export const MAX_FAVORITES_STORED = 200;
export const MAX_IMPORTED_HISTORY_IDS = 2000;
export const MAX_TOTAL_CHECKS = 10000000;
// Worst case snapshot: 500 history + 200 favorites + watch tombstones +
// a capped photo. 96 chunks x 2200 base64 chars covers it with headroom;
// typical snapshots are far smaller.
export const MAX_RESPONSE_CHUNKS = 96;
// Base64 slice per response chunk. Chunk plaintext JSON stays ~2.4 KB, so
// the encrypted envelope stays under the relay's 3500-char cap and the
// ntfy.sh ~4 KB message cap.
export const RESPONSE_PART_CHARS = 2200;
// One full sync cycle is ~30 events (history/favorites/watches
// batches + pull), so the budget must cover many cycles an hour;
// 180 starved retries after a few failed cycles.
export const SYNC_RATE_PER_HOUR = 600;
export const SYNC_RATE_PER_DAY = 5000;
export const LOGIN_RATE_PER_HOUR = 30;
export const THEMES = ['auto', 'light', 'dark'];

// ---------------------------------------------------------------------------
// SHA-256 (pure JS: WebCrypto digest is not documented in the isolate).
// ---------------------------------------------------------------------------

const SHA256_K = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1,
  0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3,
  0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786,
  0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147,
  0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
  0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
  0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a,
  0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
  0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
];

export function sha256Bytes(input) {
  const bytes = input instanceof Uint8Array ? input : utf8Encode(String(input));
  const bitLength = bytes.length * 8;
  const paddedLength = Math.ceil((bytes.length + 9) / 64) * 64;
  const padded = new Uint8Array(paddedLength);
  padded.set(bytes);
  padded[bytes.length] = 0x80;
  const view = new DataView(padded.buffer);
  view.setUint32(paddedLength - 4, bitLength >>> 0);
  view.setUint32(paddedLength - 8, Math.floor(bitLength / 0x100000000));

  let h0 = 0x6a09e667, h1 = 0xbb67ae85, h2 = 0x3c6ef372, h3 = 0xa54ff53a;
  let h4 = 0x510e527f, h5 = 0x9b05688c, h6 = 0x1f83d9ab, h7 = 0x5be0cd19;
  const w = new Uint32Array(64);
  const rotr = (x, n) => (x >>> n) | (x << (32 - n));

  for (let offset = 0; offset < paddedLength; offset += 64) {
    for (let i = 0; i < 16; i++) w[i] = view.getUint32(offset + i * 4);
    for (let i = 16; i < 64; i++) {
      const s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >>> 3);
      const s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >>> 10);
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0;
    }
    let a = h0, b = h1, c = h2, d = h3, e = h4, f = h5, g = h6, h = h7;
    for (let i = 0; i < 64; i++) {
      const s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
      const ch = (e & f) ^ (~e & g);
      const temp1 = (h + s1 + ch + SHA256_K[i] + w[i]) >>> 0;
      const s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
      const maj = (a & b) ^ (a & c) ^ (b & c);
      const temp2 = (s0 + maj) >>> 0;
      h = g; g = f; f = e; e = (d + temp1) >>> 0;
      d = c; c = b; b = a; a = (temp1 + temp2) >>> 0;
    }
    h0 = (h0 + a) >>> 0; h1 = (h1 + b) >>> 0; h2 = (h2 + c) >>> 0;
    h3 = (h3 + d) >>> 0; h4 = (h4 + e) >>> 0; h5 = (h5 + f) >>> 0;
    h6 = (h6 + g) >>> 0; h7 = (h7 + h) >>> 0;
  }
  const out = new Uint8Array(32);
  const outView = new DataView(out.buffer);
  [h0, h1, h2, h3, h4, h5, h6, h7]
    .forEach((value, i) => outView.setUint32(i * 4, value));
  return out;
}

export function sha256Hex(text) {
  return [...sha256Bytes(text)]
    .map(value => value.toString(16).padStart(2, '0')).join('');
}

export function timingSafeEqual(a, b) {
  const left = String(a ?? '');
  const right = String(b ?? '');
  let diff = left.length ^ right.length;
  const length = Math.max(left.length, right.length);
  for (let i = 0; i < length; i++) {
    diff |= (left.charCodeAt(i) || 0) ^ (right.charCodeAt(i) || 0);
  }
  return diff === 0;
}

// Per-session response topic. The app computes the same value from its
// session token: sha256hex(token) first, then this derivation. Knowing
// the topic requires the token (or its hash, which only travels inside
// encrypted relay envelopes / server state).
export function responseTopicForTokenHash(tokenHash) {
  return `venom-app-${sha256Hex(`topic:${String(tokenHash).toLowerCase()}`).slice(0, 32)}`;
}

export function responseTopicUrl(tokenHash) {
  return `${APK_NTFY_BASE}/${responseTopicForTokenHash(tokenHash)}`;
}

// ---------------------------------------------------------------------------
// Response chunking: one logical response object -> 1..N encrypted
// envelopes. Plaintext of each: {v, type:'app_response_chunk',
// responseId, seq, total, part} where part is a slice of
// base64(utf8(JSON.stringify(response))). The app collects chunks with
// the same responseId, orders by seq, concatenates part, base64-decodes
// and JSON-parses. Duplicate publishes (relay retry) carry the same
// responseId+seq and are deduped by the app.
// ---------------------------------------------------------------------------

export async function buildResponseEnvelopes(response, responseId) {
  const encoded = base64Encode(utf8Encode(JSON.stringify(response)));
  const parts = [];
  for (let i = 0; i < encoded.length; i += RESPONSE_PART_CHARS) {
    parts.push(encoded.slice(i, i + RESPONSE_PART_CHARS));
  }
  if (!parts.length) parts.push('');
  if (parts.length > MAX_RESPONSE_CHUNKS) {
    throw new Error('APP_SYNC_RESPONSE_TOO_BIG');
  }
  const envelopes = [];
  for (let seq = 0; seq < parts.length; seq++) {
    envelopes.push(await encryptApkEnvelope({
      v: APP_SYNC_VERSION,
      type: 'app_response_chunk',
      responseId: String(responseId).slice(0, 80),
      seq,
      total: parts.length,
      part: parts[seq],
    }));
  }
  return envelopes;
}

// ---------------------------------------------------------------------------
// Sanitization of app -> server events. Everything is untrusted: types
// checked, strings stripped/capped, lists bounded. Returns a clean event
// or null. History/favorite/watch entries that are individually invalid
// are dropped, never fatal to the whole event (fail-open).
// ---------------------------------------------------------------------------

const cleanString = (value, max) => {
  if (typeof value !== 'string' && typeof value !== 'number') return null;
  const cleaned = String(value).replace(/[\u0000-\u001f\u007f]/g, ' ')
    .replace(/\s+/g, ' ').trim().slice(0, max);
  return cleaned || null;
};

const cleanDigits = value => {
  const digits = String(value ?? '').replace(/\D/g, '');
  return /^\d{7,15}$/.test(digits) ? digits : null;
};

const cleanHash = value => {
  const hash = String(value ?? '').trim().toLowerCase();
  return /^[0-9a-f]{64}$/.test(hash) ? hash : null;
};

// Event/entry timestamps: accept 2020..now+24h (device clock skew).
function cleanTimestamp(value, now) {
  let ms = null;
  if (typeof value === 'number' && Number.isFinite(value)) {
    ms = value < 1e11 ? value * 1000 : value;
  } else if (typeof value === 'string' && value.trim()) {
    const parsed = Date.parse(value.trim());
    if (!Number.isNaN(parsed)) ms = parsed;
  }
  if (ms === null || ms < Date.UTC(2020, 0, 1) || ms > now + 24 * 60 * 60 * 1000) {
    return null;
  }
  return Math.floor(ms);
}

// Last-writer-wins stamps are clamped so a device clock set far in the
// future cannot win every future merge.
function cleanStamp(value, now) {
  const ms = cleanTimestamp(value, now);
  if (ms === null) return now;
  return Math.min(ms, now + 5 * 60 * 1000);
}

export function mapHistoryStatus(status) {
  const value = String(status ?? '').trim().toLowerCase();
  if (value === 'banned') return 'banned';
  if (value === 'blocked' || value === 'official' || value === 'need_official') {
    return 'blocked';
  }
  if (['not_banned', 'active', 'ok', 'clean'].includes(value)) return 'not_banned';
  return 'failed'; // failed / error / unknown: never invent a verdict
}

function sanitizeHistoryEntries(raw, now) {
  if (!Array.isArray(raw)) return [];
  const entries = [];
  for (const item of raw.slice(0, MAX_HISTORY_PER_PUSH)) {
    if (!item || typeof item !== 'object') continue;
    const number = cleanDigits(item.number);
    const checkedAt = cleanTimestamp(item.checkedAt ?? item.ts, now);
    if (!number || !checkedAt) continue;
    const id = cleanString(item.id, 64);
    entries.push({
      id: id && /^[A-Za-z0-9_-]{1,64}$/.test(id) ? id : null,
      number,
      status: mapHistoryStatus(item.status ?? item.result),
      checkedAt,
    });
  }
  return entries;
}

function sanitizeFavorites(raw, now) {
  if (!Array.isArray(raw)) return [];
  const favorites = [];
  for (const item of raw.slice(0, MAX_FAVORITES_PER_PUSH)) {
    const source = typeof item === 'string' ? { number: item } : item;
    if (!source || typeof source !== 'object') continue;
    const number = cleanDigits(source.number);
    if (!number) continue;
    favorites.push({
      number,
      addedAt: cleanTimestamp(source.addedAt, now),
      updatedAt: cleanStamp(source.updatedAt ?? source.addedAt, now),
      deleted: source.deleted === true,
    });
  }
  return favorites;
}

function sanitizeWatches(raw, now) {
  if (!Array.isArray(raw)) return [];
  const watches = [];
  for (const item of raw.slice(0, MAX_WATCHES_PER_PUSH)) {
    const source = typeof item === 'string' ? { number: item } : item;
    if (!source || typeof source !== 'object') continue;
    const number = cleanDigits(source.number);
    if (!number) continue;
    const meta = {};
    for (const key of ['banType', 'appealStatus']) {
      const value = cleanString(source[key], 80);
      if (value) meta[key] = value;
    }
    for (const key of ['appealCreatedAt', 'banDate']) {
      const value = cleanTimestamp(source[key], now);
      if (value) meta[key] = value;
    }
    if (typeof source.canAppeal === 'boolean') meta.canAppeal = source.canAppeal;
    watches.push({
      number,
      updatedAt: cleanStamp(source.updatedAt ?? source.createdAt, now),
      deleted: source.deleted === true,
      meta: Object.keys(meta).length ? meta : null,
    });
  }
  return watches;
}

function sanitizeSettings(raw, now, languageCodes) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const settings = { updatedAt: cleanStamp(raw.updatedAt, now) };
  const language = cleanString(raw.language, 8);
  if (language && (!languageCodes || languageCodes.includes(language))) {
    settings.language = language;
  }
  const theme = String(raw.theme ?? '').trim().toLowerCase();
  if (THEMES.includes(theme)) settings.theme = theme;
  if (typeof raw.notify === 'boolean') settings.notify = raw.notify;
  else if (typeof raw.notifyUnban === 'boolean') settings.notify = raw.notifyUnban;
  if (typeof raw.saveResults === 'boolean') settings.saveResults = raw.saveResults;
  return Object.keys(settings).length > 1 ? settings : null;
}

export function sanitizeAppEvent(raw, now = Date.now(), languageCodes = null) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  if (raw.v !== undefined && Number(raw.v) !== APP_SYNC_VERSION) return null;
  const type = String(raw.type ?? '').trim().toLowerCase();
  if (!APP_EVENT_TYPES.includes(type)) return null;

  const eventIdRaw = cleanString(raw.eventId, 64);
  const eventId = eventIdRaw && /^[A-Za-z0-9_-]{8,64}$/.test(eventIdRaw)
    ? eventIdRaw : null;
  if (!eventId) return null;
  const installId = cleanString(raw.installId, 128);
  if (!installId || !/^[A-Za-z0-9_-]{8,128}$/.test(installId)) return null;

  const event = { type, eventId, installId, ts: cleanTimestamp(raw.ts, now) };

  if (type === 'app_login_request') {
    event.codeHash = cleanHash(raw.codeHash);
    event.sessionTokenHash = cleanHash(raw.sessionTokenHash);
    if (!event.codeHash || !event.sessionTokenHash) return null;
    event.appVersion = cleanString(raw.appVersion, 20);
    event.deviceName = cleanString(raw.deviceName ?? raw.model, 60);
    return event;
  }

  if (type === 'app_widget_login') {
    // Telegram Login Widget / OIDC: the app forwards the id_token it
    // received (profile scope) plus only the session token hash, exactly
    // like app_login_request. Verification is server-side in
    // lib/telegram-oidc.js; the raw session token never travels here.
    // Bounded so the event still fits the 4096-byte relay plaintext cap.
    const idToken = typeof raw.id_token === 'string' ? raw.id_token.trim()
      : typeof raw.idToken === 'string' ? raw.idToken.trim() : '';
    if (idToken.length < 100 || idToken.length > 3072
        || !/^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/.test(idToken)) {
      return null;
    }
    event.idToken = idToken;
    event.sessionTokenHash = cleanHash(raw.sessionTokenHash);
    if (!event.sessionTokenHash) return null;
    event.appVersion = cleanString(raw.appVersion, 20);
    event.deviceName = cleanString(raw.deviceName ?? raw.model, 60);
    return event;
  }

  const sessionToken = typeof raw.sessionToken === 'string'
    ? raw.sessionToken.trim() : '';
  if (!/^[A-Za-z0-9_-]{32,128}$/.test(sessionToken)) return null;
  event.sessionToken = sessionToken;
  event.sessionTokenHash = sha256Hex(sessionToken);

  if (type === 'app_sync_pull') {
    const since = Number(raw.historySinceId);
    event.historySinceId = Number.isFinite(since) && since > 0
      ? Math.floor(since) : 0;
    event.includePhoto = raw.includePhoto === true;
    return event;
  }
  if (type === 'app_disconnect') return event;

  // app_sync_push
  event.history = sanitizeHistoryEntries(raw.history, now);
  event.favorites = sanitizeFavorites(raw.favorites, now);
  event.watches = sanitizeWatches(raw.watches, now);
  event.settings = sanitizeSettings(raw.settings, now, languageCodes);
  const total = Number(raw.totalChecks);
  event.totalChecks = Number.isFinite(total) && total >= 0
    ? Math.min(Math.floor(total), MAX_TOTAL_CHECKS) : null;
  if (raw.profile && typeof raw.profile === 'object' && !Array.isArray(raw.profile)) {
    const name = cleanString(raw.profile.name, 75);
    if (name) {
      event.profile = {
        name,
        updatedAt: cleanStamp(raw.profile.updatedAt, now),
      };
    }
  } else {
    event.profile = null;
  }
  return event;
}

// ---------------------------------------------------------------------------
// Merge rules (pure).
// ---------------------------------------------------------------------------

// Favorites: per-number last-writer-wins by updatedAt, tombstones kept so
// removals propagate to other installs. Bounded: active entries first,
// then newest tombstones.
export function mergeFavorites(existing, incoming, now = Date.now()) {
  const byNumber = new Map();
  for (const item of Array.isArray(existing) ? existing : []) {
    if (item?.number) byNumber.set(String(item.number), { ...item });
  }
  let changed = 0;
  for (const item of incoming || []) {
    const prior = byNumber.get(item.number);
    if (prior && Number(prior.updatedAt) > item.updatedAt) continue;
    if (!prior || prior.deleted !== item.deleted
        || Number(prior.updatedAt) !== item.updatedAt) changed += 1;
    byNumber.set(item.number, {
      number: item.number,
      addedAt: item.addedAt || prior?.addedAt || item.updatedAt,
      updatedAt: item.updatedAt,
      deleted: item.deleted === true,
    });
  }
  let favorites = [...byNumber.values()]
    .sort((a, b) => Number(b.updatedAt) - Number(a.updatedAt));
  if (favorites.length > MAX_FAVORITES_STORED) {
    const active = favorites.filter(item => !item.deleted);
    const tombstones = favorites.filter(item => item.deleted);
    favorites = [...active, ...tombstones].slice(0, MAX_FAVORITES_STORED);
  }
  return { favorites, changed };
}

// Watch add/remove decisions from app stamps. Absence from the app list
// is never a deletion; only explicit deleted:true entries remove, and
// only when their stamp is newer than the stored stamp for that number.
export function planWatchMerge(stamps, incoming) {
  const nextStamps = { ...(stamps && typeof stamps === 'object' ? stamps : {}) };
  const add = [];
  const remove = [];
  for (const item of incoming || []) {
    const prior = nextStamps[item.number];
    if (prior && Number(prior.updatedAt) > item.updatedAt) continue;
    nextStamps[item.number] = {
      updatedAt: item.updatedAt, deleted: item.deleted === true,
    };
    if (item.deleted) remove.push(item);
    else add.push(item);
  }
  // Bound stamp storage: keep the newest 200 numbers.
  const entries = Object.entries(nextStamps)
    .sort((a, b) => Number(b[1]?.updatedAt) - Number(a[1]?.updatedAt))
    .slice(0, 200);
  return { add, remove, stamps: Object.fromEntries(entries) };
}

export const SETTING_FIELDS = ['language', 'theme', 'notify', 'saveResults'];

// Settings merge. `current` is the live server value set (profile fields,
// possibly changed in the bot/Mini App/website since the last sync),
// `snapshot`/`stamps` are what app sync last agreed on, `incoming` is the
// app's push with one stamp. A server-side change since the snapshot is
// stamped `now` and wins over an older incoming value; a newer incoming
// value wins over the server. Returns the values to persist.
export function reconcileSettings({ current, snapshot, stamps, incoming, now = Date.now() }) {
  const values = { ...current };
  const nextStamps = { ...(stamps || {}) };
  const nextSnapshot = { ...(snapshot || {}) };
  const applied = [];
  for (const field of SETTING_FIELDS) {
    if (nextSnapshot[field] !== undefined && current[field] !== nextSnapshot[field]) {
      // Changed outside app sync (bot/Mini App/website) since last sync.
      nextStamps[field] = Math.max(Number(nextStamps[field]) || 0, now);
      nextSnapshot[field] = current[field];
    }
    if (incoming && incoming[field] !== undefined
        && incoming.updatedAt >= (Number(nextStamps[field]) || 0)) {
      if (values[field] !== incoming[field]) applied.push(field);
      values[field] = incoming[field];
      nextStamps[field] = incoming.updatedAt;
      nextSnapshot[field] = incoming[field];
    } else if (nextSnapshot[field] === undefined) {
      nextSnapshot[field] = values[field];
    }
  }
  return { values, stamps: nextStamps, snapshot: nextSnapshot, applied };
}

// History import dedupe: by client entry id (already imported) and by
// number+checkedAt+status against retained server history.
export function planHistoryImport(entries, importedIds, existingKeys) {
  const imported = new Set((importedIds || []).map(String));
  const existing = new Set(existingKeys || []);
  const toImport = [];
  let duplicates = 0;
  for (const entry of entries || []) {
    const key = `${entry.number}|${entry.checkedAt}|${entry.status}`;
    if ((entry.id && imported.has(entry.id)) || existing.has(key)) {
      duplicates += 1;
      if (entry.id) imported.add(entry.id);
      continue;
    }
    existing.add(key);
    if (entry.id) imported.add(entry.id);
    toImport.push(entry);
  }
  return {
    toImport,
    duplicates,
    importedIds: [...imported].slice(-MAX_IMPORTED_HISTORY_IDS),
  };
}

export function historyKey(row) {
  return `${String(row.number).replace(/\D/g, '')}|${Number(row.checkedAt)}|${row.status}`;
}

// Total merge: append-only and monotonic. Imported new entries add to the
// server total; the app's lifetime total can raise it (history pruned on
// device) but never lower it.
export function mergeTotal(serverTotal, importedNew, appTotal) {
  const base = Math.max(0, Math.floor(Number(serverTotal) || 0))
    + Math.max(0, Math.floor(Number(importedNew) || 0));
  const fromApp = appTotal === null || appTotal === undefined
    ? 0 : Math.min(Math.floor(Number(appTotal) || 0), MAX_TOTAL_CHECKS);
  return Math.min(Math.max(base, fromApp), MAX_TOTAL_CHECKS);
}

export function normalizeTheme(value) {
  const theme = String(value ?? '').trim().toLowerCase();
  if (THEMES.includes(theme)) return theme;
  if (['gold', 'emerald', 'royal', 'rose'].includes(theme)) return 'dark';
  return 'auto';
}
