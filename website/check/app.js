import { COUNTRIES } from './countries.js';
let previewTranslations = null;
async function loadPreviewTranslations() {
  if (!previewTranslations) previewTranslations = await import('./translations.js');
  return previewTranslations;
}

const webApp = window.Telegram?.WebApp;
const telegramLaunchContext = Boolean(webApp && ((typeof webApp.initData === 'string' && webApp.initData.length > 0) || (webApp.platform && webApp.platform !== 'unknown')));
const VENOM_APP_MARKER = 'venom-ban-checker';
const RTL_LANGUAGES = new Set(['ar', 'fa', 'ur']);
const BROWSER_STATUS_API_URL = '/api/status-check';
let lastBrowserCheckAt = 0;
const reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true;
const emojiFiles = {
  diamond: 'json', search: 'json', phone: 'json', banned: 'json', check: 'json',
  cross: 'webm', green: 'json', red: 'json', warn: 'webm', user: 'json',
  robot: 'json', magnify: 'json', pin: 'webm', hourglass: 'webm',
  gear: 'json', bell: 'json', eyes: 'json', eye: 'json', trash: 'json',
  save: 'json', share: 'json', plane: 'json', globe: 'json', chart: 'json',
  crown: 'json', party: 'json', plus: 'json',
};
const emojiFallbacks = {
  diamond: '💠', search: '🔍', phone: '📱', banned: '🚫', check: '✅', cross: '❌',
  green: '🟢', red: '🔴', warn: '⚠️', user: '👤', robot: '🤖', magnify: '🔎', pin: '📌', hourglass: '⏳',
  gear: '⚙️', bell: '🔔', eyes: '👀', eye: '👁', trash: '🗑', save: '💾', share: '📤',
  plane: '✈️', globe: '🌐', chart: '📊', crown: '👑', party: '🎉', plus: '➕',
};
const defaultText = {
  openApp: 'Open App', brand: '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑', accountStatus: 'WhatsApp Account Status',
  banAnalysis: 'WhatsApp Ban Analysis', welcome: 'Check WhatsApp ban status and account details.',
  intro: 'Enter an international number to view verified status and available details.',
  language: 'Language', checker: 'CHECKER', check: 'Check a Number', history: 'Search History',
  checking: 'Checking...', result: 'Check result', field: 'Field', value: 'Value', phone: 'Phone Number',
  country: 'Phone Country', status: 'Ban Status', banned: 'Banned', notBanned: 'Not banned',
  officialWa: 'Official WhatsApp', banType: 'Ban Type', banDate: 'Ban Date', banTime: 'Ban Time',
  violationType: 'Violation Type', violationReason: 'Violation Reason', canAppeal: 'Can Appeal',
  appealStatus: 'Appeal Status', appealCreated: 'Appeal Created', yes: 'Yes', no: 'No',
  empty: 'You have not checked any numbers yet.', date: 'Date', historyStatus: 'Status',
  historyHeading: 'Your Search History', failed: 'Check failed', checkAnother: 'Check another number',
  home: 'Back', phoneHelp: 'Enter the full international number, including + and the country calling code.',
  greeting: 'Hello, {{name}}!', previewKicker: 'PREVIEW', previewTitle: 'You are viewing 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑', previewCopy: 'Enter a number below to see its WhatsApp ban status instantly.', browserKicker: 'IN YOUR BROWSER', browserTitle: 'Check right here, instantly', browserCopy: 'Enter a number below and see its WhatsApp ban status without leaving this page.', rateLimited: 'Too many checks in a short time. Please wait a little and try again.',
  openMainBot: 'Open in 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑', mainBotAutoCheckHint: 'Open the main bot Mini App. The current number will be checked automatically.',
  telegramHint: 'Open this page from the bot in Telegram to run a secure check.',
  failClosed: 'Only verified checker results are shown.', myData: 'My data', refresh: 'Refresh',
  dailyAverageChecks: 'Average checks per day · 7 days', mostCheckedCountry: 'Most checked country',
  topCountriesTitle: 'Top countries by checks', languageDistributionTitle: 'User languages',
  dailyActivityTitle: 'Daily checks · last 7 days', noAnalyticsData: 'No saved check data yet',
  analyticsScope: 'Based on retained check records and saved language preferences.',
  blockedInfo: 'This is not a confirmed ban. The checker reports that the official WhatsApp app is required.',
  unverified: 'The checker could not verify this number, so no status is shown. It may be invalid, not on WhatsApp, or have the wrong country code — check the number and try again.',
  invalidEmpty: 'Enter a phone number first.', invalidTooShort: 'This number is too short. Check the country code and the full number.', invalidTooLong: 'This number is too long. A full international number has at most 15 digits.', invalidCountryCode: 'That country calling code is not valid. Check the code after + and try again.', invalidUsLength: 'This is not a valid US number: after +1 there must be exactly 10 digits.', invalidUsArea: 'This is not a valid US number: the area code cannot start with 0 or 1.', invalidUsExchange: 'This is not a valid US number: the part after the area code cannot start with 0 or 1.', invalidFormat: 'The number format is not correct for its country. Check the country code and digits.',
  totalSearches: 'Total searches', checkedOn: 'Checked on', officialRequired: 'Official WhatsApp required',
  timeZoneUnknown: 'Time zone not provided by checker. The displayed time cannot be converted reliably.',
  settings: 'Settings', shareOnTelegram: 'Share on Telegram', searchCountryOrCode: 'Search country or code', saveResultImage: 'Save result image', searchNumber: 'Search number', searchHistoryByDate: 'Search history by date', exportHistory: 'Export', notifyMeUnbanned: 'Notify me when unbanned',
  unbanNotifications: 'Unban notifications', listeningForUnban: 'Listening for unban', watchingForUnban: 'Watching for unban',
  saveOnDevice: 'Save results on this device',
  clearSavedHistory: 'Clear saved history on this device', copyNumber: 'Copy number', recheck: 'Recheck', copied: 'Copied',
  stop: 'Stop', historyCleared: 'Saved history cleared from this device.', ownerAdminPanel: 'Owner admin panel',
  noNumbersYetAuto: 'No numbers yet. Check a banned number and it will be watched automatically.',
  turnOnThenCheck: 'Turn on unban notifications, then check a banned number to start watching it.',
  notificationsOff: 'Notifications off.', resultsSavedDevice: 'Results will be saved on this device.',
  resultsNotSavedDevice: 'Results will no longer be saved on this device.', stoppedWatching: 'Stopped watching this number.',
  apkPopupKicker: 'ANDROID APP', apkPopupCopy: 'Get the Android app for faster checking and a notification the moment a watched number is unbanned — even when the app is closed.',
  apkPopupDownload: 'Download Android App', apkPopupLater: 'Not now', apkPopupClose: 'Close',
  apkPopupNote: 'Free · Android 7.0 and above. If Android asks, tap More details, then Install anyway. Keep Play Protect on.',
  appStatsTitle: 'App updates',
  appVersionDistribution: 'App versions', latestVersionLabel: 'Latest version',
  onLatestVersion: 'On latest version',
  appStatsNote: 'Version counts cover {{devices}} known app devices.',
  appDevicesLabel: 'app devices', noAppStats: 'No app data yet.',
};
let text = { ...defaultText };
let appData = null;
let selectedLanguage = 'en';
let localeTag = navigator.language || 'en';
let lastResult = null;
let lastErrorKey = null;
let lastErrorParams = {};
let lastInlineNoteKey = null;
let lastHistoryTotal = 0;
let lastAdminUsers = null;
let lastAdminDetails = null;
let lastCheckedAt = null;
let appMode = 'preview';
let selectedStatsDays = 7;
let watchState = { notifyUnban: false, watches: [] };
const BROWSER_HISTORY_KEY = 'venom_browser_history_v1';
const BROWSER_HISTORY_TOTAL_KEY = 'venom_browser_history_total';
function loadBrowserHistoryTotal(entries) { try { return Math.max(Number(localStorage.getItem(BROWSER_HISTORY_TOTAL_KEY)||0), entries?.length||0); } catch { return entries?.length||0; } }
const BROWSER_SAVE_KEY = 'venom_browser_save_results';
function browserSaveEnabled() {
  try { return localStorage.getItem(BROWSER_SAVE_KEY) !== 'off'; } catch { return true; }
}
function loadBrowserHistory() {
  try {
    const raw = JSON.parse(localStorage.getItem(BROWSER_HISTORY_KEY) || '[]');
    return Array.isArray(raw) ? raw.filter(e => e && e.number) : [];
  } catch { return []; }
}
function saveBrowserResult(payload) {
  if (!browserSaveEnabled()) return;
  const status = String(payload?.result?.status || '').toLowerCase();
  const entry = {
    number: String(payload.phone || '').replace(/^\+/, ''),
    status: status === 'banned' ? 'banned' : status === 'blocked' ? 'blocked' : 'not_banned',
    checkedAt: Date.now(),
  };
  if (!entry.number) return;
  try {
    const prev = loadBrowserHistory(); const next = [entry, ...prev].slice(0, 500); try { localStorage.setItem(BROWSER_HISTORY_TOTAL_KEY, String(loadBrowserHistoryTotal(prev)+1)); } catch {}
    localStorage.setItem(BROWSER_HISTORY_KEY, JSON.stringify(next));
  } catch {}
  renderHistory(loadBrowserHistory(), loadBrowserHistoryTotal(loadBrowserHistory()));
}
async function copyText(value, button) {
  const textValue = String(value || '');
  try { await navigator.clipboard.writeText(textValue); }
  catch {
    const area = document.createElement('textarea');
    area.value = textValue; area.style.position = 'fixed'; area.style.opacity = '0';
    document.body.append(area); area.select();
    try { document.execCommand('copy'); } catch {}
    area.remove();
  }
  if (button) {
    const original = button.textContent;
    button.textContent = `${text.copied || 'Copied'} ✓`;
    setTimeout(() => { button.textContent = original; }, 1400);
  }
  try { webApp?.HapticFeedback?.notificationOccurred?.('success'); } catch {}
}

let lottiePromise = null;
const emojiDataCache = new Map();
function ensureLottie() {
  if (window.lottie) return Promise.resolve();
  if (!lottiePromise) {
    lottiePromise = new Promise(resolve => {
      const script = document.createElement('script');
      script.src = '/vendor/lottie.min.js';
      script.async = true;
      script.onload = () => resolve();
      script.onerror = () => resolve();
      document.head.append(script);
    });
  }
  return lottiePromise;
}

function renderEmoji(name, target) {
  if (!target) return;
  target.replaceChildren();
  const fallback = emojiFallbacks[name] || '✨';
  const extension = emojiFiles[name];
  if (extension === 'webm') {
    const video = document.createElement('video');
    video.src = `/assets/emoji-${name}.webm`;
    video.autoplay = !reducedMotion;
    video.loop = true;
    video.muted = true;
    video.playsInline = true;
    video.style.width = '100%';
    video.style.height = '100%';
    video.style.objectFit = 'contain';
    video.setAttribute('aria-hidden', 'true');
    video.addEventListener('error', () => { target.textContent = ''; }, { once: true });
    target.append(video);
    return;
  }
  if (extension === 'json') {
    // No raw emoji flash: keep the reserved space empty until the premium
    // animation is ready, then show it directly.
    target.textContent = '';
    if (!emojiDataCache.has(name)) {
      emojiDataCache.set(name, fetch(`/assets/emoji-${name}.json`, { cache: 'force-cache' })
        .then(response => { if (!response.ok) throw new Error('asset_unavailable'); return response.json(); }));
    }
    ensureLottie().then(() => emojiDataCache.get(name))
      .then(animationData => {
        if (!target.isConnected || !window.lottie) return;
        target.replaceChildren();
        target._emojiAnimation = window.lottie.loadAnimation({
          container: target, renderer: 'svg', loop: !reducedMotion, autoplay: true,
          animationData, rendererSettings: { preserveAspectRatio: 'xMidYMid meet', progressiveLoad: true },
        });
      })
      .catch(() => { target.textContent = ''; });
    return;
  }
  target.textContent = fallback;
}

function applyTheme() {
  const root = document.documentElement;
  let choice = 'auto';
  try { choice = localStorage.getItem('venom_theme') || 'auto'; } catch {}
  if (['gold','emerald','royal','rose'].includes(choice)) { choice = 'dark'; try { localStorage.setItem('venom_theme','dark'); } catch {} }
  if (!['auto','light','dark'].includes(choice)) choice = 'auto';
  const telegramScheme = webApp?.colorScheme === 'light' ? 'light' : 'dark';
  const mode = choice === 'auto' ? telegramScheme : (choice === 'light' ? 'light' : 'dark');
  const palettes = {
    light: { bg:'#edf3f5', surface:'#ffffff', raised:'#f4f8f9', text:'#0c1e2b', muted:'#52707e', border:'rgba(13,54,66,.13)', accent:'#0f766e', blue:'#0369a1', onAccent:'#ffffff' },
    dark: { bg:'#050e13', surface:'#0b1921', raised:'#12242f', text:'#f2f8fa', muted:'#9db5bf', border:'rgba(125,211,215,.15)', accent:'#2dd4bf', blue:'#38bdf8', onAccent:'#03211e' },
  };
  const palette = { ...(palettes[choice] || palettes[mode]) };
  let headerColor = palette.bg;
  if (choice === 'auto' && webApp?.themeParams && Object.keys(webApp.themeParams).length) {
    const t = webApp.themeParams;
    if (t.bg_color) palette.bg = t.bg_color;
    if (t.secondary_bg_color) palette.surface = t.secondary_bg_color;
    if (t.section_bg_color) palette.raised = t.section_bg_color;
    else if (t.secondary_bg_color) palette.raised = t.secondary_bg_color;
    if (t.text_color) palette.text = t.text_color;
    if (t.subtitle_text_color || t.hint_color) palette.muted = t.subtitle_text_color || t.hint_color;
    if (t.button_color) palette.accent = t.button_color;
    if (t.button_text_color) palette.onAccent = t.button_text_color;
    if (t.link_color) palette.blue = t.link_color;
    if (t.section_separator_color) palette.border = t.section_separator_color;
    headerColor = t.header_bg_color || palette.bg;
  }
  document.body.dataset.themeMode = mode;
  document.body.dataset.themeChoice = choice;
  root.style.colorScheme = mode;
  root.style.setProperty('--app-bg', palette.bg);
  root.style.setProperty('--app-surface', palette.surface);
  root.style.setProperty('--app-surface-raised', palette.raised);
  root.style.setProperty('--app-text', palette.text);
  root.style.setProperty('--app-muted', palette.muted);
  root.style.setProperty('--app-border', palette.border);
  root.style.setProperty('--app-accent', palette.accent);
  root.style.setProperty('--app-blue', palette.blue);
  root.style.setProperty('--app-on-accent', palette.onAccent || (mode === 'light' ? '#ffffff' : '#04211e'));
  document.body.style.background = palette.bg;
  document.body.style.color = palette.text;
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', palette.bg);
  try { webApp?.setHeaderColor?.(headerColor); } catch {}
  try { webApp?.setBackgroundColor?.(palette.bg); } catch {}
  try { webApp?.setBottomBarColor?.(palette.bg); } catch {}
  for (const btn of document.querySelectorAll('[data-theme-choice]')) {
    btn.classList.toggle('active', btn.dataset.themeChoice === choice);
  }
  for (const btn of document.querySelectorAll('[data-theme-toggle]')) {
    const next = mode === 'dark' ? 'light' : 'dark';
    btn.dataset.nextTheme = next;
    btn.setAttribute('aria-label', `Switch to ${next} theme`);
    btn.setAttribute('title', `Switch to ${next} theme`);
    btn.setAttribute('aria-pressed', mode === 'dark' ? 'true' : 'false');
  }
}
function setTheme() { applyTheme(); }
function saveThemeChoice(choice, source='user') {
  if (['gold','emerald','royal','rose'].includes(choice)) choice = 'dark';
  if (!['auto','light','dark'].includes(choice)) return;
  const updatedAt = Date.now();
  try {
    localStorage.setItem('venom_theme', choice);
    localStorage.setItem('venom_theme_updated_at', String(updatedAt));
    const hint = JSON.parse(localStorage.getItem('venom_tg_profile_hint') || 'null');
    if (hint) localStorage.setItem('venom_tg_profile_hint', JSON.stringify({ ...hint, theme: choice, themeUpdatedAt: updatedAt }));
  } catch {}
  applyTheme();
  window.dispatchEvent(new CustomEvent('venom:theme-changed', { detail: { theme: choice, updatedAt, source } }));
}
window.addEventListener('venom:apply-theme', event => {
  let choice = event.detail?.theme;
  if (['gold','emerald','royal','rose'].includes(choice)) choice = 'dark';
  if (!['auto','light','dark'].includes(choice)) return;
  try {
    localStorage.setItem('venom_theme', choice);
    if (event.detail.updatedAt) localStorage.setItem('venom_theme_updated_at', String(event.detail.updatedAt));
  } catch {}
  applyTheme();
});
document.addEventListener('click', event => {
  const themeToggle = event.target.closest('[data-theme-toggle]');
  if (themeToggle) {
    saveThemeChoice(themeToggle.dataset.nextTheme || (document.body.dataset.themeMode === 'dark' ? 'light' : 'dark'));
    return;
  }
  const themeBtn = event.target.closest('[data-theme-choice]');
  if (themeBtn) {
    saveThemeChoice(themeBtn.dataset.themeChoice);
    return;
  }
  const accentBtn = event.target.closest('[data-accent]');
  if (accentBtn) {
    try { localStorage.setItem('venom_accent', accentBtn.dataset.accent); } catch {}
    applyTheme();
  }
});
try { webApp?.onEvent?.('themeChanged', applyTheme); } catch {}
for (const btn of document.querySelectorAll('[data-accent]')) {
  btn.addEventListener('click', () => {
    try { localStorage.setItem('venom_accent', btn.getAttribute('data-accent')); } catch {}
    applyTheme();
  });
}

applyTheme();

for (const target of document.querySelectorAll('[data-emoji]')) renderEmoji(target.dataset.emoji, target);

const avatar = document.querySelector('.bot-avatar');
avatar?.addEventListener('error', () => {
  avatar.hidden = true;
  const fallback = document.getElementById('avatar-fallback');
  if (fallback) { fallback.style.display = 'grid'; renderEmoji('diamond', fallback); }
}, { once: true });

const form = document.getElementById('phone-form');
const numberInput = document.getElementById('phone-number');
const submitButton = document.getElementById('submit-button');
const submitLabel = document.getElementById('submit-label');
const inlineNote = document.getElementById('inline-note');
const checkingState = document.getElementById('checking-state');
const resultCard = document.getElementById('result-card');
const previewCard = document.getElementById('preview-card');
const openMainBotLink = document.getElementById('open-main-bot-link');
const telegramCta = document.getElementById('telegram-cta');
const telegramCtaLink = document.getElementById('telegram-cta-link');
const settingsOpen = document.getElementById('settings-open');
const settingsView = document.getElementById('settings-view');
const settingsBack = document.getElementById('settings-back');
const notifyToggle = document.getElementById('notify-toggle');
const saveToggle = document.getElementById('save-toggle');
const watchListEl = document.getElementById('watch-list');
const watchButton = document.getElementById('watch-button');
const watchButtonLabel = document.getElementById('watch-button-label');
const settingsNote = document.getElementById('settings-note');
const shareButton = document.getElementById('share-button');
const memberRetryButton = document.getElementById('member-retry');
const homeView = document.getElementById('home-view');
const historyView = document.getElementById('history-view');
const statsView = document.getElementById('stats-view');
const adminView = document.getElementById('admin-view');
const adminUsersView = document.getElementById('admin-users-view');
const historyCard = historyView;
const historyList = document.getElementById('history-list');
const historyToggle = document.getElementById('history-toggle');
const historyBack = document.getElementById('history-back');
const statsOpen = document.getElementById('stats-open');
const statsBack = document.getElementById('stats-back');
const statsRefreshButton = document.getElementById('stats-refresh');
const statsRangeButtons = [...document.querySelectorAll('[data-stats-range]')];
const statsUpdatedLabel = document.getElementById('stats-updated');
const adminOpen = document.getElementById('admin-open');
const adminBack = document.getElementById('admin-back');
const adminUsersOpen = document.getElementById('admin-users-open');
const adminUsersBack = document.getElementById('admin-users-back');
const adminFeedback = document.getElementById('admin-feedback');
const adminUsersFeedback = document.getElementById('admin-users-feedback');
const adminUserId = document.getElementById('admin-user-id');
const adminUserReason = document.getElementById('admin-user-reason');
const adminUserSearch = document.getElementById('admin-user-search');
const adminUsersSummary = document.getElementById('admin-users-summary');
const adminUsersList = document.getElementById('admin-users-list');
const adminUsersSearchButton = document.getElementById('admin-users-search-button');
const adminUsersLoadMore = document.getElementById('admin-users-load-more');
const adminUserDetails = document.getElementById('admin-user-details');
const adminUserDetailTitle = document.getElementById('admin-user-detail-title');
const adminUserProfile = document.getElementById('admin-user-profile');
const adminSelectedUserReason = document.getElementById('admin-selected-user-reason');
const adminUserHistorySummary = document.getElementById('admin-user-history-summary');
const adminUserHistory = document.getElementById('admin-user-history');
const adminUserHistoryMore = document.getElementById('admin-user-history-more');
const adminMaintenanceState = document.getElementById('admin-maintenance-state');
const adminMaintenanceToggle = document.getElementById('admin-maintenance-toggle');
const adminMaintenanceLabel = document.getElementById('admin-maintenance-label');
const adminBroadcastState = document.getElementById('admin-broadcast-state');
const adminBroadcastSent = document.getElementById('admin-broadcast-sent');
const adminBroadcastFailed = document.getElementById('admin-broadcast-failed');
const adminBroadcastTotal = document.getElementById('admin-broadcast-total');
const adminBroadcastProgress = document.getElementById('admin-broadcast-progress');
const adminBroadcastNote = document.getElementById('admin-broadcast-note');
const adminBroadcastStart = document.getElementById('admin-broadcast-start');
const adminBroadcastStartLabel = document.getElementById('admin-broadcast-start-label');
const adminBroadcastPause = document.getElementById('admin-broadcast-pause');
const adminBroadcastCancel = document.getElementById('admin-broadcast-cancel');
const adminBroadcastRefresh = document.getElementById('admin-broadcast-refresh');
let lastAppStats = null;

let statsRefreshedAt = 0;
let broadcastLoopActive = false;
let broadcastStopRequested = false;
let launchCheckHandled = false;
let lastAdminStatus = null;
let adminDirectoryRequestId = 0;
let adminDirectoryOffset = 0;
let adminLoadedQuery = '';
let adminHistoryRequestId = 0;
let adminHistoryNextOffset = 0;
let selectedAdminUserId = null;
let adminSearchTimer = null;

function serverlessCall(name, payload = {}) {
  return new Promise((resolve, reject) => {
    const call = webApp?.Serverless?.call;
    if (typeof call !== 'function') {
      reject({ message: 'Open this Mini App from Telegram.', parameters: { code: 'TELEGRAM_USER_REQUIRED' } });
      return;
    }
    let settled = false;
    const timer = setTimeout(() => {
      settled = true;
      reject({ message: 'Mini App request timed out.', parameters: { code: 'ENDPOINT_TIMEOUT' } });
    }, 12_000);
    try {
      call.call(webApp.Serverless, name, payload, (error, result) => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        error ? reject(error) : resolve(result);
      });
    } catch (error) { settled = true; clearTimeout(timer); reject(error); }
  });
}

function getLaunchCheckNumber() {
  const params = new URLSearchParams(window.location.search);
  const startParam = String(webApp?.initDataUnsafe?.start_param || params.get('tgWebAppStartParam') || params.get('startapp') || '');
  const startMatch = /^check_(\d{7,15})$/.exec(startParam);
  const queryDigits = String(params.get('check') || '').replace(/\D/g, '');
  const digits = startMatch?.[1] || queryDigits;
  if (!/^\d{7,15}$/.test(digits)) return null;
  params.delete('check');
  params.delete('startapp');
  params.delete('tgWebAppStartParam');
  const cleaned = new URL(window.location.href);
  cleaned.search = params.toString();
  window.history.replaceState(null, '', `${cleaned.pathname}${cleaned.search}${cleaned.hash}`);
  return `+${digits}`;
}

function updateMainBotLink() {
  if (!openMainBotLink) return;
  const number = String(numberInput?.value || lastResult?.phone || '');
  const digits = number.replace(/\D/g, '');
  const directMiniAppUrl = 'https://t.me/venom_mod_bot/check';
  const startParam = /^\d{7,15}$/.test(digits) ? `check_${digits}` : '';
  // The /check deep link opens this Mini App under the main 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 bot, including
  // when this preview was launched from another bot or a browser.
  openMainBotLink.href = startParam
    ? `${directMiniAppUrl}?startapp=${encodeURIComponent(startParam)}`
    : directMiniAppUrl;
  if (telegramCtaLink) telegramCtaLink.href = openMainBotLink.href;
}

function applyTranslations() {
  document.documentElement.lang = selectedLanguage;
  document.documentElement.dir = appData?.rtl ? 'rtl' : 'ltr';
  for (const node of document.querySelectorAll('[data-i18n]')) {
    const key = node.dataset.i18n;
    if (text[key]) node.textContent = text[key];
  }
  for (const node of document.querySelectorAll('[data-i18n-placeholder]')) {
    const key = node.dataset.i18nPlaceholder;
    if (text[key]) { node.placeholder = text[key]; node.setAttribute('aria-label', text[key]); }
  }
  for (const node of document.querySelectorAll('[data-i18n-aria]')) {
    const key = node.dataset.i18nAria;
    if (text[key]) node.setAttribute('aria-label', text[key]);
  }
  for (const node of document.querySelectorAll('[data-i18n-title]')) {
    const key = node.dataset.i18nTitle;
    if (text[key]) node.title = text[key];
  }
  const selector = document.getElementById('language-select');
  selector.setAttribute('aria-label', text.language);
  selector.closest('.language-control')?.setAttribute('aria-label', text.language);
  document.querySelector('.check-card')?.setAttribute('aria-label', text.check);
  historyCard.setAttribute('aria-label', text.history);
  historyBack.setAttribute('aria-label', text.home);
  statsBack.setAttribute('aria-label', text.home);
  adminBack.setAttribute('aria-label', text.home);
  statsRefreshButton.setAttribute('aria-label', text.refresh);
  statsRefreshButton.title = text.refresh;
  if (avatar) avatar.alt = text.brand;
  const greeting = document.getElementById('hero-title');
  if (greeting && appData?.greetingName) greeting.textContent = text.greeting.replace('{{name}}', appData.greetingName);
  document.title = `${text.accountStatus} · ${text.brand}`;
  if (typeof rerenderDynamic === 'function') rerenderDynamic();
}

function fillTemplate(template, values = {}) {
  return String(template || '').replace(/\{\{(\w+)\}\}/g, (_, k) => values[k] ?? '');
}
let rerenderingDynamic = false;
function rerenderDynamic() {
  if (rerenderingDynamic || typeof renderHistory !== 'function') return;
  rerenderingDynamic = true;
  try {
    if (submitLabel && !submitButton?.disabled) submitLabel.textContent = text.check;
    if (lastResult && !resultCard.hidden) showResult(lastResult, { scroll: false, preserveTimestamp: true });
    else if (lastErrorKey && !resultCard.hidden) setErrorCard(fillTemplate(text[lastErrorKey] || text.unverified, lastErrorParams), lastErrorKey, false, lastErrorParams);
    if (lastInlineNoteKey) inlineNote.textContent = fillTemplate(text[lastInlineNoteKey] || '', lastErrorParams);
    if (typeof lastHistoryEntries !== 'undefined') renderHistory(lastHistoryEntries, lastHistoryTotal);
    if (appData?.liveStats) renderLiveStats(appData.liveStats);
    renderSettings();
    updateWatchButton();
    if (lastAdminStatus) renderAdminStatus(lastAdminStatus);
    if (lastAppStats) renderAdminAppStats(lastAppStats);
    if (lastAdminUsers) {
      renderAdminUserList(lastAdminUsers.users || [], false);
      const total = new Intl.NumberFormat(localeTag).format(Number(lastAdminUsers.total) || 0);
      adminUsersSummary.textContent = lastAdminUsers.query
        ? fillTemplate(text.savedUsersMatching, { total, query: lastAdminUsers.query })
        : fillTemplate(text.savedUsersCount, { total });
      if (!lastAdminUsers.users?.length) {
        const empty = document.createElement('p');
        empty.className = 'admin-user-empty';
        empty.textContent = lastAdminUsers.query ? text.noUsersMatch : text.noSavedUsers;
        adminUsersList.append(empty);
      }
    }
    if (lastAdminDetails && !adminUserDetails.hidden) renderAdminUserDetails(lastAdminDetails, false);
    if (typeof renderCountries === 'function' && countryPanel && !countryPanel.hidden) renderCountries(countrySearch.value);
  } catch {}
  rerenderingDynamic = false;
}
function showView(view, { updateLocation = true } = {}) {
  const showHistory = view === 'history';
  const showStats = view === 'stats';
  const showSettings = view === 'settings';
  const showAdmin = view === 'admin' && appData?.isAdmin === true;
  const showAdminUsers = view === 'admin-users' && appData?.isAdmin === true;
  homeView.hidden = showHistory || showStats || showSettings || showAdmin || showAdminUsers;
  settingsView.hidden = !showSettings;
  historyView.hidden = !showHistory;
  statsView.hidden = !showStats;
  adminView.hidden = !showAdmin;
  adminUsersView.hidden = !showAdminUsers;
  adminUsersOpen.setAttribute('aria-expanded', String(showAdminUsers));
  if (updateLocation) {
    const url = new URL(window.location.href);
    if (showHistory || showStats || showSettings || showAdmin || showAdminUsers) url.searchParams.set('view', view);
    else url.searchParams.delete('view');
    window.history.replaceState(null, '', `${url.pathname}${url.search}${url.hash}`);
  }
  try {
    if (showHistory || showStats || showSettings || showAdmin || showAdminUsers) webApp?.BackButton?.show?.();
    else webApp?.BackButton?.hide?.();
  } catch {}
  window.scrollTo({ top: 0, behavior: reducedMotion ? 'auto' : 'smooth' });
}

function renderAdminStatus(status = {}) {
  const numberFormat = new Intl.NumberFormat(localeTag);
  const setNumber = (id, value) => {
    const number = Number(value);
    document.getElementById(id).textContent = Number.isFinite(number) && number >= 0 ? numberFormat.format(number) : '—';
  };
  setNumber('admin-total-users', status.userCount);
  setNumber('admin-total-checks', status.totalChecks);
  setNumber('admin-banned-users', status.bannedUserCount);
  const directoryCount = document.getElementById('admin-directory-count');
  if (directoryCount) directoryCount.textContent = numberFormat.format(Math.max(0, Number(status.userCount) || 0));
  const maintenance = Boolean(status.maintenance);
  adminMaintenanceState.textContent = maintenance ? text.maintenanceOn : text.maintenanceOff;
  adminMaintenanceState.dataset.state = maintenance ? 'on' : 'off';
  adminMaintenanceLabel.textContent = maintenance ? text.disableMaintenance : text.enableMaintenance;
  adminMaintenanceToggle.dataset.variant = maintenance ? 'success' : 'danger';
  const job = status.broadcast || { status: 'none' };
  const state = String(job.status || 'none');
  const labels = { none: text.noBroadcast, queued: text.broadcastQueued, running: text.broadcastRunning, paused: text.broadcastPausedState, complete: text.broadcastCompleteState, cancelled: text.broadcastCancelledState };
  adminBroadcastState.textContent = labels[state] || state.toUpperCase();
  adminBroadcastState.dataset.state = state;
  const sent = Math.max(0, Number(job.sent) || 0);
  const failed = Math.max(0, Number(job.failed) || 0);
  const total = Math.max(0, Number(job.total) || 0);
  const processed = Math.max(0, Number(job.processed) || 0);
  adminBroadcastSent.textContent = numberFormat.format(sent);
  adminBroadcastFailed.textContent = numberFormat.format(failed);
  adminBroadcastTotal.textContent = `${numberFormat.format(processed)} / ${numberFormat.format(total)}`;
  const percent = total ? Math.min(100, Math.floor((processed / total) * 100)) : 0;
  adminBroadcastProgress.style.width = `${percent}%`;
  adminBroadcastProgress.parentElement?.setAttribute('aria-valuenow', String(percent));
  adminBroadcastNote.textContent = state === 'none' ? text.broadcastNoteNone
    : state === 'complete' ? text.broadcastNoteComplete
      : state === 'cancelled' ? (job.busy ? text.broadcastNoteBusy : fillTemplate(text.broadcastNoteCancelled, { processed: numberFormat.format(processed), total: numberFormat.format(total) }))
        : state === 'paused' ? (job.busy ? text.broadcastNoteBusy : text.broadcastNotePaused)
          : state === 'queued' ? text.broadcastNoteQueued
            : fillTemplate(text.broadcastNoteRunning, { processed: numberFormat.format(processed), total: numberFormat.format(total) });
  const active = ['queued', 'running', 'paused'].includes(state);
  adminBroadcastStart.hidden = !active;
  adminBroadcastStart.disabled = broadcastLoopActive || job.busy === true;
  adminBroadcastStartLabel.textContent = state === 'queued' ? text.startDelivery : text.resumeDelivery;
  adminBroadcastStart.dataset.variant = 'success';
  adminBroadcastPause.hidden = state !== 'running';
  adminBroadcastPause.disabled = false;
  adminBroadcastCancel.hidden = !active;
}

function renderAdminAppStats(stats = {}) {
  const numberFormat = new Intl.NumberFormat(localeTag);
  const percentFormat = new Intl.NumberFormat(localeTag, { maximumFractionDigits: 1 });
  const setText = (id, value) => {
    const node = document.getElementById(id);
    if (node) node.textContent = value;
  };
  setText('admin-app-latest', stats.latestVersion
    ? `${text.latestVersionLabel} ${stats.latestVersion}` : '—');
  setText('admin-app-on-latest', stats.latestVersion
    ? `${numberFormat.format(Number(stats.onLatestDevices) || 0)} · ${percentFormat.format(Number(stats.onLatestPercent) || 0)}%`
    : '—');
  const list = document.getElementById('admin-app-versions');
  if (list) {
    list.replaceChildren();
    const versions = Array.isArray(stats.versions) ? stats.versions : [];
    if (!versions.length) {
      const empty = document.createElement('p');
      empty.className = 'admin-app-versions-empty';
      empty.textContent = text.noAppStats;
      list.append(empty);
    }
    for (const entry of versions) {
      const row = document.createElement('div');
      row.className = 'admin-app-version-row';
      if (entry.version === stats.latestVersion) row.dataset.latest = 'true';
      const label = document.createElement('span');
      label.className = 'admin-app-version-label';
      label.dir = 'ltr';
      label.textContent = entry.version === 'unknown' ? text.unknown : entry.version;
      const track = document.createElement('span');
      track.className = 'admin-app-version-track';
      const fill = document.createElement('span');
      fill.className = 'admin-app-version-fill';
      fill.style.width = `${Math.min(100, Math.max(0, Number(entry.percent) || 0))}%`;
      track.append(fill);
      const value = document.createElement('strong');
      value.textContent = `${numberFormat.format(Number(entry.devices) || 0)} ${text.appDevicesLabel} · ${percentFormat.format(Number(entry.percent) || 0)}%`;
      row.append(label, track, value);
      list.append(row);
    }
  }
  const note = document.getElementById('admin-app-stats-note');
  if (note) {
    const parts = [fillTemplate(text.appStatsNote, {
      devices: numberFormat.format(Number(stats.registryDevices) || 0),
    })];
    note.textContent = parts.join(' ');
  }
}

async function refreshAdminAppStats() {
  if (appMode !== 'member' || appData?.isAdmin !== true) return;
  try {
    const result = await serverlessCall('adminControl', { action: 'appStats' });
    if (result?.appStats) {
      lastAppStats = result.appStats;
      renderAdminAppStats(lastAppStats);
    }
  } catch {}
}

async function refreshAdminStatus() {
  if (appMode !== 'member' || appData?.isAdmin !== true) return null;
  try {
    const status = await serverlessCall('adminControl', { action: 'status' });
    lastAdminStatus = status;
    renderAdminStatus(status);
    void refreshAdminAppStats();
    return status;
  } catch (error) {
    adminFeedback.textContent = text.adminStatusLoadFailed;
    return null;
  }
}

function formatStoredValue(value) {
  if (value === undefined || value === null || value === '') return '—';
  if (typeof value === 'object') {
    try { return JSON.stringify(value); } catch { return String(value); }
  }
  return String(value);
}

function addAdminUserDataRow(label, value) {
  const row = document.createElement('div');
  row.className = 'admin-user-data-row';
  const key = document.createElement('span');
  key.className = 'admin-user-data-key';
  key.textContent = label;
  const detail = document.createElement('span');
  detail.className = 'admin-user-data-value';
  detail.textContent = formatStoredValue(value);
  row.append(key, detail);
  adminUserProfile.append(row);
}

function userLanguageDisplay(code, fallback) {
  const normalized = String(code || '').split(/[-_]/)[0].toLowerCase();
  if (!normalized) return fallback || '—';
  try { return new Intl.DisplayNames([localeTag], { type: 'language' }).of(normalized) || fallback || normalized; }
  catch { return fallback || normalized; }
}

function renderAdminUserList(users, append = false) {
  if (!append) adminUsersList.replaceChildren();
  for (const user of users) {
    const button = document.createElement('button');
    button.className = 'admin-user-result';
    button.type = 'button';
    button.dataset.userId = String(user.id);
    button.dataset.selected = String(selectedAdminUserId === String(user.id));
    const listItem = document.createElement('article');
    listItem.setAttribute('role', 'listitem');
    const icon = document.createElement('span');
    icon.className = 'mini-emoji admin-user-result-icon';
    renderEmoji('user', icon);
    const copy = document.createElement('span');
    copy.className = 'admin-user-result-copy';
    const name = document.createElement('strong');
    name.textContent = user.name || text.unknown;
    const handle = document.createElement('span');
    handle.className = 'admin-user-result-handle';
    handle.textContent = user.username ? `@${String(user.username).replace(/^@/, '')}` : '—';
    const metadata = document.createElement('span');
    metadata.className = 'admin-user-result-meta';
    metadata.textContent = `ID ${user.id} · ${userLanguageDisplay(user.languageCode, user.languageName)} (${user.languageCode}) · ${new Intl.NumberFormat(localeTag).format(user.searchCount || 0)} ${text.searchesLabel}`;
    copy.append(name, handle, metadata);
    const badge = document.createElement('span');
    badge.className = 'admin-user-access-badge';
    badge.dataset.state = user.banned ? 'banned' : 'active';
    badge.textContent = user.banned ? text.bannedBadge : text.activeBadge;
    button.append(icon, copy, badge);
    button.addEventListener('click', () => { void loadAdminUserDetails(String(user.id), 0, false); });
    listItem.append(button);
    adminUsersList.append(listItem);
  }
}

async function loadAdminUsers(append = false) {
  if (appMode !== 'member' || appData?.isAdmin !== true) return;
  const query = String(adminUserSearch.value || '').trim();
  if (append && query !== adminLoadedQuery) return loadAdminUsers(false);
  const offset = append ? adminDirectoryOffset : 0;
  const requestId = ++adminDirectoryRequestId;
  adminUsersSearchButton.disabled = true;
  if (!append) {
    adminUsersFeedback.textContent = '';
    adminUsersList.replaceChildren();
    adminUsersLoadMore.hidden = true;
    adminUsersSummary.textContent = text.searchingSavedUsers;
  }
  try {
    const result = await serverlessCall('adminControl', { action: 'searchUsers', query, offset });
    if (requestId !== adminDirectoryRequestId || query !== String(adminUserSearch.value || '').trim()) return;
    renderAdminUserList(result.users || [], append);
    adminDirectoryOffset = offset + (result.users || []).length;
    adminLoadedQuery = query;
    lastAdminUsers = { users: append && lastAdminUsers ? [...lastAdminUsers.users, ...(result.users || [])] : (result.users || []), total: result.total, query };
    const total = new Intl.NumberFormat(localeTag).format(Number(result.total) || 0);
    adminUsersSummary.textContent = query
      ? fillTemplate(text.savedUsersMatching, { total, query })
      : fillTemplate(text.savedUsersCount, { total });
    adminUsersLoadMore.hidden = result.hasMore !== true;
    if (!result.users?.length && !append) {
      const empty = document.createElement('p');
      empty.className = 'admin-user-empty';
      empty.textContent = query ? text.noUsersMatch : text.noSavedUsers;
      adminUsersList.append(empty);
    }
  } catch (error) {
    if (requestId === adminDirectoryRequestId) {
      adminUsersSummary.textContent = text.userDirectoryLoadFailed;
      adminUsersFeedback.textContent = text.userDirectoryLoadFailed;
    }
  } finally {
    if (requestId === adminDirectoryRequestId) adminUsersSearchButton.disabled = false;
  }
}

function renderAdminUserDetails(data, appendHistory = false) {
  const user = data.user || {};
  const profile = user.profile && typeof user.profile === 'object' ? user.profile : {};
  adminUserDetails.hidden = false;
  adminUserDetailTitle.textContent = `${user.name || text.unknown} · ${user.id || ''}`;
  if (!appendHistory) {
    adminUserProfile.replaceChildren();
    addAdminUserDataRow(text.nameLabel, user.name);
    addAdminUserDataRow(text.telegramUserId, user.id);
    addAdminUserDataRow(text.usernameLabel, user.username ? `@${String(user.username).replace(/^@/, '')}` : '—');
    addAdminUserDataRow(text.language, userLanguageDisplay(user.language?.code, user.language?.name));
    addAdminUserDataRow(text.languageCodeLabel, user.language?.code);
    addAdminUserDataRow(text.totalSearches, new Intl.NumberFormat(localeTag).format(user.searchCount || 0));
    addAdminUserDataRow(text.accessStatus, user.banned ? text.banned : text.activeStatus);
    addAdminUserDataRow(text.banReason, user.banReason || '—');
    addAdminUserDataRow(text.recordCreated, formatLocalTime(user.createdAt) || '—');
    addAdminUserDataRow(text.profileUpdated, formatLocalTime(user.updatedAt) || '—');
    const builtInFields = new Set(['id', 'name', 'username', 'language', 'detectedlanguage', 'first_name', 'last_name']);
    for (const [key, value] of Object.entries(profile)) {
      if (!builtInFields.has(key.toLowerCase())) addAdminUserDataRow(humanize(key), value);
    }
    adminSelectedUserReason.value = user.banReason || '';
    adminUserHistory.replaceChildren();
  }

  const history = Array.isArray(data.history) ? data.history : [];
  for (const entry of history) {
    const row = document.createElement('article');
    row.className = 'admin-user-history-row';
    row.setAttribute('role', 'listitem');
    const number = document.createElement('strong');
    number.textContent = entry.number ? `+${String(entry.number).replace(/^\+/, '')}` : '—';
    const timestamp = document.createElement('time');
    const parsed = parseTimestamp(entry.checkedAt);
    if (parsed) timestamp.dateTime = parsed.date.toISOString();
    timestamp.textContent = formatLocalTime(entry.checkedAt) || '—';
    const status = historyStatus(entry.status);
    const badge = document.createElement('span');
    badge.className = 'history-state';
    badge.dataset.state = status.state;
    badge.textContent = status.label;
    row.append(number, timestamp, badge);
    adminUserHistory.append(row);
  }
  const total = Number(data.historyTotal) || 0;
  const shown = Math.min(total, Number(data.historyOffset || 0) + history.length);
  adminUserHistorySummary.textContent = fillTemplate(text.historyShown, { shown: new Intl.NumberFormat(localeTag).format(shown), total: new Intl.NumberFormat(localeTag).format(total) });
  adminHistoryNextOffset = Number(data.historyOffset || 0) + history.length;
  adminUserHistoryMore.hidden = data.historyHasMore !== true;
}

async function loadAdminUserDetails(userId, historyOffset = 0, appendHistory = false) {
  if (appMode !== 'member' || appData?.isAdmin !== true) return;
  const target = String(userId || '').trim();
  if (!target) return;
  if (!appendHistory) {
    selectedAdminUserId = target;
    adminUserDetails.hidden = false;
    adminUserDetailTitle.textContent = text.loadingUser;
    adminUserProfile.replaceChildren();
    adminUserHistory.replaceChildren();
    adminUserHistorySummary.textContent = '';
    adminUserHistoryMore.hidden = true;
  }
  const requestId = ++adminHistoryRequestId;
  try {
    const data = await serverlessCall('adminControl', { action: 'userDetails', userId: target, historyOffset });
    if (requestId !== adminHistoryRequestId || selectedAdminUserId !== target) return;
    lastAdminDetails = data;
    renderAdminUserDetails(data, appendHistory);
    for (const row of adminUsersList.querySelectorAll('.admin-user-result')) {
      row.dataset.selected = String(row.dataset.userId === target);
    }
  } catch (error) {
    if (requestId === adminHistoryRequestId) {
      adminUserDetailTitle.textContent = text.userDetailsUnavailable;
      adminUsersFeedback.textContent = text.userDetailsLoadFailed;
    }
  }
}

async function runBroadcastLoop(initialStatus = null) {
  if (broadcastLoopActive || appMode !== 'member' || appData?.isAdmin !== true || document.hidden) return;
  broadcastLoopActive = true;
  broadcastStopRequested = false;
  if (initialStatus || lastAdminStatus) renderAdminStatus(initialStatus || lastAdminStatus);
  adminFeedback.textContent = '';
  try {
    let status = initialStatus || lastAdminStatus || await serverlessCall('adminControl', { action: 'status' });
    const loopJobId = String(status?.broadcast?.id || '');
    if (!loopJobId) return;
    while (!broadcastStopRequested && !document.hidden && appMode === 'member' && appData?.isAdmin === true) {
      const state = status?.broadcast?.status;
      if (!['queued', 'running'].includes(state) || String(status.broadcast.id || '') !== loopJobId) break;
      if (status.broadcast.busy) {
        await new Promise(resolve => setTimeout(resolve, 1000));
        if (broadcastStopRequested || document.hidden) break;
        status = await serverlessCall('adminControl', { action: 'status' });
      } else {
        status = await serverlessCall('adminControl', { action: 'processBroadcastBatch', jobId: loopJobId });
      }
      if (String(status.broadcast?.id || '') !== loopJobId) break;
      lastAdminStatus = status;
      renderAdminStatus(status);
      if (!['queued', 'running'].includes(status.broadcast?.status)) break;
      await new Promise(resolve => setTimeout(resolve, 800));
    }
  } catch (error) {
    adminFeedback.textContent = text.broadcastProgressFailed;
  } finally {
    broadcastLoopActive = false;
    if (lastAdminStatus) renderAdminStatus(lastAdminStatus);
    if (lastAppStats) renderAdminAppStats(lastAppStats);
  }
}

function renderBarChart(container, items, { labelFor, valueFor, emptyText, formatNumber }) {
  container.replaceChildren();
  if (!items.length) {
    const empty = document.createElement('p');
    empty.className = 'chart-empty';
    empty.textContent = emptyText;
    container.append(empty);
    return;
  }
  const maximum = Math.max(1, ...items.map(valueFor));
  const barColors=['#35d5cf','#f59e0b','#ec4899','#8b5cf6','#22c55e','#3b82f6','#ef4444','#eab308','#06b6d4','#f97316'];
  items.forEach((item, idx) => {
    const row = document.createElement('div');
    row.className = 'chart-bar-row';
    row.setAttribute('role', 'listitem');
    const label = document.createElement('span');
    label.className = 'chart-bar-label';
    label.textContent = labelFor(item);
    const track = document.createElement('span');
    track.className = 'chart-bar-track';
    const fill = document.createElement('span');
    fill.className = 'chart-bar-fill';
    fill.style.width = `${Math.max(2, (valueFor(item) / maximum) * 100)}%`;
    fill.style.background = `linear-gradient(90deg, ${barColors[idx % barColors.length]}99, ${barColors[idx % barColors.length]})`;
    track.append(fill);
    const value = document.createElement('strong');
    value.className = 'chart-bar-value';
    value.textContent = formatNumber(valueFor(item));
    row.append(label, track, value);
    container.append(row);
  });
}

function renderLanguagePie(items) {
  const chart = document.getElementById('language-pie');
  const legend = document.getElementById('language-legend');
  chart.style.background = '';
  chart.setAttribute('aria-label', text.languageDistributionTitle);
  legend.replaceChildren();
  if (!items.length) {
    const empty = document.createElement('p');
    empty.className = 'chart-empty';
    empty.textContent = text.noAnalyticsData;
    legend.append(empty);
    return;
  }
  const colors = ['#35d5cf','#f59e0b','#ec4899','#8b5cf6','#22c55e','#3b82f6','#ef4444','#eab308','#06b6d4','#f97316','#a3e635','#e879f9'];
  const total = items.reduce((sum, item) => sum + Math.max(0, Number(item.count) || 0), 0);
  let cursor = 0;
  const stops = [];
  items.forEach((item, index) => {
    const share = total ? (Math.max(0, Number(item.count) || 0) / total) * 100 : 0;
    const next = cursor + share;
    const separator = Math.min(0.4, share * 0.25);
    stops.push(`${colors[index % colors.length]} ${cursor}% ${Math.max(cursor, next - separator)}%`, `rgba(255,255,255,.85) ${Math.max(cursor, next - separator)}% ${next}%`);
    cursor = next;
    const row = document.createElement('li');
    row.className = 'language-legend-row';
    const swatch = document.createElement('span');
    swatch.className = 'language-swatch';
    swatch.style.backgroundColor = colors[index % colors.length];
    const label = document.createElement('span');
    label.className = 'language-legend-label';
    const flags={en:'🇬🇧',ru:'🇷🇺',uk:'🇺🇦',es:'🇪🇸',uz:'🇺🇿',pt:'🇧🇷',de:'🇩🇪',it:'🇮🇹',fr:'🇫🇷',tr:'🇹🇷',ar:'🇸🇦',fa:'🇮🇷',zh:'🇨🇳',id:'🇮🇩',sv:'🇸🇪',ms:'🇲🇾',nl:'🇳🇱',vi:'🇻🇳',ur:'🇵🇰',hi:'🇮🇳',si:'🇱🇰'};
    try { label.textContent = `${flags[item.code] || '🌐'} ${new Intl.DisplayNames([localeTag], { type: 'language' }).of(item.code) || item.code.toUpperCase()}`; }
    catch { label.textContent = item.code.toUpperCase(); }
    const count = document.createElement('strong');
    count.textContent = `${new Intl.NumberFormat(localeTag).format(item.count)} · ${share > 0 && share < 1 ? '<1' : Math.round(share)}%`;
    row.append(swatch, label, count);
    legend.append(row);
  });
  chart.style.background = `conic-gradient(${stops.join(',')})`;
}

function renderAnalytics(analytics = {}) {
  const rangeDays = [7, 30, 90].includes(Number(analytics.rangeDays)) ? Number(analytics.rangeDays) : selectedStatsDays;
  selectedStatsDays = rangeDays;
  statsRangeButtons.forEach(button => {
    const selected = Number(button.dataset.statsRange) === rangeDays;
    button.setAttribute('aria-pressed', String(selected));
    button.classList.toggle('is-active', selected);
  });
  const averageLabel = document.querySelector('[data-i18n="dailyAverageChecks"]');
  if (averageLabel) averageLabel.textContent = String(text.dailyAverageChecks || '').replace(/[7٧۷]/u, String(rangeDays));
  const activityLabel = document.querySelector('[data-i18n="dailyActivityTitle"]');
  if (activityLabel) activityLabel.textContent = String(text.dailyActivityTitle || '').replace(/[7٧۷]/u, String(rangeDays));
  const numberFormat = new Intl.NumberFormat(localeTag, { maximumFractionDigits: 1 });
  const average = Number(analytics.dailyAverageChecks);
  document.getElementById('stat-daily-average').textContent = Number.isFinite(average) && average >= 0 ? numberFormat.format(average) : '—';
  const mostCountry = analytics.mostCheckedCountry;
  const country = countryMetadata(mostCountry?.code);
  document.getElementById('stat-most-country').textContent = country ? `${country.flag} ${country.name}` : '—';
  const podium = document.getElementById('top-checkers');
  const tops = Array.isArray(analytics.topChecker) ? analytics.topChecker : (analytics.topChecker ? [analytics.topChecker] : []);
  podium.replaceChildren();
  const order = [1, 0, 2], medals = ['gold', 'silver', 'bronze'];
  const cup = c => `<svg viewBox="0 0 64 64" width="44" height="44" aria-hidden="true"><defs><linearGradient id="cup-${c}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#fff"/><stop offset=".45" stop-color="${c}"/><stop offset="1" stop-color="${c}"/></linearGradient></defs><path d="M18 8h28v10c0 10-6 17-14 17S18 28 18 18z" fill="url(#cup-${c})"/><path d="M18 12H8c0 10 5 15 12 16M46 12h10c0 10-5 15-12 16" fill="none" stroke="${c}" stroke-width="5"/><rect x="29" y="35" width="6" height="9" fill="${c}"/><rect x="20" y="44" width="24" height="6" rx="2" fill="${c}"/><path d="M32 15l2.4 4.8 5.3.8-3.8 3.7.9 5.3-4.8-2.5-4.8 2.5.9-5.3-3.8-3.7 5.3-.8z" fill="#fff" opacity=".9"/></svg>`;
  const symbols = [cup('#eab308'), cup('#94a3b8'), cup('#b45309')];
  for (const idx of order) {
    const item = tops[idx]; if (!item) continue;
    const col = document.createElement('div');
    col.className = `podium-col podium-${medals[idx]}`;
    col.innerHTML = `<span class="podium-medal">${symbols[idx]}</span><strong></strong><span class="podium-checks"></span><span class="podium-rank">${idx + 1}</span>`;
    col.querySelector('strong').textContent = item.name;
    col.querySelector('.podium-checks').textContent = `${new Intl.NumberFormat(localeTag).format(item.checks)} ${text.checksLabel || 'checks'}`;
    podium.append(col);
  }
  if (!podium.children.length) podium.innerHTML = '<p class="chart-empty">—</p>';

  renderBarChart(document.getElementById('countries-chart'), analytics.topCountries || [], {
    labelFor: item => {
      const info = countryMetadata(item.code);
      return info ? `${info.flag} ${info.name}` : String(item.code || '—');
    },
    valueFor: item => Math.max(0, Number(item.count) || 0),
    emptyText: text.noAnalyticsData,
    formatNumber: value => new Intl.NumberFormat(localeTag).format(value),
  });
  renderLanguagePie(analytics.topLanguages || []);
  const dailyChart = document.getElementById('daily-activity-chart');
  dailyChart.dataset.rangeDays = String(rangeDays);
  renderBarChart(dailyChart, analytics.dailyChecks || [], {
    labelFor: item => {
      const date = new Date(`${item.date}T00:00:00Z`);
      if (Number.isNaN(date.getTime())) return String(item.date || '');
      return new Intl.DateTimeFormat(localeTag, rangeDays === 7
        ? { weekday: 'short', timeZone: 'UTC' }
        : { month: 'short', day: 'numeric', timeZone: 'UTC' }).format(date);
    },
    valueFor: item => Math.max(0, Number(item.checks) || 0),
    emptyText: text.noAnalyticsData,
    formatNumber: value => new Intl.NumberFormat(localeTag).format(value),
  });
}

function renderLiveStats(stats) {
  const metrics = {
    totalUsers: 'stat-total-users', totalChecks: 'stat-total-checks', savedChecks: 'stat-saved-checks',
    savedBanned: 'stat-saved-banned', savedNotBanned: 'stat-saved-not-banned',
    savedBlocked: 'stat-saved-blocked', savedFailed: 'stat-saved-failed',
  };
  const numberFormat = new Intl.NumberFormat(localeTag);
  for (const [key, id] of Object.entries(metrics)) {
    const value = Number(stats?.[key]);
    document.getElementById(id).textContent = Number.isFinite(value) && value >= 0 ? numberFormat.format(value) : '—';
  }
  renderAnalytics(stats?.analytics || {});
  statsRefreshedAt = Date.now();
  const time = new Intl.DateTimeFormat(localeTag, { hour: 'numeric', minute: '2-digit' }).format(new Date(statsRefreshedAt));
  statsUpdatedLabel.textContent = `${text.statsUpdated} ${time}`;
}

async function refreshLiveStats(silent = false) {
  statsRefreshButton.disabled = true;
  statsRangeButtons.forEach(button => { button.disabled = true; });
  try {
    const stats = await serverlessCall('getLiveStats', { days: selectedStatsDays });
    appData = { ...(appData || {}), liveStats: stats };
    renderLiveStats(stats);
    return true;
  } catch {
    if (!silent) statsUpdatedLabel.textContent = text.statsUnavailable;
    return false;
  } finally {
    statsRefreshButton.disabled = false;
    statsRangeButtons.forEach(button => { button.disabled = false; });
  }
}

function populateLanguages(languages = []) {
  const selector = document.getElementById('language-select');
  selector.replaceChildren();
  for (const language of languages) {
    const option = document.createElement('option');
    option.value = language.code;
    option.textContent = `${language.flag || ''} ${language.native || language.code}`.trim();
    selector.append(option);
  }
  selector.value = selectedLanguage;
}

async function applyLanguageLocal(language) {
  const { MINI_APP_LANGUAGES, MINI_APP_TRANSLATIONS } = await loadPreviewTranslations();
  const code = String(language || 'en').split(/[-_]/)[0].toLowerCase();
  selectedLanguage = MINI_APP_TRANSLATIONS[code] ? code : 'en';
  try { localStorage.setItem('venom_language', selectedLanguage); } catch {}
  localeTag = MINI_APP_LANGUAGES.find(item => item.code === selectedLanguage)?.locale || selectedLanguage;
  if (appData) appData = { ...appData, rtl: RTL_LANGUAGES.has(selectedLanguage), language: selectedLanguage };
  text = { ...defaultText, ...(MINI_APP_TRANSLATIONS[selectedLanguage] || MINI_APP_TRANSLATIONS.en) };
  populateLanguages(MINI_APP_LANGUAGES);
  applyTranslations();
}
async function applyPreviewLanguage(language) {
  const { MINI_APP_LANGUAGES, MINI_APP_TRANSLATIONS } = await loadPreviewTranslations();
  const code = String(language || 'en').split(/[-_]/)[0].toLowerCase();
  selectedLanguage = MINI_APP_TRANSLATIONS[code] ? code : 'en';
  try { localStorage.setItem('venom_language', selectedLanguage); } catch {}
  localeTag = MINI_APP_LANGUAGES.find(item => item.code === selectedLanguage)?.locale || navigator.language || selectedLanguage;
  appData = { ...(appData || {}), greetingName: appData?.greetingName || '', rtl: RTL_LANGUAGES.has(selectedLanguage) };
  text = { ...defaultText, ...(MINI_APP_TRANSLATIONS[selectedLanguage] || MINI_APP_TRANSLATIONS.en) };
  populateLanguages(MINI_APP_LANGUAGES);
  applyTranslations();
  // Browser and other-bot launches go straight to the checker — no preview
  // card, no open-main-bot wording. If we can read the person, they check
  // directly here; results save on this device.
  previewCard.hidden = true;
  submitLabel.textContent = text.check;
  if (telegramCta) telegramCta.hidden = false;
  updateMainBotLink();
  renderHistory(loadBrowserHistory(), loadBrowserHistoryTotal(loadBrowserHistory()));
  renderSettings();
}

async function enterPreviewMode({ showRetry = false } = {}) {
  appMode = 'preview';
  await applyPreviewLanguage(localStorage.getItem('venom_language') || selectedLanguage || navigator.language);
  previewCard.hidden = true;
  memberRetryButton.hidden = !showRetry;
  const checkCard = document.querySelector('.check-card');
  if (checkCard) checkCard.hidden = false;
  historyToggle.hidden = false;
  settingsOpen.hidden = false;
  statsOpen.hidden = true;
  adminOpen.hidden = true;
  historyView.hidden = true;
  statsView.hidden = true;
  settingsView.hidden = true;
  adminView.hidden = true;
  adminUsersView.hidden = true;
  homeView.hidden = false;
  numberInput.disabled = false;
  submitButton.disabled = false;
  document.getElementById('language-select').disabled = false;
  updateMainBotLink();
}

function enterMemberMode() {
  appMode = 'member';
  previewCard.hidden = true;
  if (telegramCta) telegramCta.hidden = true;
  submitLabel.textContent = text.check;
  memberRetryButton.hidden = true;
  const checkCard = document.querySelector('.check-card');
  if (checkCard) checkCard.hidden = false;
  historyToggle.hidden = false;
  settingsOpen.hidden = false;
  statsOpen.hidden = false;
  adminOpen.hidden = appData?.isAdmin !== true;
  renderSettings();
}

async function showMemberLoadError(error) {
  console.warn('[miniapp] verified account load failed', {
    code: error?.parameters?.code || 'UNKNOWN',
    type: error?.type || 'UNKNOWN',
  });
  await enterPreviewMode({ showRetry: true });
}

memberRetryButton?.addEventListener('click', async () => {
  memberRetryButton.disabled = true;
  try {
    await loadAppData();
    enterMemberMode();
    numberInput.disabled = false;
    submitButton.disabled = false;
    document.getElementById('language-select').disabled = false;
    if (launchCheckNumber && !launchCheckHandled) {
      numberInput.value = launchCheckNumber;
      launchCheckHandled = true;
      form.requestSubmit();
    }
  } catch (error) {
    void showMemberLoadError(error);
  } finally {
    memberRetryButton.disabled = false;
    memberRetryButton.textContent = text.refresh;
  }
});

function countryMetadata(countryCode) {
  const code = String(countryCode || '').toUpperCase();
  if (!/^[A-Z]{2}$/.test(code)) return null;
  let name = code;
  try { name = new Intl.DisplayNames([localeTag], { type: 'region' }).of(code) || code; } catch {}
  const flag = [...code].map(letter => String.fromCodePoint(letter.charCodeAt(0) + 127397)).join('');
  return { name, iso: code, flag };
}

async function browserStatusCall(number, isSecurityRetry = false) {
  const now = Date.now();
  if (now - lastBrowserCheckAt < 2000) {
    const error = new Error('browser_rate_limited');
    error.parameters = { code: 'RATE_LIMITED' };
    throw error;
  }
  lastBrowserCheckAt = now;
  const eventId = `website-check:${Date.now()}:${Math.random().toString(36).slice(2,10)}`;
  const turnstileToken = await window.__venomTurnstileToken?.().catch(() => '');
  if (window.__venomTurnstileRequired && !turnstileToken) { const e=new Error('security_check_required'); e.parameters={code:'CHECK_FAILED'}; throw e; }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 15_000);
  let response;
  try {
    response = await fetch(BROWSER_STATUS_API_URL, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ number, eventId, turnstileToken }),
      credentials: 'same-origin',
      cache: 'no-store',
      signal: controller.signal,
    });
  } finally { clearTimeout(timer); }
  let data;
  try { data = await response.json(); } catch {}
  if (!response.ok || data?.ok !== true) {
    // Unusual case: the remember cookie expired or was cleared mid-session
    // and the server asks for a fresh security check. Show the full gate
    // again, then retry this check once.
    if (!isSecurityRetry && (data?.error === 'security_check_required' || data?.error === 'security_check_failed') && window.__venomShowSecurityGate) {
      await window.__venomShowSecurityGate();
      lastBrowserCheckAt = 0;
      return browserStatusCall(number, true);
    }
    const apiCode = String(data?.error?.code || '');
    const code = apiCode === 'guest_rate_limited' ? 'RATE_LIMITED'
      : apiCode.startsWith('invalid_') ? 'INVALID_NUMBER' : 'CHECK_FAILED';
    const error = new Error(apiCode || 'browser_check_failed');
    error.parameters = { code };
    throw error;
  }
  const originalData = data;
  if (data.full) data = { ok:true, phone:data.full.phone, result:data.full.result };
  const status = String(data.result?.status || '').toLowerCase();
  const isBanned = status === 'banned';
  const needsOfficialWa = status === 'blocked';
  if (!data.phone?.e164 || !['active', 'banned', 'blocked'].includes(status)
    || typeof data.result?.isBanned !== 'boolean' || data.result.isBanned !== isBanned
    || typeof data.result?.isNeedOfficialWa !== 'boolean' || data.result.isNeedOfficialWa !== needsOfficialWa) {
    const error = new Error('unverified_browser_result');
    error.parameters = { code: 'CHECK_FAILED' };
    throw error;
  }
  return {
    phone: data.phone.e164,
    country: countryMetadata(data.phone.country),
    result: data.result,
  };
}

function parseTimestamp(value) {
  if (value === undefined || value === null || value === '') return null;
  if (typeof value === 'number' || (typeof value === 'string' && /^\d{9,13}$/.test(value.trim()))) {
    const numeric = Number(value);
    const date = new Date(numeric < 100000000000 ? numeric * 1000 : numeric);
    return Number.isNaN(date.getTime()) ? null : { date, hasZone: true, dateOnly: false };
  }
  const raw = String(value).trim();
  const dateOnlyMatch = raw.match(/^(\d{4})-(\d{2})-(\d{2})$/);
  if (dateOnlyMatch) {
    const [, y, m, d] = dateOnlyMatch;
    const date = new Date(Number(y), Number(m) - 1, Number(d));
    return { date, hasZone: true, dateOnly: true };
  }
  const date = new Date(raw);
  if (Number.isNaN(date.getTime())) return null;
  const hasZone = /(?:Z|UTC|GMT|[+-]\d{2}:?\d{2})$/i.test(raw);
  return { date, hasZone, dateOnly: false };
}

function formatLocalTime(value, mode = 'datetime') {
  if (value === undefined || value === null || value === '') return '';
  const raw = String(value).trim();
  const parsed = parseTimestamp(value);
  if (!parsed) {
    if (mode === 'time' && /^\d{1,2}:\d{2}(?::\d{2})?$/.test(raw)) return `${raw} · ${text.timeZoneUnknown}`;
    return raw;
  }
  let options;
  if (mode === 'date') options = { year: 'numeric', month: 'short', day: 'numeric' };
  else if (mode === 'time') options = { hour: 'numeric', minute: '2-digit', second: '2-digit', timeZoneName: 'short' };
  else options = { year: 'numeric', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', second: '2-digit', timeZoneName: 'short' };
  let formatted;
  try { formatted = new Intl.DateTimeFormat(localeTag, options).format(parsed.date); }
  catch { formatted = parsed.date.toLocaleString(); }
  if (!parsed.hasZone && !parsed.dateOnly && mode !== 'date') formatted += ` · ${text.timeZoneUnknown}`;
  return formatted;
}

function setBusy(busy) {
  submitButton.disabled = busy;
  numberInput.disabled = busy;
  checkingState.hidden = !busy;
  submitLabel.textContent = busy ? text.checking : text.check;
  if (busy) inlineNote.textContent = '';
}

function setErrorCard(message, key = null, scroll = true, params = {}) {
  lastResult = null;
  lastErrorKey = key;
  lastErrorParams = params || {};
  lastCheckedAt = null;
  resultCard.hidden = false;
  resultCard.dataset.state = 'error';
  document.getElementById('result-time').textContent = '';
  document.getElementById('result-title').textContent = text.failed;
  document.getElementById('result-description').textContent = message;
  document.getElementById('result-number').textContent = '—';
  document.getElementById('result-country').textContent = '—';
  document.getElementById('country-row').hidden = true;
  document.getElementById('ban-details').hidden = true;
  renderEmoji('cross', document.getElementById('result-emoji'));
  if (scroll) resultCard.scrollIntoView({ behavior: reducedMotion ? 'auto' : 'smooth', block: 'center' });
}

function showError(message, key = null, params = {}) { setErrorCard(message, key, true, params); }

function addDetailRow(tableBody, label, value) {
  if (value === undefined || value === null || value === '') return;
  const row = document.createElement('tr');
  const th = document.createElement('th');
  const td = document.createElement('td');
  th.textContent = label;
  td.textContent = String(value);
  row.append(th, td);
  tableBody.append(row);
}

function humanize(value) {
  return String(value ?? '').replace(/[_-]+/g, ' ').replace(/\s+/g, ' ').trim().replace(/\b\w/g, letter => letter.toUpperCase());
}

function formatBanValue(key, value) {
  if (typeof value === 'boolean') return value ? text.yes : text.no;
  if (key === 'banDate') return formatLocalTime(value, 'date');
  if (key === 'banTime') return formatLocalTime(value, 'time');
  if (key === 'appealCreatedAt' || key === 'appealCreated') return formatLocalTime(value, 'datetime');
  if (typeof value === 'string') return key === 'appealStatus' ? humanize(value) : value.trim();
  return '';
}

function showResult(payload, { scroll = true, preserveTimestamp = false } = {}) {
  const result = payload?.result;
  const status = String(result?.status || '').toLowerCase();
  const expectedBanned = status === 'banned';
  const expectedOfficial = status === 'blocked';
  if (!['active', 'banned', 'blocked'].includes(status) || result?.isBanned !== expectedBanned || result?.isNeedOfficialWa !== expectedOfficial) {
    showError(text.unverified, 'unverified');
    return;
  }

  lastResult = payload;
  lastErrorKey = null;
  if (!preserveTimestamp || !lastCheckedAt) lastCheckedAt = Date.now();
  resultCard.hidden = false;
  resultCard.dataset.state = status;
  document.getElementById('result-time').textContent = formatLocalTime(lastCheckedAt);
  document.getElementById('result-number').textContent = payload.phone || '—';
  const country = payload.country;
  document.getElementById('country-row').hidden = !country;
  const localCountry = country ? (countryMetadata(country.iso || country.code) || country) : null;
  document.getElementById('result-country').textContent = localCountry ? `${localCountry.flag || ''} ${localCountry.name || ''}`.trim() : '—';

  if (status === 'banned') {
    document.getElementById('result-title').textContent = text.banned;
    document.getElementById('result-description').textContent = `${text.status}: ${text.banned}`;
    renderEmoji('banned', document.getElementById('result-emoji'));
  } else if (status === 'blocked') {
    document.getElementById('result-title').textContent = `${text.officialWa} — ${text.officialRequired}`;
    document.getElementById('result-description').textContent = text.blockedInfo;
    renderEmoji('warn', document.getElementById('result-emoji'));
  } else {
    document.getElementById('result-title').textContent = text.notBanned;
    document.getElementById('result-description').textContent = `${text.status}: ${text.notBanned}`;
    renderEmoji('green', document.getElementById('result-emoji'));
  }

  const details = document.getElementById('ban-details');
  details.replaceChildren();
  const table = document.createElement('table');
  table.className = 'detail-table';
  table.setAttribute('aria-label', text.result);
  const head = document.createElement('thead');
  const headerRow = document.createElement('tr');
  for (const label of [text.field, text.value]) { const th = document.createElement('th'); th.textContent = label; headerRow.append(th); }
  head.append(headerRow);
  const body = document.createElement('tbody');
  addDetailRow(body, text.phone, payload.phone || '—');
  if (localCountry) addDetailRow(body, text.country, `${localCountry.flag || ''} ${localCountry.name || ''}`.trim());
  const statusLabel = status === 'banned' ? text.banned : status === 'blocked' ? text.officialRequired : text.notBanned;
  addDetailRow(body, text.status, statusLabel);
  addDetailRow(body, text.accountStatus, statusLabel);
  addDetailRow(body, text.officialWa, result.isNeedOfficialWa ? text.yes : text.no);

  const info = result.banInfo && typeof result.banInfo === 'object' && !Array.isArray(result.banInfo) ? result.banInfo : {};
  const safeFields = [
    ['banType', text.banType], ['banDate', text.banDate], ['banTime', text.banTime],
    ['violationType', text.violationType], ['violationReason', text.violationReason],
    ['canAppeal', text.canAppeal], ['appealStatus', text.appealStatus],
    ['appealCreatedAt', text.appealCreated],
  ];
  for (const [key, label] of safeFields) {
    if (Object.prototype.hasOwnProperty.call(info, key)) addDetailRow(body, label, formatBanValue(key, info[key]));
  }
  table.append(head, body);
  details.append(table);
  details.hidden = false;
  updateWatchButton();
  if (scroll) resultCard.scrollIntoView({ behavior: reducedMotion ? 'auto' : 'smooth', block: 'center' });
}

function historyStatus(status) {
  if (status === 'banned') return { state: 'banned', label: text.banned };
  if (status === 'blocked') return { state: 'blocked', label: text.officialRequired };
  if (status === 'failed') return { state: 'failed', label: text.failed };
  if (status === 'not_banned' || status === 'active') return { state: 'not_banned', label: text.notBanned };
  return { state: 'failed', label: text.failed };
}

let lastHistoryEntries = [];
function renderHistory(entries = [], totalSearches = entries.length) {
  lastHistoryEntries = entries;
  lastHistoryTotal = totalSearches;
  historyList.replaceChildren();
  const total = Number.isFinite(Number(totalSearches)) ? Number(totalSearches) : entries.length;
  const formattedTotal = new Intl.NumberFormat(localeTag).format(total);
  document.getElementById('history-count').textContent = formattedTotal;
  document.getElementById('history-total').textContent = `${text.totalSearches}: ${formattedTotal}`;
  const historyQuery = document.getElementById('history-search')?.value.replace(/\D/g, '') || '';
  const historyDate = document.getElementById('history-date')?.value || '';
  const visibleEntries = entries.filter(entry => {
    const digits = String(entry.number || '').replace(/\D/g, '');
    if (historyQuery && !digits.includes(historyQuery)) return false;
    if (historyDate) {
      const parsed = parseTimestamp(entry.checkedAt);
      if (!parsed || parsed.date.toISOString().slice(0, 10) !== historyDate) return false;
    }
    return true;
  });
  if (!visibleEntries.length) {
    const empty = document.createElement('div');
    empty.className = 'history-empty';
    empty.textContent = (historyQuery || historyDate) ? text.noHistoryMatch : text.empty;
    historyList.append(empty);
    return;
  }
  for (const entry of visibleEntries.slice(0, 10)) {
    const item = document.createElement('article');
    item.className = 'history-item';
    const phone = document.createElement('strong');
    phone.className = 'history-phone';
    phone.textContent = entry.number ? `+${String(entry.number).replace(/^\+/, '')}` : '—';
    const stamp = document.createElement('time');
    stamp.className = 'history-stamp';
    const parsed = parseTimestamp(entry.checkedAt);
    if (parsed) stamp.dateTime = parsed.date.toISOString();
    stamp.textContent = `${text.checkedOn}: ${formatLocalTime(entry.checkedAt) || '—'}`;
    const stateData = historyStatus(entry.status);
    const badge = document.createElement('span');
    badge.className = 'history-state';
    badge.dataset.state = stateData.state;
    badge.textContent = stateData.label;
    const actions = document.createElement('div');
    actions.className = 'history-actions';
    const digits = String(entry.number || '').replace(/\D/g, '');
    const copyButton = document.createElement('button');
    copyButton.type = 'button'; copyButton.className = 'history-action';
    copyButton.textContent = text.copyNumber || 'Copy number';
    copyButton.addEventListener('click', () => void copyText(`+${digits}`, copyButton));
    const recheckButton = document.createElement('button');
    recheckButton.type = 'button'; recheckButton.className = 'history-action history-recheck';
    recheckButton.textContent = text.recheck || 'Recheck';
    recheckButton.addEventListener('click', () => {
      showView('home');
      numberInput.value = `+${digits}`;
      updateMainBotLink();
      form.requestSubmit();
    });
    actions.append(copyButton, recheckButton);
    item.append(phone, stamp, badge, actions);
    historyList.append(item);
  }
}


function renderSettings() {
  const isMember = appMode === 'member';
  document.getElementById('notify-setting-row').hidden = !isMember;
  document.getElementById('save-setting-row').hidden = isMember;
  document.getElementById('watch-list-card').hidden = !isMember;
  notifyToggle.setAttribute('aria-checked', String(watchState.notifyUnban === true));
  notifyToggle.classList.toggle('is-on', watchState.notifyUnban === true);
  const saveOn = browserSaveEnabled();
  saveToggle.setAttribute('aria-checked', String(saveOn));
  saveToggle.classList.toggle('is-on', saveOn);
  watchListEl.replaceChildren();
  if (!watchState.watches.length) {
    const empty = document.createElement('p');
    empty.className = 'watch-empty';
    empty.textContent = watchState.notifyUnban
      ? (text.noNumbersYetAuto || 'No numbers yet. Check a banned number and it will be watched automatically.')
      : (text.turnOnThenCheck || 'Turn on unban notifications, then check a banned number to start watching it.');
    watchListEl.append(empty);
    return;
  }
  for (const watch of watchState.watches) {
    const row = document.createElement('div');
    row.className = 'watch-row';
    const info = document.createElement('div');
    const number = document.createElement('strong');
    number.textContent = `+${watch.number}`;
    const meta = document.createElement('span');
    meta.textContent = text.listeningForUnban || 'Listening for unban';
    info.append(number, meta);
    const remove = document.createElement('button');
    remove.type = 'button'; remove.className = 'history-action';
    remove.textContent = text.stop || 'Stop';
    remove.addEventListener('click', async () => {
      remove.disabled = true;
      try {
        const data = await serverlessCall('watchSettings', { action: 'remove', number: watch.number });
        watchState = { notifyUnban: data.notifyUnban === true, watches: data.watches || [] };
        renderSettings(); updateWatchButton();
      } catch { settingsNote.textContent = text.failed; remove.disabled = false; }
    });
    row.append(info, remove);
    watchListEl.append(row);
  }
}
function updateWatchButton() {
  const status = String(lastResult?.result?.status || '').toLowerCase();
  const digits = String(lastResult?.phone || '').replace(/\D/g, '');
  const show = appMode === 'member' && status === 'banned' && Boolean(lastResult?.result?.banInfo?.appealCreatedAt) && /^\d{7,15}$/.test(digits);
  watchButton.hidden = !show;
  if (!show) return;
  const watching = watchState.watches.some(w => String(w.number) === digits);
  watchButton.classList.toggle('is-watching', watching);
  watchButtonLabel.textContent = watching
    ? (text.listeningForUnban || 'Listening for unban')
    : (text.notifyMeUnbanned || 'Notify me when unbanned');
}
async function loadAppData() {
  const data = await serverlessCall('getMiniAppData', { days: selectedStatsDays });
  if (data?.app !== VENOM_APP_MARKER) {
    const error = new Error('This is not the 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 Mini App backend.');
    error.parameters = { code: 'NOT_VENOM_APP' };
    throw error;
  }
  appData = data;
  adminOpen.hidden = data.isAdmin !== true;
  selectedLanguage = data.language || selectedLanguage;
  const locale = data.languages?.find(item => item.code === selectedLanguage)?.locale;
  localeTag = locale || navigator.language || selectedLanguage;
  text = { ...defaultText, ...(data.translations || {}) };
  populateLanguages(data.languages || []);
  applyTranslations();
  watchState = { notifyUnban: data.settings?.notifyUnban === true, watches: data.watches || [] };
  try { localStorage.removeItem('venom_sync_settings_at'); } catch {}
  renderSettings();
  renderHistory(data.history || [], data.totalSearches);
  if (data.liveStats) renderLiveStats(data.liveStats);
  const requestedView = new URLSearchParams(window.location.search).get('view');
  if (data.isAdmin !== true && ['admin', 'admin-users'].includes(requestedView)) showView('home', { updateLocation: false });
  if (lastResult && !resultCard.hidden) showResult(lastResult, { scroll: false, preserveTimestamp: true });
  if (requestedView === 'admin-users' && data.isAdmin === true) {
    showView('admin-users', { updateLocation: false });
  } else if (requestedView === 'admin' && data.isAdmin === true) {
    showView('admin', { updateLocation: false });
  }
  else if (requestedView === 'history' || requestedView === 'stats' || window.location.hash === '#history') {
    showView(window.location.hash === '#history' ? 'history' : requestedView, { updateLocation: false });
  }
  return data;
}


// Numbers only (owner rule): letters can never be typed or pasted
// into a phone field. Spaces/dashes/parentheses are cleaned away, a
// single leading + (or 00) is kept for country detection, max 15 digits.
// The phone input must NOT carry an HTML maxlength: the browser would
// truncate a spaced paste (e.g. "+234 801 234 5678", 17 chars) before
// this cleaning runs and silently eat the last digits.
function cleanPhoneValue(value) {
  const raw = String(value || '');
  const plus = /^[^0-9]*\+/.test(raw);
  let digits = raw.replace(/\D/g, '');
  if (!plus && digits.startsWith('00') && digits.length > 2) {
    return `+${digits.slice(2, 17)}`;
  }
  digits = digits.slice(0, 15);
  return plus ? `+${digits}` : digits;
}
function cleanDigitsValue(value, max = 15) {
  return String(value || '').replace(/\D/g, '').slice(0, max);
}
function enforceCleanInput(input, clean) {
  if (!input) return;
  input.addEventListener('input', () => {
    const cleaned = clean(input.value);
    if (cleaned === input.value) return;
    const pos = input.selectionStart ?? cleaned.length;
    const removedBefore = input.value.slice(0, pos).length
      - clean(input.value.slice(0, pos)).length;
    input.value = cleaned;
    try { input.setSelectionRange(Math.max(0, pos - removedBefore), Math.max(0, pos - removedBefore)); } catch {}
  });
}
enforceCleanInput(numberInput, cleanPhoneValue);
enforceCleanInput(document.getElementById('history-search'), v => cleanDigitsValue(v));
enforceCleanInput(document.getElementById('admin-user-id'), v => cleanDigitsValue(v, 16));

let selectedCountry = COUNTRIES.find(c => c.code === '234') || COUNTRIES[0];
const countryPicker = document.getElementById('country-picker');
const countryPanel = document.getElementById('country-panel');
const countrySearch = document.getElementById('country-search');
const countryList = document.getElementById('country-list');
function setCountry(country) {
  selectedCountry = country;
  document.getElementById('country-flag').textContent = country.flag;
  document.getElementById('country-code').textContent = `+${country.code}`;
  if (numberInput) numberInput.placeholder = `${country.code} 123 456 7890`;
  try { localStorage.setItem('venom_country', country.iso); } catch {}
}
try {
  const saved = COUNTRIES.find(c => c.iso === localStorage.getItem('venom_country'));
  if (saved) setCountry(saved);
} catch {}
function renderCountries(query = '') {
  const q = query.trim().toLowerCase().replace(/^\+/, '');
  const matches = COUNTRIES.filter(c => !q || c.name.toLowerCase().includes(q) || (countryMetadata(c.iso)?.name || '').toLowerCase().includes(q) || c.code.startsWith(q) || c.iso.toLowerCase() === q).slice(0, 80);
  countryList.replaceChildren();
  for (const country of matches) {
    const row = document.createElement('button');
    row.type = 'button'; row.className = 'country-row'; row.setAttribute('role', 'option');
    const localName = countryMetadata(country.iso)?.name || country.name;
    row.innerHTML = `<span>${country.flag}</span><strong></strong><span>+${country.code}</span>`;
    row.querySelector('strong').textContent = localName;
    row.addEventListener('click', () => {
      setCountry(country);
      countryPanel.hidden = true;
      countryPicker.setAttribute('aria-expanded', 'false');
      numberInput.focus();
    });
    countryList.append(row);
  }
}
countryPicker.addEventListener('click', () => {
  countryPanel.hidden = !countryPanel.hidden;
  countryPicker.setAttribute('aria-expanded', String(!countryPanel.hidden));
  if (!countryPanel.hidden) { renderCountries(); countrySearch.focus(); }
});
countrySearch.addEventListener('input', () => renderCountries(countrySearch.value));
numberInput.addEventListener('input', () => {
  const digits = numberInput.value.replace(/\D/g, '');
  if (numberInput.value.trim().startsWith('+') && digits.length >= 7) {
    const match = [...COUNTRIES].sort((a, b) => b.code.length - a.code.length)
      .find(c => digits.startsWith(c.code));
    if (match && match.iso !== selectedCountry.iso) setCountry(match);
  }
});
numberInput.addEventListener('blur', () => {
  const digits = numberInput.value.replace(/\D/g, '');
  if (numberInput.value.trim().startsWith('+') && digits.startsWith(selectedCountry.code)) {
    numberInput.value = digits.slice(selectedCountry.code.length);
  }
});
function fullNumberFromInput() {
  const typed = numberInput.value.trim();
  const digits = typed.replace(/\D/g, '');
  if (typed.startsWith('+')) return digits;
  if (digits.startsWith(selectedCountry.code) && digits.length >= selectedCountry.code.length + 7 && digits.length >= 11) return digits;
  return selectedCountry.code + digits.replace(/^0+/, '');
}

function validatePhoneInput() {
  const typed = numberInput.value.trim();
  const digits = typed.replace(/\D/g, '');
  if (!digits) return 'invalidEmpty';
  const international = typed.startsWith('+') || digits.startsWith('00');
  const full = fullNumberFromInput();
  if (full.length > 15) return 'invalidTooLong';
  if (international) {
    const known = [...COUNTRIES].sort((a, b) => b.code.length - a.code.length)
      .some(c => full.startsWith(c.code));
    if (!known) return 'invalidCountryCode';
  }
  if (full.startsWith('1')) {
    const national = full.slice(1);
    if (national.length !== 10) return 'invalidUsLength';
    if (/^[01]/.test(national) || /^.11/.test(national)) return 'invalidUsArea';
    if (/^[01]/.test(national.slice(3))) return 'invalidUsExchange';
    if (national.slice(3, 6) === '555' && /^01\d\d$/.test(national.slice(6))) return 'invalidFormat';
    return '';
  }
  if (full.length < 7) return 'invalidTooShort';
  return '';
}

form.addEventListener('submit', async event => {
  event.preventDefault();
  inlineNote.textContent = '';
  lastInlineNoteKey = null;
  const digits = fullNumberFromInput();
  const raw = `+${digits}`;
  const invalidKey = validatePhoneInput();
  if (invalidKey) {
    const invalidReason = text[invalidKey] || text.invalidFormat;
    lastInlineNoteKey = invalidKey;
    inlineNote.textContent = invalidReason;
    showError(invalidReason, invalidKey);
    numberInput.focus();
    try { webApp?.HapticFeedback?.notificationOccurred?.('error'); } catch {}
    return;
  }
  resultCard.hidden = true;
  setBusy(true);
  try {
    const payload = appMode === 'member'
      ? await serverlessCall('checkStatus', { number: raw, source: appMode === 'member' ? 'miniapp' : 'other_bot' })
      : await browserStatusCall(raw);
    if (appMode !== 'member') saveBrowserResult(payload);
    if (payload.watch) {
      const digits = String(payload.phone || '').replace(/\D/g, '');
      const watches = watchState.watches.filter(w => String(w.number) !== digits);
      if (payload.watch.watching) watches.push({ number: digits, lastStatus: 'banned', lastCheckedAt: 0 });
      watchState = { notifyUnban: payload.watch.notifyUnban === true, watches };
      renderSettings();
    }
    showResult(payload);
    updateMainBotLink();
    if (appMode !== 'member' && telegramCta) telegramCta.hidden = false;
    try { webApp?.HapticFeedback?.notificationOccurred?.('success'); } catch {}
    if (appMode === 'member') { try { await loadAppData(); } catch {} }
  } catch (error) {
    const code = error?.parameters?.code;
    const reasonKey = { TOO_SHORT: 'invalidTooShort', TOO_LONG: 'invalidTooLong', INVALID_COUNTRY: 'invalidCountryCode', INVALID_FORMAT: 'invalidFormat' }[error?.parameters?.reason];
    const messageKey = code === 'INVALID_NUMBER' ? (reasonKey || 'invalidFormat')
      : code === 'RATE_LIMITED' ? 'rateLimited' : 'unverified';
    const message = text[messageKey];
    lastInlineNoteKey = messageKey;
    inlineNote.textContent = message;
    if (code === 'TELEGRAM_USER_REQUIRED') void enterPreviewMode();
    else showError(message, messageKey);
    try { webApp?.HapticFeedback?.notificationOccurred?.('error'); } catch {}
    if (appMode === 'member') { try { await loadAppData(); } catch {} }
  } finally { setBusy(false); }
});

document.getElementById('reset-button').addEventListener('click', () => {
  resultCard.hidden = true;
  lastResult = null;
  lastErrorKey = null;
  lastInlineNoteKey = null;
  lastCheckedAt = null;
  inlineNote.textContent = '';
  numberInput.value = '';
  numberInput.disabled = false;
  numberInput.focus();
  try { webApp?.HapticFeedback?.impactOccurred?.('light'); } catch {}
});

historyToggle.addEventListener('click', async () => {
  showView('history');
  if (appMode !== 'member') { renderHistory(loadBrowserHistory(), loadBrowserHistoryTotal(loadBrowserHistory())); return; }
  historyList.textContent = text.checking;
  try { await loadAppData(); }
  catch { historyList.textContent = text.failed; document.getElementById('history-count').textContent = '—'; document.getElementById('history-total').textContent = ''; }
});



function sharePayload() {
  const digits = String(lastResult?.phone || '').replace(/\D/g, '');
  const status = String(lastResult?.result?.status || '').toLowerCase();
  const label = status === 'banned' ? 'BANNED' : status === 'blocked' ? 'OFFICIAL WHATSAPP REQUIRED' : 'NOT BANNED';
  const country = lastResult?.country ? `${lastResult.country.flag || ''} ${lastResult.country.name || ''}`.trim() : '';
  const url = `https://t.me/venom_mod_bot/check?startapp=check_${digits}`;
  const info = lastResult?.result?.banInfo || {};
  const lines = [
    '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑',
    `Phone Number: +${digits}`,
    country ? `Phone Country: ${country}` : null,
    `Ban Status: ${label}`,
    `Official WhatsApp: ${lastResult?.result?.isNeedOfficialWa ? 'Required' : 'Not required'}`,
    info.banType ? `Ban Type: ${info.banType}` : null,
    info.banDate ? `Ban Date: ${info.banDate}` : null,
    info.banTime ? `Ban Time: ${info.banTime}` : null,
    info.violationType ? `Violation Type: ${info.violationType}` : null,
    info.violationReason ? `Violation Reason: ${info.violationReason}` : null,
    info.canAppeal !== undefined && info.canAppeal !== null ? `Can Appeal: ${info.canAppeal === true ? 'YES' : info.canAppeal === false ? 'NO' : info.canAppeal}` : null,
    info.appealStatus ? `Appeal Status: ${info.appealStatus}` : null,
    info.appealCreatedAt ? `Appeal Created: ${info.appealCreatedAt}` : null,
    'Check any WhatsApp number instantly:',
  ].filter(Boolean);
  const text = lines.join('\n');
  return { digits, label, url, text };
}
shareButton.addEventListener('click', async () => {
  const { digits, url, text } = sharePayload();
  if (!/^\d{7,15}$/.test(digits)) return;
  shareButton.disabled = true;
  try {
    if (appMode === 'member' && typeof webApp?.shareMessage === 'function') {
      const prepared = await serverlessCall('prepareShare', { number: digits });
      if (prepared?.id) {
        await new Promise(resolve => webApp.shareMessage(prepared.id, () => resolve()));
        return;
      }
    }
    window.open(`https://t.me/share/url?url=${encodeURIComponent(url)}&text=${encodeURIComponent(text)}`, '_blank', 'noopener');
  } catch {
    inlineNote.textContent = text.failed;
  } finally { shareButton.disabled = false; }
});
document.getElementById('history-search').addEventListener('input', () => renderHistory(lastHistoryEntries, lastHistoryTotal));
document.getElementById('history-date').addEventListener('change', () => renderHistory(lastHistoryEntries, lastHistoryTotal));
document.getElementById('history-export').addEventListener('click', () => {
  const rows = [['number', 'status', 'checked_at'], ...lastHistoryEntries.map(e => [`+${String(e.number || '').replace(/\D/g, '')}`, e.status || '', formatLocalTime(e.checkedAt) || ''])];
  const csv = rows.map(row => row.map(cell => `"${String(cell).replace(/"/g, '""')}"`).join(',')).join('\n');
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv' }));
  const link = document.createElement('a');
  link.href = url; link.download = 'venom-ban-checker-history.csv'; link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
});
document.getElementById('image-card-button').addEventListener('click', async () => {
  const { digits, text: shareText } = sharePayload();
  if (!digits) return;
  const button = document.getElementById('image-card-button');
  const label = button.querySelector('span:last-child');
  const originalLabel = text.saveResultImage;
  button.disabled = true;
  label.textContent = text.downloadingImage;
  try {
    const canvas = document.createElement('canvas');
    canvas.width = 1200; canvas.height = 1500;
    const ctx = canvas.getContext('2d');
    const gradient = ctx.createLinearGradient(0, 0, 1200, 1500);
    gradient.addColorStop(0, '#050b16'); gradient.addColorStop(.55, '#0a1a2e'); gradient.addColorStop(1, '#12304a');
    ctx.fillStyle = gradient; ctx.fillRect(0, 0, 1200, 1500);
    for (const [x, y, r, color] of [[1080, 90, 340, 'rgba(53,213,207,.22)'], [60, 1420, 380, 'rgba(255,92,122,.16)'], [1120, 1320, 260, 'rgba(88,101,242,.20)']]) {
      const glow = ctx.createRadialGradient(x, y, 0, x, y, r);
      glow.addColorStop(0, color); glow.addColorStop(1, 'rgba(0,0,0,0)');
      ctx.fillStyle = glow; ctx.beginPath(); ctx.arc(x, y, r, 0, Math.PI * 2); ctx.fill();
    }
    ctx.strokeStyle = 'rgba(53,213,207,.35)'; ctx.lineWidth = 3;
    ctx.beginPath(); ctx.roundRect(28, 28, 1144, 1444, 44); ctx.stroke();
    // Brand logo
    try {
      const logo = new Image();
      logo.src = '/assets/bot-avatar.jpg';
      await logo.decode();
      ctx.save();
      ctx.beginPath(); ctx.arc(145, 145, 78, 0, Math.PI * 2); ctx.clip();
      ctx.drawImage(logo, 67, 67, 156, 156);
      ctx.restore();
      ctx.strokeStyle = 'rgba(53,213,207,.8)'; ctx.lineWidth = 5;
      ctx.beginPath(); ctx.arc(145, 145, 80, 0, Math.PI * 2); ctx.stroke();
    } catch {}
    ctx.fillStyle = '#ffffff'; ctx.font = '800 52px system-ui, sans-serif';
    ctx.fillText('𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑', 255, 132);
    ctx.font = '600 34px system-ui, sans-serif'; ctx.fillStyle = '#9fd8e8';
    ctx.fillText('WhatsApp Account Status', 258, 185);
    const banned = String(lastResult?.result?.status || '').toLowerCase() === 'banned';
    const statusColor = banned ? '#ff5c7a' : '#35d5a5';
    ctx.fillStyle = banned ? 'rgba(255,92,122,.14)' : 'rgba(53,213,165,.14)';
    ctx.beginPath(); ctx.roundRect(70, 255, 1060, 150, 34); ctx.fill();
    ctx.strokeStyle = statusColor; ctx.lineWidth = 3;
    ctx.beginPath(); ctx.roundRect(70, 255, 1060, 150, 34); ctx.stroke();
    ctx.fillStyle = statusColor;
    ctx.beginPath(); ctx.arc(145, 330, 30, 0, Math.PI * 2); ctx.fill();
    ctx.fillStyle = '#ffffff'; ctx.font = '900 78px system-ui, sans-serif';
    ctx.fillText(banned ? 'BANNED' : 'NOT BANNED', 205, 358);
    ctx.fillStyle = 'rgba(255,255,255,.06)';
    ctx.beginPath(); ctx.roundRect(60, 445, 1080, 880, 38); ctx.fill();
    ctx.strokeStyle = 'rgba(255,255,255,.12)'; ctx.lineWidth = 2;
    ctx.beginPath(); ctx.roundRect(60, 445, 1080, 880, 38); ctx.stroke();
    const readable = value => {
      const raw = String(value || '').trim();
      if (/^\d{10,13}$/.test(raw)) {
        const ms = raw.length === 10 ? Number(raw) * 1000 : Number(raw);
        return new Intl.DateTimeFormat(undefined, { dateStyle: 'full', timeStyle: 'short' }).format(new Date(ms));
      }
      const date = new Date(raw);
      if (!Number.isNaN(date.getTime()) && /\d{4}-\d{2}-\d{2}/.test(raw)) {
        return new Intl.DateTimeFormat(undefined, { dateStyle: 'full', timeStyle: 'short' }).format(date);
      }
      return raw.replace(/_/g, ' ').replace(/\b\w/g, c => c.toUpperCase());
    };
    const info = lastResult?.result?.banInfo || {};
    const country = lastResult?.country ? `${lastResult.country.flag || ''} ${lastResult.country.name || ''}`.trim() : '';
    const fields = [
      ['Phone Number', `+${digits}`],
      country ? ['Phone Country', country] : null,
      ['Ban Status', banned ? 'Banned' : 'Not banned'],
      ['Official WhatsApp', lastResult?.result?.isNeedOfficialWa ? 'Required' : 'Not required'],
      info.banType ? ['Ban Type', readable(info.banType)] : null,
      (info.banDate || info.banTime) ? ['Banned On', readable(info.banTime || info.banDate)] : null,
      info.canAppeal !== undefined && info.canAppeal !== null ? ['Can Appeal', info.canAppeal === true ? 'Yes' : info.canAppeal === false ? 'No' : readable(info.canAppeal)] : null,
      info.appealStatus ? ['Appeal Status', readable(info.appealStatus)] : null,
      info.appealCreatedAt ? ['Appeal Created', readable(info.appealCreatedAt)] : null,
    ].filter(Boolean);
    let y = 525;
    for (const [field, value] of fields) {
      ctx.fillStyle = '#8fb8cc'; ctx.font = '700 28px system-ui, sans-serif';
      ctx.fillText(field.toUpperCase(), 105, y);
      ctx.fillStyle = '#ffffff'; ctx.font = '700 39px system-ui, sans-serif';
      const shown = String(value);
      ctx.fillText(shown.length > 36 ? `${shown.slice(0, 36)}…` : shown, 105, y + 50);
      ctx.strokeStyle = 'rgba(255,255,255,.08)';
      ctx.beginPath(); ctx.moveTo(105, y + 72); ctx.lineTo(1095, y + 72); ctx.stroke();
      y += 108;
      if (y > 1280) break;
    }
    ctx.fillStyle = '#9fd8e8'; ctx.font = '700 36px system-ui, sans-serif';
    ctx.fillText('Check any WhatsApp number instantly', 70, 1395);
    ctx.fillStyle = '#ffffff'; ctx.font = '800 40px system-ui, sans-serif';
    ctx.fillText('t.me/venom_mod_bot', 70, 1450);

    const fileName = `venom-ban-checker-${digits}.png`;
    if (appMode === 'member') {
      await serverlessCall('sendResultImage', { number: digits, image: canvas.toDataURL('image/png') });
      label.textContent = text.imageSentChat;
      inlineNote.textContent = text.imageSentNote;
      return;
    }
    const blob = await new Promise(resolve => canvas.toBlob(resolve, 'image/png'));
    if (!blob) throw new Error('image failed');
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url; link.download = fileName;
    document.body.append(link); link.click(); link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 4000);
    label.textContent = text.imageDownloaded;
  } catch {
    label.textContent = text.imageDownloadFailed;
  } finally {
    setTimeout(() => { button.disabled = false; label.textContent = originalLabel; }, 3500);
  }
});
settingsOpen.addEventListener('click' , () => { renderSettings(); showView('settings'); });
settingsBack.addEventListener('click', () => showView('home'));
notifyToggle.addEventListener('click', async () => {
  const next = !(watchState.notifyUnban === true);
  notifyToggle.disabled = true;
  try {
    const data = await serverlessCall('watchSettings', { action: 'setNotify', enabled: next });
    watchState = { notifyUnban: data.notifyUnban === true, watches: data.watches || [] };
    settingsNote.textContent = next
      ? `${text.listeningForUnban || 'Listening for unban'}.`
      : (text.notificationsOff || 'Notifications off.');
    renderSettings(); updateWatchButton();
    try { webApp?.HapticFeedback?.selectionChanged?.(); } catch {}
  } catch { settingsNote.textContent = text.failed; }
  finally { notifyToggle.disabled = false; }
});
saveToggle.addEventListener('click', () => {
  const next = !browserSaveEnabled();
  try { localStorage.setItem(BROWSER_SAVE_KEY, next ? 'on' : 'off'); } catch {}
  settingsNote.textContent = next ? (text.resultsSavedDevice || 'Results will be saved on this device.') : (text.resultsNotSavedDevice || 'Results will no longer be saved on this device.');
  renderSettings();
});
watchButton.addEventListener('click', async () => {
  const digits = String(lastResult?.phone || '').replace(/\D/g, '');
  if (!/^\d{7,15}$/.test(digits)) return;
  const watching = watchState.watches.some(w => String(w.number) === digits);
  watchButton.disabled = true;
  try {
    const info = lastResult?.result?.banInfo || {};
    const data = await serverlessCall('watchSettings', {
      action: watching ? 'remove' : 'add', number: digits,
      meta: { banType: info.banType, appealStatus: info.appealStatus, appealCreatedAt: info.appealCreatedAt, banDate: info.banDate, canAppeal: info.canAppeal },
    });
    watchState = { notifyUnban: data.notifyUnban === true, watches: data.watches || [] };
    renderSettings(); updateWatchButton();
    inlineNote.textContent = watching ? (text.stoppedWatching || 'Stopped watching this number.') : `${text.listeningForUnban || 'Listening for unban'}.`;
    try { webApp?.HapticFeedback?.notificationOccurred?.('success'); } catch {}
  } catch { inlineNote.textContent = text.failed; }
  finally { watchButton.disabled = false; }
});
statsOpen.addEventListener('click', async () => {
  showView('stats');
  await refreshLiveStats(false);
});

adminOpen.addEventListener('click', async () => {
  if (appMode !== 'member' || appData?.isAdmin !== true) return;
  showView('admin');
  adminFeedback.textContent = '';
  await refreshAdminStatus();
});
adminUsersOpen.addEventListener('click', async () => {
  if (appMode !== 'member' || appData?.isAdmin !== true) return;
  showView('admin-users');
  adminUsersFeedback.textContent = '';
  await loadAdminUsers(false);
});

numberInput.addEventListener('input', updateMainBotLink);
openMainBotLink?.addEventListener('click', event => {
  if (typeof webApp?.openTelegramLink !== 'function') return;
  event.preventDefault();
  webApp.openTelegramLink(openMainBotLink.href);
});

adminUsersSearchButton.addEventListener('click', () => { void loadAdminUsers(false); });
adminUserSearch.addEventListener('keydown', event => {
  if (event.key === 'Enter') { event.preventDefault(); void loadAdminUsers(false); }
});
adminUserSearch.addEventListener('input', () => {
  clearTimeout(adminSearchTimer);
  adminSearchTimer = setTimeout(() => { void loadAdminUsers(false); }, 280);
});
adminUsersLoadMore.addEventListener('click', () => { void loadAdminUsers(true); });
adminUserHistoryMore.addEventListener('click', () => {
  if (selectedAdminUserId) void loadAdminUserDetails(selectedAdminUserId, adminHistoryNextOffset, true);
});
document.getElementById('admin-user-detail-close').addEventListener('click', () => {
  selectedAdminUserId = null;
  adminHistoryRequestId++;
  adminUserDetails.hidden = true;
  for (const row of adminUsersList.querySelectorAll('.admin-user-result')) row.dataset.selected = 'false';
});

historyBack.addEventListener('click', () => showView('home'));
statsBack.addEventListener('click', () => showView('home'));
adminBack.addEventListener('click', () => showView('home'));
adminUsersBack.addEventListener('click', () => showView('admin'));
webApp?.onEvent?.('backButtonClicked', () => showView(!adminUsersView.hidden ? 'admin' : 'home'));

adminMaintenanceToggle.addEventListener('click', async () => {
  adminMaintenanceToggle.disabled = true;
  adminFeedback.textContent = '';
  try {
    const status = await serverlessCall('adminControl', { action: 'toggleMaintenance' });
    renderAdminStatus(status);
    adminFeedback.textContent = status.maintenance ? text.maintenanceEnabled : text.maintenanceDisabled;
  } catch (error) {
    adminFeedback.textContent = text.maintenanceUpdateFailed;
  } finally { adminMaintenanceToggle.disabled = false; }
});

async function changeAdminUserAccess(action, selectedUserId = null, selectedReason = null) {
  const feedback = selectedUserId && !adminUsersView.hidden ? adminUsersFeedback : adminFeedback;
  const userId = String(selectedUserId ?? adminUserId.value).trim();
  if (!/^[1-9]\d{4,14}$/.test(userId)) {
    feedback.textContent = text.validTelegramId;
    adminUserId.focus();
    return;
  }
  const reason = action === 'ban' ? String(selectedReason ?? adminUserReason.value).trim().slice(0, 256) : '';
  if (action === 'ban' && !window.confirm(`Ban Telegram user ${userId}?${reason ? `\nReason: ${reason}` : ''}`)) return;
  const buttons = [
    document.getElementById('admin-ban'), document.getElementById('admin-unban'),
    document.getElementById('admin-selected-user-ban'), document.getElementById('admin-selected-user-unban'),
  ];
  buttons.forEach(button => { button.disabled = true; });
  feedback.textContent = '';
  try {
    const status = await serverlessCall('adminControl', { action, userId, reason });
    lastAdminStatus = status;
    renderAdminStatus(status);
    feedback.textContent = status.banned
      ? `User ${userId} banned.${status.banReason ? ' The provided reason will be shown to them.' : ''}`
      : `User ${userId} unbanned.`;
    if (action === 'ban') adminUserReason.value = '';
    if (selectedAdminUserId === userId) {
      await Promise.all([loadAdminUserDetails(userId, 0, false), loadAdminUsers(false)]);
    } else {
      await loadAdminUsers(false);
    }
  } catch (error) {
    feedback.textContent = error?.message || 'User access could not be updated.';
  } finally { buttons.forEach(button => { button.disabled = false; }); }
}

document.getElementById('admin-ban').addEventListener('click', () => changeAdminUserAccess('ban'));
document.getElementById('admin-unban').addEventListener('click', () => changeAdminUserAccess('unban'));
document.getElementById('admin-selected-user-ban').addEventListener('click', () => {
  if (selectedAdminUserId) void changeAdminUserAccess('ban', selectedAdminUserId, adminSelectedUserReason.value);
});
document.getElementById('admin-selected-user-unban').addEventListener('click', () => {
  if (selectedAdminUserId) void changeAdminUserAccess('unban', selectedAdminUserId, '');
});
adminBroadcastStart.addEventListener('click', async () => {
  adminBroadcastStart.disabled = true;
  broadcastStopRequested = false;
  try {
    const status = await serverlessCall('adminControl', { action: 'resumeBroadcast', jobId: lastAdminStatus?.broadcast?.id });
    lastAdminStatus = status;
    renderAdminStatus(status);
    await runBroadcastLoop(status);
  } catch (error) {
    adminFeedback.textContent = text.broadcastResumeFailed;
    adminBroadcastStart.disabled = false;
  }
});
adminBroadcastPause.addEventListener('click', async () => {
  broadcastStopRequested = true;
  adminBroadcastPause.disabled = true;
  try {
    const status = await serverlessCall('adminControl', { action: 'pauseBroadcast', jobId: lastAdminStatus?.broadcast?.id });
    lastAdminStatus = status;
    renderAdminStatus(status);
    adminFeedback.textContent = text.broadcastPausedMsg;
  } catch (error) {
    adminFeedback.textContent = text.broadcastPauseFailed;
  }
});
adminBroadcastCancel.addEventListener('click', async () => {
  if (!window.confirm('Stop sending to the remaining users? This broadcast cannot be resumed.')) return;
  broadcastStopRequested = true;
  adminBroadcastCancel.disabled = true;
  try {
    const status = await serverlessCall('adminControl', { action: 'cancelBroadcast', jobId: lastAdminStatus?.broadcast?.id });
    lastAdminStatus = status;
    renderAdminStatus(status);
    adminFeedback.textContent = text.broadcastStoppedMsg;
  } catch (error) {
    adminFeedback.textContent = text.broadcastStopFailed;
  }
});
adminBroadcastRefresh.addEventListener('click', () => refreshAdminStatus(false));
document.querySelector('.admin-broadcast-link')?.addEventListener('click', event => {
  if (typeof webApp?.openTelegramLink !== 'function') return;
  event.preventDefault();
  webApp.openTelegramLink(event.currentTarget.href);
});

document.getElementById('history-refresh').addEventListener('click', async () => {
  const button = document.getElementById('history-refresh');
  button.disabled = true;
  try { await loadAppData(); }
  catch { historyList.textContent = text.failed; document.getElementById('history-count').textContent = '—'; document.getElementById('history-total').textContent = ''; }
  finally { button.disabled = false; }
});

statsRefreshButton.addEventListener('click', () => refreshLiveStats(false));
statsRangeButtons.forEach(button => button.addEventListener('click', () => {
  const range = Number(button.dataset.statsRange);
  if (![7, 30, 90].includes(range) || range === selectedStatsDays) return;
  selectedStatsDays = range;
  statsRangeButtons.forEach(item => {
    const selected = Number(item.dataset.statsRange) === range;
    item.setAttribute('aria-pressed', String(selected));
    item.classList.toggle('is-active', selected);
  });
  void refreshLiveStats(false);
}));
document.getElementById('language-select').addEventListener('change', async event => {
  const requestedLanguage = event.target.value;
  if (!requestedLanguage || requestedLanguage === selectedLanguage) return;
  // Instant: translate the whole UI locally first, no reload, no waiting.
  await applyLanguageLocal(requestedLanguage);
  try { webApp?.HapticFeedback?.selectionChanged?.(); } catch {}
  if (appMode === 'preview') return;
  // Then persist on the server and refresh account data in the background.
  try {
    await serverlessCall('setMiniAppLanguage', { language: requestedLanguage });
    await loadAppData();
  } catch {
    inlineNote.textContent = text.failed;
  }
});
const launchCheckNumber = getLaunchCheckNumber();
if (webApp) {
  try { webApp.ready?.(); webApp.expand?.(); } catch {}
  setTheme();
  webApp.onEvent?.('themeChanged', setTheme);
  try { webApp.BackButton?.hide?.(); } catch {}
}

if (typeof webApp?.Serverless?.call === 'function') {
  appMode = 'loading';
  previewCard.hidden = true;
  historyToggle.hidden = true;
  settingsOpen.hidden = true;
  statsOpen.hidden = true;
  adminOpen.hidden = true;
  numberInput.disabled = true;
  submitButton.disabled = true;
  document.getElementById('language-select').disabled = true;
  loadAppData().then(() => {
    enterMemberMode();
  }).catch(error => {
    // Opened from another bot or without verified data for this bot:
    // show the beautiful preview; checking hands off to the main bot,
    // where it is verified and saved automatically.
    if (!telegramLaunchContext || error?.parameters?.code === 'TELEGRAM_USER_REQUIRED') return enterPreviewMode();
    return showMemberLoadError(error);
  }).finally(() => {
    if (appMode === 'member') {
      numberInput.disabled = false;
      submitButton.disabled = false;
      document.getElementById('language-select').disabled = false;
    }
    if (launchCheckNumber) {
      numberInput.value = launchCheckNumber;
      updateMainBotLink();
      if (!launchCheckHandled && appMode === 'member') {
        launchCheckHandled = true;
        form.requestSubmit();
      }
    }
    if (appMode === 'member') {
      if (!statsView.hidden) void refreshLiveStats(false);
      if (!adminView.hidden) void refreshAdminStatus();
      if (!adminUsersView.hidden) void loadAdminUsers(false);
      setInterval(() => { if (!document.hidden && !statsView.hidden) refreshLiveStats(true); }, 60_000);
    }
  });
  document.addEventListener('visibilitychange', () => {
    if (appMode === 'member' && !document.hidden) {
      if (!statsView.hidden && Date.now() - statsRefreshedAt >= 60_000) refreshLiveStats(true);
      if (!adminView.hidden) void refreshAdminStatus();
      if (!adminUsersView.hidden) void loadAdminUsers(false);
    }
  });
} else {
  // Browser or a Telegram client without verified Mini App data:
  // the full site is viewable as a preview, never a forced sign-in wall.
  void enterPreviewMode().then(() => {
    if (launchCheckNumber) {
      numberInput.value = launchCheckNumber;
      updateMainBotLink();
    }
  });
}

// Android app download popup: normal website visitors on Android
// (and desktop) only. Never inside Telegram (initData/platform),
// never on iPhone/iPad where an APK cannot install. Dismissal is
// remembered for 7 days; checking is never blocked.
(() => {
  const popup = document.getElementById('apk-popup');
  if (!popup) return;
  const ua = navigator.userAgent || '';
  const isIOS = /iPhone|iPad|iPod/i.test(ua)
    || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  const isAndroid = /Android/i.test(ua);
  if (telegramLaunchContext || isIOS) return;
  if (!isAndroid && !/Windows|Macintosh|Linux|CrOS/i.test(ua)) return;
  const KEY = 'venom_apk_popup_dismissed_at';
  const WEEK = 7 * 24 * 60 * 60 * 1000;
  try {
    const dismissedAt = Number(localStorage.getItem(KEY) || 0);
    if (dismissedAt && Date.now() - dismissedAt < WEEK) return;
  } catch {}
  const dismiss = () => {
    popup.hidden = true;
    try { localStorage.setItem(KEY, String(Date.now())); } catch {}
  };
  document.getElementById('apk-popup-close')?.addEventListener('click', dismiss);
  document.getElementById('apk-popup-later')?.addEventListener('click', dismiss);
  document.getElementById('apk-popup-download')?.addEventListener('click', dismiss);
  popup.addEventListener('click', event => { if (event.target === popup) dismiss(); });
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && !popup.hidden) dismiss();
  });
  setTimeout(() => { popup.hidden = false; }, 2500);
})();


window.addEventListener('venom:telegram-user', event => {
  const account = event.detail?.account || {};
  const entries = (Array.isArray(account.history) ? account.history : []).map(e => ({ number: String(e.number||'').replace(/^\+/,''), status: e.status === 'active' ? 'not_banned' : e.status, checkedAt: e.checkedAt }));
  renderHistory(entries, Math.max(Number(account.totalSearches)||0, entries.length));
  if (Array.isArray(account.watches)) { watchState = { notifyUnban: account.settings?.notifyUnban === true, watches: account.watches }; if (typeof renderWatchList === 'function') renderWatchList(); }
});
window.addEventListener('venom:telegram-logout', () => {
  lastResult = null;
  lastErrorKey = null;
  lastErrorParams = {};
  lastHistoryEntries = [];
  lastHistoryTotal = 0;
  watchState = { notifyUnban: false, watches: [] };
  if (typeof appData !== 'undefined') appData = null;
  if (typeof lastAdminStatus !== 'undefined') lastAdminStatus = null;
  if (typeof lastAdminUsers !== 'undefined') lastAdminUsers = null;
  if (typeof lastAdminDetails !== 'undefined') lastAdminDetails = null;
  if (typeof selectedAdminUserId !== 'undefined') selectedAdminUserId = null;
  renderHistory([], 0);
  if (typeof renderWatchList === 'function') renderWatchList();
  showView('home', { updateLocation: false });
});



// Full security gate (website only; public APIs are not gated). The gate in
// index.html runs before the website displays: a new browser completes the
// check there, passing sets the signed remember cookie, and later visits
// open straight away. Checks simply wait for the gate to pass; the cookie
// then covers the request, so no fresh token is sent.
window.__venomTurnstileToken = async () => {
  if (window.__venomGatePassed) await window.__venomGatePassed.catch(() => false);
  return '';
};
