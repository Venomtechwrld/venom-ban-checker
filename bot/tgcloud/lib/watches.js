import { readState, writeState, readUser, saveUser } from './state.js';

export const WATCHES_KEY = 'unban_watches';
export const MAX_WATCHES_PER_USER = 20;

const digitsOf = value => String(value ?? '').replace(/\D/g, '');

export async function listAllWatches() {
  const raw = await readState(WATCHES_KEY, []);
  return Array.isArray(raw) ? raw.filter(w => w && w.userId && /^\d{7,15}$/.test(String(w.number || ''))) : [];
}

export async function saveAllWatches(watches) {
  await writeState(WATCHES_KEY, watches);
}

export async function listWatches(userId) {
  const id = String(userId);
  return (await listAllWatches()).filter(w => String(w.userId) === id);
}

export async function isWatching(userId, number) {
  const digits = digitsOf(number);
  return (await listWatches(userId)).some(w => String(w.number) === digits);
}

export async function addWatch(userId, number, meta = null) {
  const id = String(userId);
  const digits = digitsOf(number);
  if (!/^\d{7,15}$/.test(digits)) return { ok: false, reason: 'invalid' };
  const all = await listAllWatches();
  const mine = all.filter(w => String(w.userId) === id);
  const existing = mine.find(w => String(w.number) === digits);
  if (existing) {
    if (!meta) return { ok: true, already: true, watches: mine };
    const updated = applyBanMeta(existing, meta);
    const nextAll = all.map(w => (w === existing ? updated : w));
    await saveAllWatches(nextAll);
    return { ok: true, already: true, watch: updated, watches: nextAll.filter(w => String(w.userId) === id) };
  }
  if (mine.length >= MAX_WATCHES_PER_USER) return { ok: false, reason: 'limit', watches: mine };
  const base = {
    userId: id,
    number: digits,
    createdAt: Date.now(),
    lastCheckedAt: 0,
    lastStatus: 'banned',
    failures: 0,
  };
  const watch = meta ? applyBanMeta(base, meta) : { ...base, nextCheckAt: Date.now() + 24 * 60 * 60 * 1000, watchReason: 'awaiting_review' };
  await saveAllWatches([...all, watch]);
  return { ok: true, watch, watches: [...mine, watch] };
}

export async function removeWatch(userId, number) {
  const id = String(userId);
  const digits = digitsOf(number);
  const all = await listAllWatches();
  const next = all.filter(w => !(String(w.userId) === id && String(w.number) === digits));
  if (next.length !== all.length) await saveAllWatches(next);
  return next.filter(w => String(w.userId) === id);
}

export async function removeAllWatches(userId) {
  const id = String(userId);
  const all = await listAllWatches();
  const next = all.filter(w => String(w.userId) !== id);
  if (next.length !== all.length) await saveAllWatches(next);
  return [];
}

export async function getNotifyUnban(userId) {
  const profile = await readUser(userId);
  return profile?.notifyUnban === true;
}

export async function setNotifyUnban(userId, enabled) {
  const prior = await readUser(userId) || { id: Number(userId) || userId };
  await saveUser(userId, { ...prior, notifyUnban: enabled === true });
  if (!enabled) await removeAllWatches(userId);
  return enabled === true;
}

const HOUR = 60 * 60 * 1000;
const DAY = 24 * HOUR;

export function parseWatchTime(value) {
  if (value === null || value === undefined || value === '') return null;
  if (typeof value === 'number' || /^\d+$/.test(String(value).trim())) {
    const n = Number(value);
    if (!Number.isFinite(n) || n <= 0) return null;
    return n < 100000000000 ? n * 1000 : n;
  }
  const parsed = Date.parse(String(value));
  return Number.isNaN(parsed) ? null : parsed;
}

export function banMetaFromResult(result) {
  const info = result?.banInfo && typeof result.banInfo === 'object' ? result.banInfo : {};
  const pick = (...keys) => {
    for (const key of keys) {
      const value = info[key] ?? result?.[key];
      if (value !== undefined && value !== null && value !== '') return value;
    }
    return null;
  };
  return {
    banType: pick('banType'),
    appealStatus: pick('appealStatus'),
    appealCreatedAt: pick('appealCreatedAt', 'appealCreated', 'appealTime', 'appealTokenCreatedAt'),
    banDate: pick('banDate', 'banTime'),
    canAppeal: pick('canAppeal'),
  };
}

// Unban timing, as the owner explained it:
// - No review requested: the number stays banned; quietly check once a day
//   only to notice when a review starts. No notification while banned.
// - Review requested: the review completes about 6 hours after it was
//   created, so recheck at appealCreatedAt + 6h and notify the outcome.
// - Permanent ban: wait 60 days from the ban (or review) date.
export function computeNextCheck(meta = {}, now = Date.now()) {
  const banType = String(meta.banType || '').toLowerCase();
  const appealStatus = String(meta.appealStatus || '').toLowerCase();
  const appealCreatedAt = parseWatchTime(meta.appealCreatedAt);
  const banDate = parseWatchTime(meta.banDate);
  if (banType.includes('permanent') || appealStatus.includes('permanent')) {
    const base = banDate || appealCreatedAt || now;
    const finalAt = base + 60 * DAY;
    // Keep watching every two weeks until the 60 days complete.
    return { nextCheckAt: Math.min(now + 14 * DAY, Math.max(finalAt, now)), watchReason: 'permanent' };
  }
  if (appealCreatedAt) {
    return { nextCheckAt: appealCreatedAt + 6 * HOUR, watchReason: 'review' };
  }
  if (/review|pending|appeal|progress/.test(appealStatus)) {
    return { nextCheckAt: now + 6 * HOUR, watchReason: 'review' };
  }
  // No appeal created yet: nothing to notify. A later check that sees the
  // appeal creation time sets the exact appeal + 6 hours recheck.
  return { nextCheckAt: now + 365 * DAY, watchReason: 'awaiting_review' };
}

export function applyBanMeta(watch, meta = {}, now = Date.now()) {
  const { nextCheckAt, watchReason } = computeNextCheck(meta, now);
  return {
    ...watch,
    banType: meta.banType ? String(meta.banType).slice(0, 80) : null,
    appealStatus: meta.appealStatus ? String(meta.appealStatus).slice(0, 80) : null,
    appealCreatedAt: parseWatchTime(meta.appealCreatedAt),
    nextCheckAt,
    watchReason,
  };
}
