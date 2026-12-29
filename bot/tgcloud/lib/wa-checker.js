import { fetch } from 'sdk';

const API_ENDPOINT = 'https://checker-backend.example.com/v1/status';

export async function checkWhatsAppStatus(number) {
  const digits = String(number ?? '').replace(/\D/g, '');
  if (digits.length < 5 || digits.length > 15) {
    throw new Error('WHATSAPP_CHECKER_INVALID_NUMBER');
  }

  const response = await fetch(API_ENDPOINT, {
    method: 'POST',
    headers: { Accept: 'application/json' },
    body: fetch.body.json({ number: `+${digits}` }),
  });

  let payload;
  try { payload = await response.json(); }
  catch { throw new Error('WHATSAPP_CHECKER_INVALID_RESPONSE'); }

  if (!response.ok || payload?.ok !== true || !payload?.result) {
    const code = String(payload?.error?.code || response.status || 'unknown');
    throw new Error(`WHATSAPP_CHECKER_API_${code}`);
  }

  if (String(payload.result.status).toLowerCase() === 'rate_limited') {
    throw new Error('WHATSAPP_CHECKER_UPSTREAM_RATE_LIMITED');
  }

  return payload.result;
}
