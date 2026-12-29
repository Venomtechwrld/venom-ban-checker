// Held Telegram Login Widget (OIDC) app login server integration test.
// Run: node --experimental-loader ./tests/helpers/sdk-loader.mjs tests/app-widget-login.test.mjs
import { generateKeyPairSync, sign as cryptoSign } from 'node:crypto';
import { __oidc, __published, __tables } from './helpers/sdk-stub.mjs';
import { handleAppRelayEvent } from '../tgcloud/lib/app-sync.js';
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
const nowSec = Math.floor(now / 1000);
let eventSeq = 0;
const eventId = () => `widget-${String(++eventSeq).padStart(8, '0')}`;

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

// RSA key standing in for Telegram's JWKS; audience = stub bot id.
const { publicKey, privateKey } = generateKeyPairSync('rsa', {
  modulusLength: 2048,
});
__oidc.keys = [{
  ...publicKey.export({ format: 'jwk' }), kid: 'tg-1', use: 'sig', alg: 'RS256',
}];
const b64url = value => Buffer.from(JSON.stringify(value)).toString('base64url');
function idToken(claims = {}, header = {}) {
  const head = b64url({ alg: 'RS256', typ: 'JWT', kid: 'tg-1', ...header });
  const body = b64url({
    iss: 'https://oauth.telegram.org',
    aud: String(__oidc.botId),
    sub: '1234123412341234123',
    iat: nowSec - 30,
    exp: nowSec + 3600,
    id: 424242,
    name: 'Ada Lovelace',
    preferred_username: 'ada',
    ...claims,
  });
  const signature = cryptoSign('sha256', Buffer.from(`${head}.${body}`), {
    key: privateKey, padding: 1,
  });
  return `${head}.${body}.${signature.toString('base64url')}`;
}

const installId = 'install-widget-1';
const token = 'widgetToken_1234567890abcdefghij';
const widgetEvent = (overrides = {}) => ({
  v: 1, type: 'app_widget_login', eventId: eventId(), installId,
  id_token: idToken(), sessionTokenHash: sha256Hex(token),
  appVersion: '5.4.0', ...overrides,
});

// 1. Valid widget login creates the same direct session + snapshot.
let mark = __published.length;
const firstToken = idToken();
let result = await handleAppRelayEvent(
  widgetEvent({ id_token: firstToken }), now);
ok(result.ok && result.connected, 'widget login connected');
let responses = await responsesSince(mark, token);
const login = responses.find(item => item.kind === 'login_result');
ok(login?.ok && login.connected && login.telegramId === '424242'
  && login.installId === installId, 'login_result published');
ok(login.profile.name === 'Ada Lovelace' && login.profile.username === 'ada',
  'profile from id_token claims');
ok(login.profile.photo?.startsWith('data:image/jpeg;base64,'),
  'profile photo fetched like code login');
ok(Array.isArray(login.history) && login.settings
  && Array.isArray(login.favorites) && Array.isArray(login.watches)
  && login.totalSearches === 0, 'snapshot history/settings/favorites/watches');
ok(__tables.bot_state.has(`app_direct_session:${sha256Hex(token)}`),
  'direct session stored by token hash');
ok(__tables.bot_state.has(`app_widget_token:${sha256Hex(firstToken)}`),
  'id_token recorded single-use');
ok(__tables.bot_users.has('424242'), 'bot user created');
// Regression: login_pending and login_result must carry DIFFERENT
// responseIds, or the app chunk assembler discards the result as a
// duplicate of the 1-chunk pending ack and never connects.
{
  const topic = responseTopicForTokenHash(sha256Hex(token));
  const ids = new Map();
  for (const post of __published.slice(mark)) {
    if (!post.url.endsWith(`/${topic}`)) continue;
    const chunk = await decryptApkEnvelope(post.body);
    if (!ids.has(chunk.responseId)) ids.set(chunk.responseId, chunk.total);
  }
  const totals = [...ids.values()];
  ok(ids.size >= 2 && totals.includes(1)
    && [...ids.keys()].some(id => id.includes('-pending-'))
    && [...ids.keys()].some(id => id.includes('-result-')),
    'pending and result use distinct responseIds');
}

// 2. The session works for normal sync push/pull.
mark = __published.length;
result = await handleAppRelayEvent({
  v: 1, type: 'app_sync_push', eventId: eventId(), installId,
  sessionToken: token,
  history: [{ id: 'w1', number: '2348012345678', status: 'banned', checkedAt: now - 1000 }],
  settings: { language: 'fr', theme: 'dark', notify: true, saveResults: true, updatedAt: now },
  totalChecks: 3,
}, now);
ok(result.ok, 'sync push on widget session');
responses = await responsesSince(mark, token);
const ack = responses.find(item => item.kind === 'sync_ack');
ok(ack?.accepted.historyNew === 1 && ack.settings.language === 'fr'
  && ack.totalSearches === 3, 'push merged into account');

// 3. Exact retry (same id_token + install + session hash) republishes
// the snapshot with the synced data instead of failing.
mark = __published.length;
result = await handleAppRelayEvent(
  widgetEvent({ id_token: firstToken }), now);
ok(result.ok && result.connected, 'exact widget retry reconnects');
responses = await responsesSince(mark, token);
const retryLogin = responses.find(item => item.kind === 'login_result');
ok(retryLogin?.history.length === 1
  && retryLogin.settings.language === 'fr'
  && retryLogin.totalSearches === 3,
'retry snapshot carries synced history/settings');

// 4. Replay onto a different session/install is rejected generically
// and creates no session.
const attackerToken = 'attackerToken_1234567890abcdefgh';
mark = __published.length;
result = await handleAppRelayEvent(widgetEvent({
  id_token: firstToken,
  installId: 'install-attacker',
  sessionTokenHash: sha256Hex(attackerToken),
}), now);
ok(!result.ok && result.error === 'invalid_id_token',
  'replay to another install rejected');
responses = await responsesSince(mark, attackerToken);
ok(responses[0]?.kind === 'login_result' && responses[0].ok === false
  && responses[0].error === 'invalid_id_token'
  && !('profile' in responses[0]), 'generic error, no account data');
ok(!__tables.bot_state.has(`app_direct_session:${sha256Hex(attackerToken)}`),
  'no session created for replay');

// 5. Bad tokens all fail the same safe way.
const badTokens = [
  ['expired', idToken({ exp: nowSec - 3600, iat: nowSec - 7200 })],
  ['wrong audience', idToken({ aud: '999999999' })],
  ['wrong issuer', idToken({ iss: 'https://evil.example' })],
  ['openid-only, no id', idToken({ id: undefined })],
  ['unknown kid', idToken({}, { kid: 'rotated-away' })],
];
for (const [name, bad] of badTokens) {
  const badToken = `badToken_${name.replace(/\W/g, '')}_1234567890abcd`;
  mark = __published.length;
  result = await handleAppRelayEvent(widgetEvent({
    id_token: bad,
    installId: `install-${name.replace(/\W/g, '-')}`,
    sessionTokenHash: sha256Hex(badToken),
  }), now);
  responses = await responsesSince(mark, badToken);
  ok(!result.ok && result.error === 'invalid_id_token'
    && responses.find(item => item.kind === 'login_result')
      ?.error === 'invalid_id_token',
  `${name} rejected generically`);
}

// Tampered payload (different user id, original signature).
{
  const [head, , signature] = idToken().split('.');
  const forgedBody = b64url({
    iss: 'https://oauth.telegram.org', aud: String(__oidc.botId),
    sub: 'x', iat: nowSec, exp: nowSec + 3600, id: 999999, name: 'Forged',
  });
  const forgedToken = 'forgedToken_1234567890abcdefghij';
  result = await handleAppRelayEvent(widgetEvent({
    id_token: `${head}.${forgedBody}.${signature}`,
    installId: 'install-forged',
    sessionTokenHash: sha256Hex(forgedToken),
  }), now);
  ok(!result.ok && result.error === 'invalid_id_token',
    'tampered id_token rejected');
  ok(!__tables.bot_users.has('999999'), 'forged user not created');
}

// 6. Malformed events never reach verification.
result = await handleAppRelayEvent(widgetEvent({ id_token: 'junk' }), now);
ok(!result.ok && result.error === 'invalid_event', 'malformed id_token invalid_event');
result = await handleAppRelayEvent(
  widgetEvent({ sessionTokenHash: 'not-a-hash' }), now);
ok(!result.ok && result.error === 'invalid_event', 'bad session hash invalid_event');

// 7. JWKS outage throws for relay retry and does not consume the token.
{
  const outageToken = 'outageToken_1234567890abcdefghij';
  const outageIdToken = idToken({ sub: 'outage-subject' });
  __oidc.jwksStatus = 503;
  let threw = false;
  try {
    await handleAppRelayEvent(widgetEvent({
      id_token: outageIdToken,
      installId: 'install-outage',
      sessionTokenHash: sha256Hex(outageToken),
    }), now + 2 * 60 * 60 * 1000); // past JWKS cache TTL, forces refetch
  } catch { threw = true; }
  ok(threw, 'JWKS outage throws for relay retry');
  __oidc.jwksStatus = 200;
  ok(!__tables.bot_state.has(`app_widget_token:${sha256Hex(outageIdToken)}`),
    'token not consumed by outage');
}

// 8. Widget logins share the per-install login rate limit.
{
  const rateInstall = 'install-rate-limit';
  let last = null;
  for (let i = 0; i < 31; i++) {
    last = await handleAppRelayEvent(widgetEvent({
      id_token: idToken({ exp: nowSec - 3600, iat: nowSec - 7200 }),
      installId: rateInstall,
      sessionTokenHash: sha256Hex(`rateToken_${i}_1234567890abcdefghij`),
    }), now);
  }
  ok(!last.ok && last.error === 'rate_limited',
    '31st widget login in an hour rate limited');
}

console.log(`app-widget-login: ${passed} passed, ${failed} failed`);
if (failed) process.exit(1);
