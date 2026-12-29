# 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — Slim Ban Checker API

One product only: the Ban Checker API. The old 700-endpoint catalog,
`catalog.json`, and every other route are removed. Unknown paths return
404 JSON.

## Surface

| Route | Key | Notes |
|---|---|---|
| `GET /` | No | Beautiful docs (white/black, royal blue), support@ + api@ links |
| `GET /health` | No | Health JSON |
| `GET /openapi.json` | No | OpenAPI 3.1, check + health only |
| `GET|POST /check/status` | **Free API key** | External developers. 100/day, 10/min burst |
| `POST /internal/keys` | Internal key only | Mint a free key server-side (Telegram/website/email issuance) |

Public examples use only `https://api.venomtechwrld.name.ng/check/status`
with sample number `+1234567890` and `YOUR_API_KEY`. No old backend or
catalog links appear in public docs.

## Keys and limits

- Free keys are stateless HMAC-signed tokens (`vbc_free_…`) verified with
  the `API_KEY_SECRET` Worker secret. No KV reads/writes per check, so the
  Cloudflare KV daily write quota is untouched.
- Free limit: **100 checks/day + 10/minute burst** per key, plus per-IP
  (60/min) and per-number (20/min) memory limits. Rate headers:
  `X-RateLimit-Limit/Remaining/Reset`, `Retry-After` on 429.
- Memory counters are per-isolate, so daily enforcement is approximate
  across isolates. Exact global counting needs D1/Durable Objects later;
  do not use KV counters (write quota).
- Revoke via `REVOKED_KEY_IDS` var (key id `jti` or subject, comma list).
- Internal surfaces use `INTERNAL_API_KEY` via `x-venom-internal-key`
  header: no daily limit, 120/min burst. Never expose it in browser/app code.

## Internal checker preservation (verified in code)

- **Bot / Mini App**: direct to the owner's checker backend
  (`tgcloud/lib/wa-checker.js`, Mini App guest path) — does not use the
  public API. Unaffected.
- **Android app**: checker URL is its own obfuscated backend path, not the
  public API. Unaffected.
- **Check website**: server route `/api/status-check` in the `check`
  Worker calls `https://api.venomtechwrld.name.ng/check/status`.
  Patch applied locally (`patches/check-worker-internal-key.patch`):
  sends `x-venom-internal-key` when `INTERNAL_API_KEY` secret is set.
- **Check website frontend**: direct-browser fallback to the public API
  removed locally (`patches/check-frontend-remove-direct-fallback.patch`);
  a browser cannot hold a key. The server route already saves history and
  queues owner notifications.
- Both patches are backward-compatible with the currently live API, so the
  check side can deploy first.

## Key issuance plan (next step, not yet live in bot/website)

1. Telegram bot/Mini App: verified user taps "Get free API key" →
   TG Cloud backend calls `POST /internal/keys` with the internal key and
   subject `tg:<telegram_id>` → key shown once in private chat/Mini App.
2. Website: signed-in (Telegram login) user requests a key → `check`
   Worker calls `/internal/keys` with subject `web:<telegram_id>`.
3. Email: when Resend sending is ready, email-code signup mints with
   subject `email:<address>` and sends the key from
   `noreply@venomtechwrld.name.ng`, reply-to `support@venomtechwrld.name.ng`.
4. Until then, docs direct developers to `api@venomtechwrld.name.ng`;
   mint manually with `mint-key.mjs` (secret via environment only).

One key per subject: re-issuing should revoke the old subject via
`REVOKED_KEY_IDS` or track issued subjects in the bot database.

## Deploy sequence (Cloudflare dashboard, in this order)

1. Generate two strong secrets. Set on **api** Worker:
   `INTERNAL_API_KEY`, `API_KEY_SECRET`. Set the **same**
   `INTERNAL_API_KEY` on the **check** Worker. Never print or commit them.
2. Deploy `check` Worker with the internal-header patch (local
   `~/workspace/check-auth-worker/worker.js` already patched) and deploy
   check frontend with the fallback removal (local
   `~/workspace/venomtechwrld-frontends/check/app.js` already patched).
   Verify a website check still works against the old API.
3. Deploy `dist/worker.js` as the **api** Worker (single-file paste in the
   dashboard editor works; docs are embedded). Set route
   `api.venomtechwrld.name.ng/*` and remove the old narrow routes
   (catalog/ai/search/download/image/voice/tools/…).
4. Optionally deploy `pages/` zip to Pages project `venom-api-site`
   (docs only, no catalog.json) — the Worker route shadows it, but this
   removes the old catalog file from Pages too.
5. Verify live:
   - `GET /` docs, no 700/catalog claims, api@/support@ present
   - `GET /health` 200
   - `GET /catalog`, `/catalog.json`, `/ai/advanced` → 404 JSON
   - `POST /check/status` without key → 401 `api_key_required`
   - mint a test key via `/internal/keys`, check `+1234567890` → result
   - check website guest + signed-in check, Mini App check, bot check
6. Rollback: restore previous api Worker version in dashboard and old
   routes; check-side patches are harmless against the old API.

## Build and test

```bash
node build.mjs        # src/docs.html + template -> dist/worker.js, pages/index.html
node tests/test.mjs   # 29 tests, upstream mocked, no real numbers
```

## Known breakage by design

Anything using the old general endpoints (for example a chatbot calling
`/ai/*`) stops working. That is the approved focus change; repoint such
bots to the Ban Checker API or another provider before deploying if any
are still live.
