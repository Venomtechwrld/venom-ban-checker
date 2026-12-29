import { EndpointError } from 'sdk';
import { getHistory, readState, readUser, saveUser } from '../lib/state.js';
import { LANGUAGES, LOCALE_MAP } from '../lib/ui.js';
import { MINI_APP_TRANSLATIONS } from '../lib/miniapp-i18n.js';
import { isOwner } from '../lib/admin.js';
import { listWatches } from '../lib/watches.js';
import { syncWebsiteAccount } from '../lib/website-sync.js';

const RTL = new Set(['ar', 'fa', 'ur']);
const SEARCH_COUNTS = 'search_counts';

export default async function (input, ctx) {
  // TGCloud verifies initData before invoking this endpoint; never accept identity from input.
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open this Mini App from Telegram.', { code: 'TELEGRAM_USER_REQUIRED' });

  const priorValue = await readUser(user.id);
  const prior = priorValue && typeof priorValue === 'object' && !Array.isArray(priorValue) ? priorValue : {};
  const detected = String(user.language_code || prior.detectedLanguage || 'en').split(/[-_]/)[0].toLowerCase();
  const name = [user.first_name, user.last_name].filter(Boolean).join(' ').trim() || String(prior.name || '').trim() || 'Unknown';
  const profile = {
    ...prior,
    id: user.id,
    name,
    first_name: user.first_name ?? prior.first_name ?? null,
    last_name: user.last_name ?? prior.last_name ?? null,
    username: user.username ?? prior.username ?? null,
    language: prior.language ?? null,
    detectedLanguage: user.language_code?.split(/[-_]/)[0]?.toLowerCase() ?? prior.detectedLanguage ?? null,
    source: prior.source || 'miniapp',
    lastSource: 'miniapp',
    canReceiveBroadcast: true,
    unreachable: false,
  };
  await saveUser(user.id, profile);
  // Import queued website checks/settings and push the bot snapshot to the
  // check website. Fail-open: Mini App open must never break on sync.
  await syncWebsiteAccount(user.id);
  const syncedProfile = await readUser(user.id);
  if (syncedProfile && typeof syncedProfile === 'object') {
    profile.language = syncedProfile.language ?? profile.language;
    profile.notifyUnban = syncedProfile.notifyUnban === true;
  }

  const language = LANGUAGES.some(item => item.code === profile.language) ? profile.language
    : LANGUAGES.some(item => item.code === detected) ? detected : 'en';
  // Keep first paint focused on this verified user's data. Global metrics and
  // analytics are loaded separately when the user opens the Stats view.
  const [counts, history, watches] = await Promise.all([
    readState(SEARCH_COUNTS, {}),
    getHistory(user.id, 500),
    listWatches(user.id),
  ]);

  return {
    app: 'venom-ban-checker',
    isAdmin: isOwner(user.id),
    language,
    rtl: RTL.has(language),
    greetingName: name,
    languages: LANGUAGES.map(({ code, native, flag }) => ({ code, native, flag, locale: LOCALE_MAP[code] })),
    translations: MINI_APP_TRANSLATIONS[language] || MINI_APP_TRANSLATIONS.en,
    totalSearches: Number(counts?.[String(user.id)]) || history.length,
    history: history.map(({ id, number, status, checkedAt }) => ({ id, number, status, checkedAt })),
    settings: { notifyUnban: profile.notifyUnban === true },
    watches: watches.map(({ number, createdAt, lastCheckedAt, lastStatus, nextCheckAt, watchReason, banType, appealStatus, appealCreatedAt }) => ({ number, createdAt, lastCheckedAt, lastStatus, nextCheckAt, watchReason, banType, appealStatus, appealCreatedAt })),
  };
}
