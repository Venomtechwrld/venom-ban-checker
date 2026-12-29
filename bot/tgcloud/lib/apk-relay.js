// Android app report/stats relay (server side).
//
// Why this exists: TGCloud endpoints require verified Telegram initData, so
// the Android app (no Telegram identity, and the bot token must never ship
// in the app) cannot call them. Instead the app POSTs one AES-256-GCM
// encrypted JSON event per owner report (install, check, connect,
// download, update, new user) to a random ntfy.sh topic, and the
// scheduled task in tasks/apkReports.js polls that topic every minute,
// decrypts, dedups, stores a device registry in bot_state, forwards a rich
// report to the owner, and publishes aggregate stats JSON to a second topic
// the app can read.
//
// HONEST SECURITY NOTE: the AES key below is also embedded in the app, so
// anyone who extracts it from the app can decrypt captured relay traffic or
// forge events. This is obfuscation-level protection (it keeps reports
// unreadable to casual observers of the public ntfy.sh service and stops
// random topic scanners), NOT real authentication. The random 128-bit topic
// names are the other half of that obfuscation. Rate limits + validation on
// the server bound the damage a forged event can do (owner spam / inflated
// counters). No location is collected, ever.
//
// Wire format (app -> reports topic):
//   POST https://ntfy.sh/<APK_REPORTS_TOPIC>
//   body (text): "v1." + base64( iv[12] || AES-256-GCM ciphertext || tag[16] )
//   plaintext: UTF-8 JSON event (see sanitizeApkEvent for the schema).
//   No AAD. A fresh random 12-byte IV per event. The app must reuse the
//   same eventId when retrying a send so the server can dedup.
//
// Stats (server -> stats topic, app reads):
//   GET https://ntfy.sh/<APK_STATS_TOPIC>/json?poll=1&since=latest
//   NDJSON lines; take the last line with event="message" and JSON.parse
//   its "message" field. Aggregate counters only, no personal data, so the
//   stats payload itself is plain JSON (the random topic is the gate).
//   Payload = legacy aggregate fields + the full Mini App live stats
//   (getGlobalStats + getUsageAnalytics for 7/30/90 days) in the compact
//   encoding documented on buildApkStats below; it must stay under the
//   ntfy.sh ~4 KB message cap (MAX_STATS_PAYLOAD_BYTES).

import { E, escapeHTML, getCountryInfo } from './ui.js';

export const APK_RELAY_VERSION = 1;
export const APK_NTFY_BASE = 'https://ntfy.sh';
export const APK_REPORTS_TOPIC = 'venom-apk-rpt-bcbabf8aaaef4eb94fceda034e171c4c';
export const APK_STATS_TOPIC = 'venom-apk-stats-8257f21afa86e342e6ea07655f92df35';
// 32-byte AES-256 key, base64. Shared with the app (obfuscation only, above).
export const APK_RELAY_KEY_BASE64 = 'qf5kD5ekZ2nwc8YfvUHxbxfDaESH+NtBVgHlNe9lHUk=';

export const APK_RELAY_STATE_KEY = 'apk_relay';
export const MAX_ENVELOPE_CHARS = 3500; // ntfy.sh caps a message at ~4 KB
export const MAX_PLAINTEXT_BYTES = 4096;
export const MAX_MESSAGES_PER_RUN = 100;
export const MAX_OWNER_SENDS_PER_RUN = 50;
export const MAX_DEVICES_STORED = 3000;
export const MAX_SEEN_IDS_STORED = 3000;
export const RATE_LIMIT_PER_HOUR = 60;
export const RATE_LIMIT_PER_DAY = 400;
export const STATS_HEARTBEAT_MS = 15 * 60 * 1000;
// Never republish more often than this, even when app events arrive
// every minute: each snapshot is ~2 KB and stays in the relay cache
// for 12h, so per-minute publishing bloats the cache older app
// versions download and burns relay rate limits.
export const STATS_MIN_INTERVAL_MS = 5 * 60 * 1000;
// ntfy.sh caps a message at ~4 KB; keep the published stats JSON safely
// under it (buildApkStats trims display names / the duplicated
// most-checked-country pair if a payload would exceed this).
export const MAX_STATS_PAYLOAD_BYTES = 3900;

// ---------------------------------------------------------------------------
// Base64 (pure JS: the V8 isolate runtime does not document atob/btoa)
// ---------------------------------------------------------------------------

const B64_VALUES = (() => {
  const table = new Int16Array(128).fill(-1);
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  for (let i = 0; i < alphabet.length; i++) table[alphabet.charCodeAt(i)] = i;
  table['-'.charCodeAt(0)] = 62; // urlsafe variants accepted too
  table['_'.charCodeAt(0)] = 63;
  return table;
})();

export function base64Decode(text) {
  const clean = String(text ?? '').replace(/\s+/g, '').replace(/=+$/, '');
  if (!clean || clean.length % 4 === 1) throw new Error('APK_RELAY_BAD_BASE64');
  const out = [];
  let buffer = 0;
  let bits = 0;
  for (let i = 0; i < clean.length; i++) {
    const code = clean.charCodeAt(i);
    const value = code < 128 ? B64_VALUES[code] : -1;
    if (value < 0) throw new Error('APK_RELAY_BAD_BASE64');
    buffer = (buffer << 6) | value;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      out.push((buffer >> bits) & 0xff);
    }
  }
  return Uint8Array.from(out);
}

const B64_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

export function base64Encode(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const a = bytes[i];
    const b = i + 1 < bytes.length ? bytes[i + 1] : 0;
    const c = i + 2 < bytes.length ? bytes[i + 2] : 0;
    out += B64_ALPHABET[a >> 2];
    out += B64_ALPHABET[((a & 3) << 4) | (b >> 4)];
    out += i + 1 < bytes.length ? B64_ALPHABET[((b & 15) << 2) | (c >> 6)] : '=';
    out += i + 2 < bytes.length ? B64_ALPHABET[c & 63] : '=';
  }
  return out;
}

export function utf8Encode(text) {
  if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(String(text));
  const bytes = [];
  for (const ch of String(text)) {
    const code = ch.codePointAt(0);
    if (code < 0x80) bytes.push(code);
    else if (code < 0x800) bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
    else if (code < 0x10000) bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    else bytes.push(0xf0 | (code >> 18), 0x80 | ((code >> 12) & 0x3f), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
  }
  return Uint8Array.from(bytes);
}

export function utf8Decode(bytes) {
  if (typeof TextDecoder !== 'undefined') return new TextDecoder('utf-8').decode(bytes);
  let out = '';
  let i = 0;
  while (i < bytes.length) {
    const b = bytes[i];
    let code;
    if (b < 0x80) { code = b; i += 1; }
    else if ((b & 0xe0) === 0xc0 && i + 1 < bytes.length) { code = ((b & 0x1f) << 6) | (bytes[i + 1] & 0x3f); i += 2; }
    else if ((b & 0xf0) === 0xe0 && i + 2 < bytes.length) { code = ((b & 0x0f) << 12) | ((bytes[i + 1] & 0x3f) << 6) | (bytes[i + 2] & 0x3f); i += 3; }
    else if ((b & 0xf8) === 0xf0 && i + 3 < bytes.length) { code = ((b & 0x07) << 18) | ((bytes[i + 1] & 0x3f) << 12) | ((bytes[i + 2] & 0x3f) << 6) | (bytes[i + 3] & 0x3f); i += 4; }
    else { code = 0xfffd; i += 1; }
    out += String.fromCodePoint(code);
  }
  return out;
}

// ---------------------------------------------------------------------------
// AES-256-GCM decryption. WebCrypto is not documented in the TGCloud
// runtime, so try crypto.subtle when present and fall back to the pure-JS
// implementation below (encrypt-block-only AES + GHASH, per NIST SP 800-38D).
// ---------------------------------------------------------------------------

const SBOX = (() => {
  // Generate the AES S-box instead of embedding a 256-entry table by hand.
  const exp = new Uint8Array(512);
  const log = new Uint8Array(256);
  let x = 1;
  for (let i = 0; i < 255; i++) {
    exp[i] = x;
    log[x] = i;
    x ^= (x << 1) & 0xff ^ ((x & 0x80) ? 0x1b : 0); // multiply by 3 in GF(2^8)
    x &= 0xff;
  }
  for (let i = 255; i < 512; i++) exp[i] = exp[i - 255];
  const sbox = new Uint8Array(256);
  for (let i = 0; i < 256; i++) {
    const inv = i === 0 ? 0 : exp[255 - log[i]];
    let s = inv;
    for (let r = 1; r <= 4; r++) s ^= ((inv << r) | (inv >> (8 - r))) & 0xff;
    sbox[i] = (s ^ 0x63) & 0xff;
  }
  return sbox;
})();

const RCON = [0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40];

function expandKey256(key) {
  const words = new Uint8Array(240); // 15 round keys * 16 bytes
  words.set(key.subarray(0, 32));
  for (let i = 8; i < 60; i++) {
    const prev = words.subarray((i - 1) * 4, i * 4);
    let t0 = prev[0], t1 = prev[1], t2 = prev[2], t3 = prev[3];
    if (i % 8 === 0) {
      const r = t0;
      t0 = SBOX[t1] ^ RCON[i / 8 - 1]; t1 = SBOX[t2]; t2 = SBOX[t3]; t3 = SBOX[r];
    } else if (i % 8 === 4) {
      t0 = SBOX[t0]; t1 = SBOX[t1]; t2 = SBOX[t2]; t3 = SBOX[t3];
    }
    const base = words.subarray((i - 8) * 4, (i - 8) * 4 + 4);
    words[i * 4] = base[0] ^ t0;
    words[i * 4 + 1] = base[1] ^ t1;
    words[i * 4 + 2] = base[2] ^ t2;
    words[i * 4 + 3] = base[3] ^ t3;
  }
  return words;
}

const xtime = b => ((b << 1) ^ ((b & 0x80) ? 0x1b : 0)) & 0xff;

function aesEncryptBlock(roundKeys, input) {
  const s = Uint8Array.from(input);
  const addRound = round => { for (let i = 0; i < 16; i++) s[i] ^= roundKeys[round * 16 + i]; };
  addRound(0);
  for (let round = 1; round <= 14; round++) {
    for (let i = 0; i < 16; i++) s[i] = SBOX[s[i]];
    // ShiftRows (state is column-major: s[row + 4*col])
    const t = Uint8Array.from(s);
    for (let row = 0; row < 4; row++) {
      for (let col = 0; col < 4; col++) s[row + 4 * col] = t[row + 4 * ((col + row) % 4)];
    }
    if (round < 14) {
      // MixColumns
      for (let col = 0; col < 4; col++) {
        const i = 4 * col;
        const a0 = s[i], a1 = s[i + 1], a2 = s[i + 2], a3 = s[i + 3];
        s[i] = xtime(a0) ^ (xtime(a1) ^ a1) ^ a2 ^ a3;
        s[i + 1] = a0 ^ xtime(a1) ^ (xtime(a2) ^ a2) ^ a3;
        s[i + 2] = a0 ^ a1 ^ xtime(a2) ^ (xtime(a3) ^ a3);
        s[i + 3] = (xtime(a0) ^ a0) ^ a1 ^ a2 ^ xtime(a3);
      }
    }
    addRound(round);
  }
  return s;
}

function ghashMultiply(x, y) {
  const z = new Uint8Array(16);
  const v = Uint8Array.from(y);
  for (let i = 0; i < 16; i++) {
    for (let bit = 7; bit >= 0; bit--) {
      if ((x[i] >> bit) & 1) for (let j = 0; j < 16; j++) z[j] ^= v[j];
      const lsb = v[15] & 1;
      for (let j = 15; j > 0; j--) v[j] = (v[j] >> 1) | ((v[j - 1] & 1) << 7);
      v[0] >>= 1;
      if (lsb) v[0] ^= 0xe1;
    }
  }
  return z;
}

function ghash(h, ciphertext) {
  let y = new Uint8Array(16);
  const absorb = block => {
    for (let i = 0; i < 16; i++) y[i] ^= block[i];
    y = ghashMultiply(y, h);
  };
  for (let offset = 0; offset < ciphertext.length; offset += 16) {
    const block = new Uint8Array(16);
    block.set(ciphertext.subarray(offset, offset + 16));
    absorb(block);
  }
  const lenBlock = new Uint8Array(16); // [len(AAD)bits=0][len(C)bits]
  const bits = ciphertext.length * 8;
  lenBlock[12] = (bits >>> 24) & 0xff;
  lenBlock[13] = (bits >>> 16) & 0xff;
  lenBlock[14] = (bits >>> 8) & 0xff;
  lenBlock[15] = bits & 0xff;
  absorb(lenBlock);
  return y;
}

export function aesGcmDecryptPure(key, iv, ciphertextWithTag) {
  if (key.length !== 32) throw new Error('APK_RELAY_BAD_KEY');
  if (iv.length !== 12) throw new Error('APK_RELAY_BAD_IV');
  if (ciphertextWithTag.length < 16) throw new Error('APK_RELAY_TOO_SHORT');
  const ciphertext = ciphertextWithTag.subarray(0, ciphertextWithTag.length - 16);
  const tag = ciphertextWithTag.subarray(ciphertextWithTag.length - 16);
  const roundKeys = expandKey256(key);
  const h = aesEncryptBlock(roundKeys, new Uint8Array(16));
  const j0 = new Uint8Array(16);
  j0.set(iv);
  j0[15] = 1;
  const s = ghash(h, ciphertext);
  const mask = aesEncryptBlock(roundKeys, j0);
  let diff = 0;
  for (let i = 0; i < 16; i++) diff |= (s[i] ^ mask[i]) ^ tag[i];
  if (diff !== 0) throw new Error('APK_RELAY_AUTH_FAILED');
  const plaintext = new Uint8Array(ciphertext.length);
  const counter = Uint8Array.from(j0);
  for (let offset = 0; offset < ciphertext.length; offset += 16) {
    // inc32: increment the last 4 bytes big-endian
    for (let i = 15; i >= 12; i--) { counter[i] = (counter[i] + 1) & 0xff; if (counter[i] !== 0) break; }
    const keystream = aesEncryptBlock(roundKeys, counter);
    const chunk = Math.min(16, ciphertext.length - offset);
    for (let i = 0; i < chunk; i++) plaintext[offset + i] = ciphertext[offset + i] ^ keystream[i];
  }
  return plaintext;
}

let cachedKeyBytes = null;
function relayKeyBytes() {
  if (!cachedKeyBytes) cachedKeyBytes = base64Decode(APK_RELAY_KEY_BASE64);
  return cachedKeyBytes;
}

async function aesGcmDecrypt(iv, ciphertextWithTag) {
  const subtle = globalThis.crypto?.subtle;
  if (subtle?.importKey && subtle?.decrypt) {
    try {
      const key = await subtle.importKey('raw', relayKeyBytes(), { name: 'AES-GCM' }, false, ['decrypt']);
      const plain = await subtle.decrypt({ name: 'AES-GCM', iv, tagLength: 128 }, key, ciphertextWithTag);
      return new Uint8Array(plain);
    } catch {
      // Fall through to pure JS: it distinguishes a genuinely bad tag from
      // a runtime whose WebCrypto is present but unusable here.
    }
  }
  return aesGcmDecryptPure(relayKeyBytes(), iv, ciphertextWithTag);
}

// Decrypt one relay envelope ("v1.<base64>") to its parsed JSON object.
// Throws on any malformed/forged input; callers count and skip.
export async function decryptApkEnvelope(envelope) {
  const text = String(envelope ?? '').trim();
  if (!text || text.length > MAX_ENVELOPE_CHARS) throw new Error('APK_RELAY_BAD_ENVELOPE_SIZE');
  const match = /^v1\.([A-Za-z0-9+/=_-]+)$/.exec(text);
  if (!match) throw new Error('APK_RELAY_BAD_ENVELOPE_FORMAT');
  const raw = base64Decode(match[1]);
  if (raw.length < 12 + 16 + 2) throw new Error('APK_RELAY_TOO_SHORT');
  const iv = raw.subarray(0, 12);
  const body = raw.subarray(12);
  if (body.length - 16 > MAX_PLAINTEXT_BYTES) throw new Error('APK_RELAY_PLAINTEXT_TOO_BIG');
  const plaintext = await aesGcmDecrypt(iv, body);
  const parsed = JSON.parse(utf8Decode(plaintext));
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('APK_RELAY_NOT_OBJECT');
  return parsed;
}

// AES-256-GCM encryption, the mirror of aesGcmDecryptPure above. Used for
// server -> app responses (lib/app-sync.js) on per-session topics; same
// envelope format and shared relay key as app -> server reports.
export function aesGcmEncryptPure(key, iv, plaintext) {
  if (key.length !== 32) throw new Error('APK_RELAY_BAD_KEY');
  if (iv.length !== 12) throw new Error('APK_RELAY_BAD_IV');
  const roundKeys = expandKey256(key);
  const h = aesEncryptBlock(roundKeys, new Uint8Array(16));
  const j0 = new Uint8Array(16);
  j0.set(iv);
  j0[15] = 1;
  const ciphertext = new Uint8Array(plaintext.length);
  const counter = Uint8Array.from(j0);
  for (let offset = 0; offset < plaintext.length; offset += 16) {
    for (let i = 15; i >= 12; i--) { counter[i] = (counter[i] + 1) & 0xff; if (counter[i] !== 0) break; }
    const keystream = aesEncryptBlock(roundKeys, counter);
    const chunk = Math.min(16, plaintext.length - offset);
    for (let i = 0; i < chunk; i++) ciphertext[offset + i] = plaintext[offset + i] ^ keystream[i];
  }
  const s = ghash(h, ciphertext);
  const mask = aesEncryptBlock(roundKeys, j0);
  const out = new Uint8Array(ciphertext.length + 16);
  out.set(ciphertext);
  for (let i = 0; i < 16; i++) out[ciphertext.length + i] = s[i] ^ mask[i];
  return out;
}

let ivCounter = 0;
function randomIv() {
  const iv = new Uint8Array(12);
  const getRandomValues = globalThis.crypto?.getRandomValues;
  if (typeof getRandomValues === 'function') {
    try { getRandomValues.call(globalThis.crypto, iv); return iv; } catch {}
  }
  // Fallback only if the isolate has no WebCrypto randomness: mix time, a
  // monotonic counter and Math.random so IVs stay unique under this key.
  ivCounter = (ivCounter + 1) >>> 0;
  let seed = (Date.now() ^ (ivCounter * 0x9e3779b9) ^ Math.floor(Math.random() * 0xffffffff)) >>> 0;
  for (let i = 0; i < 12; i++) {
    seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5; seed >>>= 0;
    iv[i] = seed & 0xff;
  }
  return iv;
}

// Encrypt one JSON-serializable object (or raw string) into a relay
// envelope ("v1.<base64>") the app can decrypt with the shared relay key.
export async function encryptApkEnvelope(payload) {
  const text = typeof payload === 'string' ? payload : JSON.stringify(payload);
  const plaintext = utf8Encode(text);
  const iv = randomIv();
  let body = null;
  const subtle = globalThis.crypto?.subtle;
  if (subtle?.importKey && subtle?.encrypt) {
    try {
      const key = await subtle.importKey('raw', relayKeyBytes(), { name: 'AES-GCM' }, false, ['encrypt']);
      body = new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv, tagLength: 128 }, key, plaintext));
    } catch { body = null; }
  }
  if (!body) body = aesGcmEncryptPure(relayKeyBytes(), iv, plaintext);
  const raw = new Uint8Array(iv.length + body.length);
  raw.set(iv);
  raw.set(body, iv.length);
  return `v1.${base64Encode(raw)}`;
}

// ---------------------------------------------------------------------------
// Validation / sanitization. Everything from the app is untrusted (the key
// is extractable), so every field is type-checked, stripped of control
// characters and length-capped before it can reach state or the owner chat.
// Returns a clean event or null when the event must be rejected.
// ---------------------------------------------------------------------------

const cleanString = (value, max) => {
  if (typeof value !== 'string' && typeof value !== 'number') return null;
  const cleaned = String(value).replace(/[\u0000-\u001f\u007f]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, max);
  return cleaned || null;
};

const cleanInt = (value, min, max) => {
  const n = Number(value);
  if (!Number.isFinite(n)) return null;
  const floored = Math.floor(n);
  return floored >= min && floored <= max ? floored : null;
};

function cleanTimestamp(value, now) {
  let ms = null;
  if (typeof value === 'number' && Number.isFinite(value)) ms = value < 1e11 ? value * 1000 : value;
  else if (typeof value === 'string' && value.trim()) {
    const parsed = Date.parse(value.trim());
    if (!Number.isNaN(parsed)) ms = parsed;
  }
  if (ms === null) return null;
  // Accept install dates back to 2020 and event times a day into the future
  // (device clock skew); anything else is junk and dropped, not trusted.
  if (ms < Date.UTC(2020, 0, 1) || ms > now + 24 * 60 * 60 * 1000) return null;
  return Math.floor(ms);
}

function cleanBattery(value) {
  let level = null;
  let charging = null;
  if (typeof value === 'number') level = value;
  else if (typeof value === 'string') {
    const match = /(\d{1,3})\s*%?/.exec(value);
    if (match) level = Number(match[1]);
    if (/charg/i.test(value) && !/not|dis/i.test(value)) charging = true;
  } else if (value && typeof value === 'object') {
    level = Number(value.level ?? value.percent ?? value.percentage);
    if (typeof value.charging === 'boolean') charging = value.charging;
    else if (typeof value.isCharging === 'boolean') charging = value.isCharging;
  }
  if (!Number.isFinite(level) || level < 0 || level > 100) return null;
  return { level: Math.round(level), charging };
}

const RESULT_ALIASES = {
  banned: 'banned', ban: 'banned', blocked: 'blocked', official: 'blocked',
  need_official: 'blocked', active: 'not_banned', not_banned: 'not_banned',
  notbanned: 'not_banned', ok: 'not_banned', clean: 'not_banned',
  failed: 'failed', error: 'failed', unknown: 'unknown',
};

function cleanResult(event) {
  const raw = event.result ?? event.status ?? event.outcome;
  if (raw && typeof raw === 'object') {
    if (raw.isBanned === true) return 'banned';
    if (raw.isNeedOfficialWa === true) return 'blocked';
    if (raw.isBanned === false) return 'not_banned';
    return RESULT_ALIASES[String(raw.status ?? '').trim().toLowerCase()] || 'unknown';
  }
  if (typeof event.isBanned === 'boolean') return event.isBanned ? 'banned' : 'not_banned';
  return RESULT_ALIASES[String(raw ?? '').trim().toLowerCase()] || 'unknown';
}


// Owner report stays in the previous flat format. The only added
// device detail is whether the phone is charging; expanded snapshot
// fields from older held builds are ignored, never stored or shown.
function sanitizeDeviceDetails(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  return typeof raw.charging === 'boolean' ? { charging: raw.charging } : null;
}

function sanitizeBanInfo(raw, now) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const out = {};
  for (const key of ['banType', 'violationType', 'violationReason',
      'appealStatus', 'banTime']) {
    const value = cleanString(raw[key], 120);
    if (value) out[key] = value;
  }
  for (const key of ['appealCreatedAt', 'banDate']) {
    const value = cleanTimestamp(raw[key], now);
    if (value) out[key] = value;
  }
  for (const key of ['canAppeal', 'official']) {
    if (typeof raw[key] === 'boolean') out[key] = raw[key];
  }
  return Object.keys(out).length ? out : null;
}

export function sanitizeApkEvent(raw, now = Date.now()) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  if (raw.v !== undefined && Number(raw.v) !== APK_RELAY_VERSION) return null;

  const typeRaw = String(raw.type ?? raw.event ?? '').trim().toLowerCase();
  // Owner-report events, all in the same previous flat format:
  // install (first open on a device), check, connect/link (Telegram
  // connected in the app), download, update, new_user.
  const type = ['install', 'first_open', 'first-open', 'open', 'register'].includes(typeRaw) ? 'install'
    : ['check', 'search', 'checked'].includes(typeRaw) ? 'check'
    : ['connect', 'connected', 'link', 'linked', 'telegram_connect',
      'app_connect'].includes(typeRaw) ? 'connect'
    : ['download', 'downloaded', 'app_download',
      'update_download'].includes(typeRaw) ? 'download'
    : ['update', 'updated', 'app_update'].includes(typeRaw) ? 'update'
    : ['new_user', 'new-user', 'newuser'].includes(typeRaw) ? 'new_user'
    : null;
  if (!type) return null;

  const installId = cleanString(raw.installId ?? raw.install_id ?? raw.deviceId, 128);
  if (!installId || !/^[A-Za-z0-9_-]{8,128}$/.test(installId)) return null;

  const eventIdRaw = cleanString(raw.eventId ?? raw.event_id ?? raw.id, 64);
  const eventId = eventIdRaw && /^[A-Za-z0-9_-]{8,64}$/.test(eventIdRaw) ? eventIdRaw : null;

  const brand = cleanString(raw.brand ?? raw.manufacturer, 40);
  const model = cleanString(raw.model ?? raw.deviceModel, 60);
  const device = cleanString(raw.device, 80);

  const event = {
    type,
    eventId,
    installId,
    ts: cleanTimestamp(raw.ts ?? raw.timestamp ?? raw.time, now),
    username: cleanString(raw.username ?? raw.name, 75),
    brand,
    model: model || (!brand ? device : null),
    androidVersion: cleanString(raw.androidVersion ?? raw.android_version ?? raw.osVersion, 20),
    appVersion: cleanString(raw.appVersion ?? raw.app_version ?? raw.version, 20),
    language: cleanString(raw.language ?? raw.locale, 16),
    country: cleanString(raw.country ?? raw.countryCode, 56),
    timezone: (() => {
      const tz = cleanString(raw.timezone ?? raw.timeZone, 64);
      return tz && /^[A-Za-z0-9_+\-/]+$/.test(tz) ? tz : null;
    })(),
    installDate: cleanTimestamp(raw.installDate ?? raw.install_date ?? raw.installedAt, now),
    deviceTotalChecks: cleanInt(raw.deviceTotalChecks ?? raw.totalChecks ?? raw.checks, 0, 10000000),
    network: cleanString(raw.network ?? raw.connection ?? raw.networkType, 32),
    battery: cleanBattery(raw.battery),
    checkedNumber: null,
    result: null,
    checkedCountry: cleanString(raw.checkedCountry, 56),
    checkedAt: cleanTimestamp(raw.checkedAt, now),
    checkSource: ['single', 'bulk', 'legacy_queue', 'watch'].includes(
      String(raw.checkSource || '').toLowerCase())
      ? String(raw.checkSource).toLowerCase() : null,
    needOfficialWa: typeof raw.needOfficialWa === 'boolean'
      ? raw.needOfficialWa : null,
    favorite: typeof raw.favorite === 'boolean' ? raw.favorite : null,
    banInfo: sanitizeBanInfo(raw.banInfo, now),
    details: sanitizeDeviceDetails(raw.d),
    // Connect/update identity for dedupe + the App row. No other
    // device detail is accepted: charging stays the only addition
    // to the previous format.
    telegramId: /^\d{1,16}$/.test(String(raw.telegramId ?? ''))
      ? String(raw.telegramId) : null,
    // App-claimed Telegram identity (display only; the report task
    // overrides it with the server-side session identity when one
    // exists, and shows Not connected when none does).
    telegramName: cleanString(raw.telegramName, 75),
    telegramUsername: /^[A-Za-z0-9_]{1,32}$/.test(
      String(raw.telegramUsername ?? '').replace(/^@/, ''))
      ? String(raw.telegramUsername).replace(/^@/, '') : null,
    telegramPhotoFileId: /^[A-Za-z0-9_-]{10,200}$/.test(
      String(raw.telegramPhotoFileId ?? ''))
      ? String(raw.telegramPhotoFileId) : null,
    fromVersion: cleanString(
      raw.fromVersion ?? raw.previousVersion, 20),
    isNewUser: raw.isNewUser === true,
  };
  const charging = typeof raw.charging === 'boolean' ? raw.charging
    : event.details?.charging;
  if (event.battery && typeof charging === 'boolean') {
    event.battery.charging = charging;
  } else if (typeof charging === 'boolean') {
    event.charging = charging;
  }

  if (type === 'check') {
    const digits = String(raw.checkedNumber ?? raw.number ?? raw.phone ?? '').replace(/\D/g, '');
    if (!/^\d{7,15}$/.test(digits)) return null;
    event.checkedNumber = digits;
    event.result = cleanResult(raw);
  }
  return event;
}

// ---------------------------------------------------------------------------
// Owner report (rich message, premium emoji, full brand name).
// ---------------------------------------------------------------------------

const fmtDate = ms => (ms ? new Date(ms).toISOString().replace('T', ' ').slice(0, 16) + ' UTC' : '—');
const orDash = value => (value === null || value === undefined || value === '' ? '—' : escapeHTML(value));

const RESULT_LABELS = {
  banned: () => `${E.banned} Banned`,
  not_banned: () => `${E.green} Not banned`,
  blocked: () => `${E.warn} Blocked · Official WhatsApp required`,
  failed: () => `${E.cross} Check failed`,
  unknown: () => `${E.warn} Unknown`,
};

const yesNo = value => value === true ? 'Yes' : value === false ? 'No' : null;
const joinParts = parts => {
  const clean = parts.filter(part => part !== null && part !== undefined && part !== '');
  return clean.length ? clean.join(' · ') : null;
};
const duration = seconds => {
  const n = Number(seconds);
  if (!Number.isFinite(n) || n < 0) return null;
  const days = Math.floor(n / 86400);
  const hours = Math.floor((n % 86400) / 3600);
  const mins = Math.floor((n % 3600) / 60);
  return joinParts([days ? `${days}d` : null, hours ? `${hours}h` : null,
    `${mins}m`]);
};

// Semantic dedupe for owner reports, beyond eventId/ntfy-id dedupe:
// retries that mint a new eventId, reconnects, re-downloads and
// re-detected updates must not spam the owner, while a genuinely new
// connect/download/update still reports. Pure: the caller stores the
// returned mark on the device record. device is the registry record
// before this event's counters are applied; isNew = first time this
// installId has ever been seen.
export const CONNECT_DEDUPE_MS = 10 * 60 * 1000;
export const DOWNLOAD_DEDUPE_MS = 6 * 60 * 60 * 1000;

export function ownerReportDecision(event, device, isNew, now = Date.now()) {
  const marks = device?.reportMarks && typeof device.reportMarks === 'object'
    ? device.reportMarks : {};
  switch (event.type) {
    case 'install':
      // Repeat first-opens update the registry silently.
      return { notify: isNew === true, marks };
    case 'check':
      return { notify: true, marks };
    case 'connect': {
      const key = event.telegramId || event.username || '';
      const duplicate = marks.connectKey === key
        && now - (Number(marks.connectAt) || 0) < CONNECT_DEDUPE_MS;
      return {
        notify: !duplicate,
        marks: { ...marks, connectKey: key, connectAt: now },
      };
    }
    case 'download': {
      const key = event.appVersion || '';
      const duplicate = marks.downloadKey === key
        && now - (Number(marks.downloadAt) || 0) < DOWNLOAD_DEDUPE_MS;
      return {
        notify: !duplicate,
        marks: { ...marks, downloadKey: key, downloadAt: now },
      };
    }
    case 'update': {
      // Once per version per device, ever: reinstalling or
      // re-detecting the same update is not a new update.
      const duplicate = event.appVersion
        ? marks.updateVersion === event.appVersion
        : now - (Number(marks.updateAt) || 0) < CONNECT_DEDUPE_MS;
      return {
        notify: !duplicate,
        marks: {
          ...marks,
          updateVersion: event.appVersion || marks.updateVersion || null,
          updateAt: now,
        },
      };
    }
    case 'new_user': {
      // Once per install. A plain new_user after the install report
      // is the same arrival twice; one carrying a Telegram identity
      // is a genuinely new account and still reports.
      const duplicate = Boolean(marks.newUserAt)
        || (!event.telegramId && Number(device?.installEvents) > 0);
      return {
        notify: !duplicate,
        marks: { ...marks, newUserAt: marks.newUserAt || now },
      };
    }
    default:
      return { notify: false, marks };
  }
}

// Telegram identity for the owner report. `telegram` is the
// server-resolved session identity ({connected, id, name, username,
// photoFileId}) when the caller looked it up; undefined falls back to
// the identity fields on the event itself (connect reports).
function telegramIdentity(event, telegram) {
  if (telegram && typeof telegram === 'object') {
    if (!telegram.connected) return { connected: false };
    return {
      connected: true,
      id: /^\d{1,16}$/.test(String(telegram.id ?? ''))
        ? String(telegram.id) : null,
      name: telegram.name || null,
      username: /^[A-Za-z0-9_]{1,32}$/.test(
        String(telegram.username ?? '').replace(/^@/, ''))
        ? String(telegram.username).replace(/^@/, '') : null,
      photoFileId: /^[A-Za-z0-9_-]{10,200}$/.test(
        String(telegram.photoFileId ?? ''))
        ? String(telegram.photoFileId) : null,
    };
  }
  if (event.telegramId) {
    return {
      connected: true,
      id: event.telegramId,
      name: event.telegramName
        || (event.username && !event.username.startsWith('@')
          ? event.username : null),
      username: event.telegramUsername
        || (event.username?.startsWith('@')
          ? event.username.slice(1) : null),
      photoFileId: event.telegramPhotoFileId || null,
    };
  }
  return null;
}

const fmtBanTime = value => {
  if (!value) return null;
  if (/^\d{9,13}$/.test(String(value).trim())) {
    const n = Number(value);
    return fmtDate(n < 1e11 ? n * 1000 : n);
  }
  return value;
};

export function buildApkOwnerReportHTML(event, device, totals, telegram) {
  const isCheck = event.type === 'check';
  const heading = event.type === 'install'
    ? `${E.phone} <b>New Android Device</b>`
    : isCheck
      ? `${E.search} <b>New Search · Android App</b>`
      : event.type === 'connect'
        ? `${E.link} <b>${event.isNewUser ? 'New User · ' : ''}Telegram Connected · Android App</b>`
        : event.type === 'download'
          ? `${E.doc} <b>App Downloaded · Android App</b>`
          : event.type === 'update'
            ? `${E.rocket} <b>App Updated · Android App</b>`
            : `${E.user} <b>New User · Android App</b>`;
  const charging = event.battery?.charging ?? event.charging;
  const battery = event.battery
    ? `${event.battery.level}%${charging === true ? ' · Charging' : charging === false ? ' · Not charging' : ''}`
    : charging === true ? 'Charging' : charging === false ? 'Not charging' : null;
  const checkedCountry = event.checkedNumber ? getCountryInfo(event.checkedNumber) : null;
  const rows = [];
  const add = (label, value) => {
    if (value !== null && value !== undefined && value !== '') rows.push([label, value]);
  };
  add(`${E.user} Username`, orDash(event.username));
  const tg = telegramIdentity(event, telegram);
  if (tg && !tg.connected) {
    add(`${E.plane} Telegram`, 'Not connected');
  } else if (tg) {
    add(`${E.plane} Telegram`, `${E.green} Connected`);
    add(`${E.user} Telegram Name`, orDash(tg.name));
    add(`${E.link} Telegram Username`, tg.username
      ? `<a href="https://t.me/${escapeHTML(tg.username)}">@${escapeHTML(tg.username)}</a>`
      : '—');
    add(`${E.robot} Telegram ID`, tg.id
      ? `<code>${escapeHTML(tg.id)}</code> · <a href="tg://user?id=${escapeHTML(tg.id)}">Open profile</a>`
      : '—');
    if (tg.photoFileId) {
      add(`${E.eye} Telegram Photo`,
        `<img src="tg://photo?id=${escapeHTML(tg.photoFileId)}">`);
    }
  }
  add(`${E.robot} Install ID`, `<code>${escapeHTML(event.installId.slice(0, 18))}…</code>`);
  add(`${E.phone} Device`, orDash([event.brand, event.model].filter(Boolean).join(' ') || null));
  add(`${E.gear} Android`, orDash(event.androidVersion ? `Android ${event.androidVersion}` : null));
  add(`${E.doc} App`, orDash(event.appVersion
    ? `Version ${event.appVersion}${event.fromVersion && event.fromVersion !== event.appVersion ? ` (from ${event.fromVersion})` : ''}`
    : null));
  add(`${E.cal} Install`, orDash(fmtDate(event.installDate || device?.firstSeenAt)));
  add(`${E.globe} Language / Country`, orDash(joinParts([event.language, event.country])));
  add(`${E.clock} Timezone`, orDash(event.timezone));
  if (isCheck) {
    add(`${E.phone} Checked Number`, `<code>+${escapeHTML(event.checkedNumber)}</code>`);
    add(`${E.magnify} Number Country`, checkedCountry
      ? `${checkedCountry.flag} ${escapeHTML(checkedCountry.name)}` : '—');
    add(`${E.shield} Result`, (RESULT_LABELS[event.result] || RESULT_LABELS.unknown)());
    // One row per check detail: the old single packed "Check
    // Detail" cell overflowed the table on the owner's phone.
    if (event.checkSource) {
      add(`${E.doc} Source`, orDash(event.checkSource));
    }
    if (event.checkedAt) {
      add(`${E.clock} Checked At`, orDash(fmtDate(event.checkedAt)));
    }
    if (event.needOfficialWa !== null
        && event.needOfficialWa !== undefined) {
      add(`${E.shield} Official WhatsApp Needed`,
        yesNo(event.needOfficialWa));
    }
    if (event.favorite !== null && event.favorite !== undefined) {
      add(`${E.diamond} Favorite`, yesNo(event.favorite));
    }
    if (event.banInfo?.banType) {
      add(`${E.banned} Ban Type`, orDash(event.banInfo.banType));
    }
    if (event.banInfo?.violationType) {
      add(`${E.warn} Violation`, orDash(event.banInfo.violationType));
    }
    if (event.banInfo?.violationReason) {
      add(`${E.note} Violation Reason`,
        orDash(event.banInfo.violationReason));
    }
    if (event.banInfo?.appealStatus) {
      add(`${E.doc} Appeal Status`, orDash(event.banInfo.appealStatus));
    }
    if (event.banInfo?.appealCreatedAt) {
      add(`${E.cal} Appeal Created`,
        orDash(fmtDate(event.banInfo.appealCreatedAt)));
    }
    if (event.banInfo?.banDate) {
      add(`${E.cal} Banned On`, orDash(fmtDate(event.banInfo.banDate)));
    }
    if (event.banInfo?.banTime) {
      add(`${E.clock} Ban Time`, orDash(fmtBanTime(event.banInfo.banTime)));
    }
    if (event.banInfo?.canAppeal !== undefined) {
      add(`${E.check} Can Appeal`, yesNo(event.banInfo.canAppeal));
    }
    if (event.banInfo?.official !== undefined) {
      add(`${E.shield} Official`, yesNo(event.banInfo.official));
    }
  }
  add(`${E.chart} Device Checks`, orDash(`Total ${event.deviceTotalChecks ?? device?.checksReported ?? 0}`));
  add(`${E.bolt} Battery`, orDash(battery));
  add(`${E.bolt} Network`, orDash(event.network));
  add(`${E.users} App Devices`, String(totals?.devicesEver ?? 0));
  add(`${E.search} App Checks`, String(totals?.apkChecks ?? 0));
  const body = rows.map(([field, value]) => `<tr><td>${field}</td><td>${value}</td></tr>`).join('');
  return `<blockquote><h2>${heading}</h2>`
    + `<table bordered striped compact><tr><th>Field</th><th>Value</th></tr>${body}</table>`
    + `<p>${E.diamond} <b>𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑</b> · ${isCheck ? 'Checked via Android app' : 'Android app'}</p></blockquote>`;
}

// ---------------------------------------------------------------------------
// Aggregate stats published to the stats topic for the app to read.
// overall = Telegram/Mini App state + app relay totals (app checks never
// pass through the Telegram endpoints, so there is no double counting).
//
// Published JSON shape (v stays 1; every pre-existing field keeps its exact
// name/meaning, new fields are additive so older app versions ignore them):
// {
//   v: 1, av: 2,              // av = analytics encoding version (absent
//                             // when analytics could not be loaded)
//   updatedAt: <ms epoch>,
//   totalDevices, apkDevices, // app install devices ever seen
//   totalUsers,               // Telegram bot users (getGlobalStats)
//   totalChecks,              // LEGACY: overall = telegramChecks + apkChecks
//   totalChecksOverall,       // same value as totalChecks
//   telegramChecks,           // getGlobalStats.totalChecks (bot/Mini App only)
//   apkChecks,
//   banned, notBanned, blocked, failed,   // saved* + apk* combined
//   apkBanned, apkNotBanned, apkBlocked, apkFailed,
//   savedChecks, savedBanned, savedNotBanned, savedBlocked, savedFailed,
//                             // check_history counters (getGlobalStats)
//   topChecker: [[name, checks], ...<=3],
//                             // overall podium; getUsageAnalytics returns
//                             // the same overall list for every range, so
//                             // it is published once, not per range. Names
//                             // are capped at 24 chars (less if the payload
//                             // budget forces trimming, see below).
//   analytics: {              // one entry per range, keys "7" | "30" | "90"
//     "7": {
//       avg: <dailyAverageChecks, 1 decimal>,
//       start: "YYYY-MM-DD",  // UTC date of daily[0]; daily[i] is start+i days
//       daily: [<checks>, ...],        // exactly rangeDays ints, oldest first
//       mc: ["NG", <count>] | null,    // mostCheckedCountry (= countries[0];
//                                      // may be dropped under size pressure,
//                                      // so readers should fall back to that)
//       countries: [["NG", <count>], ...<=5],  // topCountries, ranked
//       langs: [["en", <count>], ...<=7],      // topLanguages, ranked
//     },
//     "30": { ... }, "90": { ... }
//   }
// }
// A range key (or the whole analytics/topChecker/av set) is absent when that
// analytics query failed; readers must treat missing as "not loaded yet".
// ---------------------------------------------------------------------------

const statsInt = value => {
  const n = Number(value);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0;
};

// [{code, count}] -> [[code, count]] capped like the Mini App lists.
function compactPairs(list, cap) {
  if (!Array.isArray(list)) return [];
  const pairs = [];
  for (const item of list) {
    if (pairs.length >= cap) break;
    const code = cleanString(item?.code, 8);
    if (!code) continue;
    pairs.push([code, statsInt(item?.count)]);
  }
  return pairs;
}

function compactCheckerName(value, cap) {
  const name = cleanString(value, 64) || 'User';
  return [...name].slice(0, cap).join('');
}

// getUsageAnalytics(days) result -> compact range object (see shape above).
function compactAnalyticsRange(analytics, rangeDays) {
  if (!analytics || typeof analytics !== 'object' || Array.isArray(analytics)) return null;
  const sourceDaily = Array.isArray(analytics.dailyChecks) ? analytics.dailyChecks : [];
  const daily = [];
  for (let i = 0; i < rangeDays; i++) {
    const item = sourceDaily[i];
    daily.push(statsInt(item && typeof item === 'object' ? item.checks : item));
  }
  const startRaw = sourceDaily[0] && typeof sourceDaily[0] === 'object' ? String(sourceDaily[0].date || '') : '';
  const countries = compactPairs(analytics.topCountries, 5);
  const mcCode = cleanString(analytics.mostCheckedCountry?.code, 8);
  const avgRaw = Number(analytics.dailyAverageChecks);
  return {
    avg: Number.isFinite(avgRaw) && avgRaw >= 0
      ? Math.round(avgRaw * 10) / 10
      : Math.round((daily.reduce((sum, n) => sum + n, 0) / rangeDays) * 10) / 10,
    start: /^\d{4}-\d{2}-\d{2}$/.test(startRaw) ? startRaw : null,
    daily,
    mc: mcCode ? [mcCode, statsInt(analytics.mostCheckedCountry?.count)] : (countries[0] || null),
    countries,
    langs: compactPairs(analytics.topLanguages, 7),
  };
}

// UTF-8 byte length of the JSON text (the ntfy cap is on bytes, and checker
// names can be multi-byte). Pure JS: TextEncoder is not documented in the
// TGCloud isolate.
export function statsPayloadBytes(stats) {
  const text = JSON.stringify(stats);
  let bytes = 0;
  for (const ch of text) {
    const code = ch.codePointAt(0);
    bytes += code < 0x80 ? 1 : code < 0x800 ? 2 : code < 0x10000 ? 3 : 4;
  }
  return bytes;
}

// globalStats = getGlobalStats() result and analyticsByRange =
// { 7: getUsageAnalytics(7), 30: ..., 90: ... } (any entry may be null).
// The legacy botTotalChecks/botUsers/history* inputs still work on their
// own; globalStats, when present, takes precedence over them.
export function buildApkStats({ totals, botTotalChecks, botUsers, historyBanned, historyNotBanned, historyBlocked, historyFailed, globalStats, analyticsByRange, sourceCounts, now = Date.now() } = {}) {
  const apkChecks = statsInt(totals?.apkChecks);
  const telegramChecks = statsInt(globalStats?.totalChecks ?? botTotalChecks);
  const totalChecksOverall = telegramChecks + apkChecks;
  const savedBanned = statsInt(globalStats?.savedBanned ?? historyBanned);
  const savedNotBanned = statsInt(globalStats?.savedNotBanned ?? historyNotBanned);
  const savedBlocked = statsInt(globalStats?.savedBlocked ?? historyBlocked);
  const savedFailed = statsInt(globalStats?.savedFailed ?? historyFailed);
  const stats = {
    v: APK_RELAY_VERSION,
    updatedAt: now,
    totalDevices: statsInt(totals?.devicesEver),
    apkDevices: statsInt(totals?.devicesEver),
    totalUsers: statsInt(globalStats?.totalUsers ?? botUsers),
    totalChecks: totalChecksOverall,
    totalChecksOverall,
    telegramChecks,
    apkChecks,
    banned: savedBanned + statsInt(totals?.apkBanned),
    notBanned: savedNotBanned + statsInt(totals?.apkNotBanned),
    blocked: savedBlocked + statsInt(totals?.apkBlocked),
    failed: savedFailed + statsInt(totals?.apkFailed),
    apkBanned: statsInt(totals?.apkBanned),
    apkNotBanned: statsInt(totals?.apkNotBanned),
    apkBlocked: statsInt(totals?.apkBlocked),
    apkFailed: statsInt(totals?.apkFailed),
    savedChecks: globalStats ? statsInt(globalStats.savedChecks)
      : savedBanned + savedNotBanned + savedBlocked + savedFailed,
    savedBanned,
    savedNotBanned,
    savedBlocked,
    savedFailed,
  };

  // Stats by source: overall combines everything; app checks come
  // from the relay totals; other sources from check_source_counts
  // (tracked since that counter deployed). Website checks go direct
  // to the checker backend today, so website stays absent (shown as
  // — in the app) until browser checks route through the server.
  const sc = sourceCounts && typeof sourceCounts === 'object'
    ? (sourceCounts.counts || sourceCounts) : {};
  const sources = { overall: totalChecksOverall, app: apkChecks };
  for (const key of ['website', 'miniapp', 'private', 'group', 'guest',
      'inline', 'other_bot']) {
    if (sc[key] !== undefined && sc[key] !== null) {
      sources[key] = statsInt(sc[key]);
    }
  }
  if (sourceCounts?.since) sources.trackedSince = statsInt(sourceCounts.since);
  stats.sources = sources;

  const analytics = {};
  let topChecker = null;
  for (const rangeDays of [7, 30, 90]) {
    const source = analyticsByRange?.[rangeDays] ?? analyticsByRange?.[String(rangeDays)];
    const compact = compactAnalyticsRange(source, rangeDays);
    if (compact) analytics[String(rangeDays)] = compact;
    // Identical overall podium in every range; take the first available.
    if (topChecker === null && Array.isArray(source?.topChecker)) {
      topChecker = source.topChecker.slice(0, 3)
        .map(item => [compactCheckerName(item?.name, 24), statsInt(item?.checks)]);
    }
  }
  if (Object.keys(analytics).length || topChecker !== null) {
    stats.av = 2;
    if (topChecker !== null) stats.topChecker = topChecker;
    if (Object.keys(analytics).length) stats.analytics = analytics;
  }

  // Stay under the ntfy ~4 KB cap even with long multi-byte checker names
  // or very large counters: shorten names first, then drop the duplicated
  // mc pair (readers fall back to countries[0]). Daily series and ranked
  // lists are never truncated.
  const trimSteps = [
    () => { if (stats.topChecker) stats.topChecker = stats.topChecker.map(([name, checks]) => [compactCheckerName(name, 12), checks]); },
    () => { if (stats.topChecker) stats.topChecker = stats.topChecker.map(([name, checks]) => [compactCheckerName(name, 6), checks]); },
    () => { for (const range of Object.values(stats.analytics || {})) delete range.mc; },
  ];
  for (const trim of trimSteps) {
    if (statsPayloadBytes(stats) <= MAX_STATS_PAYLOAD_BYTES) break;
    trim();
  }
  return stats;
}


// Owner admin app-version adoption from the relay registry. No
// removed connection state is read or returned.
function compareAppVersions(a, b) {
  const left = String(a || '').split('.').map(part => Number(part) || 0);
  const right = String(b || '').split('.').map(part => Number(part) || 0);
  for (let i = 0; i < Math.max(left.length, right.length); i++) {
    if ((left[i] || 0) !== (right[i] || 0)) return (left[i] || 0) - (right[i] || 0);
  }
  return 0;
}

export function buildOwnerAppStats(relayState) {
  const relayDevices = relayState?.devices && typeof relayState.devices === 'object'
    ? Object.values(relayState.devices).filter(record => record && typeof record === 'object')
    : [];
  const byVersion = new Map();
  for (const record of relayDevices) {
    const version = cleanString(record.appVersion, 20) || 'unknown';
    const entry = byVersion.get(version) || { version, devices: 0, lastSeenAt: null };
    entry.devices += 1;
    const seen = Number(record.lastSeenAt) || 0;
    if (seen && seen > (entry.lastSeenAt || 0)) entry.lastSeenAt = seen;
    byVersion.set(version, entry);
  }
  const registryDevices = relayDevices.length;
  const versions = [...byVersion.values()]
    .map(entry => ({ ...entry,
      percent: registryDevices ? Math.round((entry.devices / registryDevices) * 1000) / 10 : 0 }))
    .sort((a, b) => b.devices - a.devices || compareAppVersions(b.version, a.version));
  const knownVersions = versions.filter(entry => entry.version !== 'unknown');
  const latest = knownVersions.length
    ? [...knownVersions].sort((a, b) => compareAppVersions(b.version, a.version))[0]
    : null;
  return {
    trackedSince: Number(relayState?.totals?.firstEventAt) || null,
    devicesEver: Math.max(0, Number(relayState?.totals?.devicesEver) || 0),
    registryDevices,
    versions,
    latestVersion: latest?.version || null,
    onLatestDevices: latest?.devices || 0,
    onLatestPercent: latest?.percent || 0,
  };
}
