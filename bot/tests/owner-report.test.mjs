// Held app: previous owner-report format + charging only.
// Run: node tests/owner-report.test.mjs
import {
  sanitizeApkEvent, buildApkOwnerReportHTML, buildOwnerAppStats,
  ownerReportDecision,
} from '../tgcloud/lib/apk-relay.js';
import {
  duplicateAction, recordRelayFailure, planRelayCursor,
} from '../tgcloud/lib/relay-retry.js';

let passed = 0;
let failed = 0;
const ok = (cond, name) => {
  if (cond) { passed += 1; console.log(`ok - ${name}`); }
  else { failed += 1; console.log(`FAIL - ${name}`); }
};
const now = Date.UTC(2026, 11, 26, 22, 0, 0);
const event = sanitizeApkEvent({
  v: 1, type: 'check', eventId: 'event-12345678',
  installId: 'install-12345678', ts: now, username: 'Tester',
  brand: 'TECNO', model: 'POP 8', androidVersion: '14',
  appVersion: '5.5.0', language: 'en', country: 'NG',
  timezone: 'Africa/Lagos', installDate: now - 86400000,
  deviceTotalChecks: 12, network: 'Wi-Fi', battery: 81,
  checkedNumber: '+1234567890', result: 'banned',
  checkedAt: now, checkSource: 'single', needOfficialWa: false,
  favorite: true,
  banInfo: { banType: 'permanent', violationReason: 'spam',
    appealStatus: 'pending', canAppeal: true, latitude: 6.5 },
  latitude: 6.5, longitude: 3.3, ip: '203.0.113.9',
  d: {
    dn: 'My Phone', mf: 'TECNO', dv: 'BG6', api: 34, sp: '2026-01-05',
    appCode: 21, charging: true, plug: 'usb', batHealth: 'good',
    batTempC: 31.5, batVoltMv: 4100, carrier: 'MTN', simCountry: 'ng',
    netCountry: 'ng', vpn: false, root: false, emulator: false,
    storageTotalGb: 64, storageFreeGb: 20.5, ramTotalMb: 4096,
    ramAvailMb: 1500, cores: 8, abi: 'arm64-v8a', screenW: 720,
    screenH: 1612, densityDpi: 320, refreshHz: 90, localeTag: 'en-NG',
    tzOffsetMin: 60, darkMode: true, fontScale: 1.1,
    accessibility: false, notifEnabled: true, notifPermission: true,
    uptimeSec: 90061, bootCount: 12, installer: 'com.android.chrome',
    firstInstallAt: now - 86400000, lastUpdateAt: now,
    crashCount: 2, lastCrashAt: now - 3600000, lastCrashType: 'IllegalStateException',
    openCount: 9, lastOpenedAt: now, checksBanned: 4, checksActive: 7,
    gps: '6.5,3.3', ipCity: 'Lagos',
  },
}, now);

ok(event?.type === 'check', 'check event accepted');
ok(event?.battery?.charging === true, 'charging merged into battery');
ok(Object.keys(event?.details || {}).join(',') === 'charging',
  'expanded device details dropped, charging only');
ok(!('latitude' in event) && !('longitude' in event) && !('ip' in event),
  'location/IP top-level fields dropped');
ok(!('latitude' in event.banInfo), 'ban detail location dropped');
ok(event?.banInfo?.banType === 'permanent', 'ban detail kept');

const html = buildApkOwnerReportHTML(event,
  { firstSeenAt: now - 86400000, checksReported: 12 },
  { devicesEver: 3, apkChecks: 20 });
for (const text of ['Tester', 'TECNO POP 8', 'Android 14', 'Version 5.5.0',
    '81% · Charging', 'Wi-Fi',
    '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑']) {
  ok(html.includes(text), `owner report shows ${text}`);
}
// Check Detail is split into one row per field, never one packed cell.
ok(!html.includes('Check Detail'), 'no packed Check Detail row');
for (const text of ['Source</td><td>single', 'Checked At</td>',
    'Official WhatsApp Needed</td><td>No', 'Favorite</td><td>Yes',
    'Ban Type</td><td>permanent', 'Violation Reason</td><td>spam',
    'Appeal Status</td><td>pending', 'Can Appeal</td><td>Yes']) {
  ok(html.includes(text), `split check row ${text}`);
}
// Telegram identity: connected shows name/username/ID/link/photo.
const connectedHtml = buildApkOwnerReportHTML(event,
  { firstSeenAt: now - 86400000, checksReported: 12 },
  { devicesEver: 3, apkChecks: 20 },
  { connected: true, id: '424242', name: 'Test <User>',
    username: 'test_user', photoFileId: 'AgACAgQAAxkBAAItestphoto' });
for (const text of ['Telegram</td><td>', 'Connected',
    'Telegram Name</td><td>Test &lt;User&gt;',
    'href="https://t.me/test_user">@test_user</a>',
    'Telegram ID</td><td><code>424242</code>',
    'href="tg://user?id=424242">Open profile</a>',
    '<img src="tg://photo?id=AgACAgQAAxkBAAItestphoto">']) {
  ok(connectedHtml.includes(text), `connected identity shows ${text}`);
}
const notConnectedHtml = buildApkOwnerReportHTML(event, {}, {},
  { connected: false });
ok(notConnectedHtml.includes('Telegram</td><td>Not connected')
  && !notConnectedHtml.includes('Telegram ID'),
'not connected stated, no identity rows');
// App-claimed identity fields are sanitized; bad ones dropped.
const claimed = sanitizeApkEvent({ ...baseReportClaim(), type: 'check',
  checkedNumber: '+1234567890', result: 'active',
  telegramId: '424242', telegramName: 'Claimed Name',
  telegramUsername: '@claimed_user',
  telegramPhotoFileId: 'bad" onerror="x' }, now);
ok(claimed.telegramName === 'Claimed Name'
  && claimed.telegramUsername === 'claimed_user'
  && claimed.telegramPhotoFileId === null,
'claimed telegram identity sanitized');
ok(buildApkOwnerReportHTML(claimed, {}, {})
  .includes('href="https://t.me/claimed_user"'),
'claimed identity shown when no server lookup');
function baseReportClaim() {
  return { v: 1, installId: 'install-12345678', ts: now };
}
for (const text of ['My Phone', 'Maker TECNO', 'API 34', 'Code 21',
    '31.5°C', 'Carrier MTN', 'SIM country NG', 'Unavailable through relay',
    'Root No', 'Total 64 GB', 'RAM 4096 MB', '720×1612',
    'Dark mode Yes', 'Crashes 2', 'Opens 9', '203.0.113.9', '6.5,3.3']) {
  ok(!html.includes(text), `owner report omits expanded ${text}`);
}

for (const type of ['link_request', 'link_start', 'sync_push',
    'sync_pull', 'disconnect']) {
  ok(sanitizeApkEvent({ v: 1, type, installId: 'install-12345678' }, now) === null,
    `removed ${type} event rejected as report`);
}

// Connect/download/update/new-user: same previous format + charging.
const baseReport = {
  v: 1, installId: 'install-12345678', ts: now, username: 'Tester',
  brand: 'TECNO', model: 'POP 8', androidVersion: '14',
  appVersion: '5.5.0', language: 'en', country: 'NG',
  timezone: 'Africa/Lagos', installDate: now - 86400000,
  deviceTotalChecks: 12, network: 'Wi-Fi', battery: 81,
  charging: false, latitude: 6.5, d: { charging: false, carrier: 'MTN' },
};
for (const [type, heading] of [
  ['connect', 'Telegram Connected · Android App'],
  ['link', 'Telegram Connected · Android App'],
  ['download', 'App Downloaded · Android App'],
  ['update', 'App Updated · Android App'],
  ['new_user', 'New User · Android App'],
]) {
  const ev = sanitizeApkEvent({ ...baseReport, type,
    telegramId: '424242', fromVersion: '5.3.2' }, now);
  ok(ev !== null, `${type} event accepted`);
  const reportHtml = buildApkOwnerReportHTML(ev,
    { firstSeenAt: now - 86400000, checksReported: 12 },
    { devicesEver: 3, apkChecks: 20 });
  ok(reportHtml.includes(heading), `${type} heading`);
  ok(reportHtml.includes('81% · Not charging')
    && reportHtml.includes('TECNO POP 8')
    && reportHtml.includes('Version 5.5.0 (from 5.3.2)'),
  `${type} previous format + charging`);
  ok(!reportHtml.includes('Checked Number')
    && !reportHtml.includes('Carrier MTN')
    && !reportHtml.includes('6.5'),
  `${type} no check rows or expanded fields`);
}
const newUserConnect = sanitizeApkEvent({ ...baseReport,
  type: 'connect', telegramId: '424242', isNewUser: true }, now);
ok(buildApkOwnerReportHTML(newUserConnect, {}, {})
  .includes('New User · Telegram Connected · Android App'),
'new user flagged inside connect report');

// Semantic dedupe decisions.
const dev = { installEvents: 1, reportMarks: {} };
ok(ownerReportDecision({ type: 'install' }, dev, true, now).notify,
  'install notifies for new device');
ok(!ownerReportDecision({ type: 'install' }, dev, false, now).notify,
  'repeat install silent');
ok(ownerReportDecision({ type: 'check' }, dev, false, now).notify,
  'check always notifies');
let decision = ownerReportDecision(
  { type: 'connect', telegramId: '424242' }, dev, false, now);
ok(decision.notify, 'first connect notifies');
dev.reportMarks = decision.marks;
ok(!ownerReportDecision({ type: 'connect', telegramId: '424242' },
  dev, false, now + 60000).notify, 'quick reconnect deduped');
ok(ownerReportDecision({ type: 'connect', telegramId: '999' },
  dev, false, now + 60000).notify, 'different account connect notifies');
ok(ownerReportDecision({ type: 'connect', telegramId: '424242' },
  dev, false, now + 11 * 60000).notify, 'later reconnect notifies again');
decision = ownerReportDecision(
  { type: 'download', appVersion: '5.5.0' }, dev, false, now);
dev.reportMarks = decision.marks;
ok(decision.notify && !ownerReportDecision(
  { type: 'download', appVersion: '5.5.0' }, dev, false, now + 3600000).notify,
're-download same version deduped');
ok(ownerReportDecision({ type: 'download', appVersion: '5.6.0' },
  dev, false, now + 3600000).notify, 'download new version notifies');
decision = ownerReportDecision(
  { type: 'update', appVersion: '5.5.0' }, dev, false, now);
dev.reportMarks = decision.marks;
ok(decision.notify && !ownerReportDecision(
  { type: 'update', appVersion: '5.5.0' }, dev, false,
  now + 30 * 86400000).notify, 'update same version deduped forever');
ok(ownerReportDecision({ type: 'update', appVersion: '5.6.0' },
  dev, false, now + 86400000).notify, 'update new version notifies');
ok(!ownerReportDecision({ type: 'new_user' }, dev, false, now).notify,
  'new_user after install report deduped');
ok(ownerReportDecision({ type: 'new_user', telegramId: '424242' },
  { installEvents: 1, reportMarks: {} }, false, now).notify,
'new telegram user notifies');
decision = ownerReportDecision({ type: 'new_user' },
  { installEvents: 0, reportMarks: {} }, true, now);
ok(decision.notify && !ownerReportDecision({ type: 'new_user' },
  { installEvents: 0, reportMarks: decision.marks }, false,
  now + 86400000).notify, 'new_user once per install');

const stats = buildOwnerAppStats({
  totals: { firstEventAt: now - 1000, devicesEver: 3 },
  devices: {
    a: { appVersion: '5.5.0', lastSeenAt: now },
    b: { appVersion: '5.3.2', lastSeenAt: now - 1000 },
    c: { appVersion: '5.5.0', lastSeenAt: now - 2000 },
  },
});
ok(stats.latestVersion === '5.5.0' && stats.onLatestDevices === 2,
  'admin app stats version adoption');
ok(!('sync' in stats) && !('connectedDevices' in stats),
  'admin app stats has no sync/connected fields');

ok(duplicateAction('check', true) === 'skip', 'duplicate check skipped');
ok(duplicateAction('check', false) === 'process', 'new check processed');
const failure = recordRelayFailure({}, 'msg-1', now);
ok(failure.attempts === 1 && !failure.deadLetter, 'relay retry recorded');
ok(planRelayCursor([{ id: 'a' }, { id: 'b' }], new Set(['b'])) === 'a',
  'relay cursor stops before failed event');

console.log(`owner-report: ${passed} passed, ${failed} failed`);
if (failed) process.exit(1);
