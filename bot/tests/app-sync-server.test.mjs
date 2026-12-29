// Held direct app login/sync server integration test (in-memory sdk stub).
// Run: node --experimental-loader ./tests/helpers/sdk-loader.mjs tests/app-sync-server.test.mjs
import { __published, __tables, __ownerMessages }
  from './helpers/sdk-stub.mjs';
import {
  handleAppRelayEvent, confirmAppLogin, resolveInstallTelegram,
} from '../tgcloud/lib/app-sync.js';
import {
  responseTopicForTokenHash, sha256Hex,
} from '../tgcloud/lib/app-sync-core.js';
import { decryptApkEnvelope } from '../tgcloud/lib/apk-relay.js';

let passed = 0;
let failed = 0;
const ok = (cond, name) => {
  if (cond) { passed += 1; console.log(`ok - ${name}`); }
  else { failed += 1; console.log(`FAIL - ${name}`); }
};
const now = Date.now();
let eventSeq = 0;
const eventId = () => `event-${String(++eventSeq).padStart(8, '0')}`;

// Collect logical responses published to a session topic since `mark`.
async function responsesSince(mark, token) {
  const topic = responseTopicForTokenHash(sha256Hex(token));
  const chunks = [];
  for (const post of __published.slice(mark)) {
    if (!post.url.endsWith(`/${topic}`)) continue;
    chunks.push(await decryptApkEnvelope(post.body));
  }
  const byId = new Map();
  for (const chunk of chunks) {
    if (!byId.has(chunk.responseId)) byId.set(chunk.responseId, []);
    byId.get(chunk.responseId)[chunk.seq] = chunk.part;
  }
  return [...byId.values()].map(parts =>
    JSON.parse(Buffer.from(parts.join(''), 'base64').toString('utf8')));
}

const installId = 'install-12345678';
const token = 'tokenExample_1234567890abcdefghij';
const code = 'codeExample_1234567890abcd';
const from = { id: 424242, first_name: 'Ada', last_name: 'Lovelace', username: 'ada' };

// 1. Login request first, then bot /start confirmation.
let mark = __published.length;
let result = await handleAppRelayEvent({
  v: 1, type: 'app_login_request', eventId: eventId(), installId,
  codeHash: sha256Hex(code), sessionTokenHash: sha256Hex(token),
  appVersion: '5.4.0',
  // Report snapshot the app attaches for the owner connect report.
  report: {
    username: 'Tester', brand: 'TECNO', model: 'POP 8',
    androidVersion: '14', appVersion: '5.4.0', language: 'en',
    country: 'NG', timezone: 'Africa/Lagos',
    installDate: now - 86400000, deviceTotalChecks: 3,
    network: 'Wi-Fi', battery: 81, charging: true,
    latitude: 6.5, d: { charging: true, carrier: 'MTN' },
  },
}, now);
ok(result.ok && !result.connected, 'login request waits for Telegram');
let responses = await responsesSince(mark, token);
ok(responses[0]?.kind === 'login_pending', 'login_pending published');

mark = __published.length;
const confirm = await confirmAppLogin(code, from);
ok(confirm.status === 'connected', 'bot /start confirms login');
responses = await responsesSince(mark, token);
const login = responses.find(item => item.kind === 'login_result');
ok(login?.ok && login.connected && login.telegramId === '424242',
  'login_result published');
ok(login.profile.name === 'Ada Lovelace'
  && login.profile.username === 'ada', 'login profile name/username');
ok(typeof login.profile.photo === 'string'
  && login.profile.photo.startsWith('data:image/jpeg;base64,'),
  'login profile photo data URI');
ok(Array.isArray(login.history) && login.totalSearches === 0,
  'login snapshot history/total');
ok(!__tables.bot_state.has(`app_direct_pending:${sha256Hex(code)}`)
  || __tables.bot_state.get(`app_direct_pending:${sha256Hex(code)}`).value === 'null',
  'one-time code consumed');
ok(__ownerMessages.length === 1, 'owner connect report sent once');
const connectHtml = __ownerMessages[0]?.rich_message?.html || '';
ok(connectHtml.includes('New User · Telegram Connected · Android App')
  && connectHtml.includes('@ada')
  && connectHtml.includes('TECNO POP 8')
  && connectHtml.includes('81% · Charging')
  && !connectHtml.includes('Carrier MTN')
  && !connectHtml.includes('6.5'),
'owner connect report previous format + charging only');
ok(connectHtml.includes('Telegram Name</td><td>Ada Lovelace')
  && connectHtml.includes('href="https://t.me/ada">@ada</a>')
  && connectHtml.includes('Telegram ID</td><td><code>424242</code>')
  && connectHtml.includes('tg://photo?id='),
'owner connect report identifies Telegram account + photo');
const resolved = await resolveInstallTelegram(installId, now);
ok(resolved.connected && resolved.id === '424242'
  && resolved.name === 'Ada Lovelace' && resolved.username === 'ada'
  && Boolean(resolved.photoFileId),
'resolveInstallTelegram finds live session identity');
ok(!(await resolveInstallTelegram('install-unknown1', now)).connected,
'resolveInstallTelegram unknown install not connected');

// 2. Push history/favorites/watches/settings/profile/total.
mark = __published.length;
result = await handleAppRelayEvent({
  v: 1, type: 'app_sync_push', eventId: eventId(), installId,
  sessionToken: token,
  history: [
    { id: 'h1', number: '2348012345678', status: 'banned', checkedAt: now - 2000 },
    { id: 'h2', number: '2348012345679', status: 'active', checkedAt: now - 1000 },
  ],
  favorites: [{ number: '2348012345678', addedAt: now, updatedAt: now, deleted: false }],
  watches: [{ number: '2348012345678', updatedAt: now, deleted: false }],
  settings: { language: 'fr', theme: 'dark', notify: true, saveResults: false, updatedAt: now },
  profile: { name: 'Ada A.', updatedAt: now },
  totalChecks: 10,
}, now);
ok(result.ok, 'sync push accepted');
responses = await responsesSince(mark, token);
const ack = responses.find(item => item.kind === 'sync_ack');
ok(ack?.accepted.historyNew === 2 && ack.accepted.watchesAdded === 1,
  'ack counts history/watch');
ok(ack.totalSearches === 10, 'total merged from app lifetime');
ok(ack.settings.language === 'fr' && ack.settings.theme === 'dark'
  && ack.settings.notify === true && ack.settings.saveResults === false,
  'ack settings applied');
ok(ack.profile.name === 'Ada A.'
  && ack.profile.telegramName === 'Ada Lovelace',
  'display name synced, Telegram name kept');
ok(ack.favorites.length === 1 && ack.watches.length === 1,
  'ack favorites/watches');

// 3. Re-push same history ids (new eventId): deduped, total stable.
mark = __published.length;
await handleAppRelayEvent({
  v: 1, type: 'app_sync_push', eventId: eventId(), installId,
  sessionToken: token,
  history: [
    { id: 'h1', number: '2348012345678', status: 'banned', checkedAt: now - 2000 },
  ],
  totalChecks: 10,
}, now);
responses = await responsesSince(mark, token);
const ack2 = responses.find(item => item.kind === 'sync_ack');
ok(ack2.accepted.historyNew === 0 && ack2.accepted.historyDuplicates === 1
  && ack2.totalSearches === 10, 'history re-push deduped');

// 4. Pull returns merged account with history cursor.
mark = __published.length;
await handleAppRelayEvent({
  v: 1, type: 'app_sync_pull', eventId: eventId(), installId,
  sessionToken: token, historySinceId: 0, includePhoto: true,
}, now);
responses = await responsesSince(mark, token);
const snapshot = responses.find(item => item.kind === 'sync_snapshot');
ok(snapshot?.history.length === 2 && snapshot.historyCursor > 0,
  'pull history + cursor');
ok(snapshot.settings.language === 'fr' && snapshot.favorites.length === 1,
  'pull settings/favorites');
ok(snapshot.profile.photo?.startsWith('data:image/jpeg;base64,'),
  'pull photo when requested');

// 5. Wrong token is rejected with an error response, no data.
const wrongToken = 'wrongToken_1234567890abcdefghijk';
mark = __published.length;
result = await handleAppRelayEvent({
  v: 1, type: 'app_sync_pull', eventId: eventId(), installId,
  sessionToken: wrongToken,
}, now);
ok(!result.ok && result.error === 'invalid_session', 'wrong token rejected');
responses = await responsesSince(mark, wrongToken);
ok(responses[0]?.kind === 'error' && responses[0].error === 'invalid_session',
  'invalid_session error published');

// 6. Disconnect invalidates the session.
mark = __published.length;
result = await handleAppRelayEvent({
  v: 1, type: 'app_disconnect', eventId: eventId(), installId,
  sessionToken: token,
}, now);
ok(result.ok && result.disconnected, 'disconnect accepted');
responses = await responsesSince(mark, token);
ok(responses[0]?.kind === 'disconnected', 'disconnected ack published');
result = await handleAppRelayEvent({
  v: 1, type: 'app_sync_pull', eventId: eventId(), installId,
  sessionToken: token,
}, now);
ok(!result.ok && result.error === 'invalid_session',
  'session invalid after disconnect');
ok(!(await resolveInstallTelegram(installId, now)).connected,
'identity not connected after disconnect');

// 7. Claim-first order: bot /start before the login request is polled.
const token2 = 'tokenSecond_1234567890abcdefghij';
const code2 = 'codeSecond_1234567890abcd';
const confirm2 = await confirmAppLogin(code2, from);
ok(confirm2.status === 'waiting_app', 'claim recorded before request');
mark = __published.length;
result = await handleAppRelayEvent({
  v: 1, type: 'app_login_request', eventId: eventId(), installId,
  codeHash: sha256Hex(code2), sessionTokenHash: sha256Hex(token2),
}, now);
ok(result.ok && result.connected, 'login completes when request arrives');
responses = await responsesSince(mark, token2);
const login2 = responses.find(item => item.kind === 'login_result');
ok(login2?.ok && login2.history.length === 2 && login2.totalSearches === 10,
  'second login snapshot carries synced data');
ok(__ownerMessages.length === 1,
  'quick reconnect owner report deduped');

// 8. Expired code cannot connect.
const code3 = 'codeThird_1234567890abcdx';
await handleAppRelayEvent({
  v: 1, type: 'app_login_request', eventId: eventId(), installId,
  codeHash: sha256Hex(code3),
  sessionTokenHash: sha256Hex('tokenThird_1234567890abcdefghij'),
}, now - 11 * 60 * 1000);
const confirm3 = await confirmAppLogin(code3, from);
ok(confirm3.status === 'expired', 'expired code rejected');

console.log(`app-sync-server: ${passed} passed, ${failed} failed`);
if (failed) process.exit(1);
