import { api, EndpointError } from 'sdk';
import { getHistory, readUser } from '../lib/state.js';
import { checkWhatsAppStatus } from '../lib/wa-checker.js';
import { buildResultHTML, getCountryInfo, rtlRich, t } from '../lib/ui.js';

const SHARE_IMAGE = 'https://app8814155035.tgcloud.ai/assets/share-card.jpg';

export default async function (input, ctx) {
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open this Mini App from Telegram.', { code: 'TELEGRAM_USER_REQUIRED' });
  const digits = String(input?.number ?? '').replace(/\D/g, '');
  if (!/^\d{7,15}$/.test(digits)) {
    throw new EndpointError('Check a number first, then share its result.', { code: 'INVALID_NUMBER' });
  }
  // Share only a result this user actually checked and saved.
  const history = await getHistory(user.id, 500);
  const entry = history.find(item => String(item.number) === digits);
  if (!entry) throw new EndpointError('Check this number first, then share its result.', { code: 'NOT_CHECKED' });

  const profile = await readUser(user.id);
  const lang = profile?.language || profile?.detectedLanguage || 'en';

  // Fresh full result so the Telegram share keeps the exact table and every
  // field: number, country, ban status, official WhatsApp, ban type, ban
  // date/time, violation type/reason, can appeal, appeal status/created.
  let result = null;
  try { result = await checkWhatsAppStatus(digits); } catch {}
  if (!result || !['active', 'banned', 'blocked'].includes(String(result.status).toLowerCase())) {
    const status = String(entry.status || '');
    result = {
      status: status === 'banned' ? 'banned' : status === 'blocked' ? 'blocked' : 'active',
      isBanned: status === 'banned',
      isNeedOfficialWa: status === 'blocked',
      banInfo: {},
    };
  }
  const html = buildResultHTML(lang, digits, result);
  const country = getCountryInfo(digits);
  const statusLabel = result.isBanned ? t(lang, 'result.banned') : t(lang, 'result.notBanned');

  const prepared = await api.savePreparedInlineMessage({
    user_id: user.id,
    result: {
      type: 'article',
      id: `share-${digits}-${Date.now()}`,
      title: `${t(lang, 'brand')} · +${digits}`,
      description: `${statusLabel}${country ? ` · ${country.flag} ${country.name}` : ''}`,
      thumbnail_url: SHARE_IMAGE,
      thumbnail_width: 1200,
      thumbnail_height: 630,
      input_message_content: { rich_message: rtlRich(lang, html) },
      reply_markup: {
        inline_keyboard: [
          [{ text: 'Check a Number', url: `https://t.me/venom_mod_bot/check?startapp=check_${digits}`, style: 'success', icon_custom_emoji_id: '5408972372520743709' }],
          [{ text: 'Open 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑', url: 'https://t.me/venom_mod_bot', style: 'primary', icon_custom_emoji_id: '5409218053240008318' }],
        ],
      },
    },
    allow_user_chats: true,
    allow_bot_chats: true,
    allow_group_chats: true,
    allow_channel_chats: true,
  });
  return { id: prepared.id };
}
