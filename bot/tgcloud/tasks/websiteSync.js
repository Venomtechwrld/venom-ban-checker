// Scheduled every 15 minutes (tgcloud.jsonc: "website-sync") to keep KV
// reads low. One combined pull returns sync requests + owner
// notifications; one combined ack clears both.
//
// Website login cannot call TGCloud endpoints (initData required), so the
// check Worker queues a sync request for that Telegram ID and this task
// pulls the queue, pushes each user's bot/Mini App snapshot to the Worker,
// and acks. Website login therefore syncs within ~15 minutes without the
// user opening the Mini App (instantly if they do). Owner website-check
// notifications likewise arrive within ~15 minutes.
import { api, fetch } from 'sdk';
import { OWNER_ID } from '../lib/admin.js';
import { E, escapeHTML, rtlRich } from '../lib/ui.js';
import { syncWebsiteAccount, WEBSITE_SYNC_SECRET } from '../lib/website-sync.js';

const PULL_URL = 'https://check.venomtechwrld.name.ng/api/internal/pull';

const yesNo = value => value === true ? 'Yes' : value === false ? 'No' : '—';
function ownerNotificationHtml(item) {
  const user = item?.user;
  const browser = item?.browser || {};
  const when = new Date(Number(item?.checkedAt) || Date.now()).toLocaleString('en-GB', { timeZone: 'Africa/Lagos', dateStyle: 'medium', timeStyle: 'short' }) + ' WAT';
  const rows = [
    ['Number', item?.number], ['Country', item?.country], ['Status', item?.status],
    ['Ban Type', item?.banType], ['Official WhatsApp Needed', yesNo(item?.officialWhatsApp)],
    ['Can Appeal', yesNo(item?.canAppeal)], ['Appeal Status', item?.appealStatus],
    ['Checked via', 'Website'], ['Time', when],
    ['Telegram Name', user?.name || 'Guest'], ['Username', user?.username ? '@' + user.username : '—'],
    ['Telegram ID', user?.id || '—'],
    ['Device', [browser.device, browser.os, browser.browser].filter(Boolean).join(' · ')],
    ['Language', browser.language], ['Referrer', browser.referrer],
  ].filter(([, value]) => value !== undefined && value !== null && String(value).trim() !== '' && String(value) !== '—' || ['Username','Telegram ID'].includes(value));
  const body = rows.map(([label, value]) => `<tr><td>${escapeHTML(label)}</td><td>${escapeHTML(value || '—')}</td></tr>`).join('');
  return `<blockquote><h2>${E.search} <b>New Website Search</b></h2><table bordered striped compact><tr><th>Field</th><th>Value</th></tr>${body}</table></blockquote>`;
}

async function sendOwnerNotifications(notifications) {
  const ackIds = [];
  for (const item of notifications.slice(0, 20)) {
    if (!item?.id) continue;
    try {
      await api.sendRichMessage({ chat_id: OWNER_ID, rich_message: rtlRich('en', ownerNotificationHtml(item)) });
      ackIds.push(String(item.id));
    } catch { /* leave queued for next run */ }
  }
  return ackIds;
}

export default async function () {
  const headers = { authorization: `Bearer ${WEBSITE_SYNC_SECRET}` };
  let requests = [];
  let notifications = [];
  try {
    const response = await fetch(PULL_URL, { headers });
    if (!response.ok) return { status: 'pull_failed', http: response.status, ownerNotified: 0 };
    const data = await response.json();
    requests = Array.isArray(data?.requests) ? data.requests : [];
    notifications = Array.isArray(data?.notifications) ? data.notifications : [];
  } catch {
    return { status: 'pull_error', ownerNotified: 0 };
  }
  const ackNotificationIds = await sendOwnerNotifications(notifications);
  const ackRequestIds = [];
  for (const request of requests.slice(0, 20)) {
    const id = String(request?.telegramId || '');
    if (!/^\d{1,16}$/.test(id)) continue;
    const result = await syncWebsiteAccount(id);
    if (result) ackRequestIds.push(id);
  }
  if (ackRequestIds.length || ackNotificationIds.length) {
    try {
      await fetch(PULL_URL, {
        method: 'POST',
        headers: { ...headers, 'content-type': 'application/json' },
        body: JSON.stringify({ ackRequestIds, ackNotificationIds }),
      });
    } catch {}
  }
  return { status: 'ok', requested: requests.length, synced: ackRequestIds.length, ownerNotified: ackNotificationIds.length };
}
