// Held direct Android app <-> Telegram login/sync server core.
// Run: node tests/app-sync.test.mjs
import { createCipheriv, createHash, randomBytes } from 'node:crypto';
import {
  buildResponseEnvelopes, historyKey, mapHistoryStatus, mergeFavorites,
  mergeTotal, normalizeTheme, planHistoryImport, planWatchMerge,
  reconcileSettings, responseTopicForTokenHash, sanitizeAppEvent,
  sha256Hex, timingSafeEqual,
} from '../tgcloud/lib/app-sync-core.js';
import {
  APK_RELAY_KEY_BASE64, aesGcmEncryptPure, base64Decode,
  decryptApkEnvelope, encryptApkEnvelope, utf8Encode,
} from '../tgcloud/lib/apk-relay.js';

let passed = 0;
let failed = 0;
const ok = (cond, name) => {
  if (cond) { passed += 1; console.log(`ok - ${name}`); }
  else { failed += 1; console.log(`FAIL - ${name}`); }
};
const now = Date.UTC(2026, 11, 27, 3, 0, 0);

// SHA-256 matches Node crypto, including multi-block and UTF-8 input.
for (const text of ['', 'abc', 'x'.repeat(200), '𝐕𝐄𝐍𝐎𝐌 ✓']) {
  ok(sha256Hex(text) === createHash('sha256').update(text).digest('hex'),
    `sha256 matches node (${text.length} chars)`);
}
ok(timingSafeEqual('abc', 'abc') && !timingSafeEqual('abc', 'abd')
  && !timingSafeEqual('abc', 'abcd'), 'timing-safe equal');

// AES-GCM pure encrypt matches Node crypto byte for byte.
{
  const key = base64Decode(APK_RELAY_KEY_BASE64);
  const iv = randomBytes(12);
  const plaintext = utf8Encode('hello relay ✓ '.repeat(10));
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  const expected = Buffer.concat([
    cipher.update(Buffer.from(plaintext)), cipher.final(),
    cipher.getAuthTag(),
  ]);
  const actual = Buffer.from(aesGcmEncryptPure(key, iv, plaintext));
  ok(actual.equals(expected), 'aes-gcm pure encrypt matches node');
}

// Envelope encrypt -> existing decrypt round trip.
{
  const envelope = await encryptApkEnvelope({ v: 1, hello: 'world' });
  ok(/^v1\.[A-Za-z0-9+/=]+$/.test(envelope), 'envelope format');
  const decoded = await decryptApkEnvelope(envelope);
  ok(decoded.hello === 'world', 'envelope round trip');
}

// Response chunking: many chunks, each within relay caps, reassembles.
{
  const response = {
    v: 1, kind: 'login_result', ok: true,
    history: Array.from({ length: 500 }, (_, i) => ({
      id: i + 1, number: '2348012345678', status: 'banned',
      checkedAt: now - i * 1000,
    })),
    profile: { photo: `data:image/jpeg;base64,${'A'.repeat(20000)}` },
  };
  const envelopes = await buildResponseEnvelopes(response, 'login-abc');
  ok(envelopes.length > 1 && envelopes.length <= 40,
    `response chunked (${envelopes.length})`);
  ok(envelopes.every(envelope => envelope.length <= 3500),
    'every chunk envelope within 3500 chars');
  const chunks = [];
  for (const envelope of envelopes) chunks.push(await decryptApkEnvelope(envelope));
  ok(chunks.every((chunk, i) => chunk.type === 'app_response_chunk'
    && chunk.responseId === 'login-abc' && chunk.seq === i
    && chunk.total === envelopes.length), 'chunk headers ordered');
  const joined = chunks.map(chunk => chunk.part).join('');
  const parsed = JSON.parse(Buffer.from(joined, 'base64').toString('utf8'));
  ok(parsed.history.length === 500
    && parsed.profile.photo.length === response.profile.photo.length,
    'chunk reassembly restores response');
}

// Response topic derivation is stable and token-bound.
{
  const tokenHash = sha256Hex('session-token-example-1234567890');
  const topic = responseTopicForTokenHash(tokenHash);
  ok(topic === responseTopicForTokenHash(tokenHash.toUpperCase()),
    'topic stable/case-insensitive');
  ok(/^venom-app-[0-9a-f]{32}$/.test(topic), 'topic shape');
  ok(topic !== responseTopicForTokenHash(sha256Hex('other-token')),
    'topic differs per session');
}

// Sanitization: login request requires hashes only.
{
  const code = 'codeExample_1234567890abcd';
  const token = 'tokenExample_1234567890abcdefghij';
  const event = sanitizeAppEvent({
    v: 1, type: 'app_login_request', eventId: 'event-12345678',
    installId: 'install-12345678', codeHash: sha256Hex(code),
    sessionTokenHash: sha256Hex(token), appVersion: '5.4.0',
    sessionToken: token, code,
  }, now);
  ok(event?.codeHash === sha256Hex(code), 'login request accepted');
  ok(!('sessionToken' in event) && !('code' in event),
    'raw code/token dropped from login request');
  ok(sanitizeAppEvent({
    v: 1, type: 'app_login_request', eventId: 'event-12345678',
    installId: 'install-12345678', codeHash: 'not-a-hash',
    sessionTokenHash: sha256Hex(token),
  }, now) === null, 'login request with bad hash rejected');
}

// Sanitization: widget login carries id_token + session hash only.
{
  const token = 'tokenExample_1234567890abcdefghij';
  const idToken = `${'a'.repeat(40)}.${'b'.repeat(120)}.${'c'.repeat(80)}`;
  const event = sanitizeAppEvent({
    v: 1, type: 'app_widget_login', eventId: 'event-widget-1',
    installId: 'install-12345678', id_token: idToken,
    sessionTokenHash: sha256Hex(token), appVersion: '5.4.0',
    sessionToken: token,
  }, now);
  ok(event?.idToken === idToken
    && event.sessionTokenHash === sha256Hex(token),
  'widget login accepted');
  ok(!('sessionToken' in event), 'raw session token dropped from widget login');
  ok(sanitizeAppEvent({
    v: 1, type: 'app_widget_login', eventId: 'event-widget-1',
    installId: 'install-12345678', id_token: 'junk',
    sessionTokenHash: sha256Hex(token),
  }, now) === null, 'widget login with malformed id_token rejected');
  ok(sanitizeAppEvent({
    v: 1, type: 'app_widget_login', eventId: 'event-widget-1',
    installId: 'install-12345678',
    id_token: `${'a'.repeat(2000)}.${'b'.repeat(2000)}.${'c'.repeat(2000)}`,
    sessionTokenHash: sha256Hex(token),
  }, now) === null, 'oversized id_token rejected (relay cap)');
  ok(sanitizeAppEvent({
    v: 1, type: 'app_widget_login', eventId: 'event-widget-1',
    installId: 'install-12345678', id_token: idToken,
    sessionTokenHash: 'not-a-hash',
  }, now) === null, 'widget login with bad session hash rejected');
}

// Sanitization: sync push bounds and field cleaning.
{
  const token = 'tokenExample_1234567890abcdefghij';
  const event = sanitizeAppEvent({
    v: 1, type: 'app_sync_push', eventId: 'event-87654321',
    installId: 'install-12345678', sessionToken: token,
    history: [
      { id: 'h1', number: '+234 801 234 5678', status: 'active', checkedAt: now },
      { id: 'h2', number: '123', status: 'banned', checkedAt: now },
      { id: 'h3', number: '2348012345679', status: 'weird', checkedAt: now },
      ...Array.from({ length: 40 }, (_, i) => ({
        id: `hx${i}`, number: '2348012345678', status: 'banned',
        checkedAt: now - i,
      })),
    ],
    favorites: [{ number: '+1234567890', updatedAt: now, deleted: false },
      { number: 'bad' }],
    watches: [{ number: '2348012345678', updatedAt: now, deleted: true }],
    settings: {
      language: 'fr', theme: 'dark', notify: true, saveResults: false,
      updatedAt: now + 365 * 86400000,
    },
    profile: { name: '  Ada   Lovelace ', updatedAt: now },
    totalChecks: 999999999,
  }, now, ['en', 'fr']);
  ok(event.sessionTokenHash === sha256Hex(token), 'push token hashed');
  ok(event.history.length === 24, 'history bounded to 25, invalid dropped');
  ok(event.history[0].number === '2348012345678'
    && event.history[0].status === 'not_banned', 'history entry normalized');
  ok(event.history[1].status === 'failed', 'unknown status maps to failed');
  ok(event.favorites.length === 1 && event.watches[0].deleted === true,
    'favorites/watches cleaned');
  ok(event.settings.language === 'fr' && event.settings.theme === 'dark'
    && event.settings.notify === true && event.settings.saveResults === false,
    'settings cleaned');
  ok(event.settings.updatedAt <= now + 5 * 60 * 1000,
    'future settings stamp clamped');
  ok(event.profile.name === 'Ada Lovelace', 'profile name cleaned');
  ok(event.totalChecks === 10000000, 'total capped');
  ok(sanitizeAppEvent({
    v: 1, type: 'app_sync_push', eventId: 'event-87654321',
    installId: 'install-12345678', sessionToken: 'short',
  }, now) === null, 'short session token rejected');
  ok(sanitizeAppEvent({
    v: 1, type: 'sync_push', eventId: 'event-87654321',
    installId: 'install-12345678', sessionToken: token,
  }, now) === null, 'old removed sync_push type not revived');
}

// Merge rules.
{
  const merged = mergeFavorites(
    [{ number: '1111111', addedAt: 1, updatedAt: 10, deleted: false }],
    [{ number: '1111111', addedAt: 1, updatedAt: 5, deleted: true },
     { number: '2222222', addedAt: 2, updatedAt: 20, deleted: false }],
    now);
  const first = merged.favorites.find(item => item.number === '1111111');
  ok(first.deleted === false, 'older favorite tombstone loses');
  ok(merged.favorites.length === 2, 'favorite added');

  const plan = planWatchMerge(
    { '1111111': { updatedAt: 100, deleted: false } },
    [{ number: '1111111', updatedAt: 50, deleted: true },
     { number: '2222222', updatedAt: 60, deleted: true },
     { number: '3333333', updatedAt: 60, deleted: false }]);
  ok(plan.remove.length === 1 && plan.remove[0].number === '2222222',
    'watch removal only when stamp newer');
  ok(plan.add.length === 1 && plan.add[0].number === '3333333',
    'watch addition planned');

  const serverChanged = reconcileSettings({
    current: { language: 'fr', theme: 'auto', notify: false, saveResults: true },
    snapshot: { language: 'en', theme: 'auto', notify: false, saveResults: true },
    stamps: { language: 10 },
    incoming: { language: 'de', theme: 'dark', updatedAt: now - 1000 },
    now,
  });
  ok(serverChanged.values.language === 'fr',
    'bot/Mini App language change beats older app push');
  ok(serverChanged.values.theme === 'dark',
    'newer app theme applies');
  const appNewer = reconcileSettings({
    current: { language: 'fr', theme: 'auto', notify: false, saveResults: true },
    snapshot: { language: 'fr', theme: 'auto', notify: false, saveResults: true },
    stamps: { language: 10 },
    incoming: { language: 'de', updatedAt: now },
    now,
  });
  ok(appNewer.values.language === 'de' && appNewer.applied.includes('language'),
    'newer app language applies');

  const historyPlan = planHistoryImport(
    [{ id: 'a', number: '1111111', status: 'banned', checkedAt: 100 },
     { id: 'b', number: '2222222', status: 'not_banned', checkedAt: 200 },
     { id: 'c', number: '3333333', status: 'blocked', checkedAt: 300 }],
    ['a'],
    [historyKey({ number: '2222222', status: 'not_banned', checkedAt: 200 })]);
  ok(historyPlan.toImport.length === 1 && historyPlan.duplicates === 2,
    'history dedup by entry id and number+time+status');
  ok(mergeTotal(100, 3, 50) === 103, 'total adds imported entries');
  ok(mergeTotal(100, 0, 5000) === 5000, 'app lifetime total raises total');
  ok(mergeTotal(100, 0, 50) === 100, 'total never goes backwards');
  ok(normalizeTheme('gold') === 'dark' && normalizeTheme('light') === 'light'
    && normalizeTheme('bogus') === 'auto', 'theme normalization');
  ok(mapHistoryStatus('active') === 'not_banned'
    && mapHistoryStatus('unknown') === 'failed', 'status mapping');
}

console.log(`app-sync: ${passed} passed, ${failed} failed`);
if (failed) process.exit(1);
