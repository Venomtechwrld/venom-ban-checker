// Pure relay-batch reliability decisions for tasks/apkReports.js.
//
// The reports topic is polled every minute with a persisted ntfy
// cursor (lastNtfyId) plus a seen-set for dedupe. The rules here
// keep a failed install/check event from being cursor-skipped
// permanently: seen/cursor only advance past handled events; a
// handler failure leaves the event unseen and stops the cursor
// before it, so the next minute retries it; after
// MAX_RELAY_ATTEMPTS failures it is dead-lettered (marked seen,
// cursor moves on). Duplicate install/check reports are skipped
// because the first handling is the one that counted.
export const MAX_RELAY_ATTEMPTS = 5;
export const RELAY_RETRY_TTL_MS = 7 * 24 * 60 * 60 * 1000;
export const MAX_RELAY_RETRIES_STORED = 500;

export function duplicateAction(rawType, isDuplicate) {
  return isDuplicate ? 'skip' : 'process';
}

// Record one failure for a message id. Returns the attempt count and
// whether the retry budget is exhausted (dead-letter).
export function recordRelayFailure(retryState, messageId, now = Date.now()) {
  const retries = retryState && typeof retryState === 'object' && !Array.isArray(retryState)
    ? retryState : {};
  const id = String(messageId || '');
  if (!id) return { retries, attempts: MAX_RELAY_ATTEMPTS, deadLetter: true };
  const prior = retries[id] && typeof retries[id] === 'object' ? retries[id] : {};
  const attempts = (Number(prior.count) || 0) + 1;
  retries[id] = {
    count: attempts,
    firstAt: Number(prior.firstAt) || now,
    lastAt: now,
  };
  return { retries, attempts, deadLetter: attempts >= MAX_RELAY_ATTEMPTS };
}

export function clearRelayFailure(retryState, messageId) {
  if (retryState && typeof retryState === 'object') {
    delete retryState[String(messageId || '')];
  }
  return retryState;
}

export function pruneRelayRetries(retryState, now = Date.now()) {
  const entries = Object.entries(
    retryState && typeof retryState === 'object' && !Array.isArray(retryState)
      ? retryState : {})
    .filter(([, record]) => record && Number(record.lastAt) > now - RELAY_RETRY_TTL_MS)
    .sort((a, b) => Number(b[1].lastAt) - Number(a[1].lastAt))
    .slice(0, MAX_RELAY_RETRIES_STORED);
  return Object.fromEntries(entries);
}

// Decide the persisted cursor after a batch. `messages` is the batch
// in original poll order; `failedIds` are ids that failed and still
// have retry budget. The cursor advances to the last message before
// the first still-failed one (later handled messages are deduped by
// the seen-set when re-polled); with no failures it advances to the
// batch end. Returns null when the cursor must not move (first
// message failed, or empty batch).
export function planRelayCursor(messages, failedIds) {
  const list = Array.isArray(messages) ? messages : [];
  const failed = failedIds instanceof Set ? failedIds : new Set(failedIds || []);
  let cursor = null;
  for (const message of list) {
    const id = String(message?.id || '');
    if (id && failed.has(id)) break;
    if (id) cursor = id;
  }
  return cursor;
}
