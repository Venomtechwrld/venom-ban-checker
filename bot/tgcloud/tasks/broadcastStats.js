import { ADMIN_BROADCAST_JOB_KEY } from '../lib/admin.js';
import { readState } from '../lib/state.js';
export default async function () {
  const job = await readState(ADMIN_BROADCAST_JOB_KEY, null);
  if (!job) return { status: 'none' };
  const total = Number(job.total) || 0;
  const processed = Number(job.processed) || 0;
  return { status: job.status, sourceMessageId: job.sourceMessageId, total, processed, sent: Number(job.sent)||0, failed: Number(job.failed)||0, remaining: Math.max(0,total-processed), progressMessageId: job.progressMessageId||null, createdAt: job.createdAt||null, updatedAt: job.updatedAt||null };
}
