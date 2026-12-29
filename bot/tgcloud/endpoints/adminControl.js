import { EndpointError, api } from 'sdk';
import { ADMIN_BROADCAST_JOB_KEY, isOwner } from '../lib/admin.js';
import { compareAndSetState, getAdminCounts, getSearchCount, getBanReason, getHistory, getUserRecord, isBanned, readState, searchUserDirectory, setBan, writeState } from '../lib/state.js';
import { LANGUAGES } from '../lib/ui.js';
import { enqueueBroadcast } from '../lib/broadcast.js';
import { APK_RELAY_STATE_KEY, buildOwnerAppStats } from '../lib/apk-relay.js';

const MINI_APP_URL = 'https://app8814155035.tgcloud.ai/?view=admin';
const ACTIVE_STATUSES = new Set(['queued', 'running', 'paused']);
const USER_DIRECTORY_PAGE_SIZE = 25;
const USER_HISTORY_PAGE_SIZE = 25;
function languageInfo(profile = {}) {
  const code = String(profile.language || profile.detectedLanguage || 'en').split(/[-_]/)[0].toLowerCase();
  const language = LANGUAGES.find(item => item.code === code);
  return { code, name: language?.native || code, locale: language?.locale || code };
}

function profileName(profile = {}) {
  return String(profile.name || [profile.first_name, profile.last_name].filter(Boolean).join(' ') || 'Unknown');
}

function validUserId(value) {
  const target = String(value ?? '').trim();
  if (!/^[1-9]\d{4,14}$/.test(target)) {
    throw new EndpointError('Enter a valid Telegram user ID.', { code: 'INVALID_USER_ID' });
  }
  return target;
}

async function readUserDirectory(input = {}) {
  const query = String(input?.query || '').trim().slice(0, 120);
  const offsetValue = Number(input?.offset);
  const offset = Number.isSafeInteger(offsetValue) ? Math.max(0, offsetValue) : 0;
  const [page, bannedUsers] = await Promise.all([
    searchUserDirectory(query, offset, USER_DIRECTORY_PAGE_SIZE),
    readState('banned_users', []),
  ]);
  const counts = Object.fromEntries(await Promise.all(
    page.users.map(async record => [record.id, await getSearchCount(record.id)]),
  ));
  const banned = new Set(Array.isArray(bannedUsers) ? bannedUsers.map(String) : []);
  return {
    users: page.users.map(record => {
      const profile = record.profile || {};
      const language = languageInfo(profile);
      return {
        id: record.id,
        name: profileName(profile),
        username: String(profile.username || ''),
        languageCode: language.code,
        languageName: language.name,
        searchCount: Math.max(0, Number(counts[record.id]) || 0),
        banned: banned.has(record.id),
        createdAt: record.createdAt,
        updatedAt: record.updatedAt,
      };
    }),
    total: page.total,
    offset: page.offset,
    pageSize: page.pageSize,
    hasMore: page.hasMore,
  };
}

async function readUserDetails(input = {}) {
  const userId = validUserId(input?.userId);
  const record = await getUserRecord(userId);
  if (!record) throw new EndpointError('No saved user profile was found for that Telegram ID.', { code: 'USER_NOT_FOUND' });
  const historyOffsetValue = Number(input?.historyOffset);
  const historyOffset = Number.isSafeInteger(historyOffsetValue) ? Math.max(0, historyOffsetValue) : 0;
  const [searchCount, banned, banReason, allHistory] = await Promise.all([
    getSearchCount(userId),
    isBanned(userId),
    getBanReason(userId),
    getHistory(userId, 500),
  ]);
  const language = languageInfo(record.profile);
  const history = allHistory.slice(historyOffset, historyOffset + USER_HISTORY_PAGE_SIZE).map(item => ({
    id: item.id,
    number: item.number,
    status: item.status,
    checkedAt: item.checkedAt,
  }));
  return {
    user: {
      id: record.id,
      profile: record.profile,
      name: profileName(record.profile),
      username: String(record.profile.username || ''),
      language,
      searchCount,
      banned,
      banReason,
      createdAt: record.createdAt,
      updatedAt: record.updatedAt,
    },
    history,
    historyOffset,
    historyTotal: allHistory.length,
    historyHasMore: historyOffset + history.length < allHistory.length,
  };
}

function requireOwner(ctx) {
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open the Mini App from Telegram.', { code: 'TELEGRAM_USER_REQUIRED' });
  if (!isOwner(user.id)) throw new EndpointError('Admin access required.', { code: 'ADMIN_REQUIRED' });
  return user;
}

function broadcastSummary(job) {
  if (!job || typeof job !== 'object') {
    return { id: null, status: 'none', total: 0, processed: 0, sent: 0, failed: 0, updatedAt: null, busy: false };
  }
  return {
    id: String(job.id || ''),
    status: String(job.status || 'unknown'),
    total: Math.max(0, Number(job.total) || 0),
    processed: Math.max(0, Number(job.processed) || 0),
    sent: Math.max(0, Number(job.sent) || 0),
    failed: Math.max(0, Number(job.failed) || 0),
    updatedAt: Number(job.updatedAt) || Number(job.createdAt) || null,
    busy: Number(job.lockUntil) > Date.now(),
  };
}

async function syncProgressMessage(job) {
  if (!job?.progressChatId || !job?.progressMessageId) return;
  const label = {
    queued: 'Queued', running: 'In progress', paused: 'Paused',
    complete: 'Complete', cancelled: 'Cancelled',
  }[job.status] || 'Broadcast';
  const settling = Number(job.lockUntil) > Date.now() && ['paused', 'cancelled'].includes(job.status);
  const suffix = settling ? '\nCurrent in-flight batch (up to 25 users) may still finish.' : '';
  const text = `Broadcast ${label}\nSent: ${Number(job.sent) || 0}\nFailed: ${Number(job.failed) || 0}\nProcessed: ${Number(job.processed) || 0} / ${Number(job.total) || 0}${suffix}`;
  try {
    await api.editMessageText({
      chat_id: job.progressChatId,
      message_id: job.progressMessageId,
      text,
      reply_markup: { inline_keyboard: [[{ text: 'Open broadcast progress', web_app: { url: MINI_APP_URL }, icon_custom_emoji_id: '5212985021870123409' }]] },
    });
  } catch {}
}

async function readAdminSummary() {
  // Instant open: one SQL counts query + the small broadcast job row.
  // No user list and no search_counts blob parse until the paged directory.
  const [counts, job] = await Promise.all([
    getAdminCounts(),
    readState(ADMIN_BROADCAST_JOB_KEY, null),
  ]);
  return {
    userCount: counts.userCount,
    bannedUserCount: counts.bannedCount,
    totalChecks: counts.totalChecks,
    maintenance: counts.maintenance,
    broadcast: broadcastSummary(job),
  };
}

async function updateBroadcast(userId, action, requestedJobId) {
  let job = await readState(ADMIN_BROADCAST_JOB_KEY, null);
  if (!job || job.ownerId !== String(userId) || job.id !== String(requestedJobId || '')) {
    throw new EndpointError('There is no broadcast job to manage.', { code: 'NO_BROADCAST_JOB' });
  }
  const targetJobId = String(job.id);
  for (let attempt = 0; attempt < 5; attempt++) {
    const next = { ...job, updatedAt: Date.now() };
    if (action === 'pauseBroadcast' && ['queued', 'running'].includes(next.status)) next.status = 'paused';
    if (action === 'resumeBroadcast' && ['queued', 'paused', 'running'].includes(next.status) && Number(next.lockUntil) <= Date.now()) next.status = 'running';
    if (action === 'cancelBroadcast' && ACTIVE_STATUSES.has(next.status)) next.status = 'cancelled';
    if (await compareAndSetState(ADMIN_BROADCAST_JOB_KEY, job, next)) {
      await syncProgressMessage(next);
      return readAdminSummary();
    }
    job = await readState(ADMIN_BROADCAST_JOB_KEY, null);
    if (!job || job.ownerId !== String(userId) || job.id !== targetJobId) break;
  }
  throw new EndpointError('Broadcast state changed; refresh and try again.', { code: 'BROADCAST_STATE_CONFLICT' });
}

export default async function (input, ctx) {
  const user = requireOwner(ctx);
  const action = String(input?.action || 'status');

  if (action === 'status') return readAdminSummary();
  // Owner app stats (update adoption), loaded separately
  // so the admin panel still opens instantly on the SQL counts alone.
  if (action === 'appStats') return { appStats: buildOwnerAppStats(await readState(APK_RELAY_STATE_KEY, null)) };
  if (action === 'searchUsers') return readUserDirectory(input);
  if (action === 'userDetails') return readUserDetails(input);

  if (action === 'toggleMaintenance') {
    const settings = await readState('admin_state', { maintenance: false });
    const maintenance = !Boolean(settings?.maintenance);
    await writeState('admin_state', { ...(settings || {}), maintenance });
    return { ...(await readAdminSummary()), maintenance };
  }

  if (action === 'ban' || action === 'unban') {
    const target = validUserId(input?.userId);
    if (isOwner(target)) {
      throw new EndpointError('The bot owner cannot be banned.', { code: 'OWNER_PROTECTED' });
    }
    const reason = action === 'ban' ? String(input?.reason || '').trim().slice(0, 256) : '';
    await setBan(target, action === 'ban', reason);
    return { ...(await readAdminSummary()), userId: target, banned: action === 'ban', banReason: reason };
  }

  if (['pauseBroadcast', 'resumeBroadcast', 'cancelBroadcast'].includes(action)) {
    const summary = await updateBroadcast(user.id, action, input?.jobId);
    if (action === 'resumeBroadcast') await enqueueBroadcast();
    return summary;
  }
  if (action === 'processBroadcastBatch') { await enqueueBroadcast(); return readAdminSummary(); }

  throw new EndpointError('Unknown admin action.', { code: 'UNKNOWN_ADMIN_ACTION' });
}
