import { api, EndpointError, InputFile } from 'sdk';

export default async function (input, ctx) {
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open this Mini App from Telegram.', { code: 'TELEGRAM_USER_REQUIRED' });
  const base64 = String(input?.image || '').replace(/^data:image\/png;base64,/, '');
  if (!base64 || base64.length > 4_000_000) {
    throw new EndpointError('Result image could not be created.', { code: 'INVALID_IMAGE' });
  }
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  const clean = base64.replace(/[^A-Za-z0-9+/=]/g, '');
  const bytes = new Uint8Array(Math.floor(clean.length * 3 / 4));
  let byteIndex = 0;
  for (let i = 0; i < clean.length; i += 4) {
    const a = alphabet.indexOf(clean[i]), b = alphabet.indexOf(clean[i + 1]);
    const c = clean[i + 2] === '=' ? 0 : alphabet.indexOf(clean[i + 2]);
    const d = clean[i + 3] === '=' ? 0 : alphabet.indexOf(clean[i + 3]);
    if (byteIndex < bytes.length) bytes[byteIndex++] = (a << 2) | (b >> 4);
    if (clean[i + 2] !== '=' && byteIndex < bytes.length) bytes[byteIndex++] = ((b & 15) << 4) | (c >> 2);
    if (clean[i + 3] !== '=' && byteIndex < bytes.length) bytes[byteIndex++] = ((c & 3) << 6) | d;
  }
  const digits = String(input?.number || '').replace(/\D/g, '').slice(0, 15);
  await api.sendDocument({
    chat_id: user.id,
    document: new InputFile(bytes, `venom-ban-checker-${digits || 'result'}.png`, { type: 'image/png' }),
    caption: '𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — result image',
  });
  return { ok: true };
}
