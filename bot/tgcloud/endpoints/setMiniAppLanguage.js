import { EndpointError } from 'sdk';
import { readUser, saveUser } from '../lib/state.js';
import { LANGUAGES } from '../lib/ui.js';
import { syncWebsiteAccount } from '../lib/website-sync.js';

export default async function (input, ctx) {
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open this Mini App from Telegram.', { code: 'TELEGRAM_USER_REQUIRED' });
  const language = String(input?.language || '');
  if (!LANGUAGES.some(item => item.code === language)) {
    throw new EndpointError('Choose one of the available languages.', { code: 'INVALID_LANGUAGE' });
  }

  const prior = await readUser(user.id);
  const name = [user.first_name, user.last_name].filter(Boolean).join(' ') || prior?.name || 'Unknown';
  await saveUser(user.id, {
    ...(prior || {}), id: user.id, name,
    username: user.username ?? prior?.username ?? null,
    language,
    detectedLanguage: user.language_code?.split(/[-_]/)[0]?.toLowerCase() ?? prior?.detectedLanguage ?? null,
  });
  await syncWebsiteAccount(user.id);
  return { language };
}
