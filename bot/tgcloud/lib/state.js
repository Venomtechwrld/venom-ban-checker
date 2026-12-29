import { db } from 'sdk';
import { botState, botUsers, checkHistory, cachedResults } from '../schema.js';
import { eq, desc } from 'sdk/db';
import { COUNTRY_CODES, getCountryInfo, LANGUAGES } from './ui.js';

const now = () => Date.now();

// Generic durable key/value storage is used for small maps/sets (settings,
// counters, notifications, join requests). Result HTML has its own table so each
// new result does not rewrite a growing JSON blob. All state lives in TGCloud DB.
export async function readState(key, fallback = null) {
  const row = await db.select().from(botState).where(eq(botState.key, key)).get();
  if (!row) return fallback;
  try { return JSON.parse(row.value); } catch { return fallback; }
}

export async function writeState(key, value) {
  const stamp = now();
  await db.insert(botState).values({ key, value: JSON.stringify(value), updatedAt: stamp })
    .onConflictDoUpdate({ target: botState.key, set: { value: JSON.stringify(value), updatedAt: stamp } }).run();
}

export async function compareAndSetState(key, expectedValue, nextValue) {
  const result = await db.run(
    'UPDATE bot_state SET value = :value, updated_at = :updated_at WHERE key = :key AND value = :expected',
    { ':value': JSON.stringify(nextValue), ':updated_at': now(), ':key': String(key), ':expected': JSON.stringify(expectedValue) },
  );
  return Number(result?.rowsAffected) > 0;
}

export async function readUser(id) {
  const row = await db.select().from(botUsers).where(eq(botUsers.telegramId, String(id))).get();
  if (!row) return null;
  try { return JSON.parse(row.profile); } catch { return null; }
}

export async function getUserRecord(id) {
  const row = await db.select().from(botUsers).where(eq(botUsers.telegramId, String(id))).get();
  if (!row) return null;
  let profile = {};
  try {
    const parsed = JSON.parse(row.profile);
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) profile = parsed;
  } catch {}
  return {
    id: String(row.telegramId),
    profile,
    createdAt: Number(row.createdAt) || null,
    updatedAt: Number(row.updatedAt) || null,
  };
}

export async function saveUser(id, profile) {
  const key = String(id);
  const prior = await db.select().from(botUsers).where(eq(botUsers.telegramId, key)).get();
  const stamp = now();
  await db.insert(botUsers).values({ telegramId: key, profile: JSON.stringify(profile), createdAt: prior?.createdAt ?? stamp, updatedAt: stamp })
    .onConflictDoUpdate({ target: botUsers.telegramId, set: { profile: JSON.stringify(profile), updatedAt: stamp } }).run();
}

export async function saveCachedResult(cacheId, html) {
  const stamp = now();
  const key = String(cacheId);
  const value = String(html);
  await db.insert(cachedResults).values({ cacheId: key, html: value, createdAt: stamp })
    .onConflictDoUpdate({ target: cachedResults.cacheId, set: { html: value, createdAt: stamp } }).run();
}

export async function getCachedResult(cacheId) {
  const row = await db.select().from(cachedResults).where(eq(cachedResults.cacheId, String(cacheId))).get();
  return row?.html ?? null;
}

export async function listUsers() {
  const rows = await db.select().from(botUsers).all();
  return rows.map(row => ({ id: row.telegramId, ...(() => { try { return JSON.parse(row.profile); } catch { return {}; } })() }));
}

export async function countUsers() {
  return Number(await db.$count(botUsers)) || 0;
}

export async function countHistory() {
  return Number(await db.$count(checkHistory)) || 0;
}

// Admin open must be instant: ONE SQL query returns every count. The old path
// loaded and parsed the whole search_counts blob (8k+ entries) in JS on every
// /admin and Mini App Admin open. No user list is touched here; the directory
// is only loaded, paged, when the owner opens that view.
export async function getAdminCounts() {
  const rows = await db.all(`
    SELECT
      (SELECT COUNT(*) FROM bot_users) AS user_count,
      (SELECT COUNT(*) FROM check_history) AS history_count,
      COALESCE((SELECT SUM(CAST(j.value AS INTEGER)) FROM bot_state s, json_each(s.value) j WHERE s.key = 'search_counts'), 0) AS total_checks,
      COALESCE((SELECT json_array_length(value) FROM bot_state WHERE key = 'banned_users'), 0) AS banned_count,
      COALESCE((SELECT json_extract(value, '$.maintenance') FROM bot_state WHERE key = 'admin_state'), 0) AS maintenance
  `);
  const row = rows[0] || {};
  return {
    userCount: Number(row.user_count) || 0,
    historyCount: Number(row.history_count) || 0,
    totalChecks: Number(row.total_checks) || 0,
    bannedCount: Number(row.banned_count) || 0,
    maintenance: Number(row.maintenance) === 1,
  };
}

// Single user's check count via SQL json_extract — no search_counts blob parse.
export async function getSearchCount(id) {
  const rows = await db.all(
    `SELECT COALESCE(json_extract(value, '$."' || :id || '"'), 0) AS checks FROM bot_state WHERE key = 'search_counts'`,
    { ':id': String(id) },
  );
  return Number(rows[0]?.checks) || 0;
}

// One SQL update for a whole broadcast chunk instead of a read+save per
// failed user (that was a big part of the broadcast crawl).
export async function markUsersUnreachable(ids) {
  const clean = [...new Set((ids || []).map(String).filter(value => /^\d{1,16}$/.test(value)))];
  if (!clean.length) return;
  const placeholders = clean.map((_, index) => `:id${index}`).join(', ');
  const params = { ':stamp': now() };
  clean.forEach((id, index) => { params[`:id${index}`] = id; });
  await db.run(
    `UPDATE bot_users SET profile = json_set(profile, '$.unreachable', json('true'), '$.canReceiveBroadcast', json('false')), updated_at = :stamp WHERE telegram_id IN (${placeholders})`,
    params,
  );
}

export async function searchUserDirectory(query = '', offset = 0, pageSize = 25) {
  // Paged in SQL: loading and parsing every saved profile (8k+) made the
  // Admin panel time out.
  const normalized = String(query || '').trim().replace(/^@/, '').toLocaleLowerCase();
  const start = Number.isSafeInteger(Number(offset)) ? Math.max(0, Math.floor(Number(offset))) : 0;
  const sizeValue = Number(pageSize);
  const size = Number.isFinite(sizeValue) ? Math.max(1, Math.min(50, Math.floor(sizeValue))) : 25;
  const like = `%${normalized.replace(/[%_\\]/g, '\\$&')}%`;
  const where = normalized
    ? "WHERE telegram_id LIKE :like ESCAPE '\\' OR lower(profile) LIKE :like ESCAPE '\\'"
    : '';
  const params = normalized ? { ':like': like } : {};
  const countRows = await db.all(`SELECT COUNT(*) AS total FROM bot_users ${where}`, params);
  const total = Number(countRows[0]?.total) || 0;
  const rows = await db.all(
    `SELECT telegram_id, profile, created_at, updated_at FROM bot_users ${where} ORDER BY updated_at DESC, telegram_id ASC LIMIT :limit OFFSET :offset`,
    { ...params, ':limit': size, ':offset': start },
  );
  const users = rows.map(row => {
    let profile = {};
    try {
      const parsed = JSON.parse(row.profile);
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) profile = parsed;
    } catch {}
    return { id: String(row.telegram_id), profile, createdAt: Number(row.created_at) || null, updatedAt: Number(row.updated_at) || null };
  });
  return { users, total, offset: start, pageSize: size, hasMore: start + users.length < total };
}

export async function appendHistory(telegramId, number, status, cap = 500) {
  return appendHistoryAt(telegramId, number, status, now(), cap);
}

// Website-sync import preserves the original website check time.
export async function appendHistoryAt(telegramId, number, status, checkedAt, cap = 500) {
  const stamp = Number(checkedAt) > 0 ? Math.floor(Number(checkedAt)) : now();
  await db.insert(checkHistory).values({ telegramId: String(telegramId), number: String(number), status: String(status), checkedAt: stamp }).run();
  // Bound storage per user; clean up old records without relying on unsupported FKs.
  await db.run('DELETE FROM check_history WHERE telegram_id = :id AND id NOT IN (SELECT id FROM check_history WHERE telegram_id = :id ORDER BY checked_at DESC, id DESC LIMIT :cap)', { ':id': String(telegramId), ':cap': cap });
}

export async function getHistory(telegramId, limit = 50) {
  const rows = await db.select().from(checkHistory)
    .where(eq(checkHistory.telegramId, String(telegramId)))
    .orderBy(desc(checkHistory.checkedAt), desc(checkHistory.id))
    .limit(limit).all();
  return rows.map(row => ({ ...row, ts: row.checkedAt }));
}

export async function getGlobalStats() {
  const [totalUsers, statusRows, searchCounts] = await Promise.all([
    db.$count(botUsers),
    db.all('SELECT status, COUNT(*) AS count FROM check_history GROUP BY status'),
    readState('search_counts', {}),
  ]);
  const countsByStatus = new Map(statusRows.map(row => [String(row.status), Number(row.count) || 0]));
  const savedChecks = statusRows.reduce((sum, row) => sum + (Number(row.count) || 0), 0);
  const totalChecks = Object.values(searchCounts && typeof searchCounts === 'object' ? searchCounts : {})
    .reduce((sum, value) => {
      const n = Number(value);
      return sum + (Number.isFinite(n) && n > 0 ? n : 0);
    }, 0);
  return {
    totalUsers: Number(totalUsers) || 0,
    totalChecks,
    savedChecks,
    savedBanned: countsByStatus.get('banned') || 0,
    savedNotBanned: countsByStatus.get('not_banned') || 0,
    savedBlocked: countsByStatus.get('blocked') || 0,
    savedFailed: countsByStatus.get('failed') || 0,
  };
}

export async function getUsageAnalytics(days = 7) {
  const rangeDays = [7, 30, 90].includes(Number(days)) ? Number(days) : 7;
  const today = new Date();
  today.setUTCHours(0, 0, 0, 0);
  const rangeStart = today.getTime() - (rangeDays - 1) * 86400000;
  const dailyChecks = Array.from({ length: rangeDays }, (_, index) => {
    const day = new Date(rangeStart + index * 86400000);
    return { date: day.toISOString().slice(0, 10), checks: 0 };
  });
  const dailyIndex = new Map(dailyChecks.map((item, index) => [item.date, index]));

  // Aggregate in the database instead of returning every retained history row
  // to the endpoint worker. Page grouped dimensions to keep every response small.
  const dailyRows = await db.all(
    "SELECT strftime('%Y-%m-%d', checked_at / 1000, 'unixepoch') AS date, COUNT(*) AS checks FROM check_history WHERE checked_at >= :start GROUP BY date ORDER BY date",
    { ':start': rangeStart },
  );
  for (const row of dailyRows) {
    const index = dailyIndex.get(String(row.date));
    if (index !== undefined) dailyChecks[index].checks = Number(row.checks) || 0;
  }

  const countryCounts = new Map();
  const languageCounts = new Map();
  const supportedLanguages = new Set(LANGUAGES.map(item => item.code));
  const [prefixRows, languageRows] = await Promise.all([
    db.all('SELECT substr(number, 1, 3) AS prefix, COUNT(*) AS checks FROM check_history WHERE checked_at >= :start GROUP BY prefix', { ':start': rangeStart }),
    db.all("SELECT COALESCE(json_extract(u.profile, '$.language'), json_extract(u.profile, '$.detectedLanguage'), 'en') AS lang, COUNT(*) AS checks FROM check_history h LEFT JOIN bot_users u ON u.telegram_id = h.telegram_id WHERE h.checked_at >= :start GROUP BY lang", { ':start': rangeStart }).catch(() => []),
  ]);
  for (const row of prefixRows) {
    const prefix = String(row.prefix);
    const info = COUNTRY_CODES[prefix] || COUNTRY_CODES[prefix.slice(0, 2)] || COUNTRY_CODES[prefix.slice(0, 1)];
    if (info?.iso) countryCounts.set(info.iso, (countryCounts.get(info.iso) || 0) + (Number(row.checks) || 0));
  }
  for (const row of languageRows) {
    const detected = String(row.lang || 'en').split(/[-_]/)[0].toLowerCase();
    const language = supportedLanguages.has(detected) ? detected : 'en';
    languageCounts.set(language, (languageCounts.get(language) || 0) + (Number(row.checks) || 0));
  }

  const topCountries = [...countryCounts.entries()]
    .map(([code, count]) => ({ code, count }))
    .sort((a, b) => b.count - a.count || a.code.localeCompare(b.code))
    .slice(0, 5);
  const topLanguages = [...languageCounts.entries()]
    .map(([code, count]) => ({ code, count }))
    .sort((a, b) => b.count - a.count || a.code.localeCompare(b.code))
    .slice(0, 7);
  const rangeTotal = dailyChecks.reduce((sum, item) => sum + item.checks, 0);
  let topChecker = null;
  try {
    const counts = await readState('search_counts', {});
    const topRows = Object.entries(counts || {}).map(([telegramId, checks]) => ({ telegramId, checks: Number(checks) || 0 })).sort((a, b) => b.checks - a.checks).slice(0, 3);
    topChecker = [];
    for (const row of topRows) {
      const prof = await db.all('SELECT profile FROM bot_users WHERE telegram_id = :id', { ':id': String(row.telegramId) });
      let profile = {};
      try { profile = JSON.parse(prof[0]?.profile || '{}'); } catch {}
      topChecker.push({ name: String(profile.firstName || profile.name || 'User').slice(0, 40), checks: Number(row.checks) || 0 });
    }
  } catch {}
  return {
    rangeDays,
    dailyAverageChecks: Math.round((rangeTotal / rangeDays) * 10) / 10,
    dailyChecks,
    mostCheckedCountry: topCountries[0] || null,
    topCountries,
    topLanguages,
    topChecker,
  };
}

// Per-source check counters (held v5.0): website/app/miniapp/private/
// group/guest/inline/other_bot. Counts start when this deploys; the
// overall total remains the historical search_counts + app checks.
export const CHECK_SOURCES = ['website', 'app', 'miniapp', 'private',
  'group', 'guest', 'inline', 'other_bot'];
export async function recordCheckSource(source) {
  if (!CHECK_SOURCES.includes(source)) return;
  try {
    const stored = await readState('check_source_counts', null);
    const counts = stored && typeof stored === 'object' && stored.counts
      ? stored : { counts: {}, since: now() };
    counts.counts[source] = (Number(counts.counts[source]) || 0) + 1;
    await writeState('check_source_counts', counts);
  } catch {}
}
export async function getCheckSourceCounts() {
  const stored = await readState('check_source_counts', null);
  if (!stored || typeof stored !== 'object' || !stored.counts) {
    return { counts: {}, since: null };
  }
  return { counts: stored.counts, since: stored.since || null };
}

export async function setBan(id, banned, reason = '') {
  const key = String(id);
  const values = await readState('banned_users', []);
  const ids = new Set(values.map(String));
  const storedReasons = await readState('ban_reasons', {});
  const reasons = storedReasons && typeof storedReasons === 'object' && !Array.isArray(storedReasons) ? { ...storedReasons } : {};
  if (banned) {
    ids.add(key);
    const cleanReason = String(reason || '').trim().slice(0, 256);
    if (cleanReason) reasons[key] = cleanReason;
    else delete reasons[key];
  } else {
    ids.delete(key);
    delete reasons[key];
  }
  await writeState(`ban_notice:${key}`, 0);
  await writeState(`ban_group_notice:${key}`, 0);
  await writeState(`ban_dm_attempt:${key}`, 0);
  await writeState('ban_reasons', reasons);
  await writeState('banned_users', [...ids]);
}

export async function getBanReason(id) {
  const reasons = await readState('ban_reasons', {});
  return String(reasons?.[String(id)] || '').slice(0, 256);
}

export async function isBanned(id) {
  return new Set((await readState('banned_users', [])).map(String)).has(String(id));
}
