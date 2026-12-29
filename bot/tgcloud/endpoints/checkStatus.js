import { api, cache, EndpointError } from 'sdk';
import { checkWhatsAppStatus } from '../lib/wa-checker.js';
import { parsePhoneNumberFromString, validatePhoneNumberLength } from '../lib/phone.js';
import { appendHistory, readState, readUser, saveUser, writeState, recordCheckSource } from '../lib/state.js';
import { E, escapeHTML, getCountryInfo, rtlRich } from '../lib/ui.js';
import { addWatch, banMetaFromResult, getNotifyUnban, isWatching } from '../lib/watches.js';
import { syncWebsiteAccount } from '../lib/website-sync.js';

const OWNER_ID = 123456789;
const SEARCH_COUNTS = 'search_counts';
const KNOWN_STATUSES = new Set(['active', 'banned', 'blocked']);

function normalizeNumber(input) {
  if (typeof input !== 'string') return { reason: 'INVALID_FORMAT' };
  const raw = '+' + input.replace(/\D/g, '');
  const lengthReason = validatePhoneNumberLength(raw);
  if (lengthReason) return { reason: lengthReason };
  const parsed = parsePhoneNumberFromString(raw);
  if (!parsed) return { reason: 'INVALID_COUNTRY' };
  if (!parsed.isValid()) return { reason: 'INVALID_FORMAT' };
  return { e164: parsed.number, digits: parsed.number.replace(/\D/g, '') };
}

async function recordAttempt(user, digits, status, source = 'miniapp') {
  await appendHistory(user.id, digits, status);
  await recordCheckSource(source);
  const counts = await readState(SEARCH_COUNTS, {});
  const key = String(user.id);
  const total = (Number(counts[key]) || 0) + 1;
  await writeState(SEARCH_COUNTS, { ...counts, [key]: total });
  return total;
}

async function saveMiniAppUser(user) {
  const prior = await readUser(user.id);
  const name = [user.first_name, user.last_name].filter(Boolean).join(' ') || prior?.name || 'Unknown';
  await saveUser(user.id, {
    ...(prior || {}),
    id: user.id,
    name,
    username: user.username ?? prior?.username ?? null,
    detectedLanguage: user.language_code?.split(/[-_]/)[0]?.toLowerCase() ?? prior?.detectedLanguage ?? null,
    source: prior?.source || 'miniapp',
    lastSource: 'miniapp',
    canReceiveBroadcast: true,
    unreachable: false,
  });
}

async function notifyOwner(user, e164, country, total, source = 'Mini App') {
  if (Number(user.id) === OWNER_ID) return;
  const name = [user.first_name, user.last_name].filter(Boolean).join(' ') || 'Unknown';
  const username = user.username ? `@${escapeHTML(user.username)}` : '—';
  const countryName = country ? `${country.flag} ${country.name}` : '—';
  const html = `<blockquote><h2>${E.search} <b>New Search</b></h2><table bordered striped compact><tr><th>Field</th><th>Value</th></tr><tr><td>${E.user} Name</td><td>${escapeHTML(name)}</td></tr><tr><td>${E.link} Username</td><td>${username}</td></tr><tr><td>${E.robot} User ID</td><td>${user.id}</td></tr><tr><td>${E.phone} Number</td><td>${escapeHTML(e164)}</td></tr><tr><td>${E.magnify} Country</td><td>${escapeHTML(countryName)}</td></tr><tr><td>${E.megaphone} Checked via</td><td>${escapeHTML(source)}</td></tr><tr><td>${E.pin} Total Searches</td><td>${total}</td></tr></table></blockquote>`;
  try { await api.sendRichMessage({ chat_id: OWNER_ID, rich_message: rtlRich('en', html) }); } catch {}
}

export default async function (input, ctx) {
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open this Mini App from Telegram to check a number.', { code: 'TELEGRAM_USER_REQUIRED' });

  const phone = normalizeNumber(input?.number);
  if (!phone.e164) {
    throw new EndpointError('The number format is not correct for its country. Check the country code and digits.', { code: 'INVALID_NUMBER', reason: phone.reason });
  }

  // Anti-abuse rate limits (fail open if the cache is unavailable):
  // 30 checks/minute per Telegram user, 20/minute for the same number overall.
  try {
    const [perUser, perNumber] = await Promise.all([
      cache.incr(`check-rl:user:${user.id}`, 1, { ttl: 60 }),
      cache.incr(`check-rl:number:${phone.digits}`, 1, { ttl: 60 }),
    ]);
    if (Number(perUser) > 30 || Number(perNumber) > 20) {
      throw new EndpointError('Too many checks in a short time. Please wait a little and try again.', { code: 'RATE_LIMITED' });
    }
  } catch (error) {
    if (error instanceof EndpointError) throw error;
  }

  await saveMiniAppUser(user);
  const country = getCountryInfo(phone.digits);
  let result;
  try {
    result = await checkWhatsAppStatus(phone.digits);
    const status = String(result?.status || '').toLowerCase();
    const expectedBanned = status === 'banned';
    const expectedOfficial = status === 'blocked';
    if (!KNOWN_STATUSES.has(status)
      || typeof result?.isBanned !== 'boolean'
      || result.isBanned !== expectedBanned
      || typeof result?.isNeedOfficialWa !== 'boolean'
      || result.isNeedOfficialWa !== expectedOfficial) {
      throw new Error('INCONSISTENT_CHECKER_RESULT');
    }
    result = { ...result, status };
  } catch {
    const total = await recordAttempt(user, phone.digits, 'failed', input?.source === 'other_bot' ? 'other_bot' : 'miniapp');
    await notifyOwner(user, phone.e164, country, total, input?.source === 'other_bot' ? 'Other bot (Mini App)' : 'Mini App');
    throw new EndpointError('The status could not be verified right now. No result was returned; please try again later.', { code: 'CHECK_FAILED' });
  }

  const historyStatus = result.status === 'blocked' ? 'blocked' : result.isBanned ? 'banned' : 'not_banned';
  const total = await recordAttempt(user, phone.digits, historyStatus, input?.source === 'other_bot' ? 'other_bot' : 'miniapp');
  const notifyUnban = await getNotifyUnban(user.id);
  let watching = await isWatching(user.id, phone.digits);
  const banMeta = banMetaFromResult(result);
  if (result.isBanned && notifyUnban && banMeta.appealCreatedAt) {
    const added = await addWatch(user.id, phone.digits, banMeta);
    watching = added.ok === true;
  }
  await notifyOwner(user, phone.e164, country, total, input?.source === 'other_bot' ? 'Other bot (Mini App)' : 'Mini App');
  await syncWebsiteAccount(user.id);
  return {
    phone: phone.e164,
    country: country ? { name: country.name, flag: country.flag, iso: country.iso } : null,
    watch: { notifyUnban, watching },
    result: {
      status: result.status,
      isBanned: result.isBanned,
      isNeedOfficialWa: result.isNeedOfficialWa,
      banInfo: result.banInfo ?? null,
    },
  };
}
