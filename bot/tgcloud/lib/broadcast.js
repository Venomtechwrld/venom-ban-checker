import { api, tasks } from 'sdk';
import { ADMIN_BROADCAST_JOB_KEY, ADMIN_BROADCAST_LOCK_MS, adminBroadcastRecipientsKey } from './admin.js';
import { compareAndSetState, markUsersUnreachable, readState, writeState } from './state.js';

const MINI_APP_URL = 'https://app8814155035.tgcloud.ai/?view=admin';
// Send in parallel chunks, but save progress after every chunk so a task
// timeout never loses more than one chunk. The job row itself stays small:
// the (8k+) recipient list lives under its own state key, so the per-chunk
// progress save is not a huge JSON rewrite + compare.
// Small chunks: 35 parallel copyMessage calls could outlive the ~3s task
// wall timer (and trip Telegram flood limits), so the task died before
// saving progress and the same chunk retried forever — broadcast "stopped".
// 10 at a time always finishes and saves; speed comes from chaining tasks
// back-to-back with no delay, not from bigger bursts.
const CHUNK_SIZE = 10;
// TG Cloud kills a task at a ~3s wall timer, so hand over to a fresh task
// well before that; the chain of tasks is what keeps the broadcast moving.
const RUN_BUDGET_MS = 2100;

export async function syncBroadcastProgress(job) {
  if (!job?.progressChatId || !job?.progressMessageId) return;
  const label = {
    queued: 'Queued', running: 'In progress', paused: 'Paused',
    complete: 'Complete', cancelled: 'Cancelled',
  }[job.status] || 'Broadcast';
  const text = `Broadcast ${label}\nSent: ${Number(job.sent) || 0}\nFailed: ${Number(job.failed) || 0}\nProcessed: ${Number(job.processed) || 0} / ${Number(job.total) || 0}`;
  try {
    await api.editMessageText({
      chat_id: job.progressChatId,
      message_id: job.progressMessageId,
      text,
      reply_markup: { inline_keyboard: [[{ text: 'Open broadcast progress', web_app: { url: MINI_APP_URL }, style: 'primary', icon_custom_emoji_id: '5212985021870123409' }]] },
    });
  } catch {}
}

export async function enqueueBroadcast(delaySeconds = 0) {
  try {
    await tasks.enqueue('processBroadcast', {}, delaySeconds > 0 ? { delay: delaySeconds } : undefined);
  } catch {}
}

async function loadRecipients(job) {
  if (Array.isArray(job.recipients) && job.recipients.length) {
    // Migrate legacy jobs that embedded the recipient list in the job row.
    const recipients = job.recipients.map(String);
    await writeState(adminBroadcastRecipientsKey(job.id), recipients);
    const { recipients: _dropped, ...small } = job;
    await writeState(ADMIN_BROADCAST_JOB_KEY, small);
    return { job: small, recipients };
  }
  const stored = await readState(adminBroadcastRecipientsKey(job.id), []);
  return { job, recipients: Array.isArray(stored) ? stored.map(String) : [] };
}

// Processes chunks server-side until the job completes, pauses, is cancelled,
// or the run budget is used up — then it enqueues itself to continue at once.
// The 1-minute schedule is only a backup. Mini App never needs to be open.
export async function processBroadcastJob() {
  const startedAt = Date.now();
  let job = await readState(ADMIN_BROADCAST_JOB_KEY, null);
  if (!job || !['queued', 'running'].includes(job.status)) return job;
  // Watchdog heartbeat: keep one delayed self-check alive while the job is
  // active. If a task hangs on a Telegram call, the schedule tick is skipped
  // ("still running") and the chain dies — this independent retry revives it
  // once the lock goes stale. Marker prevents watchdog multiplication.
  try {
    const marker = Number(await readState('admin_broadcast_watchdog', 0)) || 0;
    if (Date.now() - marker > 25 * 1000) {
      await writeState('admin_broadcast_watchdog', Date.now());
      await enqueueBroadcast(30);
    }
  } catch {}
  // A lock with no progress saved for 20s belongs to a dead task; reclaim it
  // instead of stalling until the lock expires.
  const staleMs = Date.now() - (Number(job.updatedAt) || 0);
  const lockHeld = Number(job.lockUntil) > Date.now() && staleMs < 20 * 1000;
  if (lockHeld) {
    // Watchdog: if the lock holder has saved no progress for 8s it may be
    // dead. Queue a delayed retry so the chain revives itself instead of
    // waiting for the 1-minute schedule (which can also land on the lock).
    if (staleMs > 8 * 1000) await enqueueBroadcast(13);
    return job;
  }
  const loaded = await loadRecipients(job);
  job = loaded.job;
  const recipients = loaded.recipients;
  if (!recipients.length) {
    const completed = { ...job, status: 'complete', processed: 0, total: 0, updatedAt: Date.now(), lockUntil: 0 };
    await writeState(ADMIN_BROADCAST_JOB_KEY, completed);
    await syncBroadcastProgress(completed);
    return completed;
  }
  const claimed = { ...job, status: 'running', total: recipients.length, lockUntil: Date.now() + ADMIN_BROADCAST_LOCK_MS };
  if (!await compareAndSetState(ADMIN_BROADCAST_JOB_KEY, job, claimed)) {
    // Another task claimed it. Queue a watchdog retry: if that task dies,
    // this revives the broadcast; if it lives, the retry sees a fresh lock
    // and does nothing.
    await enqueueBroadcast(21);
    return readState(ADMIN_BROADCAST_JOB_KEY, null);
  }
  job = claimed;
  let chunksSinceSync = 0;
  while (job.status === 'running') {
    const cursor = Math.min(Math.max(0, Number(job.processed) || 0), recipients.length);
    const batch = recipients.slice(cursor, cursor + CHUNK_SIZE);
    if (!batch.length) {
      job = { ...job, status: 'complete', processed: recipients.length, updatedAt: Date.now(), lockUntil: 0 };
      await writeState(ADMIN_BROADCAST_JOB_KEY, job);
      await syncBroadcastProgress(job);
      return job;
    }
    const outcomes = await Promise.all(batch.map(async chatId => {
      try {
        await api.copyMessage({
          chat_id: chatId,
          from_chat_id: job.sourceChatId,
          message_id: Number(job.sourceMessageId),
          ...(job.replyMarkup ? { reply_markup: job.replyMarkup } : {}),
        });
        return null;
      } catch (error) {
        // Flood limits are not unreachable users; count as failed for this
        // pass but do not mark the profile unreachable.
        return { chatId, flood: Number(error?.code) === 429 };
      }
    }));
    const failedIds = outcomes.filter(Boolean);
    const unreachableIds = failedIds.filter(item => !item.flood).map(item => item.chatId);
    if (unreachableIds.length) {
      try { await markUsersUnreachable(unreachableIds); } catch {}
    }
    // Respect a pause/cancel that landed while this chunk was sending.
    const latest = await readState(ADMIN_BROADCAST_JOB_KEY, null);
    if (!latest || latest.id !== job.id) return latest;
    const processed = cursor + batch.length;
    job = {
      ...latest,
      processed,
      sent: (Number(job.sent) || 0) + (batch.length - failedIds.length),
      failed: (Number(job.failed) || 0) + failedIds.length,
      total: recipients.length,
      updatedAt: Date.now(),
      lockUntil: Date.now() + ADMIN_BROADCAST_LOCK_MS,
      status: latest.status === 'cancelled' ? 'cancelled'
        : latest.status === 'paused' ? 'paused'
          : processed >= recipients.length ? 'complete' : 'running',
    };
    if (job.status !== 'running') job.lockUntil = 0;
    await writeState(ADMIN_BROADCAST_JOB_KEY, job);
    chunksSinceSync += 1;
    if (job.status !== 'running' || (job.processed % 200) < CHUNK_SIZE) {
      await syncBroadcastProgress(job);
      chunksSinceSync = 0;
    }
    if (job.status === 'running' && Date.now() - startedAt > RUN_BUDGET_MS) {
      // Hand over to a fresh task immediately instead of relying on the
      // next schedule tick (which is skipped while a task is running).
      job = { ...job, lockUntil: 0, updatedAt: Date.now() };
      await writeState(ADMIN_BROADCAST_JOB_KEY, job);
      await enqueueBroadcast(0);
      return job;
    }
  }
  return job;
}
