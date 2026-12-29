// Direct Android app <-> Telegram login/sync wiring (held, not deployed).
//
// See lib/app-sync-core.js for the pure merge/crypto rules and
// docs/app-telegram-link.md for the exact Android client contract.
// Transport: app events arrive on the existing encrypted reports topic
// (polled by tasks/apkReports.js); responses are encrypted chunks on a
// per-session ntfy topic. No Cloudflare, no bot token in the app, no raw
// session token stored server-side (SHA-256 hash only).
//
// Fail-open: a sync failure must never break install/check reports or a
// bot /start. Transient failures throw so the relay retry budget can
// re-run the (idempotent) event; invalid events publish an error
// response when a response topic can be derived and are then handled.

import { api, fetch } from 'sdk';
import {
  appendHistoryAt, getHistory, getSearchCount, readState, readUser,
  saveUser, writeState,
} from './state.js';
import {
  addWatch, listWatches, removeWatch, setNotifyUnban,
} from './watches.js';
import { syncWebsiteAccount } from './website-sync.js';
import { OWNER_ID } from './admin.js';
import { LANGUAGES, rtlRich } from './ui.js';
import {
  APK_NTFY_BASE, APK_RELAY_STATE_KEY, CONNECT_DEDUPE_MS,
  base64Encode, buildApkOwnerReportHTML, sanitizeApkEvent,
} from './apk-relay.js';
import {
  TELEGRAM_OIDC_JWKS_URL, peekIdTokenHeader, verifyTelegramIdToken,
} from './telegram-oidc.js';
import {
  APP_SYNC_VERSION, LOGIN_CODE_TTL_MS, LOGIN_RATE_PER_HOUR,
  SESSION_TTL_MS, SYNC_RATE_PER_HOUR, SYNC_RATE_PER_DAY,
  buildResponseEnvelopes,
  historyKey, mergeFavorites, mergeTotal, normalizeTheme,
  planHistoryImport, planWatchMerge, reconcileSettings,
  responseTopicForTokenHash, sanitizeAppEvent, sha256Hex,
} from './app-sync-core.js';

const LANGUAGE_CODES = LANGUAGES.map(item => item.code);
const DAY_MS = 24 * 60 * 60 * 1000;
const MAX_PHOTO_BYTES = 16384;

const pendingKey = codeHash => `app_direct_pending:${codeHash}`;
const claimKey = codeHash => `app_direct_claim:${codeHash}`;
const sessionKey = tokenHash => `app_direct_session:${tokenHash}`;
const accountKey = telegramId => `app_direct_account:${String(telegramId)}`;
const installKey = installId => `app_direct_install:${installId}`;
const widgetTokenKey = tokenHash => `app_widget_token:${tokenHash}`;

const emptyAccount = () => ({
  v: 1,
  favorites: [],
  watchStamps: {},
  settingsStamps: {},
  settingsSnapshot: {},
  displayName: null,
  displayNameUpdatedAt: 0,
  importedHistoryIds: [],
  updatedAt: 0,
});

async function readAccount(telegramId) {
  const raw = await readState(accountKey(telegramId), null);
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return emptyAccount();
  return { ...emptyAccount(), ...raw };
}

async function publishResponse(tokenHash, response, responseId) {
  const envelopes = await buildResponseEnvelopes(response, responseId);
  const url = `${APK_NTFY_BASE}/${responseTopicForTokenHash(tokenHash)}`;
  for (const envelope of envelopes) {
    const result = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain; charset=utf-8' },
      body: fetch.body ? fetch.body.text(envelope) : envelope,
    });
    if (!result.ok) throw new Error(`APP_SYNC_NTFY_${result.status}`);
  }
  return envelopes.length;
}

async function safePublishResponse(tokenHash, response, responseId) {
  try { return await publishResponse(tokenHash, response, responseId); }
  catch { return 0; }
}

function errorResponse(kind, error, inReplyTo, now) {
  return {
    v: APP_SYNC_VERSION, kind, ok: false, error,
    inReplyTo: inReplyTo || null, serverTime: now,
  };
}

// Telegram profile photo via Bot API. The bot token never leaves the
// platform, so the app receives the photo bytes as a bounded data URI
// (smallest size that is still avatar-sharp), never a file URL.
async function fetchTelegramPhoto(telegramId) {
  try {
    const result = await api.getUserProfilePhotos({
      user_id: Number(telegramId), offset: 0, limit: 1,
    });
    const sizes = Array.isArray(result?.photos?.[0]) ? result.photos[0] : [];
    if (!sizes.length) return null;
    const sorted = [...sizes].sort(
      (a, b) => (Number(a.width) || 0) - (Number(b.width) || 0));
    const preferred = sorted.find(size => (Number(size.width) || 0) >= 160)
      || sorted[sorted.length - 1];
    const candidates = [preferred,
      ...sorted.filter(size => size !== preferred).reverse()];
    for (const size of candidates) {
      if (!size?.file_id) continue;
      if (Number(size.file_size) > 1024 * 1024) continue;
      if (Number(size.file_size) > MAX_PHOTO_BYTES && size !== candidates[candidates.length - 1]) {
        continue;
      }
      const content = await api.getFileContent(size.file_id);
      const bytes = content instanceof Uint8Array
        ? content : new Uint8Array(content);
      if (!bytes.length || bytes.length > MAX_PHOTO_BYTES) continue;
      return {
        photoDataUri: `data:image/jpeg;base64,${base64Encode(bytes)}`,
        photoFileId: String(size.file_id),
        photoUniqueId: size.file_unique_id ? String(size.file_unique_id) : null,
        photoWidth: Number(size.width) || null,
        photoHeight: Number(size.height) || null,
      };
    }
  } catch {}
  return null;
}

function profileFromTelegram(from, photo) {
  return {
    name: [from?.first_name, from?.last_name].filter(Boolean).join(' ').trim()
      || 'Unknown',
    username: from?.username ? String(from.username).replace(/^@/, '') : null,
    photoDataUri: photo?.photoDataUri || null,
    photoFileId: photo?.photoFileId || null,
    photoUniqueId: photo?.photoUniqueId || null,
    photoWidth: photo?.photoWidth || null,
    photoHeight: photo?.photoHeight || null,
  };
}

// Owner connect report, in the previous app-report format plus
// charging only. The app attaches a report snapshot to its login
// event (Report.enrichLogin); older apps send none, so fall back to
// the version/device name the login event already carries. Sent
// only when a session is actually created — never for a login
// attempt — and deduped per install+Telegram account so retries,
// exact-retry republishes and quick reconnects report once. A first
// Telegram account created through the app is flagged in the same
// report (New User) instead of sending a second message. Best
// effort: a failed owner message never fails the login.
const ownerConnectKey = (installId, telegramId) =>
  `app_direct_owner_connect:${installId}:${String(telegramId)}`;

function extractLoginReport(rawEvent, event, now) {
  const raw = rawEvent?.report;
  if (raw && typeof raw === 'object' && !Array.isArray(raw)) {
    const clean = sanitizeApkEvent({
      ...raw, v: 1, type: 'connect', installId: event.installId,
      eventId: undefined,
    }, now);
    if (clean) return clean;
  }
  return sanitizeApkEvent({
    v: 1, type: 'connect', installId: event.installId,
    appVersion: event.appVersion || undefined,
    model: event.deviceName || undefined,
  }, now);
}

async function notifyOwnerConnect({ pending, claimProfile, telegramId,
  isNewUser, now }) {
  try {
    const dedupeKey = ownerConnectKey(pending.installId, telegramId);
    const priorMark = await readState(dedupeKey, null);
    if (now - (Number(priorMark?.at) || 0) < CONNECT_DEDUPE_MS) return;
    const relay = await readState(APK_RELAY_STATE_KEY, null);
    const device = relay?.devices?.[pending.installId] || null;
    // Cross-dedupe: if the app also emitted a connect report that
    // tasks/apkReports.js already marked for this account, do not
    // send the same connect twice.
    const marks = device?.reportMarks;
    const usernames = [String(telegramId),
      claimProfile.username ? `@${claimProfile.username}` : null,
      claimProfile.username || null, claimProfile.name || null];
    if (marks && usernames.includes(marks.connectKey)
        && now - (Number(marks.connectAt) || 0) < CONNECT_DEDUPE_MS) {
      return;
    }
    const event = pending.report && typeof pending.report === 'object'
      ? { ...pending.report }
      : extractLoginReport(null, {
        installId: pending.installId,
        appVersion: pending.appVersion,
        deviceName: pending.deviceName,
      }, now);
    if (!event) return;
    event.type = 'connect';
    event.installId = pending.installId;
    event.telegramId = String(telegramId);
    event.isNewUser = isNewUser === true;
    event.username = claimProfile.username
      ? `@${claimProfile.username}` : claimProfile.name;
    if (!event.appVersion && pending.appVersion) {
      event.appVersion = pending.appVersion;
    }
    if (!event.installDate && device?.firstSeenAt) {
      event.installDate = device.firstSeenAt;
    }
    if ((event.deviceTotalChecks === null
        || event.deviceTotalChecks === undefined)
        && device?.checksReported !== undefined) {
      event.deviceTotalChecks = device.checksReported;
    }
    // Mark before sending so a concurrent retry cannot double-send;
    // clear the mark if the send itself fails.
    await writeState(dedupeKey, { at: now });
    try {
      await api.sendRichMessage({
        chat_id: OWNER_ID,
        rich_message: rtlRich('en',
          buildApkOwnerReportHTML(event, device, relay?.totals, {
            connected: true,
            id: String(telegramId),
            name: claimProfile.name || null,
            username: claimProfile.username || null,
            photoFileId: claimProfile.photoFileId || null,
          })),
      });
    } catch {
      await writeState(dedupeKey, null).catch(() => null);
    }
  } catch {}
}

// Server-side Telegram identity for an app install, for owner
// reports: install record -> live session -> profile. Returns
// {connected:false} when there is no live session (never connected,
// disconnected, or expired), so reports state that plainly instead
// of trusting identity fields claimed by the app event.
export async function resolveInstallTelegram(installId, now = Date.now()) {
  const install = await readState(installKey(installId), null);
  if (!install?.tokenHash) return { connected: false };
  const session = await readState(sessionKey(install.tokenHash), null);
  if (!session || session.installId !== installId
      || !/^\d{1,16}$/.test(String(session.telegramId || ''))
      || Number(session.expiresAt) <= now) {
    return { connected: false };
  }
  const telegramId = String(session.telegramId);
  const prior = await readUser(telegramId).catch(() => null);
  return {
    connected: true,
    id: telegramId,
    name: prior?.name || session.profile?.name || null,
    username: prior?.username || session.profile?.username || null,
    photoFileId: session.profile?.photoFileId || null,
  };
}

function currentSettings(profile) {
  const prior = profile && typeof profile === 'object' ? profile : {};
  return {
    language: LANGUAGE_CODES.includes(prior.language) ? prior.language
      : LANGUAGE_CODES.includes(prior.detectedLanguage)
        ? prior.detectedLanguage : 'en',
    theme: normalizeTheme(prior.websiteTheme),
    notify: prior.notifyUnban === true,
    saveResults: prior.saveResults !== false,
  };
}

async function buildSnapshot(telegramId, session, account, options = {}) {
  const now = options.now || Date.now();
  const profile = await readUser(telegramId);
  const prior = profile && typeof profile === 'object' ? profile : {};
  // bot_users name/username are refreshed on every bot/Mini App contact,
  // so they win over the login-time session copy.
  const telegramName = prior.name || session?.profile?.name || 'Unknown';
  const snapshot = {
    profile: {
      telegramId: String(telegramId),
      name: account.displayName || telegramName,
      telegramName,
      username: prior.username || session?.profile?.username || null,
      photo: options.includePhoto ? (session?.profile?.photoDataUri || null) : null,
      photoFileId: session?.profile?.photoFileId || null,
      photoUniqueId: session?.profile?.photoUniqueId || null,
    },
    settings: currentSettings(prior),
    settingsUpdatedAt: { ...account.settingsStamps },
    favorites: account.favorites,
    watches: [],
    history: null,
    historyCursor: options.historySinceId || 0,
    totalSearches: await getSearchCount(telegramId),
    serverTime: now,
  };
  const watches = await listWatches(telegramId);
  const watched = new Set(watches.map(watch => String(watch.number)));
  snapshot.watches = watches.map(watch => ({
    number: String(watch.number),
    createdAt: watch.createdAt || null,
    lastCheckedAt: watch.lastCheckedAt || null,
    lastStatus: watch.lastStatus || null,
    nextCheckAt: watch.nextCheckAt || null,
    watchReason: watch.watchReason || null,
    banType: watch.banType || null,
    appealStatus: watch.appealStatus || null,
    appealCreatedAt: watch.appealCreatedAt || null,
    updatedAt: Number(account.watchStamps?.[String(watch.number)]?.updatedAt) || null,
    deleted: false,
  }));
  for (const [number, stamp] of Object.entries(account.watchStamps || {})) {
    if (stamp?.deleted && !watched.has(number)) {
      snapshot.watches.push({
        number, updatedAt: Number(stamp.updatedAt) || null, deleted: true,
      });
    }
  }
  if (options.includeHistory) {
    const rows = await getHistory(telegramId, 500);
    const sinceId = Number(options.historySinceId) || 0;
    const entries = rows
      .filter(row => Number(row.id) > sinceId)
      .sort((a, b) => Number(a.id) - Number(b.id))
      .map(row => ({
        id: Number(row.id),
        number: String(row.number).replace(/\D/g, ''),
        status: String(row.status || 'failed'),
        checkedAt: Number(row.checkedAt) || null,
      }));
    snapshot.history = entries;
    snapshot.historyCursor = entries.length
      ? entries[entries.length - 1].id : sinceId;
    if (!sinceId) {
      snapshot.totalSearches = Math.max(snapshot.totalSearches, entries.length);
    }
  }
  return snapshot;
}

async function createSession({ pending, claimProfile, telegramId, now }) {
  const tokenHash = pending.sessionTokenHash;
  // One live session per install: a fresh login invalidates the old token.
  const install = await readState(installKey(pending.installId), null);
  if (install?.tokenHash && install.tokenHash !== tokenHash) {
    await writeState(sessionKey(install.tokenHash), null);
  }
  const session = {
    v: 1,
    telegramId: String(telegramId),
    installId: pending.installId,
    tokenHash,
    createdAt: now,
    lastSeenAt: now,
    expiresAt: now + SESSION_TTL_MS,
    profileUpdatedAt: now,
    appVersion: pending.appVersion || null,
    profile: claimProfile,
    rate: { hourStart: now, hourCount: 0, dayStart: now, dayCount: 0 },
  };
  await writeState(sessionKey(tokenHash), session);
  await writeState(installKey(pending.installId), {
    ...(install && typeof install === 'object' ? install : {}),
    tokenHash,
    telegramId: String(telegramId),
    updatedAt: now,
  });
  const prior = await readUser(telegramId);
  const isNewUser = !prior;
  if (!prior) {
    await saveUser(telegramId, {
      id: Number(telegramId) || telegramId,
      name: claimProfile.name,
      username: claimProfile.username,
      source: 'app_login',
      lastSource: 'app_login',
      canReceiveBroadcast: true,
      unreachable: false,
    });
  }
  const account = await readAccount(telegramId);
  const snapshot = await buildSnapshot(telegramId, session, account, {
    includeHistory: true, includePhoto: true, now,
  });
  // Publish before consuming the code: if publishing fails the app can
  // still recover with an authenticated app_sync_pull, and the code is
  // consumed either way below so it cannot be replayed.
  const loginResponse = {
    v: APP_SYNC_VERSION,
    kind: 'login_result',
    ok: true,
    connected: true,
    ...(pending.inReplyTo ? { inReplyTo: pending.inReplyTo } : {}),
    telegramId: String(telegramId),
    installId: pending.installId,
    sessionExpiresAt: session.expiresAt,
    ...snapshot,
  };
  const loginResponseId = pending.responseId
    || `login-${pending.codeHash.slice(0, 24)}`;
  if (!await safePublishResponse(tokenHash, loginResponse, loginResponseId)) {
    // Oversize snapshot (long history + photo) or relay refusal:
    // publish a trimmed login result so the app still connects;
    // the full history follows on the first sync pull. The trimmed
    // copy is a different logical response (different chunk total),
    // so it must carry its own responseId: reusing the full copy's
    // id makes the app's chunk assembler discard it as a duplicate.
    const trimmed = {
      ...loginResponse,
      history: Array.isArray(snapshot.history)
        ? snapshot.history.slice(-100) : snapshot.history,
      profile: { ...snapshot.profile, photo: null },
    };
    if (pending.strictPublish) {
      // Widget login: a lost result must retry the relay event
      // (exact-retry republish) instead of silently stranding a
      // created session the app never hears about.
      await publishResponse(tokenHash, trimmed,
        `${loginResponseId}-trimmed-${now}`);
    } else {
      await safePublishResponse(tokenHash, trimmed,
        `${loginResponseId}-trimmed-${now}`);
    }
  }
  if (pending.codeHash) {
    await writeState(pendingKey(pending.codeHash), null);
    await writeState(claimKey(pending.codeHash), null);
  }
  await syncWebsiteAccount(telegramId).catch(() => null);
  await notifyOwnerConnect({
    pending, claimProfile, telegramId, isNewUser, now,
  });
  return session;
}

// Shared by code login and widget login: one budget per install.
async function consumeLoginRate(installId, now) {
  const install = await readState(installKey(installId), null);
  const record = install && typeof install === 'object' ? { ...install } : {};
  if (!record.loginHourStart || now - record.loginHourStart >= 60 * 60 * 1000) {
    record.loginHourStart = now;
    record.loginHourCount = 0;
  }
  record.loginHourCount = (Number(record.loginHourCount) || 0) + 1;
  record.updatedAt = now;
  await writeState(installKey(installId), record);
  return record.loginHourCount > LOGIN_RATE_PER_HOUR;
}

async function handleLoginRequest(event, now) {
  if (await consumeLoginRate(event.installId, now)) {
    await safePublishResponse(event.sessionTokenHash,
      errorResponse('login_result', 'rate_limited', event.eventId, now),
      event.eventId);
    return { ok: false, error: 'rate_limited' };
  }

  const pending = {
    codeHash: event.codeHash,
    sessionTokenHash: event.sessionTokenHash,
    installId: event.installId,
    appVersion: event.appVersion,
    deviceName: event.deviceName,
    report: event.report || null,
    createdAt: now,
    expiresAt: now + LOGIN_CODE_TTL_MS,
  };
  const existingPending = await readState(pendingKey(event.codeHash), null);
  if (existingPending && Number(existingPending.expiresAt) > now
      && existingPending.sessionTokenHash !== event.sessionTokenHash) {
    await safePublishResponse(event.sessionTokenHash,
      errorResponse('login_result', 'login_conflict', event.eventId, now),
      event.eventId);
    return { ok: false, error: 'login_conflict' };
  }

  const claim = await readState(claimKey(event.codeHash), null);
  if (claim && Number(claim.expiresAt) > now && claim.telegramId) {
    // The user already tapped Start in Telegram before this request was
    // polled; complete the login now.
    await createSession({
      pending, claimProfile: claim.profile,
      telegramId: claim.telegramId, now,
    });
    return { ok: true, connected: true };
  }
  if (claim) await writeState(claimKey(event.codeHash), null);

  await writeState(pendingKey(event.codeHash), pending);
  await safePublishResponse(event.sessionTokenHash, {
    v: APP_SYNC_VERSION,
    kind: 'login_pending',
    ok: true,
    connected: false,
    inReplyTo: event.eventId,
    expiresAt: pending.expiresAt,
    serverTime: now,
  }, `${event.eventId}-pending`);
  return { ok: true, connected: false };
}

// --- Telegram Login Widget (OIDC) login -----------------------------------
//
// The app obtains an id_token from Telegram Login (profile scope) and
// relays it with only the session token hash. The token is verified
// server-side against Telegram's JWKS (iss/aud/exp/signature, see
// lib/telegram-oidc.js); aud is this bot's own ID, resolved via getMe
// and cached, never taken from the event. A verified token creates the
// exact same direct session/snapshot as the code login. Each id_token
// is single-use: its SHA-256 is recorded, so a captured token cannot be
// replayed onto another install/session; the one exception is an exact
// retry (same install + session token hash) whose login_result was
// lost, which republishes the snapshot for the live session. All token
// failures return one generic invalid_id_token; JWKS/getMe outages
// throw so the relay retry budget re-runs the event.

let jwksCache = null; // { jwks, fetchedAt }
const JWKS_CACHE_MS = 60 * 60 * 1000;

async function fetchTelegramJwks(now, force = false) {
  if (!force && jwksCache && now - jwksCache.fetchedAt < JWKS_CACHE_MS) {
    return jwksCache.jwks;
  }
  const result = await fetch(TELEGRAM_OIDC_JWKS_URL, {
    headers: { Accept: 'application/json' },
  });
  if (!result.ok) throw new Error(`APP_WIDGET_JWKS_${result.status}`);
  const jwks = await result.json();
  if (!jwks || !Array.isArray(jwks.keys) || !jwks.keys.length
      || jwks.keys.length > 32) {
    throw new Error('APP_WIDGET_JWKS_INVALID');
  }
  jwksCache = { jwks, fetchedAt: now };
  return jwks;
}

async function botAudienceId() {
  const cached = await readState('bot_id', null);
  if (/^\d{1,20}$/.test(String(cached || ''))) return String(cached);
  const me = await api.getMe({});
  const id = String(me?.id || '');
  if (!/^\d{1,20}$/.test(id)) throw new Error('APP_WIDGET_BOT_ID');
  await writeState('bot_id', id);
  return id;
}

async function handleWidgetLogin(event, now) {
  // Every logical response gets its OWN responseId. The app groups
  // relay chunks by responseId and discards duplicates, so sharing
  // one id between login_pending (1 chunk) and login_result
  // (multi-chunk) made the result unassemblable: the app waited,
  // timed out and reported "could not connect" even though the
  // session was created. The timestamp suffix also keeps relay
  // retries/republishes from mixing chunks of two payloads.
  const pendingId = `${event.eventId}-pending-${now}`;
  const resultId = `${event.eventId}-result-${now}`;
  const reject = async () => {
    await publishResponse(event.sessionTokenHash,
      errorResponse('login_result', 'invalid_id_token', event.eventId, now),
      resultId);
    return { ok: false, error: 'invalid_id_token' };
  };
  const ackPending = () => safePublishResponse(event.sessionTokenHash, {
    v: APP_SYNC_VERSION, kind: 'login_pending', ok: true,
    connected: false, inReplyTo: event.eventId, serverTime: now,
  }, pendingId);

  // Exact-retry republish first, before the rate budget: resending
  // the same token for the same install/session after a lost
  // result is recovery, not a new login attempt, and must not be
  // starved by the attempts that preceded it.
  const usedKey = widgetTokenKey(sha256Hex(event.idToken));
  const used = await readState(usedKey, null);
  if (used && typeof used === 'object') {
    const sameAttempt = used.installId === event.installId
      && used.sessionTokenHash === event.sessionTokenHash
      && /^\d{1,16}$/.test(String(used.telegramId || ''));
    const session = sameAttempt
      ? await readState(sessionKey(event.sessionTokenHash), null) : null;
    if (!session || session.installId !== event.installId
        || String(session.telegramId) !== String(used.telegramId)
        || Number(session.expiresAt) <= now) {
      return reject(); // replay onto anything else, or session gone
    }
    await ackPending();
    const account = await readAccount(used.telegramId);
    const snapshot = await buildSnapshot(used.telegramId, session, account, {
      includeHistory: true, includePhoto: true, now,
    });
    await publishResponse(event.sessionTokenHash, {
      v: APP_SYNC_VERSION,
      kind: 'login_result',
      ok: true,
      connected: true,
      inReplyTo: event.eventId,
      telegramId: String(used.telegramId),
      installId: event.installId,
      sessionExpiresAt: session.expiresAt,
      ...snapshot,
    }, resultId);
    return { ok: true, connected: true };
  }

  if (await consumeLoginRate(event.installId, now)) {
    await publishResponse(event.sessionTokenHash,
      errorResponse('login_result', 'rate_limited', event.eventId, now),
      resultId);
    return { ok: false, error: 'rate_limited' };
  }
  // Acknowledge receipt at once so the app knows the event landed
  // (and does not resend) while verification/snapshot run.
  await ackPending();

  const audience = await botAudienceId();
  let jwks = await fetchTelegramJwks(now);
  const kid = peekIdTokenHeader(event.idToken)?.kid;
  if (kid && !jwks.keys.some(key => key?.kid === kid)) {
    jwks = await fetchTelegramJwks(now, true); // key rotation
  }
  const verified = await verifyTelegramIdToken(event.idToken, {
    audience, jwks, now,
    // Relay delivery can lag minutes (per-minute poll, batch cap,
    // retries); a token that was fresh when the app sent it must
    // not fail expiry solely because the relay was slow.
    clockSkewSec: 600,
  });
  if (!verified.ok) return reject();

  const photo = await fetchTelegramPhoto(verified.telegramId);
  const claimProfile = {
    name: verified.name,
    username: verified.username,
    photoDataUri: photo?.photoDataUri || null,
    photoFileId: photo?.photoFileId || null,
    photoUniqueId: photo?.photoUniqueId || null,
    photoWidth: photo?.photoWidth || null,
    photoHeight: photo?.photoHeight || null,
  };
  // Consume the token before creating the session; if session creation
  // fails transiently, un-consume so the relay retry can complete it.
  await writeState(usedKey, {
    telegramId: verified.telegramId,
    installId: event.installId,
    sessionTokenHash: event.sessionTokenHash,
    expiresAt: verified.expiresAt,
    usedAt: now,
  });
  try {
    await createSession({
      pending: {
        sessionTokenHash: event.sessionTokenHash,
        installId: event.installId,
        appVersion: event.appVersion,
        deviceName: event.deviceName,
        report: event.report || null,
        responseId: resultId,
        strictPublish: true,
        inReplyTo: event.eventId,
      },
      claimProfile,
      telegramId: verified.telegramId,
      now,
    });
  } catch (error) {
    await writeState(usedKey, null).catch(() => null);
    throw error;
  }
  return { ok: true, connected: true };
}

// Bot /start app_<code> confirmation. Returns {status, profile?} with
// status connected | waiting_app | expired | already_claimed. Never
// throws for ordinary failures; the caller renders the reply.
export async function confirmAppLogin(code, from) {
  const now = Date.now();
  const codeHash = sha256Hex(String(code));
  const pending = await readState(pendingKey(codeHash), null);
  if (pending && Number(pending.expiresAt) <= now) {
    await writeState(pendingKey(codeHash), null);
    return { status: 'expired' };
  }
  const existingClaim = await readState(claimKey(codeHash), null);
  if (existingClaim && Number(existingClaim.expiresAt) > now
      && String(existingClaim.telegramId) !== String(from.id)) {
    return { status: 'already_claimed' };
  }
  const photo = await fetchTelegramPhoto(from.id);
  const profile = profileFromTelegram(from, photo);
  if (pending) {
    await createSession({
      pending, claimProfile: profile, telegramId: from.id, now,
    });
    return { status: 'connected', profile };
  }
  // The app's login request has not been polled yet (relay polls every
  // minute). Record the claim; handleLoginRequest completes the login
  // when the request arrives.
  await writeState(claimKey(codeHash), {
    codeHash,
    telegramId: String(from.id),
    profile,
    createdAt: now,
    expiresAt: now + LOGIN_CODE_TTL_MS,
  });
  return { status: 'waiting_app', profile };
}

async function authenticate(event, now) {
  const session = await readState(sessionKey(event.sessionTokenHash), null);
  if (!session || typeof session !== 'object'
      || session.installId !== event.installId
      || !/^\d{1,16}$/.test(String(session.telegramId || ''))) {
    return { error: 'invalid_session' };
  }
  if (Number(session.expiresAt) <= now) {
    await writeState(sessionKey(event.sessionTokenHash), null);
    return { error: 'session_expired' };
  }
  const rate = session.rate && typeof session.rate === 'object'
    ? { ...session.rate } : {};
  if (!rate.hourStart || now - rate.hourStart >= 60 * 60 * 1000) {
    rate.hourStart = now; rate.hourCount = 0;
  }
  if (!rate.dayStart || now - rate.dayStart >= DAY_MS) {
    rate.dayStart = now; rate.dayCount = 0;
  }
  rate.hourCount = (Number(rate.hourCount) || 0) + 1;
  rate.dayCount = (Number(rate.dayCount) || 0) + 1;
  session.rate = rate;
  session.lastSeenAt = now;
  session.expiresAt = now + SESSION_TTL_MS;
  await writeState(sessionKey(event.sessionTokenHash), session);
  if (rate.hourCount > SYNC_RATE_PER_HOUR
      || rate.dayCount > SYNC_RATE_PER_DAY) {
    return { error: 'rate_limited', session };
  }
  return { session };
}

// Persist only fields the app actually won in the merge. Writing the
// whole reconciled set would turn a detected language into an explicit
// choice and clobber bot/Mini App fields the app never sent.
async function applySettingsValues(telegramId, values, priorProfile, applied) {
  const prior = priorProfile && typeof priorProfile === 'object'
    ? priorProfile : {};
  const next = { ...prior, id: prior.id ?? (Number(telegramId) || telegramId) };
  let changed = false;
  if (applied.includes('language')) { next.language = values.language; changed = true; }
  if (applied.includes('theme')) { next.websiteTheme = values.theme; changed = true; }
  if (applied.includes('saveResults')) { next.saveResults = values.saveResults; changed = true; }
  if (changed) await saveUser(telegramId, next);
  if (applied.includes('notify')
      && (prior.notifyUnban === true) !== values.notify) {
    // setNotifyUnban(false) also removes watches (existing semantics).
    await setNotifyUnban(telegramId, values.notify);
  }
}

async function handleSyncPush(event, session, now) {
  const telegramId = String(session.telegramId);
  const account = await readAccount(telegramId);
  const profile = await readUser(telegramId);

  const reconciled = reconcileSettings({
    current: currentSettings(profile),
    snapshot: account.settingsSnapshot,
    stamps: account.settingsStamps,
    incoming: event.settings,
    now,
  });
  account.settingsStamps = reconciled.stamps;
  account.settingsSnapshot = reconciled.snapshot;
  const explicitNotifyOff = event.settings?.notify === false
    && reconciled.values.notify === false;

  if (event.profile
      && event.profile.updatedAt >= (Number(account.displayNameUpdatedAt) || 0)) {
    account.displayName = event.profile.name;
    account.displayNameUpdatedAt = event.profile.updatedAt;
  }

  const favorites = mergeFavorites(account.favorites, event.favorites, now);
  account.favorites = favorites.favorites;

  const watchPlan = planWatchMerge(account.watchStamps, event.watches);
  account.watchStamps = watchPlan.stamps;

  // Settings first: notify=false clears watches server-side, and watch
  // additions in the same push are then skipped (explicit off wins).
  await applySettingsValues(
    telegramId, reconciled.values, profile, reconciled.applied);

  let watchesAdded = 0;
  let watchesRemoved = 0;
  let watchesRejected = 0;
  for (const item of watchPlan.remove) {
    await removeWatch(telegramId, item.number);
    watchesRemoved += 1;
  }
  if (watchPlan.add.length && explicitNotifyOff) {
    watchesRejected += watchPlan.add.length;
  } else {
    if (watchPlan.add.length && reconciled.values.notify !== true) {
      // Adding a watch implies unban notifications, as in the Mini App.
      reconciled.values.notify = true;
      account.settingsStamps.notify = Math.max(
        Number(account.settingsStamps.notify) || 0, now);
      account.settingsSnapshot.notify = true;
      await setNotifyUnban(telegramId, true);
    }
    for (const item of watchPlan.add) {
      const result = await addWatch(telegramId, item.number, item.meta);
      if (result.ok) watchesAdded += 1;
      else watchesRejected += 1;
    }
  }

  const existingHistory = await getHistory(telegramId, 500);
  const historyPlan = planHistoryImport(
    event.history, account.importedHistoryIds,
    existingHistory.map(historyKey));
  for (const entry of historyPlan.toImport) {
    await appendHistoryAt(telegramId, entry.number, entry.status,
      entry.checkedAt);
  }
  account.importedHistoryIds = historyPlan.importedIds;

  const serverTotal = await getSearchCount(telegramId);
  const totalSearches = mergeTotal(
    serverTotal, historyPlan.toImport.length, event.totalChecks);
  if (totalSearches !== serverTotal) {
    const counts = await readState('search_counts', {});
    const safe = counts && typeof counts === 'object' && !Array.isArray(counts)
      ? counts : {};
    safe[telegramId] = totalSearches;
    await writeState('search_counts', safe);
  }

  account.updatedAt = now;
  await writeState(accountKey(telegramId), account);
  await syncWebsiteAccount(telegramId).catch(() => null);

  const snapshot = await buildSnapshot(telegramId, session, account, { now });
  snapshot.totalSearches = Math.max(snapshot.totalSearches, totalSearches);
  await publishResponse(event.sessionTokenHash, {
    v: APP_SYNC_VERSION,
    kind: 'sync_ack',
    ok: true,
    inReplyTo: event.eventId,
    accepted: {
      historyNew: historyPlan.toImport.length,
      historyDuplicates: historyPlan.duplicates,
      favoritesChanged: favorites.changed,
      watchesAdded,
      watchesRemoved,
      watchesRejected,
      settingsApplied: reconciled.applied,
    },
    ...snapshot,
  }, event.eventId);
  return { ok: true };
}

async function handleSyncPull(event, session, now) {
  const telegramId = String(session.telegramId);
  const account = await readAccount(telegramId);
  const profile = await readUser(telegramId);
  // Stamp server-side settings changes (bot/Mini App/website) so an older
  // app push cannot overwrite them later.
  const reconciled = reconcileSettings({
    current: currentSettings(profile),
    snapshot: account.settingsSnapshot,
    stamps: account.settingsStamps,
    incoming: null,
    now,
  });
  account.settingsStamps = reconciled.stamps;
  account.settingsSnapshot = reconciled.snapshot;
  account.updatedAt = now;
  await writeState(accountKey(telegramId), account);

  if (event.includePhoto
      && (!session.profile?.photoDataUri
        || now - (Number(session.profileUpdatedAt) || 0) > DAY_MS)) {
    const photo = await fetchTelegramPhoto(telegramId);
    if (photo) {
      session.profile = { ...session.profile, ...photo };
      session.profileUpdatedAt = now;
      await writeState(sessionKey(event.sessionTokenHash), session);
    }
  }

  const snapshot = await buildSnapshot(telegramId, session, account, {
    includeHistory: true,
    historySinceId: event.historySinceId,
    includePhoto: event.includePhoto,
    now,
  });
  await publishResponse(event.sessionTokenHash, {
    v: APP_SYNC_VERSION,
    kind: 'sync_snapshot',
    ok: true,
    connected: true,
    inReplyTo: event.eventId,
    telegramId,
    installId: session.installId,
    sessionExpiresAt: session.expiresAt,
    ...snapshot,
  }, event.eventId);
  return { ok: true };
}

async function handleDisconnect(event, session, now) {
  // Ack first: if publishing fails the event retries and the session is
  // still valid; once the ack is out the session is invalidated.
  await publishResponse(event.sessionTokenHash, {
    v: APP_SYNC_VERSION,
    kind: 'disconnected',
    ok: true,
    connected: false,
    inReplyTo: event.eventId,
    serverTime: now,
  }, event.eventId);
  await writeState(sessionKey(event.sessionTokenHash), null);
  const install = await readState(installKey(event.installId), null);
  if (install?.tokenHash === event.sessionTokenHash) {
    await writeState(installKey(event.installId),
      { ...install, tokenHash: null, updatedAt: now });
  }
  return { ok: true, disconnected: true };
}

// Entry point for tasks/apkReports.js. rawEvent is the decrypted relay
// object. Returns a small summary; throws only on transient failure so
// the relay retry/dead-letter rules apply.
export async function handleAppRelayEvent(rawEvent, now = Date.now()) {
  const event = sanitizeAppEvent(rawEvent, now, LANGUAGE_CODES);
  if (!event) {
    // Best effort: tell the app its event was invalid when a response
    // topic can be derived without trusting anything else in the event.
    const tokenHash = /^[0-9a-f]{64}$/i.test(String(rawEvent?.sessionTokenHash || ''))
      ? String(rawEvent.sessionTokenHash).toLowerCase()
      : /^[A-Za-z0-9_-]{32,128}$/.test(String(rawEvent?.sessionToken || ''))
        ? sha256Hex(String(rawEvent.sessionToken)) : null;
    const eventId = /^[A-Za-z0-9_-]{8,64}$/.test(String(rawEvent?.eventId || ''))
      ? String(rawEvent.eventId) : null;
    if (tokenHash && eventId) {
      await safePublishResponse(tokenHash,
        errorResponse('error', 'invalid_event', eventId, now), eventId);
    }
    return { ok: false, error: 'invalid_event' };
  }

  if (event.type === 'app_login_request'
      || event.type === 'app_widget_login') {
    // Report snapshot for the owner connect report; sanitized to
    // the previous format + charging, everything else dropped.
    event.report = extractLoginReport(rawEvent, event, now);
    return event.type === 'app_login_request'
      ? handleLoginRequest(event, now)
      : handleWidgetLogin(event, now);
  }

  const auth = await authenticate(event, now);
  if (auth.error) {
    await safePublishResponse(event.sessionTokenHash,
      errorResponse('error', auth.error, event.eventId, now), event.eventId);
    return { ok: false, error: auth.error };
  }
  if (event.type === 'app_sync_push') return handleSyncPush(event, auth.session, now);
  if (event.type === 'app_sync_pull') return handleSyncPull(event, auth.session, now);
  return handleDisconnect(event, auth.session, now);
}
