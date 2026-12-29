// Telegram Login Widget / OpenID Connect id_token verification (held).
//
// Telegram documents website/app login as an OIDC provider
// (core.telegram.org/bots/telegram-login): the Login library / native SDK
// hands the client an id_token JWT; the server must verify it against
// Telegram's JWKS and check iss, aud (the bot/client ID from @BotFather)
// and exp before trusting any claim. The numeric Telegram user id is the
// `id` claim (profile scope); `sub` is an opaque per-bot identifier and
// is never used as the account id here.
//
// Signing algorithms Telegram offers: RS256 (default), ES256, EdDSA and
// ES256K. The last two are restricted to the openid scope, so their
// tokens carry no `id` claim and cannot complete this login; they are
// still signature-checked when WebCrypto supports them and then fail
// the missing-id check like any other profile-less token. RS384/RS512
// and PS256/PS384/PS512 are accepted too so a BotFather algorithm change
// does not break login. `none` and HMAC algorithms are never accepted.
//
// WebCrypto is not documented in the TGCloud isolate (see apk-relay.js),
// so verification tries crypto.subtle first and falls back to pure-JS
// BigInt RSA (PKCS#1 v1.5 + PSS) and ECDSA (P-256/P-384) checks. This
// module is pure (no sdk imports): the caller fetches the JWKS and
// supplies the expected audience. Every token problem returns the same
// { ok:false, error:'invalid_id_token' } shape; internal reasons are
// never exposed to the client.

import { base64Decode, utf8Decode, utf8Encode } from './apk-relay.js';
import { sha256Bytes } from './app-sync-core.js';

export const TELEGRAM_OIDC_ISSUER = 'https://oauth.telegram.org';
export const TELEGRAM_OIDC_JWKS_URL =
  'https://oauth.telegram.org/.well-known/jwks.json';
export const TELEGRAM_OIDC_ALGORITHMS = [
  'RS256', 'RS384', 'RS512', 'PS256', 'PS384', 'PS512',
  'ES256', 'ES384', 'EdDSA',
];

const HASH_BY_ALG = {
  RS256: 'SHA-256', PS256: 'SHA-256', ES256: 'SHA-256',
  RS384: 'SHA-384', PS384: 'SHA-384', ES384: 'SHA-384',
  RS512: 'SHA-512', PS512: 'SHA-512',
};
const KTY_BY_ALG = alg => (alg.startsWith('RS') || alg.startsWith('PS'))
  ? 'RSA' : alg.startsWith('ES') ? 'EC' : 'OKP';

// ---------------------------------------------------------------------------
// SHA-384 / SHA-512 (pure JS, BigInt words; SHA-256 lives in
// app-sync-core.js). Needed for the *384/*512 signature fallbacks.
// ---------------------------------------------------------------------------

const SHA512_K = [
  '428a2f98d728ae22', '7137449123ef65cd', 'b5c0fbcfec4d3b2f', 'e9b5dba58189dbbc',
  '3956c25bf348b538', '59f111f1b605d019', '923f82a4af194f9b', 'ab1c5ed5da6d8118',
  'd807aa98a3030242', '12835b0145706fbe', '243185be4ee4b28c', '550c7dc3d5ffb4e2',
  '72be5d74f27b896f', '80deb1fe3b1696b1', '9bdc06a725c71235', 'c19bf174cf692694',
  'e49b69c19ef14ad2', 'efbe4786384f25e3', '0fc19dc68b8cd5b5', '240ca1cc77ac9c65',
  '2de92c6f592b0275', '4a7484aa6ea6e483', '5cb0a9dcbd41fbd4', '76f988da831153b5',
  '983e5152ee66dfab', 'a831c66d2db43210', 'b00327c898fb213f', 'bf597fc7beef0ee4',
  'c6e00bf33da88fc2', 'd5a79147930aa725', '06ca6351e003826f', '142929670a0e6e70',
  '27b70a8546d22ffc', '2e1b21385c26c926', '4d2c6dfc5ac42aed', '53380d139d95b3df',
  '650a73548baf63de', '766a0abb3c77b2a8', '81c2c92e47edaee6', '92722c851482353b',
  'a2bfe8a14cf10364', 'a81a664bbc423001', 'c24b8b70d0f89791', 'c76c51a30654be30',
  'd192e819d6ef5218', 'd69906245565a910', 'f40e35855771202a', '106aa07032bbd1b8',
  '19a4c116b8d2d0c8', '1e376c085141ab53', '2748774cdf8eeb99', '34b0bcb5e19b48a8',
  '391c0cb3c5c95a63', '4ed8aa4ae3418acb', '5b9cca4f7763e373', '682e6ff3d6b2b8a3',
  '748f82ee5defb2fc', '78a5636f43172f60', '84c87814a1f0ab72', '8cc702081a6439ec',
  '90befffa23631e28', 'a4506cebde82bde9', 'bef9a3f7b2c67915', 'c67178f2e372532b',
  'ca273eceea26619c', 'd186b8c721c0c207', 'eada7dd6cde0eb1e', 'f57d4f7fee6ed178',
  '06f067aa72176fba', '0a637dc5a2c898a6', '113f9804bef90dae', '1b710b35131c471b',
  '28db77f523047d84', '32caab7b40c72493', '3c9ebe0a15c9bebc', '431d67c49c100d4c',
  '4cc5d4becb3e42b6', '597f299cfc657e2a', '5fcb6fab3ad6faec', '6c44198c4a475817',
].map(hex => BigInt(`0x${hex}`));

const SHA512_H = [
  '6a09e667f3bcc908', 'bb67ae8584caa73b', '3c6ef372fe94f82b', 'a54ff53a5f1d36f1',
  '510e527fade682d1', '9b05688c2b3e6c1f', '1f83d9abfb41bd6b', '5be0cd19137e2179',
].map(hex => BigInt(`0x${hex}`));
const SHA384_H = [
  'cbbb9d5dc1059ed8', '629a292a367cd507', '9159015a3070dd17', '152fecd8f70e5939',
  '67332667ffc00b31', '8eb44a8768581511', 'db0c2e0d64f98fa7', '47b5481dbefa4fa4',
].map(hex => BigInt(`0x${hex}`));

const MASK64 = (1n << 64n) - 1n;
const rotr64 = (x, n) => ((x >> BigInt(n)) | (x << BigInt(64 - n))) & MASK64;

export function sha512Bytes(input, outputBytes = 64) {
  const bytes = input instanceof Uint8Array ? input : utf8Encode(String(input));
  const bitLength = BigInt(bytes.length) * 8n;
  const paddedLength = Math.ceil((bytes.length + 17) / 128) * 128;
  const padded = new Uint8Array(paddedLength);
  padded.set(bytes);
  padded[bytes.length] = 0x80;
  const view = new DataView(padded.buffer);
  view.setBigUint64(paddedLength - 8, bitLength);
  const h = [...(outputBytes === 48 ? SHA384_H : SHA512_H)];
  const w = new Array(80).fill(0n);
  for (let offset = 0; offset < paddedLength; offset += 128) {
    for (let i = 0; i < 16; i++) w[i] = view.getBigUint64(offset + i * 8);
    for (let i = 16; i < 80; i++) {
      const s0 = rotr64(w[i - 15], 1) ^ rotr64(w[i - 15], 8) ^ (w[i - 15] >> 7n);
      const s1 = rotr64(w[i - 2], 19) ^ rotr64(w[i - 2], 61) ^ (w[i - 2] >> 6n);
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) & MASK64;
    }
    let [a, b, c, d, e, f, g, hh] = h;
    for (let i = 0; i < 80; i++) {
      const s1 = rotr64(e, 14) ^ rotr64(e, 18) ^ rotr64(e, 41);
      const ch = (e & f) ^ (~e & g);
      const temp1 = (hh + s1 + ch + SHA512_K[i] + w[i]) & MASK64;
      const s0 = rotr64(a, 28) ^ rotr64(a, 34) ^ rotr64(a, 39);
      const maj = (a & b) ^ (a & c) ^ (b & c);
      const temp2 = (s0 + maj) & MASK64;
      hh = g; g = f; f = e; e = (d + temp1) & MASK64;
      d = c; c = b; b = a; a = (temp1 + temp2) & MASK64;
    }
    const next = [a, b, c, d, e, f, g, hh];
    for (let i = 0; i < 8; i++) h[i] = (h[i] + next[i]) & MASK64;
  }
  const out = new Uint8Array(64);
  const outView = new DataView(out.buffer);
  h.forEach((value, i) => outView.setBigUint64(i * 8, value));
  return out.slice(0, outputBytes);
}

function hashBytes(hashName, bytes) {
  if (hashName === 'SHA-256') return sha256Bytes(bytes);
  if (hashName === 'SHA-384') return sha512Bytes(bytes, 48);
  return sha512Bytes(bytes, 64);
}

// ---------------------------------------------------------------------------
// BigInt helpers for the pure-JS signature fallbacks.
// ---------------------------------------------------------------------------

const bytesToBigInt = bytes => {
  let value = 0n;
  for (const byte of bytes) value = (value << 8n) | BigInt(byte);
  return value;
};

function bigIntToBytes(value, length) {
  const out = new Uint8Array(length);
  let rest = value;
  for (let i = length - 1; i >= 0 && rest > 0n; i--) {
    out[i] = Number(rest & 0xffn);
    rest >>= 8n;
  }
  return out;
}

function modPow(base, exponent, modulus) {
  let result = 1n;
  let b = base % modulus;
  let e = exponent;
  while (e > 0n) {
    if (e & 1n) result = (result * b) % modulus;
    b = (b * b) % modulus;
    e >>= 1n;
  }
  return result;
}

function modInv(value, modulus) {
  let [oldR, r] = [((value % modulus) + modulus) % modulus, modulus];
  let [oldS, s] = [1n, 0n];
  while (r !== 0n) {
    const q = oldR / r;
    [oldR, r] = [r, oldR - q * r];
    [oldS, s] = [s, oldS - q * s];
  }
  if (oldR !== 1n) return null;
  return ((oldS % modulus) + modulus) % modulus;
}

const timingSafeBytesEqual = (a, b) => {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
};

// RSA verify (RSASSA-PKCS1-v1_5 and RSA-PSS) from a JWK {n, e}.
const DIGEST_INFO_PREFIX = {
  'SHA-256': '3031300d060960864801650304020105000420',
  'SHA-384': '3041300d060960864801650304020205000430',
  'SHA-512': '3051300d060960864801650304020305000440',
};

function mgf1(seed, length, hashName) {
  const out = new Uint8Array(length);
  let offset = 0;
  for (let counter = 0; offset < length; counter++) {
    const counterBytes = new Uint8Array(4);
    new DataView(counterBytes.buffer).setUint32(0, counter);
    const block = hashBytes(hashName,
      Uint8Array.from([...seed, ...counterBytes]));
    const take = Math.min(block.length, length - offset);
    out.set(block.subarray(0, take), offset);
    offset += take;
  }
  return out;
}

function verifyRsaPure(alg, jwk, signingInput, signature) {
  const nBytes = base64Decode(jwk.n);
  const modulus = bytesToBigInt(nBytes);
  const exponent = bytesToBigInt(base64Decode(jwk.e));
  const keyBytes = nBytes.length;
  if (modulus <= 0n || exponent < 3n || signature.length !== keyBytes) {
    return false;
  }
  const signatureInt = bytesToBigInt(signature);
  if (signatureInt >= modulus) return false;
  const hashName = HASH_BY_ALG[alg];
  const digest = hashBytes(hashName, signingInput);

  if (alg.startsWith('RS')) {
    const em = bigIntToBytes(modPow(signatureInt, exponent, modulus), keyBytes);
    const prefix = Uint8Array.from(
      DIGEST_INFO_PREFIX[hashName].match(/../g).map(hex => parseInt(hex, 16)));
    const tail = Uint8Array.from([...prefix, ...digest]);
    if (keyBytes < tail.length + 11) return false;
    if (em[0] !== 0x00 || em[1] !== 0x01) return false;
    const separator = keyBytes - tail.length - 1;
    for (let i = 2; i < separator; i++) if (em[i] !== 0xff) return false;
    if (em[separator] !== 0x00) return false;
    return timingSafeBytesEqual(em.subarray(separator + 1), tail);
  }

  // RSA-PSS, MGF1 with the same hash, salt length = hash length.
  const modBits = modulus.toString(2).length;
  const emBits = modBits - 1;
  const emLength = Math.ceil(emBits / 8);
  if (emLength < digest.length * 2 + 2) return false;
  const em = bigIntToBytes(modPow(signatureInt, exponent, modulus), emLength);
  if (em[emLength - 1] !== 0xbc) return false;
  const dbLength = emLength - digest.length - 1;
  const maskedDb = em.subarray(0, dbLength);
  const expectedHash = em.subarray(dbLength, dbLength + digest.length);
  const leadingBits = 8 * emLength - emBits;
  if (maskedDb[0] >> (8 - leadingBits)) return false;
  const mask = mgf1(expectedHash, dbLength, hashName);
  const db = Uint8Array.from(maskedDb.map((byte, i) => byte ^ mask[i]));
  db[0] &= 0xff >> leadingBits;
  const saltLength = digest.length;
  const separator = dbLength - saltLength - 1;
  for (let i = 0; i < separator; i++) if (db[i] !== 0x00) return false;
  if (db[separator] !== 0x01) return false;
  const salt = db.subarray(separator + 1);
  const actualHash = hashBytes(hashName,
    Uint8Array.from([...new Uint8Array(8), ...digest, ...salt]));
  return timingSafeBytesEqual(actualHash, expectedHash);
}

// ECDSA verify (P-256 / P-384) from a JWK {x, y, crv}. JWS signatures are
// raw r||s, which is exactly what this consumes.
const CURVES = {
  'P-256': {
    size: 32,
    p: BigInt('0xffffffff00000001000000000000000000000000ffffffffffffffffffffffff'),
    a: BigInt('0xffffffff00000001000000000000000000000000fffffffffffffffffffffffc'),
    b: BigInt('0x5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b'),
    gx: BigInt('0x6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296'),
    gy: BigInt('0x4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5'),
    n: BigInt('0xffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551'),
  },
  'P-384': {
    size: 48,
    p: BigInt('0xfffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffeffffffff0000000000000000ffffffff'),
    a: BigInt('0xfffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffeffffffff0000000000000000fffffffc'),
    b: BigInt('0xb3312fa7e23ee7e4988e056be3f82d19181d9c6efe8141120314088f5013875ac656398d8a2ed19d2a85c8edd3ec2aef'),
    gx: BigInt('0xaa87ca22be8b05378eb1c71ef320ad746e1d3b628ba79b9859f741e082542a385502f25dbf55296c3a545e3872760ab7'),
    gy: BigInt('0x3617de4a96262c6f5d9e98bf9292dc29f8f41dbd289a147ce9da3113b5f0b8c00a60b1ce1d7e819d7a431d7c90ea0e5f'),
    n: BigInt('0xffffffffffffffffffffffffffffffffffffffffffffffffc7634d81f4372ddf581a0db248b0a77aecec196accc52973'),
  },
};

function verifyEcdsaPure(alg, jwk, signingInput, signature) {
  const curve = CURVES[alg === 'ES256' ? 'P-256' : 'P-384'];
  if (jwk.crv && jwk.crv !== (alg === 'ES256' ? 'P-256' : 'P-384')) return false;
  if (signature.length !== curve.size * 2) return false;
  const { p, a, b, n } = curve;
  const mod = value => ((value % p) + p) % p;
  const qx = bytesToBigInt(base64Decode(jwk.x));
  const qy = bytesToBigInt(base64Decode(jwk.y));
  if (qx >= p || qy >= p) return false;
  if (mod(qy * qy) !== mod(qx * qx * qx + a * qx + b)) return false;
  const r = bytesToBigInt(signature.subarray(0, curve.size));
  const s = bytesToBigInt(signature.subarray(curve.size));
  if (r < 1n || r >= n || s < 1n || s >= n) return false;

  const add = (point, other) => {
    if (!point) return other;
    if (!other) return point;
    const [x1, y1] = point;
    const [x2, y2] = other;
    let slope;
    if (x1 === x2) {
      if (mod(y1 + y2) === 0n) return null;
      const inv = modInv(mod(2n * y1), p);
      if (inv === null) return null;
      slope = mod((3n * x1 * x1 + a) * inv);
    } else {
      const inv = modInv(mod(x2 - x1), p);
      if (inv === null) return null;
      slope = mod((y2 - y1) * inv);
    }
    const x3 = mod(slope * slope - x1 - x2);
    return [x3, mod(slope * (x1 - x3) - y1)];
  };
  const multiply = (scalar, point) => {
    let result = null;
    let addend = point;
    let k = scalar;
    while (k > 0n) {
      if (k & 1n) result = add(result, addend);
      addend = add(addend, addend);
      k >>= 1n;
    }
    return result;
  };

  const digest = hashBytes(HASH_BY_ALG[alg], signingInput);
  let e = bytesToBigInt(digest);
  const excessBits = BigInt(digest.length * 8) - BigInt(n.toString(2).length);
  if (excessBits > 0n) e >>= excessBits;
  const w = modInv(s, n);
  if (w === null) return false;
  const point = add(
    multiply((e * w) % n, [curve.gx, curve.gy]),
    multiply((r * w) % n, [qx, qy]));
  if (!point) return false;
  return point[0] % n === r;
}

function verifyPure(alg, jwk, signingInput, signature) {
  try {
    if (alg.startsWith('RS') || alg.startsWith('PS')) {
      return verifyRsaPure(alg, jwk, signingInput, signature);
    }
    if (alg.startsWith('ES')) {
      return verifyEcdsaPure(alg, jwk, signingInput, signature);
    }
  } catch { return false; }
  return false; // EdDSA has no pure fallback.
}

async function verifySubtle(subtle, alg, jwk, signingInput, signature) {
  const hash = HASH_BY_ALG[alg];
  let importParams;
  let verifyParams;
  if (alg.startsWith('RS')) {
    importParams = { name: 'RSASSA-PKCS1-v1_5', hash };
    verifyParams = { name: 'RSASSA-PKCS1-v1_5' };
  } else if (alg.startsWith('PS')) {
    importParams = { name: 'RSA-PSS', hash };
    verifyParams = {
      name: 'RSA-PSS',
      saltLength: hash === 'SHA-256' ? 32 : hash === 'SHA-384' ? 48 : 64,
    };
  } else if (alg.startsWith('ES')) {
    const namedCurve = alg === 'ES256' ? 'P-256' : 'P-384';
    importParams = { name: 'ECDSA', namedCurve };
    verifyParams = { name: 'ECDSA', hash };
  } else {
    importParams = { name: 'Ed25519' };
    verifyParams = { name: 'Ed25519' };
  }
  // Strip fields some runtimes reject on import; keep only key material.
  const cleanJwk = { kty: jwk.kty };
  for (const field of ['n', 'e', 'x', 'y', 'crv']) {
    if (typeof jwk[field] === 'string') cleanJwk[field] = jwk[field];
  }
  const key = await subtle.importKey('jwk', cleanJwk, importParams, false, ['verify']);
  return subtle.verify(verifyParams, key, signature, signingInput);
}

// ---------------------------------------------------------------------------
// JWT parsing + claim checks.
// ---------------------------------------------------------------------------

function decodeJsonSegment(segment) {
  const parsed = JSON.parse(utf8Decode(base64Decode(segment)));
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('not an object');
  }
  return parsed;
}

// Header peek so the caller can refetch the JWKS when the kid is unknown
// (key rotation) before running full verification. Null when unparsable.
export function peekIdTokenHeader(idToken) {
  try {
    const parts = String(idToken ?? '').split('.');
    if (parts.length !== 3) return null;
    const header = decodeJsonSegment(parts[0]);
    return {
      alg: typeof header.alg === 'string' ? header.alg : null,
      kid: typeof header.kid === 'string' ? header.kid.slice(0, 128) : null,
    };
  } catch { return null; }
}

const cleanClaimString = (value, max) => {
  if (typeof value !== 'string') return null;
  const cleaned = value.replace(/[\u0000-\u001f\u007f]/g, ' ')
    .replace(/\s+/g, ' ').trim().slice(0, max);
  return cleaned || null;
};

const invalid = () => ({ ok: false, error: 'invalid_id_token' });

// Verify a Telegram id_token. Options:
//   audience  expected aud (bot/client ID, string or number) — required
//   jwks      parsed JWKS object ({keys:[...]}) from TELEGRAM_OIDC_JWKS_URL
//   now       ms epoch (default Date.now())
//   clockSkewSec  tolerated clock skew for exp/iat/nbf (default 60)
//   subtle    WebCrypto SubtleCrypto; undefined = global, null = pure JS
// Success: { ok:true, telegramId, name, username, subject, expiresAt }
// where telegramId is the numeric `id` claim as a string.
export async function verifyTelegramIdToken(idToken, options = {}) {
  try {
    const audience = String(options.audience ?? '').trim();
    if (!/^\d{1,20}$/.test(audience)) return invalid();
    const keys = Array.isArray(options.jwks?.keys) ? options.jwks.keys : null;
    if (!keys || !keys.length || keys.length > 32) return invalid();
    const nowSec = Math.floor((options.now ?? Date.now()) / 1000);
    const skew = Number.isFinite(options.clockSkewSec)
      ? Math.max(0, Math.min(600, options.clockSkewSec)) : 60;

    const parts = String(idToken ?? '').trim().split('.');
    if (parts.length !== 3 || parts.some(part => !part)) return invalid();
    const header = decodeJsonSegment(parts[0]);
    const claims = decodeJsonSegment(parts[1]);
    const signature = base64Decode(parts[2]);
    const signingInput = utf8Encode(`${parts[0]}.${parts[1]}`);

    const alg = header.alg;
    if (!TELEGRAM_OIDC_ALGORITHMS.includes(alg)) return invalid();
    if (header.typ !== undefined
        && String(header.typ).toLowerCase() !== 'jwt') return invalid();
    if (header.crit !== undefined) return invalid();
    const kid = typeof header.kid === 'string' ? header.kid : null;
    if (kid !== null && (kid.length > 128 || !kid)) return invalid();

    // Claims first (cheap), signature last; every failure is the same
    // generic error either way.
    if (claims.iss !== TELEGRAM_OIDC_ISSUER) return invalid();
    const audiences = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
    if (!audiences.some(value => String(value) === audience)) return invalid();
    const exp = Number(claims.exp);
    if (!Number.isFinite(exp) || exp <= nowSec - skew) return invalid();
    if (claims.iat !== undefined) {
      const iat = Number(claims.iat);
      if (!Number.isFinite(iat) || iat > nowSec + skew) return invalid();
    }
    if (claims.nbf !== undefined) {
      const nbf = Number(claims.nbf);
      if (!Number.isFinite(nbf) || nbf > nowSec + skew) return invalid();
    }
    const subject = cleanClaimString(
      typeof claims.sub === 'number' ? String(claims.sub) : claims.sub, 64);
    if (!subject) return invalid();
    // Numeric Telegram user id from the profile scope. `sub` is opaque
    // and per-bot, so a token without `id` (openid-only) cannot log in.
    const telegramId = Number(claims.id);
    if (!Number.isSafeInteger(telegramId) || telegramId <= 0) return invalid();

    const candidates = keys.filter(key => key
      && typeof key === 'object'
      && key.kty === KTY_BY_ALG(alg)
      && (key.use === undefined || key.use === 'sig')
      && (key.alg === undefined || key.alg === alg)
      && (kid === null || key.kid === kid));
    // Without a kid the key must be unambiguous.
    if (!candidates.length || (kid === null && candidates.length !== 1)) {
      return invalid();
    }

    const subtle = options.subtle === undefined
      ? globalThis.crypto?.subtle : options.subtle;
    let verified = false;
    for (const jwk of candidates.slice(0, 4)) {
      if (subtle?.importKey && subtle?.verify) {
        try {
          verified = await verifySubtle(subtle, alg, jwk, signingInput, signature);
        } catch { verified = false; }
      }
      // Pure fallback also double-checks a subtle "false" (runtime quirk
      // vs genuinely bad signature) for the RSA/ECDSA families.
      if (!verified) verified = verifyPure(alg, jwk, signingInput, signature);
      if (verified) break;
    }
    if (!verified) return invalid();

    const name = cleanClaimString(claims.name, 75)
      || [cleanClaimString(claims.given_name, 40),
        cleanClaimString(claims.family_name, 40)].filter(Boolean).join(' ')
      || 'Unknown';
    const rawUsername = cleanClaimString(claims.preferred_username, 64)
      ?.replace(/^@/, '');
    return {
      ok: true,
      telegramId: String(telegramId),
      name,
      username: rawUsername && /^[A-Za-z0-9_]{1,64}$/.test(rawUsername)
        ? rawUsername : null,
      subject,
      expiresAt: exp * 1000,
    };
  } catch {
    return invalid();
  }
}
