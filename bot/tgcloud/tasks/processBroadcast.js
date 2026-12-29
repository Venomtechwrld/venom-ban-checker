import { processBroadcastJob } from '../lib/broadcast.js';

export default async function () {
  const job = await processBroadcastJob();
  return { status: job?.status || 'none', processed: Number(job?.processed) || 0, total: Number(job?.total) || 0 };
}
