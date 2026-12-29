(() => {
  const CLIENT_ID = '8814155035';
  let currentAccount = null;
  let pollTimer = null;
  let syncPollTimer = null;
  let loadMePromise = null;
  let authGeneration = 0;
  let lastLoadAt = 0;

  const $ = id => document.getElementById(id);
  const escapeHtml = value => String(value ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  function cleanName(value, username) {
    let name = value;
    if (name && typeof name === 'object') name = name.name || [name.first_name || name.given_name, name.last_name || name.family_name].filter(Boolean).join(' ');
    name = String(name || '')
      .replace(/\{[^}]*\}/g, ' ')          // strip JSON fragments
      .replace(/["'`;]/g, ' ')
      .replace(/\s+/g, ' ')
      .replace(/^[\s·•|\-]+|[\s·•|\-]+$/g, '')
      .trim();
    if (!name || /^[{\[]/.test(name)) name = username ? '@' + String(username).replace(/^@/, '') : 'Telegram user';
    return name.slice(0, 75);
  }
  const cleanUsername = value => String(value || '').replace(/^@/, '').replace(/[^A-Za-z0-9_]/g, '').slice(0, 64);
  function setStatus(message, isError = false) {
    const el = $('tg-login-status');
    if (el) { el.textContent = message; el.style.color = isError ? '#ff9aa5' : ''; }
    const btn = $('tg-login-btn');
    if (btn && !btn.hidden && !currentAccount) {
      const label = btn.querySelector('.tg-btn-label');
      if (label) label.textContent = /signing|loading/i.test(message) ? 'Connecting…' : 'Continue with Telegram';
    }
  }
  const planeSvg = '<svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true"><path d="M21.9 4.4 19 19.1c-.2 1-.8 1.2-1.7.8l-4.6-3.4-2.2 2.1c-.3.3-.5.5-1 .5l.4-4.7L18 6.9c.4-.3-.1-.5-.6-.2L7.2 13.1 2.8 11.7c-1-.3-1-1 .2-1.4l17.3-6.7c.8-.3 1.5.2 1.6.8Z"/></svg>';
  function openProfile() {
    const modal = $('tg-profile-modal');
    if (!modal) return;
    modal.hidden = false;
    requestAnimationFrame(() => modal.classList.add('open'));
    document.body.classList.add('tg-modal-open');
    $('tg-profile-close')?.focus();
  }
  function closeProfile() {
    const modal = $('tg-profile-modal');
    if (!modal) return;
    modal.classList.remove('open');
    document.body.classList.remove('tg-modal-open');
    setTimeout(() => { modal.hidden = true; }, 180);
    $('tg-profile-btn')?.focus();
  }
  function panel() {
    if ($('tg-profile-btn')) return;
    const tools = document.querySelector('.topbar-tools');
    const button = document.createElement('button');
    button.id = 'tg-profile-btn';
    button.className = 'tg-profile-btn';
    button.type = 'button';
    button.setAttribute('aria-label', 'Continue with Telegram');
    button.setAttribute('aria-haspopup', 'dialog');
    button.innerHTML = `<span class="tg-profile-btn-icon">${planeSvg}</span><span class="tg-profile-btn-label">Continue</span>`;
    button.onclick = openProfile;
    if (tools) tools.append(button); else document.querySelector('.topbar')?.append(button);

    const modal = document.createElement('div');
    modal.id = 'tg-profile-modal';
    modal.className = 'tg-profile-modal';
    modal.hidden = true;
    modal.innerHTML = `
      <div class="tg-profile-backdrop" data-tg-close></div>
      <section class="tg-profile-sheet" role="dialog" aria-modal="true" aria-labelledby="tg-profile-title">
        <div class="tg-sheet-grab" aria-hidden="true"></div>
        <div class="tg-head"><div><p class="tg-kicker">Telegram account</p><h2 id="tg-profile-title">Your profile</h2></div><span class="tg-state" id="tg-state">Not connected</span><button id="tg-profile-close" class="tg-profile-close" type="button" aria-label="Close profile">×</button></div>
        <p id="tg-login-status" role="status">Continue with Telegram to load your history and settings.</p>
        <button id="tg-login-btn" class="tg-connect-btn" type="button">${planeSvg}<span class="tg-btn-label">Continue with Telegram</span></button>
        <div id="tg-account" hidden></div>
      </section>`;
    document.body.append(modal);
    modal.querySelector('[data-tg-close]').onclick = closeProfile;
    $('tg-profile-close').onclick = closeProfile;
    document.addEventListener('keydown', event => { if (event.key === 'Escape' && !modal.hidden) closeProfile(); });
  }

  function historyRows(history = []) {
    if (!history.length) return '<div class="tg-empty">No saved checks yet. Your checks will appear here.</div>';
    return '<div class="tg-history">' + history.slice(0, 10).map(entry => {
      const when = entry.checkedAt ? new Date(entry.checkedAt).toLocaleString() : '';
      const status = String(entry.status || 'unknown').replaceAll('_', ' ');
      const cls = /active|not banned|unbanned/.test(status) ? 'ok' : /banned|blocked/.test(status) ? 'bad' : '';
      return `<div class="tg-history-item"><span><strong>${escapeHtml(entry.number)}</strong>${entry.country ? ` · ${escapeHtml(entry.country)}` : ''}<small>${escapeHtml(when)}</small></span><span class="tg-badge ${cls}">${escapeHtml(status)}</span></div>`;
    }).join('') + '</div>';
  }

  function applyAccount(data) {
    currentAccount = data?.account || null;
    const rawUser = data?.user || currentAccount?.profile || {};
    const username = cleanUsername(rawUser.username);
    const user = { ...rawUser, username, name: cleanName(rawUser.name, username) };
    const account = currentAccount || {};
    const settings = { ...(account.settings || {}) };
    if (['gold','emerald','royal','rose'].includes(settings.theme)) settings.theme = 'dark';
    let localTheme = null, localThemeAt = 0;
    try { localTheme = localStorage.getItem('venom_theme'); if (['gold','emerald','royal','rose'].includes(localTheme)) localTheme = 'dark'; localThemeAt = Number(localStorage.getItem('venom_theme_updated_at') || 0); } catch {}
    const serverThemeAt = Number(settings.themeUpdatedAt || settings.updatedAt || 0);
    const localThemeWins = localTheme && localTheme !== settings.theme && (!serverThemeAt || localThemeAt >= serverThemeAt || !localThemeAt);
    if (localThemeWins) {
      settings.theme = localTheme;
      settings.themeUpdatedAt = localThemeAt || Date.now();
      try { localStorage.setItem('venom_theme_updated_at', String(settings.themeUpdatedAt)); } catch {}
      queueMicrotask(() => saveSettingsObject(settings).catch(() => {}));
    }
    const history = Array.isArray(account.history) ? account.history : [];
    const total = Number(account.totalSearches || history.length || 0);
    const pendingSync = account.sync?.pendingSync === true;
    setStatus(pendingSync ? 'Syncing your Telegram data…' : '');
    $('tg-login-status').hidden = !pendingSync;
    if (pendingSync) pollForSync();
    const state = $('tg-state');
    if (state) { state.className = 'tg-state on'; state.innerHTML = '<span class="tg-dot"></span>Connected'; }
    try { localStorage.setItem('venom_tg_profile_hint', JSON.stringify({name:user.name,username,picture:user.picture||'',id:user.id||'',theme:settings.theme||localStorage.getItem('venom_theme')||'auto',themeUpdatedAt:settings.themeUpdatedAt||localThemeAt||0})); } catch {}
    $('tg-login-btn').hidden = true;
    const profileButton = $('tg-profile-btn');
    if (profileButton) {
      profileButton.classList.add('connected');
      profileButton.setAttribute('aria-label', `Open profile for ${user.name}`);
      profileButton.innerHTML = user.picture
        ? `<img src="${escapeHtml(user.picture)}" alt=""><span class="tg-dot"></span>`
        : `<span class="tg-profile-btn-initial">${escapeHtml((user.name.replace(/^@/, '')[0] || 'T').toUpperCase())}</span><span class="tg-dot"></span>`;
    }
    const box = $('tg-account');
    box.hidden = false;
    const initial = escapeHtml((user.name.replace(/^@/, '')[0] || 'T').toUpperCase());
    const languages = [['en','English'],['ar','العربية'],['fa','فارسی'],['ur','اردو'],['es','Español'],['fr','Français'],['pt','Português'],['ru','Русский'],['tr','Türkçe'],['id','Indonesia'],['hi','हिन्दी'],['bn','বাংলা'],['zh','中文'],['ja','日本語'],['ko','한국어'],['de','Deutsch'],['it','Italiano'],['nl','Nederlands'],['pl','Polski'],['uk','Українська'],['vi','Tiếng Việt']];
    box.innerHTML = `
      <div class="tg-profile">
        <div class="tg-photo-ring">${user.picture ? `<img src="${escapeHtml(user.picture)}" alt="">` : `<span class="tg-photo-fallback">${initial}</span>`}<span class="tg-dot"></span></div>
        <div class="tg-profile-copy">
          <p class="tg-name">${escapeHtml(user.name)}</p>
          ${username ? `<p class="tg-username">@${escapeHtml(username)}</p>` : ''}
          <p class="tg-id">Telegram ID: ${escapeHtml(user.id || '')}</p>
        </div>
        <button id="tg-logout-btn" class="tg-logout" type="button">Log out</button>
      </div>
      <div class="tg-stats">
        <div class="tg-stat accent"><span>Total checks</span><strong>${total.toLocaleString()}</strong></div>
        <div class="tg-stat"><span>Saved in history</span><strong>${history.length.toLocaleString()}</strong></div>
      </div>
      <div class="tg-section"><h3>Settings</h3>
        <div class="tg-settings">
          <label class="tg-field"><span>Theme<small>Whole app appearance</small></span>
            <select id="tg-setting-theme" class="tg-select">
              ${['auto', 'light', 'dark'].map(theme => `<option value="${theme}" ${settings.theme === theme ? 'selected' : ''}>${theme[0].toUpperCase() + theme.slice(1)}</option>`).join('')}
            </select></label>
          <label class="tg-field"><span>Language<small>App language</small></span>
            <select id="tg-setting-language" class="tg-select">
              ${languages.map(([code,label]) => `<option value="${code}" ${(settings.language||'en') === code ? 'selected' : ''}>${label}</option>`).join('')}
            </select></label>
          <label class="tg-field"><span>Unban notifications<small>Alert me when a number is unbanned</small></span>
            <span class="tg-switch"><input id="tg-setting-notify" type="checkbox" ${settings.notifyUnban ? 'checked' : ''}><i></i></span></label>
          <label class="tg-field"><span>Save my checks<small>Keep checks in my history</small></span>
            <span class="tg-switch"><input id="tg-setting-save" type="checkbox" ${settings.saveResults !== false ? 'checked' : ''}><i></i></span></label>
          <button id="tg-settings-save" class="tg-save" type="button">Save settings</button>
          <p id="tg-settings-status" role="status"></p>
        </div>
      </div>`;
    $('tg-logout-btn').onclick = logout;

    // Mirror account data into the existing Mini App-style sections.
    try {
      if (settings.theme) { localStorage.setItem('venom_theme', settings.theme); if (settings.themeUpdatedAt) localStorage.setItem('venom_theme_updated_at', String(settings.themeUpdatedAt)); }
      if (settings.language) localStorage.setItem('venom_language', settings.language);
      localStorage.setItem('venom_browser_save_results', settings.saveResults === false ? 'off' : 'on');
      if (Array.isArray(account.history)) {
        localStorage.setItem('venom_browser_history_total', String(total));
        localStorage.setItem('venom_browser_history_v1', JSON.stringify(account.history.slice(0, 10).map(entry => ({
          number: String(entry.number || '').replace(/^\+/, ''),
          status: entry.status === 'active' ? 'not_banned' : entry.status,
          checkedAt: entry.checkedAt,
        }))));
      }
    } catch {}
    window.dispatchEvent(new CustomEvent('venom:apply-theme', { detail: { theme: settings.theme || 'auto', updatedAt: settings.themeUpdatedAt || 0 } }));
    const language = $('language-select');
    if (language && settings.language && [...language.options].some(option => option.value === settings.language)) {
      language.value = settings.language;
      language.dispatchEvent(new Event('change', { bubbles: true }));
    }
    $('tg-settings-save').onclick = saveSettings;
    window.dispatchEvent(new CustomEvent('venom:telegram-user', { detail: data }));
  }

  async function saveSettingsObject(settings) {
    if (['gold','emerald','royal','rose'].includes(settings.theme)) settings = { ...settings, theme: 'dark' };
    settings = { ...settings, themeUpdatedAt: settings.themeUpdatedAt || Date.now(), updatedAt: Date.now() };
    const response = await fetch('/api/account/settings', {
      method: 'POST', credentials: 'same-origin',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ settings }),
    });
    const data = await response.json().catch(() => ({}));
    if (!response.ok || data.ok !== true) throw new Error(data.message || data.error || 'Settings could not be saved.');
    if (currentAccount) currentAccount.settings = data.settings || settings;
    try {
      localStorage.setItem('venom_theme', settings.theme);
      localStorage.setItem('venom_theme_updated_at', String(settings.themeUpdatedAt));
      localStorage.setItem('venom_language', settings.language || 'en');
      localStorage.setItem('venom_browser_save_results', settings.saveResults ? 'on' : 'off');
      const hint = JSON.parse(localStorage.getItem('venom_tg_profile_hint') || 'null');
      if (hint) localStorage.setItem('venom_tg_profile_hint', JSON.stringify({ ...hint, theme: settings.theme, themeUpdatedAt: settings.themeUpdatedAt }));
    } catch {}
    window.dispatchEvent(new CustomEvent('venom:apply-theme', { detail: { theme: settings.theme, updatedAt: settings.themeUpdatedAt } }));
    return data;
  }

  async function saveSettings() {
    const settings = {
      theme: $('tg-setting-theme').value,
      language: $('tg-setting-language').value || 'en',
      notifyUnban: $('tg-setting-notify').checked,
      saveResults: $('tg-setting-save').checked,
      themeUpdatedAt: Date.now(),
    };
    const status = $('tg-settings-status');
    status.textContent = 'Saving…';
    try {
      const data = await saveSettingsObject(settings);
      status.textContent = data.saved ? 'Settings saved.' : 'Settings saved on this device.';
    } catch (error) { status.textContent = error.message; }
  }

  window.addEventListener('venom:theme-changed', event => {
    if (!currentAccount || event.detail?.source === 'sync') return;
    const settings = { ...(currentAccount.settings || {}), theme: event.detail.theme, themeUpdatedAt: event.detail.updatedAt || Date.now() };
    currentAccount.settings = settings;
    saveSettingsObject(settings).catch(() => {});
  });

  function clearSyncedData() {
    authGeneration += 1;
    loadMePromise = null;
    currentAccount = null;
    clearTimeout(pollTimer); pollTimer = null;
    clearTimeout(syncPollTimer); syncPollTimer = null;
    const syncedKey = key => /^(venom_|telegram_|tg_)/i.test(key) || /(telegram|account|profile|history|settings|sync|watch)/i.test(key);
    const clearStorage = () => {
      for (const store of [window.localStorage, window.sessionStorage]) {
        try {
          for (const key of Object.keys(store)) if (syncedKey(key)) store.removeItem(key);
        } catch {}
      }
    };
    clearStorage();
    const account = $('tg-account');
    if (account) { account.innerHTML = ''; account.hidden = true; }
    const login = $('tg-login-btn');
    if (login) login.hidden = false;
    const state = $('tg-state');
    if (state) { state.className = 'tg-state'; state.textContent = 'Not connected'; }
    const profileButton = $('tg-profile-btn');
    if (profileButton) {
      profileButton.classList.remove('connected');
      profileButton.setAttribute('aria-label', 'Continue with Telegram');
      profileButton.innerHTML = `<span class="tg-profile-btn-icon">${planeSvg}</span><span class="tg-profile-btn-label">Continue</span>`;
    }
    setStatus('Continue with Telegram to load your history and settings.');
    const status = $('tg-login-status'); if (status) status.hidden = false;
    // Clear every synced surface in the main app immediately.
    for (const id of ['history-list','history-total','watch-list','settings-note','inline-note','result-title','result-description','result-number','result-country','result-time','ban-details']) {
      const el = $(id); if (el) el.textContent = '';
    }
    const count = $('history-count'); if (count) count.textContent = '0';
    const result = $('result-card'); if (result) result.hidden = true;
    const admin = $('admin-open'); if (admin) admin.hidden = true;
    for (const id of ['history-search','history-date','phone-number']) { const el=$(id); if (el) el.value=''; }
    for (const id of ['notify-toggle','save-toggle']) { const el=$(id); if (el) el.setAttribute('aria-checked', id === 'save-toggle' ? 'true' : 'false'); }
    window.dispatchEvent(new CustomEvent('venom:apply-theme', { detail: { theme: 'auto', updatedAt: 0 } }));
    const language = $('language-select');
    if (language && [...language.options].some(option => option.value === 'en')) {
      language.value = 'en';
      language.dispatchEvent(new Event('change', { bubbles: true }));
    }
    window.dispatchEvent(new CustomEvent('venom:telegram-logout'));
    clearStorage();
  }

  async function logout() {
    clearSyncedData();
    closeProfile();
    await fetch('/api/auth/logout', { method: 'POST', credentials: 'same-origin', cache: 'no-store' }).catch(() => {});
    clearSyncedData();
  }
  async function fetchJson(url, options = {}, timeoutMs = 8000) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetch(url, { credentials: 'same-origin', cache: 'no-store', ...options, signal: controller.signal });
      return { response, data: await response.json().catch(() => ({})) };
    } finally { clearTimeout(timer); }
  }
  async function loadMe(force = false) {
    if (loadMePromise) return loadMePromise;
    if (!force && Date.now() - lastLoadAt < 60_000) return !!currentAccount;
    const generation = authGeneration;
    loadMePromise = (async () => {
      try {
        const { response, data } = await fetchJson('/api/auth/me');
        lastLoadAt = Date.now();
        if (generation !== authGeneration) return false;
        if (response.ok && data.ok) { applyAccount(data); return true; }
        if (response.status === 401) {
          if (currentAccount) clearSyncedData();
          else { try { localStorage.removeItem('venom_tg_profile_hint'); } catch {} }
        }
      } catch {}
      return false;
    })();
    try { return await loadMePromise; } finally { if (generation === authGeneration) loadMePromise = null; }
  }
  function showProfileHint() {
    try {
      const hint = JSON.parse(localStorage.getItem('venom_tg_profile_hint') || 'null');
      if (hint?.id) {
        setStatus(`Connected as ${hint.username ? '@' + cleanUsername(hint.username) : cleanName(hint.name, hint.username)} — loading your account…`);
        const profileButton = $('tg-profile-btn');
        if (profileButton && hint.picture) {
          profileButton.classList.add('connected');
          profileButton.setAttribute('aria-label', 'Open your profile');
          profileButton.innerHTML = `<img src="${escapeHtml(hint.picture)}" alt=""><span class="tg-dot"></span>`;
        }
      }
    } catch {}
  }
  function pollForSync() {
    if (syncPollTimer) return;
    let tries = 0;
    const tick = async () => {
      tries += 1;
      const done = await loadMe(true);
      if (!done || currentAccount?.sync?.pendingSync !== true || tries >= 8) {
        clearTimeout(syncPollTimer); syncPollTimer = null; return;
      }
      // Scheduled sync runs every 15 minutes; poll gently (60s) x8.
      // Each poll can cost KV reads, so never poll tightly.
      syncPollTimer = setTimeout(tick, 60_000);
    };
    syncPollTimer = setTimeout(tick, 5_000);
  }
  function pollForLogin() {
    clearTimeout(pollTimer);
    let tries = 0;
    const tick = async () => {
      tries += 1;
      if (await loadMe(true) || tries >= 20) { clearTimeout(pollTimer); pollTimer = null; return; }
      pollTimer = setTimeout(tick, 3_000);
    };
    pollTimer = setTimeout(tick, 2_000);
  }

  window.onTelegramAuth = async data => {
    if (data?.error) {
      setStatus(`Telegram login failed: ${data.error}`, true);
      return;
    }
    const token = data?.id_token || data?.idToken || data?.token;
    if (!token) {
      setStatus('Telegram login failed: no login token was returned. Try again.', true);
      return;
    }
    setStatus('Signing you in…');
    try {
      const { response, data: result } = await fetchJson('/api/auth/telegram', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ id_token: token }),
      }, 12000);
      if (!response.ok || result.ok !== true) {
        const detail = result.message || result.error || `HTTP ${response.status}`;
        setStatus(`Telegram login failed: ${detail}`, true);
        alert(`Telegram login failed: ${detail}`);
        return;
      }
      authGeneration += 1;
      applyAccount(result); // login response already carries the account; no extra /api/auth/me
    } catch {
      setStatus('Telegram login failed: connection error. Try again.', true);
    }
  };

  async function init() {
    panel();
    const telegram = document.createElement('script');
    telegram.src = 'https://oauth.telegram.org/js/telegram-login.js';
    telegram.onload = () => window.Telegram?.Login?.init(
      { client_id: Number(CLIENT_ID), scope: ['profile'] },
      window.onTelegramAuth,
    );
    telegram.onerror = () => setStatus('Telegram login could not load. Refresh and try again.', true);
    document.head.append(telegram);

    $('tg-login-btn').onclick = () => {
      if (!window.Telegram?.Login) {
        setStatus('Telegram login is still loading. Try again in a moment.', true);
        return;
      }
      setStatus('Opening Telegram…');
      window.Telegram.Login.open(window.onTelegramAuth);
      pollForLogin();
    };

    showProfileHint();
    // No saved profile hint = no session: skip /api/auth/me entirely
    // (zero requests, zero KV reads for guests).
    let hasHint = false;
    try { hasHint = Boolean(JSON.parse(localStorage.getItem('venom_tg_profile_hint') || 'null')?.id); } catch {}
    const refresh = () => {
      if (document.hidden || !currentAccount) return;
      if (Date.now() - lastLoadAt > 60_000 && (currentAccount.sync?.pendingSync === true || Date.now() - lastLoadAt > 15 * 60_000)) loadMe(true);
    };
    document.addEventListener('visibilitychange', refresh);
    window.addEventListener('focus', refresh);
    window.addEventListener('pageshow', refresh);
    window.addEventListener('online', refresh);
    if (hasHint) await loadMe(true);
  }

  window.__venomAccount = () => currentAccount;
  init();
})();
