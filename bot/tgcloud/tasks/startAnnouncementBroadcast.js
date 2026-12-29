import { api } from 'sdk';
import { OWNER_ID, ADMIN_BROADCAST_JOB_KEY } from '../lib/admin.js';
import { enqueueBroadcast, processBroadcastJob } from '../lib/broadcast.js';
import { listUsers, readState, writeState } from '../lib/state.js';

// One-off: broadcast announcement message 242107 (sent to owner) to ALL saved
// users. No pre-filtering: previously unreachable users are included too;
// failures during delivery are marked unreachable by processBroadcastJob.
export default async function () {
  const existing = await readState(ADMIN_BROADCAST_JOB_KEY, null);
  if (existing && Number(existing.sourceMessageId) === 242107 &&
      ['queued', 'running', 'paused'].includes(existing.status)) {
    return { status: existing.status, total: Number(existing.total) || 0,
      processed: Number(existing.processed) || 0, sent: Number(existing.sent) || 0,
      failed: Number(existing.failed) || 0, alreadyStarted: true };
  }
  if (existing && ['queued', 'running', 'paused'].includes(existing.status)) {
    return { status: 'blocked-active-job', total: Number(existing.total) || 0,
      processed: Number(existing.processed) || 0 };
  }
  const recipients = [...new Set((await listUsers())
    .map(user => String(user.id))
    .filter(value => /^\d{1,16}$/.test(value)))];
  const replyMarkup = { inline_keyboard: [
    [
      { text: 'Download Android App', url: 'https://app8814155035.tgcloud.ai/download', style: 'success', icon_custom_emoji_id: '5884448719889240368' },
      { text: 'Open Website', url: 'https://app8814155035.tgcloud.ai/', style: 'primary', icon_custom_emoji_id: '5776233299424843260' },
    ],
    [
      { text: 'Open Mini App', url: 'https://t.me/venom_mod_bot/check', style: 'primary', icon_custom_emoji_id: '5409218053240008318' },
      { text: 'Open Bot', url: 'https://t.me/venom_mod_bot', icon_custom_emoji_id: '5408972372520743709' },
    ],
  ] };
  const stamp = Date.now();
  let progressMessageId = null;
  try {
    const progress = await api.sendMessage({
      chat_id: OWNER_ID,
      text: `Broadcast In progress\nSent: 0\nFailed: 0\nProcessed: 0 / ${recipients.length}`,
    });
    progressMessageId = Number(progress?.message_id) || null;
  } catch {}
  await writeState(ADMIN_BROADCAST_JOB_KEY, {
    id: `${stamp}-${OWNER_ID}`, ownerId: String(OWNER_ID), status: 'queued',
    sourceChatId: String(OWNER_ID), sourceMessageId: 242107, replyMarkup, recipients,
    total: recipients.length, processed: 0, sent: 0, failed: 0,
    progressChatId: String(OWNER_ID), progressMessageId, createdAt: stamp, updatedAt: stamp,
  });
  await enqueueBroadcast();
  const job = await processBroadcastJob();
  return { status: job?.status || 'queued', total: recipients.length,
    processed: Number(job?.processed) || 0, sent: Number(job?.sent) || 0,
    failed: Number(job?.failed) || 0 };
}
