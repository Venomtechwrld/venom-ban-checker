import { api } from 'sdk';
import { OWNER_ID, isOwner, ADMIN_BROADCAST_JOB_KEY, adminBroadcastDraftKey, adminBroadcastRecipientsKey, ADMIN_BROADCAST_DRAFT_TTL } from './admin.js';
import {
  readState, writeState, readUser, saveUser, listUsers, getAdminCounts, appendHistory, recordCheckSource,
  getHistory, setBan, isBanned, getBanReason, getCachedResult, saveCachedResult,
} from './state.js';
import { checkWhatsAppStatus } from './wa-checker.js';
import { addWatch, banMetaFromResult, removeWatch, listWatches, getNotifyUnban, setNotifyUnban, isWatching } from './watches.js';
import { miniAppText } from './miniapp-i18n.js';
import { enqueueBroadcast } from './broadcast.js';
import { syncWebsiteAccount } from './website-sync.js';
import { confirmAppLogin } from './app-sync.js';
import {
  REQUIRED_CHANNELS, LANGUAGES, COMMAND_SETS, t, escapeHTML, rtlRich,
  E, getCountryInfo, forceJoinHTML, createStartFinalHTML,
  createStartThinkingHTML, createThinkingDraftHTML, buildGuideHTML, buildStatusHelpHTML,
  buildGuestHelpHTML, buildInvalidNumberHTML, buildInvalidCountryHTML,
  buildFailedHTML, buildResultHTML, buildBulkResultHTML, buildHistoryHTML,
  buildAdminHTML, forceJoinKeyboard, startKeyboard, resultKeyboard,
  backKeyboard, historyKeyboard, guideKeyboard, groupResultKeyboard, languageKeyboard,
  plainGuideKeyboard, plainGroupResultKeyboard, adminKeyboard, setAdminSnapshot, PE_IDS,
} from './ui.js';

const BULK_MAX = 10;
const START_VIDEO_URL = 'https://example.com/start-video.mp4';
const MINI_APP_URL = 'https://app8814155035.tgcloud.ai/';
const MENU_EFFECTS = ['5104841245755180586', '5107584321108051014', '5159385139989126442', '5046509860389126442'];
const randomMenuEffect = () => MENU_EFFECTS[Math.floor(Math.random() * MENU_EFFECTS.length)];
const STATE = {
  notified: 'owner_notified',
  searches: 'search_counts', pending: 'pending_joins', admin: 'admin_state',
  commands: 'commands_registered',
};
const adminPendingKey = id => `admin_pending:${String(id)}`;
const ADMIN_ACTION_TTL = 30 * 60 * 1000;
const broadcastActive = job => Boolean(job && (['queued', 'running', 'paused'].includes(job.status) || Number(job.lockUntil) > Date.now()));
async function setAdminAction(id, action) {
  await writeState(adminPendingKey(id), { action, createdAt: Date.now() });
}
async function clearAdminAction(id) {
  await writeState(adminPendingKey(id), null);
}
async function getAdminAction(id) {
  const pending = await readState(adminPendingKey(id), null);
  if (!pending?.action) return null;
  if (Date.now() - Number(pending.createdAt || 0) > ADMIN_ACTION_TTL) {
    await clearAdminAction(id);
    return null;
  }
  return String(pending.action);
}
const maintenanceNotices = new Map();
const idOf = value => String(value ?? '0');
const owner = isOwner;
const isGroup = chat => chat?.type === 'group' || chat?.type === 'supergroup';
const safeSend = async (chat_id, html, extras = {}) => {
  try {
    return await api.sendRichMessage({ chat_id, rich_message: html, ...extras });
  } catch (error) {
    // An invalid message effect must never swallow the whole reply
    // (this is what made /admin appear dead).
    if (extras.message_effect_id && /EFFECT_ID_INVALID/.test(String(error?.description || error?.message || ''))) {
      const { message_effect_id: _dropped, ...rest } = extras;
      return api.sendRichMessage({ chat_id, rich_message: html, ...rest });
    }
    throw error;
  }
};
const safeEdit = (chat_id, message_id, html, extras = {}) => api.editMessageText({ chat_id, message_id, rich_message: html, ...extras });
const replyParams = message_id => ({ reply_parameters: { message_id, allow_sending_without_reply: true } });
const cleanText = value => String(value ?? '').trim();
const startKeyboardFor = (lang, chatType) => startKeyboard(lang, chatType === 'private' ? MINI_APP_URL : null);
const miniAppUrlForNumber = number => {
  const digits = String(number ?? '').replace(/\D/g, '');
  return /^\d{7,15}$/.test(digits) ? `${MINI_APP_URL}?check=${digits}` : null;
};

function extractNumber(text) {
  let value = String(text ?? '').trim();
  value = value.replace(/^@?[\w_]+\s+/, '').replace(/^[?!#$]+\s*/, '');
  if (!/^[+\d][\d\s().-]*$/.test(value)) return null;
  const digits = value.replace(/\D/g, '');
  return digits.length >= 7 && digits.length <= 15 ? digits : null;
}
function extractBulkNumbers(text) {
  const candidates = String(text ?? '').trim().split(/[,;\n]+/).map(extractNumber).filter(Boolean);
  return candidates.length > 1 ? [...new Set(candidates)] : null;
}
function stripBotMention(text, botName) {
  const escaped = String(botName || '').replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return cleanText(String(text ?? '').replace(new RegExp(`@${escaped}\\b`, 'gi'), ''));
}
function buildInlineHelpHTML(lang, botName) {
  const examples = [
    `@${escapeHTML(botName)} +1234567890`,
    `@${escapeHTML(botName)} #1234567890`,
    `@${escapeHTML(botName)} ?+1234567890`,
  ];
  return `<blockquote><h2>${E.diamond} ${t(lang, 'brand')}</h2><table bordered striped compact><tr><th>${t(lang, 'status.example')}</th><th>${t(lang, 'status.action')}</th></tr>${examples.map(value => `<tr><td><code>${value}</code></td><td>CHECK</td></tr>`).join('')}</table></blockquote>`;
}
function countryInfo(number) {
  return getCountryInfo(number);
}
function richForChat(chatType, html, lang, includeStartVideo = chatType === 'private') {
  // Private pages retain their intro video; /start can explicitly include it in groups too.
  if (includeStartVideo) {
    const rich = rtlRich(lang, `<video src="tg://video?id=venom-start-video"></video>\n${html}`);
    return { ...rich, media: [{ id: 'venom-start-video', media: { type: 'video', media: START_VIDEO_URL } }] };
  }
  return rtlRich(lang, html);
}
async function sendThinkingDraft(chatId, html, lang) {
  if (Number(chatId) <= 0) {
    try { await api.sendChatAction({ chat_id: chatId, action: 'typing' }); } catch {}
    return false;
  }
  const draftId = Math.max(1, Math.floor(Date.now() % 2_147_483_647));
  try {
    await api.sendRichMessageDraft({ chat_id: chatId, draft_id: draftId, rich_message: rtlRich(lang, html) });
    return true;
  } catch (error) {
    console.error('Rich draft error:', error?.message || error);
    try { await api.sendChatAction({ chat_id: chatId, action: 'typing' }); } catch {}
    return false;
  }
}
async function sendCommandPage(msg, lang, html, keyboard, includeStartVideo = msg.chat.type === 'private') {
  const form = { reply_markup: keyboard, ...replyParams(msg.message_id) };
  await sendThinkingDraft(msg.chat.id, createStartThinkingHTML(lang), lang);
  try { return await safeSend(msg.chat.id, richForChat(msg.chat.type, html, lang, includeStartVideo), form); }
  catch (error) {
    console.error('Command page send error:', error?.message || error);
    const fallback = { ...form };
    delete fallback.message_effect_id;
    return safeSend(msg.chat.id, rtlRich(lang, html), fallback);
  }
}
async function langFor(id) {
  const u = await readUser(id);
  const code = u?.language || u?.detectedLanguage || 'en';
  return LANGUAGES.some(l => l.code === code) ? code : 'en';
}
async function username() {
  const cached = await readState('bot_username', null);
  if (cached) return cached;
  try {
    const me = await api.getMe({});
    const name = me?.username || 'this_bot';
    await writeState('bot_username', name);
    return name;
  } catch { return 'this_bot'; }
}
const SOURCE_LABELS = {
  private_start: 'Sent /start in private chat',
  private: 'Private chat',
  group: 'Group chat',
  inline: 'Inline mode',
  guest: 'Guest mode',
  miniapp: 'Mini App',
  callback: 'Button tap',
};
async function trackUser(from, source = 'private') {
  if (!from?.id) return;
  const prior = await readUser(from.id);
  const profile = {
    ...(prior || {}), id: from.id,
    name: [from.first_name, from.last_name].filter(Boolean).join(' ') || 'Unknown',
    username: from.username ?? null,
    language: prior?.language ?? null,
    detectedLanguage: from.language_code?.split(/[-_]/)[0]?.toLowerCase() ?? prior?.detectedLanguage ?? null,
    source: prior?.source || source,
    lastSource: source,
    canReceiveBroadcast: prior?.canReceiveBroadcast === true || ['private_start', 'private', 'miniapp'].includes(source),
    unreachable: ['private_start', 'private', 'miniapp'].includes(source) ? false : prior?.unreachable === true,
  };
  await saveUser(from.id, profile);
  if (!prior && !owner(from.id)) {
    const already = await readState(STATE.notified, []);
    if (!already.map(String).includes(idOf(from.id))) {
      await writeState(STATE.notified, [...already, idOf(from.id)]);
      const counts = await readState(STATE.searches, {});
      const language = profile.detectedLanguage || profile.language || 'unknown';
      const searches = Number(counts[idOf(from.id)]) || 0;
      const notification = `<blockquote><h2>${E.user} <b>New User</b></h2><table bordered striped compact><tr><th>Field</th><th>Value</th></tr><tr><td>${E.user} Name</td><td>${escapeHTML(profile.name)}</td></tr><tr><td>${E.link} Username</td><td>${profile.username ? `@${escapeHTML(profile.username)}` : '—'}</td></tr><tr><td>${E.robot} User ID</td><td><code>${from.id}</code></td></tr><tr><td>${E.megaphone} Joined via</td><td>${escapeHTML(SOURCE_LABELS[source] || source)}</td></tr><tr><td>${E.chat} Language</td><td>${escapeHTML(language)}</td></tr><tr><td>${E.search} Searches</td><td>${searches}</td></tr></table></blockquote>`;
      try { await safeSend(OWNER_ID, rtlRich('en', notification)); } catch {}
    }
  }
}
async function refreshAdminSnapshot() {
  // Instant open: one SQL counts query. No user list, no search_counts blob.
  const counts = await getAdminCounts();
  setAdminSnapshot({
    users: {},
    totalUsers: counts.userCount,
    userSearchCount: new Map(),
    userHistory: new Map(),
    bannedUsers: new Set(),
    bannedCount: counts.bannedCount,
    adminState: { maintenance: counts.maintenance },
    totalChecks: counts.totalChecks,
    historyCount: counts.historyCount,
  });
}
async function blocked(event) {
  const id = event?.from?.id;
  if (!id || owner(id)) return false;
  if (await isBanned(id)) {
    const reason = await getBanReason(id);
    if (event?.id && event?.message) {
      const callbackLang = await langFor(id);
      const alert = (reason ? `${t(callbackLang, 'banned.body')} ${t(callbackLang, 'result.violationReason')}: ${reason}` : t(callbackLang, 'banned.body')).slice(0, 190);
      try { await api.answerCallbackQuery({ callback_query_id: event.id, text: alert, show_alert: true }); } catch {}
      return true;
    }
    const chat = event?.chat?.id || event?.message?.chat?.id;
    const chatType = event?.chat?.type || event?.message?.chat?.type;
    const now = Date.now();
    const noticeKey = `ban_notice:${idOf(id)}`;
    const groupNoticeKey = `ban_group_notice:${idOf(id)}`;
    const attemptKey = `ban_dm_attempt:${idOf(id)}`;
    const lastDirect = Number(await readState(noticeKey, 0)) || 0;
    const lang = await langFor(id);
    const reasonLine = reason ? `<p><b>${escapeHTML(t(lang, 'result.violationReason'))}:</b> ${escapeHTML(reason)}</p>` : '';
    const html = `<blockquote><h2>${escapeHTML(t(lang, 'banned.heading'))}</h2><p>${escapeHTML(t(lang, 'banned.body'))}</p>${reasonLine}</blockquote>`;
    const messageId = event?.message_id || event?.message?.message_id;
    if (chatType === 'private') {
      if (chat && now - lastDirect >= 24 * 60 * 60 * 1000) {
        try { await safeSend(chat, rtlRich(lang, html), messageId ? replyParams(messageId) : {}); await writeState(noticeKey, now); } catch {}
      }
      return true;
    }
    const lastAttempt = Number(await readState(attemptKey, 0)) || 0;
    if (now - lastDirect >= 24 * 60 * 60 * 1000 && now - lastAttempt >= 24 * 60 * 60 * 1000) {
      await writeState(attemptKey, now);
      try { await safeSend(id, rtlRich(lang, html)); await writeState(noticeKey, now); return true; } catch {}
    }
    const lastGroupNotice = Number(await readState(groupNoticeKey, 0)) || 0;
    if (chat && now - lastGroupNotice >= 24 * 60 * 60 * 1000) {
      const groupHtml = `<blockquote><h2>${escapeHTML(t(lang, 'banned.heading'))}</h2><p>${escapeHTML(t(lang, 'banned.body'))}</p></blockquote>`;
      try {
        await safeSend(chat, rtlRich(lang, groupHtml), messageId ? replyParams(messageId) : {});
        await writeState(groupNoticeKey, now);
      } catch {}
    }
    return true;
  }
  const settings = await readState(STATE.admin, { maintenance: false });
  if (!settings.maintenance) return false;
  const chat = event.chat?.id || event.message?.chat?.id;
  const last = maintenanceNotices.get(idOf(id)) || 0;
  if (chat && Date.now() - last > 3_600_000) {
    maintenanceNotices.set(idOf(id), Date.now());
    try { await safeSend(chat, rtlRich(await langFor(id), '<blockquote><b>Maintenance mode is active. Please try again later.</b></blockquote>')); } catch {}
  }
  return true;
}
async function isMember(userId, channel) {
  try {
    const member = await api.getChatMember({ chat_id: channel.id, user_id: userId });
    return ['creator', 'administrator', 'member'].includes(member?.status);
  } catch { return false; }
}
async function pendingJoin(userId, channelId) {
  const state = await readState(STATE.pending, {});
  return (state[String(channelId)] || []).some(id => String(id) === String(userId));
}
async function missingChannels(userId) {
  const missing = [];
  for (const channel of REQUIRED_CHANNELS) {
    if (await isMember(userId, channel) || await pendingJoin(userId, channel.id)) continue;
    missing.push(channel);
  }
  return missing;
}
async function forceGate(msg, lang, privateOnly = true) {
  if ((privateOnly && msg.chat?.type !== 'private') || !msg.from) return false;
  if (!(await missingChannels(msg.from.id)).length) return false;
  await safeSend(msg.chat.id, rtlRich(lang, forceJoinHTML(lang)), {
    reply_markup: forceJoinKeyboard(lang), ...replyParams(msg.message_id),
  });
  return true;
}
async function cacheResult(html) {
  const key = `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 8)}`;
  await saveCachedResult(key, html);
  return key;
}
async function recordResult(userId, number, result, source = 'private') {
  // Adapter is deliberately fail-closed. Never coerce unknown results into a
  // positive or negative account status; only persist an explicit status.
  let status = 'failed';
  if (result?.status === 'failed') status = 'failed';
  else if (result?.isBanned === true || String(result?.status).toLowerCase() === 'banned') status = 'banned';
  else if (result?.isBanned === false || ['not_banned', 'active', 'ok'].includes(String(result?.status).toLowerCase())) status = 'not_banned';
  await appendHistory(userId, number, status);
  await recordCheckSource(source);
  const counts = await readState(STATE.searches, {});
  counts[idOf(userId)] = (counts[idOf(userId)] || 0) + 1;
  await writeState(STATE.searches, counts);
  // Push bot history/total to the check website; import queued website
  // checks/settings. Fail-open inside syncWebsiteAccount.
  if (/^\d{1,16}$/.test(idOf(userId))) await syncWebsiteAccount(userId);
}
async function notifyOwnerSearch(from, number, country = countryInfo(number), source = 'Private chat') {
  if (!from?.id || Number(from.id) === OWNER_ID) return;
  const name = [from.first_name, from.last_name].filter(Boolean).join(' ').trim() || 'Unknown';
  const username = from.username ? `@${from.username}` : '—';
  const key = String(from.id);
  const counts = await readState(STATE.searches, {});
  const total = counts[key] || 0;
  const countryLine = country ? `${country.flag} ${country.name}` : '—';
  const html = `<blockquote>
<h2>${E.search} New Search</h2>
<table bordered striped compact>
<tr><th>Field</th><th>Value</th></tr>
<tr><td>${E.user} Name</td><td>${escapeHTML(name)}</td></tr>
<tr><td>${E.link} Username</td><td>${escapeHTML(username)}</td></tr>
<tr><td>${E.robot} User ID</td><td><code>${from.id}</code></td></tr>
<tr><td>${E.phone} Number</td><td>+${escapeHTML(number)}</td></tr>
<tr><td>${E.magnify} Country</td><td>${escapeHTML(countryLine)}</td></tr>
<tr><td>${E.megaphone} Checked via</td><td>${escapeHTML(source)}</td></tr><tr><td>${E.pin} Total Searches</td><td>${total}</td></tr>
</table>
</blockquote>`;
  try { await safeSend(OWNER_ID, rtlRich('en', html)); } catch {}
}
async function runOne({ chatId, userId, number, from, replyId, lang, group = false, inline = false, plainKeyboard = false }) {
  const country = countryInfo(number);
  if (!country) {
    const html = buildInvalidCountryHTML(lang);
    if (inline) return { type: 'article', id: `country-${Date.now()}`, title: t(lang, 'errors.invalidCountry'), description: t(lang, 'errors.invalidCountryHint'), input_message_content: { rich_message: rtlRich(lang, html) }, reply_markup: plainKeyboard ? plainGroupResultKeyboard(lang, await username(), await cacheResult(html)) : resultKeyboard(lang) };
    return safeSend(chatId, rtlRich(lang, html), { ...replyParams(replyId), reply_markup: resultKeyboard(lang) });
  }
  if (!inline) {
    if (group) {
      try { await api.sendChatAction({ chat_id: chatId, action: 'typing' }); } catch {}
    } else {
      await sendThinkingDraft(chatId, createThinkingDraftHTML(lang, E.diamond, country), lang);
    }
  }
  let result;
  try { result = await checkWhatsAppStatus(number); }
  catch (error) { console.error('WhatsApp checker unavailable (fail closed):', error?.message || error); result = null; }
  await recordResult(userId, number, result, inline ? (plainKeyboard ? 'guest' : 'inline') : group ? 'group' : 'private');
  const isBannedResult = result?.isBanned === true || String(result?.status).toLowerCase() === 'banned';
  const banMeta = banMetaFromResult(result);
  if (isBannedResult && userId && banMeta.appealCreatedAt && await getNotifyUnban(userId)) {
    try { await addWatch(userId, number, banMeta); } catch {}
  }
  await notifyOwnerSearch(from, number, country, inline ? (plainKeyboard ? 'Guest mode' : 'Inline mode') : group ? 'Group chat' : 'Private chat');
  const html = result ? buildResultHTML(lang, number, result) : buildFailedHTML(lang);
  const botName = group ? await username() : null;
  const resultId = group ? await cacheResult(html) : null;
  const markup = group
    ? (plainKeyboard ? plainGroupResultKeyboard(lang, botName, resultId, number) : groupResultKeyboard(lang, botName, resultId, number))
    : resultKeyboard(lang, miniAppUrlForNumber(number), isBannedResult && banMetaFromResult(result).appealCreatedAt ? number : null, null, number);
  if (inline) return { type: 'article', id: `${plainKeyboard ? 'guest' : 'venom'}-${number}-${Date.now()}`, title: plainKeyboard ? `${t(lang, 'brand')} +${number}` : `${t(lang, 'buttons.checkNumber')} +${number}`, description: t(lang, 'result.accountStatus'), input_message_content: { rich_message: rtlRich(lang, html) }, reply_markup: markup };
  const sent = await safeSend(chatId, rtlRich(lang, html), { ...replyParams(replyId), reply_markup: markup });
  return sent;
}
async function runBulk(msg, numbers, lang) {
  if (numbers.length > BULK_MAX) {
    const html = `<blockquote>
<h2>${E.diamond} ${t(lang, 'brand')}</h2>
<p><b>${E.cross} ${t(lang, 'bulk.maxExceeded', { max: BULK_MAX })}</b></p>
</blockquote>`;
    return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: resultKeyboard(lang) });
  }
  const isPrivate = msg.chat.type === 'private';
  if (isPrivate) {
    await sendThinkingDraft(msg.chat.id, `<h2>${E.diamond} ${escapeHTML(t(lang, 'brand'))}</h2><p>${escapeHTML(t(lang, 'errors.analyzing'))} — ${numbers.length}</p><tg-thinking>${E.search} ${escapeHTML(t(lang, 'errors.checking'))}</tg-thinking>`, lang);
  } else {
    try { await api.sendChatAction({ chat_id: msg.chat.id, action: 'typing' }); } catch {}
  }
  const checked = await Promise.all(numbers.map(async number => {
    const country = countryInfo(number);
    if (!country) return { number, result: null, error: 'invalid_country' };
    try {
      const result = await checkWhatsAppStatus(number);
      return { number, result, error: false };
    } catch (error) {
      console.error('Bulk checker unavailable (fail closed):', error?.message || error);
      return { number, result: null, error: true };
    }
  }));
  const results = [];
  for (const item of checked) {
    if (item.error === 'invalid_country') {
      results.push({ number: item.number, isBanned: false, error: 'invalid_country' });
      continue;
    }
    await recordResult(msg.from?.id || 0, item.number, item.result, isGroup(msg.chat) ? 'group' : 'private');
    await notifyOwnerSearch(msg.from, item.number, undefined, isGroup(msg.chat) ? 'Group chat (bulk)' : 'Private chat (bulk)');
    results.push({ number: item.number, isBanned: item.result?.isBanned === true || String(item.result?.status).toLowerCase() === 'banned', error: item.error });
  }
  const html = buildBulkResultHTML(lang, results);
  const markup = isGroup(msg.chat) ? groupResultKeyboard(lang, await username(), await cacheResult(html)) : resultKeyboard(lang);
  return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: markup });
}
function commandName(text) { return String(text).trim().split(/\s+/)[0].replace(/^\//, '').split('@')[0].toLowerCase(); }
async function renderAdmin(chat, messageId, lang, editMode = false, chatType = 'private') {
  await refreshAdminSnapshot();
  const html = rtlRich(lang, buildAdminHTML(lang));
  const extras = { reply_markup: adminKeyboard(lang), ...(messageId ? replyParams(messageId) : {}) };
  if (!editMode && chatType === 'private') extras.message_effect_id = randomMenuEffect();
  return editMode ? safeEdit(chat, messageId, html, { reply_markup: adminKeyboard(lang) }) : safeSend(chat, html, extras);
}

async function settingsHTML(userId, lang) {
  const [enabled, watches] = await Promise.all([getNotifyUnban(userId), listWatches(userId)]);
  const rows = watches.length
    ? watches.map(w => `<tr><td><code>+${escapeHTML(w.number)}</code></td><td>${escapeHTML(String(w.lastStatus || 'banned'))}</td></tr>`).join('')
    : `<tr><td colspan="2">${t(lang, 'settings.noWatched')}</td></tr>`;
  return `<blockquote><h2>${E.gear} <b>${t(lang, 'buttons.settings')}</b></h2>`
    + `<p>${E.bell} <b>${t(lang, 'settings.unbanNotifications')}:</b> ${enabled ? t(lang, 'admin.on') : t(lang, 'admin.off')}</p>`
    + `<p>${t(lang, 'settings.listening')}.</p>`
    + `<p>${E.eyes} <b>${t(lang, 'settings.watching')}</b></p><table bordered striped compact><tr><th>${t(lang, 'settings.watchedNumber')}</th><th>${t(lang, 'settings.lastStatus')}</th></tr>${rows}</table>`
    + `<p>${t(lang, 'settings.tip')}</p></blockquote>`;
}
async function settingsKeyboard(userId, lang = 'en') {
  const [enabled, watches] = await Promise.all([getNotifyUnban(userId), listWatches(userId)]);
  return {
    inline_keyboard: [
      [{ text: enabled ? t(lang, 'settings.turnOff') : t(lang, 'settings.turnOn'), callback_data: 'toggle_notify', style: enabled ? 'danger' : 'success', icon_custom_emoji_id: '5408908033910650707' }],
      ...watches.slice(0, 10).map(w => [{ text: t(lang, 'settings.stopWatching', { number: w.number }), callback_data: `watch_remove:${w.number}`, style: 'danger', icon_custom_emoji_id: '5408832111773757273' }]),
      [{ text: t(lang, 'buttons.back'), callback_data: 'back_start', icon_custom_emoji_id: '5215260113291455937' }],
    ],
  };
}
async function command(msg, text, lang) {
  const id = msg.from?.id || 0;
  const name = commandName(text);
  if (name === 'start') {
    const payload = text.trim().split(/\s+/)[1] || '';
    // Direct Android app login: t.me/<bot>?start=app_<one-time code>.
    // Private chat only, and deliberately before the force-join gate and
    // language picker so connecting the app can never stall behind them.
    const appPayload = payload.match(/^app_([A-Za-z0-9_-]{16,48})$/);
    if (appPayload && msg.chat.type === 'private' && msg.from) {
      let result = { status: 'expired' };
      try { result = await confirmAppLogin(appPayload[1], msg.from); } catch {}
      const profileName = result.profile?.name
        || [msg.from.first_name, msg.from.last_name].filter(Boolean).join(' ')
        || 'Unknown';
      const usernameLine = result.profile?.username
        ? `@${escapeHTML(result.profile.username)}` : '—';
      let heading;
      let body;
      if (result.status === 'connected') {
        heading = `${E.check} <b>Android App Connected</b>`;
        body = `<p>Your Android app is now connected to this Telegram account. Return to the app to finish.</p>`
          + `<table bordered striped compact><tr><th>Field</th><th>Value</th></tr>`
          + `<tr><td>${E.user} Name</td><td>${escapeHTML(profileName)}</td></tr>`
          + `<tr><td>${E.link} Username</td><td>${usernameLine}</td></tr>`
          + `<tr><td>${E.robot} User ID</td><td><code>${msg.from.id}</code></td></tr></table>`;
      } else if (result.status === 'waiting_app') {
        heading = `${E.check} <b>Almost Connected</b>`;
        body = `<p>Telegram confirmed. Return to the Android app and wait a moment for it to finish connecting.</p>`;
      } else if (result.status === 'already_claimed') {
        heading = `${E.warn} <b>Connection Already Started</b>`;
        body = `<p>This connection link was already used. Open the Android app and tap Continue with Telegram again for a fresh link.</p>`;
      } else {
        heading = `${E.warn} <b>Connection Link Expired</b>`;
        body = `<p>This connection link has expired. Open the Android app and tap Continue with Telegram again.</p>`;
      }
      const html = `<blockquote><h2>${heading}</h2>${body}`
        + `<p>${E.diamond} <b>𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑</b></p></blockquote>`;
      return safeSend(msg.chat.id, rtlRich(lang, html), replyParams(msg.message_id));
    }
    const checkPayload = payload.match(/^check_(\d{7,15})$/);
    if (checkPayload && msg.chat.type === 'private') {
      if (await forceGate(msg, lang)) return;
      return runOne({ chatId: msg.chat.id, userId: id, number: checkPayload[1], from: msg.from, replyId: msg.message_id, lang });
    }
    if (payload.startsWith('res_')) {
      const match = payload.match(/^res_([a-z\d]+)(?:_n(\d{7,15}))?$/i);
      const resultId = match?.[1] || payload.slice(4);
      const html = await getCachedResult(resultId) || `<blockquote><b>${escapeHTML(t(lang, 'errors.expired'))}</b><br>${escapeHTML(t(lang, 'errors.sendAgain'))}</blockquote>`;
      return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: resultKeyboard(lang, match?.[2] ? miniAppUrlForNumber(match[2]) : null) });
    }
    if (payload === 'admin' && owner(id)) {
      if (msg.chat.type !== 'private') return;
      return renderAdmin(msg.chat.id, msg.message_id, lang, false, 'private');
    }
    if (await forceGate(msg, lang)) return;
    const profile = await readUser(id);
    if (msg.chat.type === 'private' && !profile?.language) {
      const picker = `<blockquote><h2>${escapeHTML(t(lang, 'brand'))}</h2><p><b>${escapeHTML(t(lang, 'picker.title'))}</b></p><p>${escapeHTML(t(lang, 'picker.subtitle'))}</p></blockquote>`;
      const sent = await safeSend(msg.chat.id, rtlRich(lang, picker), { ...replyParams(msg.message_id), reply_markup: languageKeyboard(lang), message_effect_id: randomMenuEffect() });
      return sent;
    }
    const sent = await sendCommandPage(msg, lang, createStartFinalHTML(lang, await username()), startKeyboardFor(lang, msg.chat.type), true);
    return sent;
  }
  if (name === 'admin' && owner(id)) {
    if (msg.chat.type !== 'private') return;
    return renderAdmin(msg.chat.id, msg.message_id, lang, false, 'private');
  }
  if (name === 'language') {
    if (await forceGate(msg, lang)) return;
    const form = { ...replyParams(msg.message_id), reply_markup: languageKeyboard(lang) };
      return safeSend(msg.chat.id, rtlRich(lang, `<blockquote><h2>${escapeHTML(t(lang, 'brand'))}</h2><p><b>${escapeHTML(t(lang, 'picker.title'))}</b></p><p>${escapeHTML(t(lang, 'picker.subtitle'))}</p></blockquote>`), form);
  }
  if (name === 'usage' || name === 'guest') {
    if (await forceGate(msg, lang)) return;
    const html = name === 'usage' ? buildStatusHelpHTML(lang, await username()) : buildGuestHelpHTML(lang, await username());
    return sendCommandPage(msg, lang, html, backKeyboard(lang));
  }
  if (name === 'settings') {
    if (msg.chat.type !== 'private') return;
    if (await forceGate(msg, lang)) return;
    return sendCommandPage(msg, lang, await settingsHTML(id, lang), await settingsKeyboard(id, lang));
  }
  if (name === 'history') {
    const entries = await getHistory(id, 20);
    const html = historyPageHTML(lang, entries);
    const keyboard = historyKeyboard(lang, msg.chat.type === 'private' ? MINI_APP_URL : null);
    return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: keyboard });
  }
}

function historyPageHTML(lang, entries) {
  if (entries.length) return buildHistoryHTML(lang, entries);
  return `<blockquote><h2>${escapeHTML(t(lang, 'brand'))}</h2><p>${escapeHTML(t(lang, 'history.empty'))}</p><p>${escapeHTML(miniAppText(lang, 'historyPreview'))}</p></blockquote>`;
}
async function pendingAction(msg, text, action) {
  const id = msg.from?.id;
  if (!owner(id) || !action) return false;
  const lang = await langFor(id);
  if (/^\/cancel(?:@\w+)?$/i.test(String(text || '').trim())) {
    await clearAdminAction(id);
    await refreshAdminSnapshot();
    return safeSend(msg.chat.id, rtlRich(lang, buildAdminHTML(lang)), { ...replyParams(msg.message_id), reply_markup: adminKeyboard(lang) });
  }
  if (action === 'broadcast') {
    if (msg.chat?.type !== 'private' || !msg.message_id) return false;
    const activeJob = await readState(ADMIN_BROADCAST_JOB_KEY, null);
    if (broadcastActive(activeJob)) {
      await clearAdminAction(id);
      const html = `<blockquote><h2>Broadcast already active</h2><p>Sent: <b>${Number(activeJob.sent) || 0}</b> · Failed: <b>${Number(activeJob.failed) || 0}</b> · Total: <b>${Number(activeJob.total) || 0}</b></p><p>Open the Mini App Admin panel to track or resume it before creating another broadcast.</p></blockquote>`;
      return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: adminKeyboard(lang) });
    }
    const recipients = (await listUsers()).map(user => String(user.id)).filter(value => /^\d{1,16}$/.test(value));
    if (!recipients.length) {
      await clearAdminAction(id);
      return safeSend(msg.chat.id, rtlRich(lang, '<blockquote><p>No saved bot users are available to receive this broadcast.</p></blockquote>'), { ...replyParams(msg.message_id), reply_markup: adminKeyboard(lang) });
    }
    const broadcastMarkup = msg.reply_markup || { inline_keyboard: [
      [{ text: 'Check a Number', web_app: { url: 'https://app8814155035.tgcloud.ai/' }, style: 'success', icon_custom_emoji_id: '5408972372520743709' }],
      [{ text: 'Open 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑', url: 'https://t.me/venom_mod_bot/check', style: 'primary', icon_custom_emoji_id: '5409218053240008318' }],
    ] };
    try {
      await api.copyMessage({ chat_id: msg.chat.id, from_chat_id: msg.chat.id, message_id: msg.message_id, reply_markup: broadcastMarkup });
    } catch {
      await clearAdminAction(id);
      return safeSend(msg.chat.id, rtlRich(lang, '<blockquote><p>This message type could not be previewed or copied. Nothing was broadcast; send a supported text or media message.</p></blockquote>'), { ...replyParams(msg.message_id), reply_markup: adminKeyboard(lang) });
    }
    await writeState(adminBroadcastDraftKey(id), {
      ownerId: String(id), chatId: String(msg.chat.id), messageId: Number(msg.message_id), replyMarkup: broadcastMarkup, recipients, createdAt: Date.now(),
    });
    await clearAdminAction(id);
    const html = `<blockquote><h2>Confirm Broadcast</h2><p>The private copy above is an exact preview only; it has not been sent to other users.</p><p>Confirm sending this message to <b>${recipients.length}</b> saved bot users?</p><p>After confirmation, open the Mini App Admin panel to start and track delivery. This confirmation expires in 15 minutes.</p></blockquote>`;
    return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: { inline_keyboard: [[{ text: 'Confirm broadcast', callback_data: 'admin:confirmBroadcast', style: 'success', icon_custom_emoji_id: '5852666765057724209' }, { text: 'Cancel', callback_data: 'admin:cancelBroadcast', style: 'danger', icon_custom_emoji_id: '5215483816663066751' }]] } });
  }
  const banInput = String(text || '').trim();
  const parsedBan = banInput.match(/^([1-9]\d{4,14})(?:\s+([\s\S]*))?$/);
  const target = parsedBan?.[1] || '';
  const reason = action === 'ban' ? String(parsedBan?.[2] || '').trim().slice(0, 256) : '';
  if (!target) {
    await clearAdminAction(id);
    return safeSend(msg.chat.id, rtlRich(lang, `<blockquote><p>${E.cross} ${t(lang, 'admin.invalidId')}</p></blockquote>`), { ...replyParams(msg.message_id), reply_markup: adminKeyboard(lang) });
  }
  if (action === 'ban' && owner(target)) {
    await clearAdminAction(id);
    return safeSend(msg.chat.id, rtlRich(lang, '<blockquote><p>The bot owner account cannot be banned.</p></blockquote>'), { ...replyParams(msg.message_id), reply_markup: adminKeyboard(lang) });
  }
  await setBan(target, action === 'ban', reason);
  await clearAdminAction(id);
  await refreshAdminSnapshot();
  const reasonLine = reason ? `<p><b>${escapeHTML(t(lang, 'result.violationReason'))}:</b> ${escapeHTML(reason)}</p>` : '';
  const html = `<blockquote>\n<h2>${action === 'ban' ? E.banned : E.check} ${action === 'ban' ? t(lang, 'admin.banned') : t(lang, 'admin.unbanned')}</h2>\n<p>${t(lang, 'admin.userId')}: <code>${target}</code></p>${reasonLine}\n</blockquote>`;
  return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: adminKeyboard(lang) });
}

export async function onMessage(msg) {
  if (!msg?.chat) return;
  try { await registerLocalizedCommands(); } catch (error) { console.error('Localized command registration failed:', error?.message || error); }
  if (msg.from) await trackUser(msg.from, msg.chat.type === 'private' ? (/^\/start\b/i.test(msg.text || '') ? 'private_start' : 'private') : 'group');
  if (await blocked(msg)) return;
  const rawText = typeof msg.text === 'string' ? msg.text : '';
  const text = cleanText(rawText);
  if (owner(msg.from?.id)) {
    const action = await getAdminAction(msg.from.id);
    if (action && !/^\/(admin|start|cancel)\b/i.test(text)) {
      if (msg.chat.type !== 'private') return;
      return pendingAction(msg, rawText, action);
    }
  }
  if (!text) return;
  const lang = await langFor(msg.from?.id || 0);
  if (text.startsWith('/')) {
    return command(msg, text, lang);
  }
  const botName = await username();
  const group = isGroup(msg.chat);
  const mentioned = new RegExp(`@${botName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'i').test(text);
  const prefixed = /^[?#$+!]/.test(text);
  const stripped = text.replace(new RegExp(`@${botName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'gi'), '').replace(/@\w+/g, '').trim();
  const bulk = extractBulkNumbers(stripped);
  if (bulk) {
    if (!group && await forceGate(msg, lang)) return;
    return runBulk(msg, bulk, lang);
  }
  const number = extractNumber(stripped);
  if (group) {
    if (number) {
      return runOne({ chatId: msg.chat.id, userId: msg.from?.id || 0, number, from: msg.from, replyId: msg.message_id, lang, group: true });
    }
    if (mentioned) return safeSend(msg.chat.id, rtlRich(lang, buildGuideHTML(lang, botName)), { ...replyParams(msg.message_id), reply_markup: guideKeyboard(lang) });
    if (prefixed) {
      const html = buildInvalidNumberHTML(lang);
      return safeSend(msg.chat.id, rtlRich(lang, html), { ...replyParams(msg.message_id), reply_markup: groupResultKeyboard(lang, botName, await cacheResult(html)) });
    }
    return;
  }
  if (!number) {
    if (mentioned) return safeSend(msg.chat.id, rtlRich(lang, buildGuideHTML(lang, botName)), { ...replyParams(msg.message_id), reply_markup: guideKeyboard(lang) });
    return safeSend(msg.chat.id, rtlRich(lang, buildInvalidNumberHTML(lang)), { ...replyParams(msg.message_id), reply_markup: resultKeyboard(lang) });
  }
  if (await forceGate(msg, lang)) return;
  return runOne({ chatId: msg.chat.id, userId: msg.from?.id || 0, number, from: msg.from, replyId: msg.message_id, lang });
}
export async function onCallback(query) {
  if (!query?.id) return;
  if (query.from) await trackUser(query.from, query.message?.chat?.type === 'private' ? 'private' : 'callback');
  if (await blocked(query)) return;
  const chat = query.message?.chat;
  const chatId = chat?.id, messageId = query.message?.message_id, data = query.data || '';
  const userId = query.from?.id || 0;
  const lang = await langFor(userId);
  if (!data.startsWith('watch_add:')) { try { await api.answerCallbackQuery({ callback_query_id: query.id }); } catch {} }
  if (!chatId || !messageId) return;
  if (data.startsWith('lang:')) {
    const code = data.slice(5);
    if (!LANGUAGES.some(item => item.code === code)) return;
    const profile = await readUser(userId) || { id: userId };
    await saveUser(userId, { ...profile, language: code });
    await syncWebsiteAccount(userId);
    const edited = await safeEdit(chatId, messageId, richForChat(chat.type, createStartFinalHTML(code, await username()), code), { reply_markup: startKeyboardFor(code, chat.type) });
    return edited;
  }
  if (data === 'verify_join') {
    if ((await missingChannels(userId)).length) return safeEdit(chatId, messageId, rtlRich(lang, forceJoinHTML(lang)), { reply_markup: forceJoinKeyboard(lang) });
    const edited = await safeEdit(chatId, messageId, richForChat(chat.type, createStartFinalHTML(lang, await username()), lang), { reply_markup: startKeyboardFor(lang, chat.type) });
    return edited;
  }
  if (data === 'show_languages') return safeEdit(chatId, messageId, rtlRich(lang, `<blockquote><h2>${escapeHTML(t(lang, 'brand'))}</h2><p><b>${escapeHTML(t(lang, 'picker.title'))}</b></p><p>${escapeHTML(t(lang, 'picker.subtitle'))}</p></blockquote>`), { reply_markup: languageKeyboard(lang) });
  if (data === 'show_settings' || data === 'toggle_notify' || data.startsWith('watch_add:') || data.startsWith('watch_remove:')) {
    if (chat.type !== 'private') {
      try { await api.answerCallbackQuery({ callback_query_id: query.id, text: t(lang, 'settings.openPrivate'), show_alert: true }); } catch {}
      return;
    }
    if (data === 'toggle_notify') {
      const enabled = await getNotifyUnban(userId);
      await setNotifyUnban(userId, !enabled);
      await syncWebsiteAccount(userId);
    } else if (data.startsWith('watch_add:')) {
      await setNotifyUnban(userId, true);
      const watchNumber = data.slice('watch_add:'.length);
      let meta = null;
      try { meta = banMetaFromResult(await checkWhatsAppStatus(watchNumber)); } catch {}
      await addWatch(userId, watchNumber, meta);
      try { await api.answerCallbackQuery({ callback_query_id: query.id, text: t(lang, 'settings.listeningPopup'), show_alert: true }); } catch {}
      return;
    } else if (data.startsWith('watch_remove:')) {
      await removeWatch(userId, data.slice('watch_remove:'.length));
    }
    return safeEdit(chatId, messageId, rtlRich(lang, await settingsHTML(userId, lang)), { reply_markup: await settingsKeyboard(userId, lang) });
  }
  if (data.startsWith('retry_checker:')) {
    const retryNumber = data.slice('retry_checker:'.length).replace(/\D/g, '');
    if (/^\d{7,15}$/.test(retryNumber)) {
      return runOne({ chatId, userId, number: retryNumber, from: query.from, replyId: messageId, lang, group: chat.type !== 'private' });
    }
  }
  if (data === 'show_status' || data === 'show_guest' || data === 'show_history' || data === 'back_start' || data === 'retry_checker') {
    let html, markup;
    if (data === 'show_status') { html = buildStatusHelpHTML(lang, await username()); markup = backKeyboard(lang); }
    else if (data === 'show_guest') { html = buildGuestHelpHTML(lang, await username()); markup = backKeyboard(lang); }
    else if (data === 'show_history') { const entries = await getHistory(userId, 20); html = historyPageHTML(lang, entries); markup = historyKeyboard(lang, chat.type === 'private' ? MINI_APP_URL : null); }
    else if (data === 'retry_checker') { html = `<blockquote><h2>${escapeHTML(t(lang, 'brand'))}</h2><p>${escapeHTML(t(lang, 'errors.sendNumber'))}</p></blockquote>`; markup = resultKeyboard(lang); }
    else { html = createStartFinalHTML(lang, await username()); markup = startKeyboardFor(lang, chat.type); }
    const withVideo = ['show_status', 'show_guest', 'back_start'].includes(data);
    const edited = await safeEdit(chatId, messageId, withVideo ? richForChat(chat.type, html, lang) : rtlRich(lang, html), { reply_markup: markup });
    return edited;
  }
  if (data.startsWith('admin:')) {
    if (!owner(userId) || chat.type !== 'private') return;
    const action = data.slice(6);
    if (action === 'cancelBroadcast') {
      await writeState(adminBroadcastDraftKey(userId), null);
      return safeEdit(chatId, messageId, rtlRich(lang, '<blockquote><h2>Broadcast cancelled</h2><p>No users received this message.</p></blockquote>'), { reply_markup: adminKeyboard(lang) });
    }
    if (action === 'confirmBroadcast') {
      const draftKey = adminBroadcastDraftKey(userId);
      const draft = await readState(draftKey, null);
      const recipients = Array.isArray(draft?.recipients) ? draft.recipients.map(String) : [];
      if (!draft || draft.ownerId !== String(userId) || Date.now() - Number(draft.createdAt || 0) > ADMIN_BROADCAST_DRAFT_TTL || !recipients.length) {
        await writeState(draftKey, null);
        return safeEdit(chatId, messageId, rtlRich(lang, '<blockquote><h2>Confirmation expired</h2><p>No broadcast was started. Please create a new preview.</p></blockquote>'), { reply_markup: adminKeyboard(lang) });
      }
      const priorJob = await readState(ADMIN_BROADCAST_JOB_KEY, null);
      if (broadcastActive(priorJob)) {
        await writeState(draftKey, null);
        return safeEdit(chatId, messageId, rtlRich(lang, '<blockquote><h2>Broadcast already active</h2><p>Track or finish the current broadcast before starting another.</p></blockquote>'), { reply_markup: adminKeyboard(lang) });
      }
      const stamp = Date.now();
      const jobId = `${stamp}-${String(userId)}`;
      await writeState(adminBroadcastRecipientsKey(jobId), recipients);
      await writeState(ADMIN_BROADCAST_JOB_KEY, {
        id: jobId, ownerId: String(userId), status: 'queued',
        sourceChatId: draft.chatId, sourceMessageId: Number(draft.messageId), replyMarkup: draft.replyMarkup || null,
        total: recipients.length, processed: 0, sent: 0, failed: 0,
        progressChatId: String(chatId), progressMessageId: Number(messageId), createdAt: stamp, updatedAt: stamp,
      });
      await writeState(draftKey, null);
      await enqueueBroadcast();
      const html = `<blockquote><h2>Broadcast confirmed</h2><p>Queued for <b>${recipients.length}</b> saved users. Delivery has not started yet.</p><p>Broadcast runs automatically on the server, even if the Mini App is closed. Open the Admin panel anytime to track, pause, or resume.</p></blockquote>`;
      return safeEdit(chatId, messageId, rtlRich(lang, html), { reply_markup: { inline_keyboard: [[{ text: 'Open broadcast progress', web_app: { url: `${MINI_APP_URL}?view=admin` }, style: 'primary', icon_custom_emoji_id: '5212985021870123409' }]] } });
    }
    if (action === 'toggleMaintenance') {
      const settings = await readState(STATE.admin, { maintenance: false });
      settings.maintenance = !settings.maintenance;
      await writeState(STATE.admin, settings);
    } else if (action === 'refresh') {
      await clearAdminAction(userId);
    } else if (['broadcast', 'ban', 'unban'].includes(action)) {
      if (action === 'broadcast' && chat.type !== 'private') {
        const warning = '<blockquote><p>Open the bot in a private chat to use broadcast.</p></blockquote>';
        return safeEdit(chatId, messageId, rtlRich(lang, warning), { reply_markup: adminKeyboard(lang) });
      }
      await setAdminAction(userId, action);
      const prompt = action === 'broadcast' ? t(lang, 'admin.promptBroadcast') : action === 'ban' ? t(lang, 'admin.promptBan') : t(lang, 'admin.promptUnban');
      const heading = action === 'broadcast' ? t(lang, 'admin.btnBroadcast') : action === 'ban' ? t(lang, 'admin.btnBan') : t(lang, 'admin.btnUnban');
      const emoji = action === 'broadcast' ? E.megaphone : action === 'ban' ? E.banned : E.check;
      const html = `<blockquote>\n<h2>${emoji} ${heading}</h2>\n<p>${prompt}</p>\n</blockquote>`;
      return safeEdit(chatId, messageId, rtlRich(lang, html), { reply_markup: { inline_keyboard: [[{ text: t(lang, 'admin.cancel'), callback_data: 'admin:refresh', style: 'danger', icon_custom_emoji_id: PE_IDS.cross }]] } });
    }
    return renderAdmin(chatId, messageId, lang, true, chat.type);
  }
}

export async function onInline(query) {
  if (!query?.id || !query.from) return;
  await trackUser(query.from, 'inline');
  if (await blocked(query)) return api.answerInlineQuery({ inline_query_id: query.id, results: [], cache_time: 0, is_personal: true });
  const lang = await langFor(query.from.id);
  const botName = await username();
  const rawText = cleanText(query.query);
  const text = stripBotMention(rawText, botName);
  const number = extractNumber(text);
  let results;
  if (!rawText) {
    const html = buildInlineHelpHTML(lang, botName);
    results = [{ type: 'article', id: `guide-${Date.now()}`, title: t(lang, 'brand'), description: t(lang, 'errors.sendNumber'), input_message_content: { rich_message: rtlRich(lang, html) }, reply_markup: startKeyboard(lang) }];
  } else if (!number) {
    const html = buildGuideHTML(lang, botName);
    results = [{ type: 'article', id: `guide-${Date.now()}`, title: `${t(lang, 'brand')} — ${t(lang, 'buttons.howToCheck')}`, description: t(lang, 'guide.heading'), input_message_content: { rich_message: rtlRich(lang, html) }, reply_markup: guideKeyboard(lang) }];
  } else {
    const result = await runOne({ chatId: query.from.id, userId: query.from.id, number, from: query.from, lang, group: true, inline: true });
    results = result ? [result] : [];
  }
  return api.answerInlineQuery({ inline_query_id: query.id, results, cache_time: 0, is_personal: true });
}
export async function onGuest(message) {
  if (!message?.guest_query_id) return;
  if (message.from) await trackUser(message.from, 'guest');
  const lang = await langFor(message.from?.id || 0);
  const botName = await username();
  const text = stripBotMention(message.text || '', botName);
  const number = extractNumber(text);
  let article;
  if (!text) {
    article = { type: 'article', id: `guest-guide-${Date.now()}`, title: t(lang, 'brand'), description: t(lang, 'guide.heading'), input_message_content: { rich_message: rtlRich(lang, buildGuideHTML(lang, botName)) }, reply_markup: plainGuideKeyboard(lang) };
  } else if (!number) {
    const html = buildInvalidNumberHTML(lang);
    article = { type: 'article', id: `guest-invalid-${Date.now()}`, title: t(lang, 'errors.invalidNumber'), description: t(lang, 'errors.invalidNumberHint'), input_message_content: { rich_message: rtlRich(lang, html) }, reply_markup: plainGroupResultKeyboard(lang, botName, await cacheResult(html)) };
  } else {
    const result = await runOne({ chatId: message.from?.id || 0, userId: message.from?.id || 0, number, from: message.from, lang, group: true, inline: true, plainKeyboard: true });
    article = result || { type: 'article', id: `guest-empty-${Date.now()}`, title: t(lang, 'errors.failed'), description: t(lang, 'errors.failedHint'), input_message_content: { rich_message: rtlRich(lang, buildFailedHTML(lang)) } };
  }
  return api.answerGuestQuery({ guest_query_id: message.guest_query_id, result: article });
}
export async function onJoinRequest(request) {
  const userId = request?.from?.id, channelId = request?.chat?.id;
  if (userId == null || channelId == null) return;
  const pending = await readState(STATE.pending, {}), key = String(channelId);
  pending[key] = Array.isArray(pending[key]) ? pending[key] : [];
  if (!pending[key].some(id => String(id) === String(userId))) pending[key].push(userId);
  await writeState(STATE.pending, pending);
}
export async function onChatMember(update) {
  const userId = update?.new_chat_member?.user?.id, channelId = update?.chat?.id;
  const status = update?.new_chat_member?.status;
  if (userId == null || channelId == null || !['left', 'kicked'].includes(status)) return;
  const pending = await readState(STATE.pending, {}), key = String(channelId);
  pending[key] = (pending[key] || []).filter(id => String(id) !== String(userId));
  if (!pending[key].length) delete pending[key];
  await writeState(STATE.pending, pending);
}

// TGCloud has no direct documented setMyCommands endpoint in this runtime
// configuration. Keep the original 21-locale command catalog and durably mark
// registration only if the API adapter exposes it; retries are safe otherwise.
export async function registerLocalizedCommands() {
  const prior = await readState(STATE.commands, false);
  if (prior === 'usage-v2') return;
  if (typeof api.setMyCommands !== 'function') return;
  for (const [language, commands] of Object.entries(COMMAND_SETS)) {
    try {
      await api.setMyCommands({ commands: commands.map(([command, description]) => ({ command, description })), ...(language === 'en' ? {} : { language_code: language }) });
    } catch (error) { console.error(`Command registration failed (${language}):`, error?.message || error); return; }
  }
  await writeState(STATE.commands, 'usage-v2');
}
