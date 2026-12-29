import { api, cache } from 'sdk';
import { checkWhatsAppStatus } from '../lib/wa-checker.js';
import { appendHistory } from '../lib/state.js';
import {
  listAllWatches, saveAllWatches, getNotifyUnban, banMetaFromResult, applyBanMeta,
} from '../lib/watches.js';
import { E, escapeHTML, getCountryInfo, rtlRich } from '../lib/ui.js';

const BATCH = 25;
const HOUR = 60 * 60 * 1000;

async function notify(userId, html) {
  try {
    await api.sendRichMessage({
      chat_id: Number(userId),
      rich_message: rtlRich('en', html),
      reply_markup: {
        inline_keyboard: [[
          { text: 'Open Mini App', web_app: { url: 'https://app8814155035.tgcloud.ai/' }, icon_custom_emoji_id: '5967591100532134862' },
        ]],
      },
    });
  } catch {}
}

export default async function () {
  // Dispatcher: the schedule fires every 30 minutes, but each watch is only
  // rechecked when its own time is due (review created + 6 hours, permanent
  // ban + 60 days, or a quiet daily check while no review has been requested).
  const claimed = await cache.add('recheck-watches-lock', Date.now(), { ttl: 25 * 60 }).catch(() => true);
  if (!claimed) return;

  const startedAt = Date.now();
  const all = await listAllWatches();
  if (!all.length) return;

  const due = all
    .filter(w => !w.nextCheckAt || Number(w.nextCheckAt) <= startedAt)
    .sort((a, b) => (Number(a.nextCheckAt) || 0) - (Number(b.nextCheckAt) || 0))
    .slice(0, BATCH);
  if (!due.length) return;
  const dueKeys = new Set(due.map(w => `${w.userId}:${w.number}`));
  const kept = all.filter(w => !dueKeys.has(`${w.userId}:${w.number}`));

  for (const watch of due) {
    const userId = String(watch.userId);
    const digits = String(watch.number);
    if (!(await getNotifyUnban(userId))) continue;

    let result = null;
    try {
      result = await checkWhatsAppStatus(digits);
    } catch {
      kept.push({ ...watch, lastCheckedAt: Date.now(), nextCheckAt: Date.now() + HOUR, failures: (Number(watch.failures) || 0) + 1 });
      continue;
    }
    const status = String(result?.status || '').toLowerCase();
    const consistent = ['active', 'banned', 'blocked'].includes(status)
      && typeof result?.isBanned === 'boolean'
      && result.isBanned === (status === 'banned')
      && typeof result?.isNeedOfficialWa === 'boolean'
      && result.isNeedOfficialWa === (status === 'blocked');
    if (!consistent) {
      kept.push({ ...watch, lastCheckedAt: Date.now(), nextCheckAt: Date.now() + HOUR, failures: (Number(watch.failures) || 0) + 1 });
      continue;
    }

    const country = getCountryInfo(digits);
    const countryLine = country ? `${country.flag} ${escapeHTML(country.name)}` : '—';

    if (status === 'active') {
      try { await appendHistory(userId, digits, 'not_banned'); } catch {}
      await notify(userId, `<blockquote><h2>${E.party} <b>Good news — unbanned!</b></h2>`
        + `<p>The WhatsApp number <code>+${escapeHTML(digits)}</code> is no longer banned.</p>`
        + `<table bordered striped compact><tr><th>Field</th><th>Value</th></tr>`
        + `<tr><td>${E.phone} Number</td><td>+${escapeHTML(digits)}</td></tr>`
        + `<tr><td>${E.pin} Country</td><td>${countryLine}</td></tr>`
        + `<tr><td>${E.green} Status</td><td>Not banned · Active</td></tr></table>`
        + `<p>${E.diamond} 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 watched this number for you and will stop watching it now.</p></blockquote>`);
      continue;
    }

    const meta = banMetaFromResult(result);
    const updated = {
      ...applyBanMeta(watch, meta),
      lastCheckedAt: Date.now(),
      lastStatus: status,
      failures: 0,
    };
    const appealStatus = String(meta.appealStatus || '').toLowerCase();
    const stillInReview = /review|pending|progress/.test(appealStatus);

    if (watch.watchReason === 'review' && status === 'banned' && !stillInReview
      && updated.watchReason !== 'permanent') {
      // The 6-hour review window finished and the number is still banned:
      // tell the user the outcome, then keep watching quietly in case a
      // new review is requested.
      await notify(userId, `<blockquote><h2>${E.clock} <b>Review completed — still banned</b></h2>`
        + `<p>The review for <code>+${escapeHTML(digits)}</code> has finished, but the number is still banned.</p>`
        + `<table bordered striped compact><tr><th>Field</th><th>Value</th></tr>`
        + `<tr><td>${E.phone} Number</td><td>+${escapeHTML(digits)}</td></tr>`
        + `<tr><td>${E.pin} Country</td><td>${countryLine}</td></tr>`
        + `<tr><td>${E.banned} Status</td><td>Still banned</td></tr></table>`
        + `<p>${E.diamond} If a new review is requested, 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 will recheck 6 hours after it is created and message you again. You can stop watching anytime in Settings.</p></blockquote>`);
    }
    if (watch.watchReason === 'permanent' && status === 'banned' && updated.watchReason === 'permanent'
      && Number(watch.nextCheckAt) <= Date.now() && updated.nextCheckAt <= Date.now() + 60 * 1000) {
      await notify(userId, `<blockquote><h2>${E.clock} <b>60 days completed — still banned</b></h2>`
        + `<p>The permanent-ban wait for <code>+${escapeHTML(digits)}</code> has completed, but the number is still banned.</p>`
        + `<p>${E.diamond} If a review is now requested in WhatsApp, check the number again in 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 and tap Notify when unbanned; we will recheck 6 hours after the appeal was created.</p></blockquote>`);
      updated.nextCheckAt = Date.now() + 365 * 24 * HOUR;
      updated.watchReason = 'awaiting_review';
    }
    if (watch.watchReason === 'review' && stillInReview && updated.nextCheckAt <= Date.now()) {
      // Review is taking longer than 6 hours; check again in an hour.
      updated.nextCheckAt = Date.now() + HOUR;
    }
    kept.push(updated);
  }

  const latest = await listAllWatches();
  const keptKeys = new Set(kept.map(w => `${w.userId}:${w.number}`));
  for (const watch of latest) {
    const key = `${watch.userId}:${watch.number}`;
    if (!keptKeys.has(key) && Number(watch.createdAt) > startedAt) kept.push(watch);
  }
  await saveAllWatches(kept);
}
