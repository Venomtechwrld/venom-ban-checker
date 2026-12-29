// Scheduled every minute (tgcloud.jsonc: "apk-reports").
//
// Polls the Android app reports topic on ntfy.sh, decrypts + validates each event,
// dedups (ntfy message id + app eventId + semantic marks for reconnects,
// re-downloads, re-detected updates and repeat installs/new-users),
// maintains the device registry and app counters in bot_state under
// APK_RELAY_STATE_KEY, forwards rich reports (install, check, connect,
// download, update, new user — previous format + charging only) to the
// owner, and publishes aggregate stats JSON to the stats topic for
// the app to read. Direct app login/sync events on the same topic are
// routed to lib/app-sync.js. See lib/apk-relay.js for the wire format and the honest
// security note (embedded key = obfuscation, not authentication).

import { api, cache, fetch } from 'sdk';
import { OWNER_ID } from '../lib/admin.js';
import { readState, writeState, getGlobalStats, getUsageAnalytics, getCheckSourceCounts, countUsers } from '../lib/state.js';
import { rtlRich } from '../lib/ui.js';
import {
  APK_NTFY_BASE, APK_REPORTS_TOPIC, APK_STATS_TOPIC, APK_RELAY_STATE_KEY,
  MAX_MESSAGES_PER_RUN, MAX_OWNER_SENDS_PER_RUN, MAX_DEVICES_STORED,
  MAX_SEEN_IDS_STORED, RATE_LIMIT_PER_HOUR, RATE_LIMIT_PER_DAY,
  STATS_HEARTBEAT_MS, STATS_MIN_INTERVAL_MS, MAX_STATS_PAYLOAD_BYTES, decryptApkEnvelope,
  sanitizeApkEvent, buildApkOwnerReportHTML, buildApkStats, statsPayloadBytes,
  ownerReportDecision,
} from '../lib/apk-relay.js';
import {
  duplicateAction, recordRelayFailure, clearRelayFailure,
  pruneRelayRetries, planRelayCursor,
} from '../lib/relay-retry.js';
import { APP_EVENT_TYPES } from '../lib/app-sync-core.js';
import { handleAppRelayEvent, resolveInstallTelegram } from '../lib/app-sync.js';

const HOUR_MS = 60 * 60 * 1000;
const DAY_MS = 24 * HOUR_MS;

const emptyTotals = () => ({
  devicesEver: 0, installEvents: 0, apkChecks: 0,
  apkBanned: 0, apkNotBanned: 0, apkBlocked: 0, apkFailed: 0, apkUnknown: 0,
  connectEvents: 0, downloadEvents: 0, updateEvents: 0, newUserEvents: 0,
  rejected: 0, rateLimited: 0, firstEventAt: null, lastEventAt: null,
});

const emptyState = () => ({
  v: 1,
  lastNtfyId: null,
  seen: {}, // dedup key ("e:<eventId>" / "n:<ntfyId>") -> seenAt ms
  devices: {}, // installId -> registry record (capped, oldest pruned)
  totals: emptyTotals(),
  retry: {}, // ntfyId -> {count, firstAt, lastAt} for failed events
  lastStatsPublishedAt: 0,
  lastStatsSignature: '',
  analyticsCache: {},
  analyticsCursor: 0,
  globalStatsCache: null,
});

function normalizeState(raw) {
  const state = emptyState();
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return state;
  if (typeof raw.lastNtfyId === 'string' && raw.lastNtfyId) state.lastNtfyId = raw.lastNtfyId.slice(0, 64);
  if (raw.seen && typeof raw.seen === 'object' && !Array.isArray(raw.seen)) state.seen = raw.seen;
  if (raw.devices && typeof raw.devices === 'object' && !Array.isArray(raw.devices)) state.devices = raw.devices;
  if (raw.totals && typeof raw.totals === 'object') state.totals = { ...emptyTotals(), ...raw.totals };
  if (raw.retry && typeof raw.retry === 'object' && !Array.isArray(raw.retry)) state.retry = raw.retry;
  state.lastStatsPublishedAt = Number(raw.lastStatsPublishedAt) || 0;
  state.lastStatsSignature = String(raw.lastStatsSignature || '');
  if (raw.analyticsCache && typeof raw.analyticsCache === 'object' && !Array.isArray(raw.analyticsCache)) {
    state.analyticsCache = raw.analyticsCache;
  }
  state.analyticsCursor = Number(raw.analyticsCursor) || 0;
  if (raw.globalStatsCache && typeof raw.globalStatsCache === 'object') state.globalStatsCache = raw.globalStatsCache;
  return state;
}

async function pollReportsTopic(since) {
  const url = `${APK_NTFY_BASE}/${APK_REPORTS_TOPIC}/json?poll=1&since=${encodeURIComponent(since)}`;
  const response = await fetch(url, { headers: { Accept: 'application/x-ndjson' } });
  if (!response.ok) throw new Error(`NTFY_POLL_${response.status}`);
  const text = await response.text();
  const messages = [];
  for (const line of String(text || '').split('\n')) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    let parsed;
    try { parsed = JSON.parse(trimmed); } catch { continue; }
    if (parsed?.event !== 'message' || typeof parsed.message !== 'string') continue;
    messages.push({
      id: String(parsed.id || '').slice(0, 64),
      time: Number(parsed.time) || 0,
      message: parsed.message,
    });
  }
  messages.sort((a, b) => a.time - b.time || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
  return messages;
}

function pruneState(state, now) {
  const seenEntries = Object.entries(state.seen)
    .filter(([, seenAt]) => Number(seenAt) > now - 7 * DAY_MS)
    .sort((a, b) => Number(b[1]) - Number(a[1]))
    .slice(0, MAX_SEEN_IDS_STORED);
  state.seen = Object.fromEntries(seenEntries);

  state.retry = pruneRelayRetries(state.retry, now);

  const deviceEntries = Object.entries(state.devices);
  if (deviceEntries.length > MAX_DEVICES_STORED) {
    deviceEntries.sort((a, b) => (Number(b[1]?.lastSeenAt) || 0) - (Number(a[1]?.lastSeenAt) || 0));
    // totals.devicesEver is kept separately, so pruning the registry never
    // lowers the published device count.
    state.devices = Object.fromEntries(deviceEntries.slice(0, MAX_DEVICES_STORED));
  }
}

// Fixed-window per-device rate limit, stored on the registry record itself.
function rateLimited(device, now) {
  if (!device.rate || now - device.rate.hourStart >= HOUR_MS) {
    device.rate = { ...(device.rate || {}), hourStart: now, hourCount: 0 };
  }
  if (!device.rate.dayStart || now - device.rate.dayStart >= DAY_MS) {
    device.rate.dayStart = now;
    device.rate.dayCount = 0;
  }
  if (device.rate.hourCount >= RATE_LIMIT_PER_HOUR || device.rate.dayCount >= RATE_LIMIT_PER_DAY) return true;
  device.rate.hourCount += 1;
  device.rate.dayCount += 1;
  return false;
}

function upsertDevice(state, event, now) {
  const existing = state.devices[event.installId];
  const isNew = !existing;
  const device = existing || {
    installId: event.installId,
    firstSeenAt: now,
    installEvents: 0,
    checksReported: 0,
    rate: null,
  };
  // Latest non-empty profile fields win; history counters never go backwards.
  for (const field of ['username', 'brand', 'model', 'androidVersion', 'appVersion', 'language', 'country', 'timezone', 'network']) {
    if (event[field]) device[field] = event[field];
  }
  if (event.installDate && !device.installDate) device.installDate = event.installDate;
  if (event.battery) device.battery = event.battery;
  if (event.details) device.details = event.details;
  if (event.telegramId) device.telegramId = event.telegramId;
  if (event.deviceTotalChecks !== null && event.deviceTotalChecks !== undefined) {
    device.lastDeviceTotalChecks = Math.max(Number(device.lastDeviceTotalChecks) || 0, event.deviceTotalChecks);
  }
  device.lastSeenAt = now;
  state.devices[event.installId] = device;
  if (isNew) state.totals.devicesEver += 1;
  return { device, isNew };
}

async function publishStats(state, now, force) {
  // Throttle: at most one snapshot per STATS_MIN_INTERVAL_MS, even
  // when app events are accepted every minute. The next run after
  // the interval publishes if anything changed (signature/heartbeat).
  if (state.lastStatsPublishedAt > 0
      && now - state.lastStatsPublishedAt < STATS_MIN_INTERVAL_MS) {
    return false;
  }
  // Same sources the Mini App's getLiveStats endpoint uses, for every range
  // it offers, so the APK can show all Mini App stats. A failed analytics
  // range is omitted from the payload instead of blocking the aggregate
  // counters; getGlobalStats failing still fails the publish (retried on
  // the next minute's run), as getAdminCounts did before.
  // Refresh ONE analytics range per publish and reuse the cached ranges:
  // global + 7/30/90 analytics in a single run scans check_history four
  // times and exceeds the Sqlite rows_read limit, which stopped stats
  // publishing entirely. Ranges rotate 7 -> 30 -> 90 across publishes.
  const ranges = [7, 30, 90];
  const refreshRange = ranges[Math.abs(state.analyticsCursor) % ranges.length];
  state.analyticsCursor = (Math.abs(state.analyticsCursor) + 1) % ranges.length;
  let globalStats = await getGlobalStats().catch(() => null);
  if (globalStats) {
    state.globalStatsCache = globalStats;
  } else {
    // History scan exceeded rows_read: publish from cache + cheap counters
    // (search_counts is one state row; user count is one aggregate) so
    // Live Stats keeps updating instead of failing every minute.
    const searchCounts = await readState('search_counts', {}).catch(() => ({}));
    const telegramChecks = Object.values(searchCounts || {}).reduce((sum, v) => sum + (Number(v) > 0 ? Number(v) : 0), 0);
    const cached = state.globalStatsCache || {};
    globalStats = {
      ...cached,
      totalUsers: await countUsers().catch(() => Number(cached.totalUsers) || 0),
      totalChecks: telegramChecks || Number(cached.totalChecks) || 0,
      savedChecks: Number(cached.savedChecks) || 0,
      savedBanned: Number(cached.savedBanned) || 0,
      savedNotBanned: Number(cached.savedNotBanned) || 0,
      savedBlocked: Number(cached.savedBlocked) || 0,
      savedFailed: Number(cached.savedFailed) || 0,
    };
    state.globalStatsCache = globalStats;
  }
  const refreshed = await getUsageAnalytics(refreshRange).catch(() => null);
  if (refreshed) state.analyticsCache[String(refreshRange)] = refreshed;
  const sourceCounts = await getCheckSourceCounts().catch(() => null);
  const stats = buildApkStats({
    totals: state.totals,
    globalStats,
    analyticsByRange: {
      7: state.analyticsCache['7'] || null,
      30: state.analyticsCache['30'] || null,
      90: state.analyticsCache['90'] || null,
    },
    sourceCounts,
    now,
  });
  const payloadBytes = statsPayloadBytes(stats);
  if (payloadBytes > MAX_STATS_PAYLOAD_BYTES) {
    // buildApkStats already trims names/mc to fit; reaching here means
    // counters grew past what the compact encoding can hold, and ntfy
    // would reject or truncate the message. Fail loudly in the summary
    // instead of publishing a corrupt payload.
    throw new Error(`NTFY_STATS_TOO_BIG_${payloadBytes}`);
  }
  const { updatedAt: _ignored, ...signatureParts } = stats;
  const signature = JSON.stringify(signatureParts);
  const heartbeatDue = now - state.lastStatsPublishedAt >= STATS_HEARTBEAT_MS;
  if (!force && signature === state.lastStatsSignature && !heartbeatDue) return false;

  const response = await fetch(`${APK_NTFY_BASE}/${APK_STATS_TOPIC}`, {
    method: 'POST',
    headers: { 'Content-Type': 'text/plain; charset=utf-8' },
    body: fetch.body.text(JSON.stringify(stats)),
  });
  if (!response.ok) throw new Error(`NTFY_STATS_${response.status}`);
  state.lastStatsPublishedAt = now;
  state.lastStatsSignature = signature;
  return true;
}

export default async function () {
  // One run at a time; a dead run frees the lock within a minute.
  const claimed = await cache.add('apk-reports-lock', Date.now(), { ttl: 50 }).catch(() => true);
  if (!claimed) return { status: 'locked' };

  const now = Date.now();
  const state = normalizeState(await readState(APK_RELAY_STATE_KEY, null));
  const summary = { polled: 0, accepted: 0, duplicates: 0, rejected: 0, rateLimited: 0, ownerSent: 0, statsPublished: false, removedEvents: 0, appEvents: 0, appEventErrors: 0 };
  const telegramCache = new Map(); // installId -> resolved identity
  let dirty = false;

  let messages = [];
  try {
    // First ever run: the topic name is brand new and secret, so "all"
    // only ever contains this APK's own early events.
    messages = await pollReportsTopic(state.lastNtfyId || 'all');
  } catch (error) {
    summary.pollError = String(error?.message || error).slice(0, 120);
  }
  summary.polled = messages.length;

  // Cap work per run; any remainder is picked up by the next
  // minute's run. Removed connection events from older app versions
  // are marked handled below so they cannot block the cursor.
  const batch = messages.slice(0, MAX_MESSAGES_PER_RUN);
  const decrypted = [];
  for (const message of batch) {
    let rawEvent = null;
    try { rawEvent = await decryptApkEnvelope(message.message); } catch {}
    const rawType = String(rawEvent?.type ?? '').trim().toLowerCase();
    decrypted.push({ message, rawEvent, rawType });
  }
  // App login/sync events first (relative order kept): the app is
  // actively polling for these responses, while owner reports can
  // wait for the same run's remainder. The cursor below still uses
  // the original batch order, and handled events are deduped by the
  // seen-set when a failed event holds the cursor back.
  decrypted.sort((a, b) =>
    (APP_EVENT_TYPES.includes(b.rawType) ? 1 : 0)
    - (APP_EVENT_TYPES.includes(a.rawType) ? 1 : 0));
  summary.deadLettered = 0;
  summary.retryPending = 0;
  const failedIds = new Set();
  let processed = 0;
  for (const { message, rawEvent, rawType } of decrypted) {
    processed += 1;
    // Monotonic seen stamps: prune keeps the newest entries, and a
    // whole batch sharing one timestamp could prune just-seen ids
    // that a cursor rewind still needs for dedupe.
    const seenStamp = now + processed;
    // Persist seen incrementally: if this run dies mid-batch the
    // next run dedupes handled events and retries the rest. The
    // cursor itself only moves at the end (planRelayCursor).
    if (dirty && processed % 25 === 0) {
      try { await writeState(APK_RELAY_STATE_KEY, state); } catch {}
    }
    let eventId = null;
    const markHandled = () => {
      if (message.id) state.seen[`n:${message.id}`] = seenStamp;
      if (eventId) state.seen[`e:${eventId}`] = seenStamp;
      clearRelayFailure(state.retry, message.id);
      dirty = true;
    };
    try {
      // Duplicate install/check reports skip: first handling counted.
      if (message.id && state.seen[`n:${message.id}`]
          && duplicateAction(rawType, true) === 'skip') {
        summary.duplicates += 1;
        continue;
      }

      if (rawEvent && ['link_request', 'link_start', 'sync_push',
          'sync_pull', 'disconnect'].includes(rawType)) {
        eventId = typeof rawEvent.eventId === 'string'
          && /^[A-Za-z0-9_-]{8,64}$/.test(rawEvent.eventId)
          ? rawEvent.eventId : null;
        summary.removedEvents += 1;
        markHandled();
        continue;
      }

      // Direct app login/sync events (lib/app-sync.js). Deduped by
      // eventId like reports; the app retries with a NEW eventId (the
      // operations themselves are idempotent). A throw here follows the
      // same retry/dead-letter rules as install/check events and never
      // blocks owner reports behind it beyond the retry budget.
      if (rawEvent && APP_EVENT_TYPES.includes(rawType)) {
        eventId = typeof rawEvent.eventId === 'string'
          && /^[A-Za-z0-9_-]{8,64}$/.test(rawEvent.eventId)
          ? rawEvent.eventId : null;
        if (eventId && state.seen[`e:${eventId}`]) {
          summary.duplicates += 1;
          markHandled();
          continue;
        }
        const result = await handleAppRelayEvent(rawEvent, now);
        // Login/disconnect may have changed this install's session.
        if (typeof rawEvent.installId === 'string') {
          telegramCache.delete(rawEvent.installId);
        }
        summary.appEvents += 1;
        if (!result?.ok) summary.appEventErrors += 1;
        markHandled();
        continue;
      }

      // Install/check reports (and undecryptable/permanently invalid
      // messages, which are handled-rejected so they cannot block
      // the cursor forever).
      let event = null;
      try {
        event = rawEvent ? sanitizeApkEvent(rawEvent, now) : null;
      } catch { event = null; }
      if (!event) {
        summary.rejected += 1;
        state.totals.rejected += 1;
        markHandled();
        continue;
      }
      eventId = event.eventId || null;
      if (eventId && state.seen[`e:${eventId}`]) {
        summary.duplicates += 1;
        markHandled();
        continue;
      }

      // Owner-send budget for this run is spent: defer this and the
      // rest of the batch to the next minute instead of counting
      // them and silently dropping their owner reports. The event
      // stays unseen and the cursor stops before it, so it is
      // re-polled and processed exactly once then.
      if (summary.ownerSent + (summary.ownerFailed || 0)
          >= MAX_OWNER_SENDS_PER_RUN) {
        summary.ownerDeferred = (summary.ownerDeferred || 0) + 1;
        if (message.id) failedIds.add(message.id);
        continue;
      }

      // Snapshot counters/device so a throw mid-event can roll back
      // and the retry does not double-count.
      const totalsSnapshot = { ...state.totals };
      const deviceSnapshot = state.devices[event.installId]
        ? JSON.parse(JSON.stringify(state.devices[event.installId])) : null;
      try {
        const { device, isNew } = upsertDevice(state, event, now);
        dirty = true;

        if (rateLimited(device, now)) {
          // Dropped entirely: no counters, no owner message. The
          // device record and dedup markers still stand.
          summary.rateLimited += 1;
          state.totals.rateLimited += 1;
          markHandled();
          continue;
        }

        summary.accepted += 1;
        state.totals.firstEventAt = state.totals.firstEventAt || now;
        state.totals.lastEventAt = now;

        // Semantic dedupe (reconnects, re-downloads, re-detected
        // updates, repeat installs/new-users) on top of the
        // eventId dedupe above; counters still record every
        // accepted event, only the owner message is suppressed.
        const decision = ownerReportDecision(event, device, isNew, now);
        device.reportMarks = decision.marks;
        const notifyOwner = decision.notify;
        if (!notifyOwner) {
          summary.ownerDeduped = (summary.ownerDeduped || 0) + 1;
        }
        if (event.type === 'install') {
          device.installEvents = (Number(device.installEvents) || 0) + 1;
          state.totals.installEvents += 1;
        } else if (event.type === 'check') {
          device.checksReported = (Number(device.checksReported) || 0) + 1;
          device.lastCheckedAt = now;
          device.lastResult = event.result;
          state.totals.apkChecks += 1;
          if (event.result === 'banned') state.totals.apkBanned += 1;
          else if (event.result === 'not_banned') state.totals.apkNotBanned += 1;
          else if (event.result === 'blocked') state.totals.apkBlocked += 1;
          else if (event.result === 'failed') state.totals.apkFailed += 1;
          else state.totals.apkUnknown += 1;
        } else if (event.type === 'connect') {
          device.connectEvents = (Number(device.connectEvents) || 0) + 1;
          device.lastConnectAt = now;
          state.totals.connectEvents += 1;
        } else if (event.type === 'download') {
          device.downloadEvents = (Number(device.downloadEvents) || 0) + 1;
          device.lastDownloadAt = now;
          state.totals.downloadEvents += 1;
        } else if (event.type === 'update') {
          device.updateEvents = (Number(device.updateEvents) || 0) + 1;
          device.lastUpdateAt = now;
          state.totals.updateEvents += 1;
        } else if (event.type === 'new_user') {
          device.newUserEvents = (Number(device.newUserEvents) || 0) + 1;
          state.totals.newUserEvents += 1;
        }

        if (notifyOwner) {
          try {
            // Identify the reporter: resolve the install's live
            // Telegram session server-side (cached per run). A
            // lookup failure falls back to the event's own identity
            // fields rather than blocking the report.
            let telegram;
            if (telegramCache.has(event.installId)) {
              telegram = telegramCache.get(event.installId);
            } else {
              telegram = await resolveInstallTelegram(event.installId, now)
                .catch(() => undefined);
              telegramCache.set(event.installId, telegram);
            }
            // A connect event is itself proof of connection even if
            // its session record is not visible yet.
            if (event.type === 'connect' && !telegram?.connected
                && event.telegramId) {
              telegram = undefined;
            }
            await api.sendRichMessage({
              chat_id: OWNER_ID,
              rich_message: rtlRich('en', buildApkOwnerReportHTML(event, device, state.totals, telegram)),
            });
            summary.ownerSent += 1;
          } catch {
            // Counted anyway: re-notifying on the next poll would spam the
            // owner if the failure is permanent (e.g. bot blocked).
            summary.ownerFailed = (summary.ownerFailed || 0) + 1;
          }
        }
      } catch (error) {
        state.totals = totalsSnapshot;
        if (deviceSnapshot) state.devices[event.installId] = deviceSnapshot;
        else delete state.devices[event.installId];
        throw error;
      }
      markHandled();
    } catch {
      // Handler failure: the event stays unseen and the cursor
      // stops before it, so the next minute retries it. Only after
      // the retry budget is exhausted is it dead-lettered.
      const failure = recordRelayFailure(state.retry, message.id, now);
      state.retry = failure.retries;
      dirty = true;
      if (failure.deadLetter) {
        summary.deadLettered += 1;
        markHandled();
      } else {
        summary.retryPending += 1;
        if (message.id) failedIds.add(message.id);
      }
    }
  }

  // Advance the cursor only past handled events; a still-failing
  // event (and everything after it) is re-polled next minute and
  // deduped by the seen-set. Remainder beyond the batch cap is
  // likewise picked up next run.
  const cursor = planRelayCursor(batch, failedIds);
  if (cursor && cursor !== state.lastNtfyId) {
    state.lastNtfyId = cursor;
    dirty = true;
  }

  pruneState(state, now);

  // Persist cursor/seen/counters BEFORE stats publishing: a stats
  // failure must not lose them and cause a reprocess next minute.
  if (dirty) {
    await writeState(APK_RELAY_STATE_KEY, state);
    dirty = false;
  }

  try {
    summary.statsPublished = await publishStats(state, now, summary.accepted > 0);
    dirty = true; // analytics cache/cursor may have advanced
    if (summary.statsPublished) dirty = true;
  } catch (error) {
    summary.statsError = String(error?.message || error).slice(0, 120);
  }

  if (dirty) await writeState(APK_RELAY_STATE_KEY, state);
  return summary;
}
