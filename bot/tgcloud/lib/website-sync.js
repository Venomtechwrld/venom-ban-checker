// Real website <-> bot/Mini App data sync.
//
// Why outbound: TGCloud endpoints only run with verified Telegram initData
// (a server-to-server call from the check website Worker gets 401 and the
// endpoint never runs), and TGCloud has no env/secret store. So the bot side
// pushes its account snapshot to the check Worker (Cloudflare KV hub) with a
// shared secret, and pulls queued website events (checks/settings made while
// signed in on check.venomtechwrld.name.ng) in the same exchange:
//   1. POST snapshot + ackIds=[]  -> Worker returns pending website events
//   2. import events into bot history/settings (deduped by event id)
//   3. POST fresh snapshot + ackIds -> Worker clears imported events
// Website checks therefore land in bot/Mini App history on the next bot or
// Mini App interaction, and bot/Mini App data is visible on the website as of
// the last bot/Mini App interaction. Fail-open everywhere: sync must never
// break a check, a settings tap, or Mini App open.
//
// The secret is server-side only and must be set privately, never committed (tgcloud modules are never shipped to
// the Mini App frontend). The same value must be set as the BOT_DATA_SECRET
// secret on the Cloudflare `check` Worker. Rotate by changing both and
// redeploying both sides.
import { fetch } from 'sdk';
import {
  appendHistoryAt, getHistory, getSearchCount, readState, readUser,
  recordCheckSource, saveUser, writeState,
} from './state.js';
import { listWatches, setNotifyUnban } from './watches.js';
import { LANGUAGES } from './ui.js';

export const WEBSITE_SYNC_URL = 'https://check.venomtechwrld.name.ng/api/internal/bot-sync';
export const WEBSITE_SYNC_SECRET = 'YOUR_WEBSITE_SYNC_SECRET'; // Set the real value privately; never commit it.

const THEMES = ['auto', 'light', 'dark'];
const migrateTheme = value => ['gold', 'emerald', 'royal', 'rose'].includes(value) ? 'dark' : value;
const importedKey = id => `website_sync_imported:${String(id)}`;

export function botHistoryStatus(status) {
  const value = String(status || '').toLowerCase();
  if (value === 'banned') return 'banned';
  if (value === 'blocked') return 'blocked';
  if (value === 'failed' || value === 'error') return 'failed';
  return 'not_banned'; // active / not_banned / ok
}

export async function buildBotSnapshot(userId) {
  const id = String(userId);
  const [profile, history, total, watches] = await Promise.all([
    readUser(id), getHistory(id, 500), getSearchCount(id), listWatches(id),
  ]);
  const prior = profile && typeof profile === 'object' ? profile : {};
  return {
    telegramId: id,
    profile: {
      id,
      name: String(prior.name || 'Unknown').slice(0, 75),
      username: prior.username ? String(prior.username).replace(/^@/, '').slice(0, 64) : '',
      picture: '',
    },
    settings: {
      theme: THEMES.includes(migrateTheme(prior.websiteTheme)) ? migrateTheme(prior.websiteTheme) : 'auto',
      language: LANGUAGES.some(item => item.code === prior.language) ? prior.language
        : LANGUAGES.some(item => item.code === prior.detectedLanguage) ? prior.detectedLanguage : 'en',
      notifyUnban: prior.notifyUnban === true,
      saveResults: prior.saveResults !== false,
    },
    history: history.map(row => ({
      number: `+${String(row.number).replace(/\D/g, '')}`,
      status: row.status === 'not_banned' ? 'active' : String(row.status || 'unknown'),
      checkedAt: Number(row.checkedAt) || Date.now(),
    })),
    totalSearches: Math.max(Number(total) || 0, history.length),
    watches: watches.map(w => ({
      number: String(w.number), createdAt: w.createdAt || null,
      lastCheckedAt: w.lastCheckedAt || null, lastStatus: w.lastStatus || null,
      nextCheckAt: w.nextCheckAt || null, watchReason: w.watchReason || null,
      banType: w.banType || null, appealStatus: w.appealStatus || null,
      appealCreatedAt: w.appealCreatedAt || null,
    })),
    syncedAt: Date.now(),
  };
}

async function postSync(snapshot, ackEventIds) {
  const response = await fetch(WEBSITE_SYNC_URL, {
    method: 'POST',
    headers: {
      'content-type': 'application/json',
      authorization: `Bearer ${WEBSITE_SYNC_SECRET}`,
    },
    body: JSON.stringify({ ...snapshot, ackEventIds }),
  });
  if (!response.ok) throw new Error(`WEBSITE_SYNC_HTTP_${response.status}`);
  const data = await response.json();
  if (!data?.ok) throw new Error('WEBSITE_SYNC_REJECTED');
  return data;
}

async function importWebsiteEvents(userId, events) {
  const id = String(userId);
  const ack = [];
  if (!Array.isArray(events) || !events.length) return ack;
  const importedRaw = await readState(importedKey(id), []);
  const imported = new Set((Array.isArray(importedRaw) ? importedRaw : []).map(String));
  let countsChanged = 0;
  for (const event of events.slice(0, 100)) {
    const eventId = String(event?.id || '');
    if (!eventId) continue;
    if (imported.has(eventId)) { ack.push(eventId); continue; }
    try {
      if (event.type === 'check') {
        const digits = String(event.entry?.number || '').replace(/\D/g, '');
        if (!/^\d{7,15}$/.test(digits)) { ack.push(eventId); continue; }
        await appendHistoryAt(id, digits, botHistoryStatus(event.entry?.status),
          Number(event.entry?.checkedAt) || Date.now());
        await recordCheckSource('website');
        countsChanged += 1;
      } else if (event.type === 'settings') {
        const settings = event.settings && typeof event.settings === 'object' ? event.settings : {};
        const prior = await readUser(id) || { id: Number(id) || id };
        const next = { ...prior };
        if (LANGUAGES.some(item => item.code === settings.language)) next.language = settings.language;
        if (THEMES.includes(migrateTheme(settings.theme))) next.websiteTheme = migrateTheme(settings.theme);
        if (typeof settings.saveResults === 'boolean') next.saveResults = settings.saveResults;
        await saveUser(id, next);
        if (typeof settings.notifyUnban === 'boolean'
          && settings.notifyUnban !== (prior.notifyUnban === true)) {
          await setNotifyUnban(id, settings.notifyUnban);
        }
      } else {
        ack.push(eventId);
        continue;
      }
      imported.add(eventId);
      ack.push(eventId);
    } catch {
      // Leave unacked: the Worker keeps it queued for the next sync.
    }
  }
  if (countsChanged) {
    const counts = await readState('search_counts', {});
    const safe = counts && typeof counts === 'object' && !Array.isArray(counts) ? counts : {};
    safe[id] = (Number(safe[id]) || 0) + countsChanged;
    await writeState('search_counts', safe);
  }
  if (ack.length) await writeState(importedKey(id), [...imported].slice(-500));
  return ack;
}

const inFlight = new Set();

// Returns the Worker response ({ pendingEvents, account, ... }) or null when
// sync is unavailable. Never throws.
export async function syncWebsiteAccount(userId) {
  const id = String(userId || '');
  if (!/^\d{1,16}$/.test(id) || inFlight.has(id)) return null;
  inFlight.add(id);
  try {
    const first = await postSync(await buildBotSnapshot(id), []);
    const ack = await importWebsiteEvents(id, first.pendingEvents);
    if (!ack.length) return first;
    return await postSync(await buildBotSnapshot(id), ack);
  } catch {
    return null;
  } finally {
    inFlight.delete(id);
  }
}
