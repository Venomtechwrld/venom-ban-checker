// Telegram OIDC id_token verification (pure module, generated keys).
// Run: node tests/telegram-oidc.test.mjs
import {
  createHash, generateKeyPairSync, sign as cryptoSign,
} from 'node:crypto';
import {
  peekIdTokenHeader, sha512Bytes, verifyTelegramIdToken,
} from '../tgcloud/lib/telegram-oidc.js';

let passed = 0;
let failed = 0;
const ok = (cond, name) => {
  if (cond) { passed += 1; console.log(`ok - ${name}`); }
  else { failed += 1; console.log(`FAIL - ${name}`); }
};
const now = Date.UTC(2026, 11, 27, 3, 0, 0);
const nowSec = Math.floor(now / 1000);
const AUD = '123456789';

const b64url = value => Buffer.from(
  typeof value === 'string' ? value : JSON.stringify(value))
  .toString('base64url');

function makeKey(type, options, kid) {
  const { publicKey, privateKey } = generateKeyPairSync(type, options);
  const jwk = { ...publicKey.export({ format: 'jwk' }), kid, use: 'sig' };
  return { privateKey, jwk };
}
const rsa = makeKey('rsa', { modulusLength: 2048 }, 'rsa-1');
const ec256 = makeKey('ec', { namedCurve: 'P-256' }, 'ec-256');
const ec384 = makeKey('ec', { namedCurve: 'P-384' }, 'ec-384');
const ed = makeKey('ed25519', {}, 'ed-1');
const jwks = { keys: [rsa.jwk, ec256.jwk, ec384.jwk, ed.jwk] };

const baseClaims = {
  iss: 'https://oauth.telegram.org',
  aud: AUD,
  sub: '1234123412341234123',
  iat: nowSec - 60,
  exp: nowSec + 3600,
  id: 424242,
  name: 'Ada Lovelace',
  given_name: 'Ada',
  family_name: 'Lovelace',
  preferred_username: 'ada',
  picture: 'https://cdn4.telesco.pe/file/example',
};

function signToken(alg, key, claims = baseClaims, header = {}) {
  const head = b64url({ alg, typ: 'JWT', kid: key.jwk.kid, ...header });
  const body = b64url(claims);
  const input = Buffer.from(`${head}.${body}`);
  const hash = { 256: 'sha256', 384: 'sha384', 512: 'sha512' }[alg.slice(2)];
  let signature;
  if (alg.startsWith('RS')) {
    signature = cryptoSign(hash, input, { key: key.privateKey, padding: 1 });
  } else if (alg.startsWith('PS')) {
    signature = cryptoSign(hash, input, {
      key: key.privateKey, padding: 6, saltLength: Number(alg.slice(2)) / 8,
    });
  } else if (alg.startsWith('ES')) {
    signature = cryptoSign(hash, input, {
      key: key.privateKey, dsaEncoding: 'ieee-p1363',
    });
  } else {
    signature = cryptoSign(null, input, key.privateKey);
  }
  return `${head}.${body}.${signature.toString('base64url')}`;
}

const verify = (token, extra = {}) => verifyTelegramIdToken(token, {
  audience: AUD, jwks, now, ...extra,
});

// SHA-384/512 pure implementation matches Node crypto.
for (const [name, bytes] of [['sha384', 48], ['sha512', 64]]) {
  const text = '𝐕𝐄𝐍𝐎𝐌 ✓'.repeat(30);
  ok(Buffer.from(sha512Bytes(text, bytes)).equals(
    createHash(name).update(text).digest()), `${name} pure matches node`);
}

// Every supported algorithm verifies, via WebCrypto and via pure JS.
const cases = [
  ['RS256', rsa], ['RS384', rsa], ['RS512', rsa],
  ['PS256', rsa], ['PS384', rsa], ['PS512', rsa],
  ['ES256', ec256], ['ES384', ec384], ['EdDSA', ed],
];
for (const [alg, key] of cases) {
  const token = signToken(alg, key);
  const viaSubtle = await verify(token);
  ok(viaSubtle.ok && viaSubtle.telegramId === '424242'
    && viaSubtle.name === 'Ada Lovelace' && viaSubtle.username === 'ada',
  `${alg} verifies (subtle)`);
  const viaPure = await verify(token, { subtle: null });
  if (alg === 'EdDSA') {
    ok(!viaPure.ok, 'EdDSA has no pure fallback (fails safe)');
  } else {
    ok(viaPure.ok && viaPure.telegramId === '424242',
      `${alg} verifies (pure JS fallback)`);
  }
}

// Claim failures: one generic error, no detail leaked.
const rs256 = signToken('RS256', rsa);
const badClaims = [
  ['wrong issuer', { ...baseClaims, iss: 'https://evil.example' }],
  ['wrong audience', { ...baseClaims, aud: '987654321' }],
  ['expired', { ...baseClaims, exp: nowSec - 3600 }],
  ['missing exp', { ...baseClaims, exp: undefined }],
  ['future iat', { ...baseClaims, iat: nowSec + 3600 }],
  ['future nbf', { ...baseClaims, nbf: nowSec + 3600 }],
  ['missing sub', { ...baseClaims, sub: undefined }],
  ['openid-only (no id claim)', { ...baseClaims, id: undefined }],
  ['non-numeric id', { ...baseClaims, id: 'ada' }],
  ['zero id', { ...baseClaims, id: 0 }],
];
for (const [name, claims] of badClaims) {
  const result = await verify(signToken('RS256', rsa, claims));
  ok(!result.ok && result.error === 'invalid_id_token'
    && Object.keys(result).length === 2, `rejects ${name} generically`);
}
ok((await verify(rs256, { audience: '987654321' })).ok === false,
  'rejects when expected audience differs');
ok((await verify(signToken('RS256', rsa,
  { ...baseClaims, aud: ['111', AUD] }))).ok,
'aud array containing bot id accepted');
ok((await verify(signToken('RS256', rsa,
  { ...baseClaims, exp: nowSec - 30 }))).ok,
'exp within clock skew accepted');

// Signature / header attacks.
{
  const [head, body, signature] = rs256.split('.');
  const tamperedBody = b64url({ ...baseClaims, id: 999999 });
  ok(!(await verify(`${head}.${tamperedBody}.${signature}`)).ok,
    'tampered payload rejected');
  const flipped = Buffer.from(signature, 'base64url');
  flipped[10] ^= 0xff;
  ok(!(await verify(`${head}.${body}.${flipped.toString('base64url')}`)).ok,
    'tampered signature rejected (subtle)');
  ok(!(await verify(`${head}.${body}.${flipped.toString('base64url')}`,
    { subtle: null })).ok, 'tampered signature rejected (pure)');
  const otherRsa = makeKey('rsa', { modulusLength: 2048 }, 'rsa-1');
  ok(!(await verify(signToken('RS256', otherRsa))).ok,
    'token signed by another key with same kid rejected');
  ok(!(await verify(signToken('RS256', rsa, baseClaims, { kid: 'nope' }))).ok,
    'unknown kid rejected');
  ok(!(await verify(signToken('RS256', rsa, baseClaims, { typ: 'at+jwt' }))).ok,
    'non-JWT typ rejected');
  ok(!(await verify(signToken('RS256', rsa, baseClaims, { crit: ['exp'] }))).ok,
    'crit header rejected');
  const noneToken = `${b64url({ alg: 'none', typ: 'JWT' })}.${b64url(baseClaims)}.`;
  ok(!(await verify(noneToken)).ok, 'alg none rejected');
  const hsToken = signToken('RS256', rsa, baseClaims, { alg: 'HS256' });
  ok(!(await verify(hsToken)).ok, 'alg HS256 rejected');
  ok(!(await verify('not-a-jwt')).ok, 'garbage rejected');
  ok(!(await verify('')).ok, 'empty rejected');
  ok(!(await verify(rs256, { jwks: { keys: [] } })).ok, 'empty JWKS rejected');
  ok(!(await verify(rs256, { audience: '' })).ok, 'missing audience rejected');
}

// Header peek for JWKS rotation handling.
ok(peekIdTokenHeader(rs256)?.kid === 'rsa-1'
  && peekIdTokenHeader(rs256)?.alg === 'RS256', 'peek header kid/alg');
ok(peekIdTokenHeader('junk') === null, 'peek header garbage is null');

// Profile cleaning: username shape enforced, name falls back to parts.
{
  const result = await verify(signToken('ES256', ec256, {
    ...baseClaims, name: undefined, preferred_username: '@ada_lovelace',
  }));
  ok(result.ok && result.name === 'Ada Lovelace'
    && result.username === 'ada_lovelace', 'name/username cleaned');
  const badName = await verify(signToken('ES256', ec256, {
    ...baseClaims, preferred_username: 'bad name!',
  }));
  ok(badName.ok && badName.username === null, 'invalid username dropped');
}

console.log(`telegram-oidc: ${passed} passed, ${failed} failed`);
if (failed) process.exit(1);
