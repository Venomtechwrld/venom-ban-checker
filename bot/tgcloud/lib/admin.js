export const OWNER_ID = 123456789;

export const isOwner = id => Number(id) === OWNER_ID;
export const ADMIN_BROADCAST_JOB_KEY = 'admin_broadcast_job';
export const adminBroadcastDraftKey = id => `admin_broadcast_draft:${String(id)}`;
export const adminBroadcastRecipientsKey = id => `admin_broadcast_recipients:${String(id)}`;
export const ADMIN_BROADCAST_BATCH_SIZE = 25;
// Short lock: a task that dies mid-chunk must not stall the broadcast for
// minutes. The processor refreshes it after every chunk it saves.
export const ADMIN_BROADCAST_LOCK_MS = 15 * 1000;
export const ADMIN_BROADCAST_DRAFT_TTL = 15 * 60 * 1000;
