# 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — Slim Ban Checker API

One product only: the Ban Checker API. **Completely free, no key
required, no signup to check.** Optional free API key: sign in at
`/dashboard` with Google or email for a higher limit. The old
700-endpoint catalog, `catalog.json`, and every other route are
removed. Unknown paths return 404 JSON.

## Surface

| Route | Access | Notes |
|---|---|---|
| `GET /` | Free | Beautiful docs (white/black, royal blue), support@ + api@ links |
| `GET /health` | Free | Health JSON |
| `GET /openapi.json` | Free | OpenAPI 3.1, check + health only, no security scheme |
| `GET|POST /check/status` | **Free** | Anyone can check, no key. Optional free key = higher limit |
| `GET /dashboard` | Sign-in | Royal blue light/dark dashboard: free key copy/regenerate, usage |
| `GET /auth/google` + `/auth/google/callback` | Google OAuth | `openid email profile`, state-checked |
| `POST /auth/email` + `/auth/email/verify` | Email code | 6-digit code via Resend from noreply@, 10-min expiry |
| `GET /api/me`, `POST /api/keys/regenerate`, `POST /auth/logout` | Session | HttpOnly signed session cookie |

```bash
curl -X POST https://api.venomtechwrld.name.ng/check/status \
  -H "content-type: application/json" \
  -d '{"number":"+1234567890"}'
```

Public examples use only `https://api.venomtechwrld.name.ng/check/status`
with sample number `+1234567890`. No old backend or catalog links
appear in public docs.

## Limits (abuse prevention only)

- **Per IP (no key):** 30 requests/minute (`IP_BURST_LIMIT`).
- **With free API key:** 120 requests/minute (`KEY_BURST_LIMIT`), sent as
  `Authorization: Bearer vbc_free_...` (or `x-api-key`).
- **Per number checked:** 10 requests/minute (`NUMBER_BURST_LIMIT`).
- Memory counters per isolate — no KV reads/writes per check, so the
  Cloudflare KV daily write quota is untouched. Rate headers:
  `X-RateLimit-Limit/Remaining/Reset`, `Retry-After` on 429.
- No daily cap. Sessions, API keys and email-code challenges are
  stateless HMAC-signed tokens (`SESSION_SECRET`) — zero KV writes, no
  database required. Usage on the dashboard is a per-isolate memory
  approximation; exact counts / instant revocation are an optional D1
  upgrade (`docs/d1-schema.sql`). Regenerate bumps the key version in
  the session; old signed keys remain valid until expiry unless the
  secret is rotated or D1 revocation is added.
- The check website, bot, Mini App and Android app keep working
  exactly as before; no key is needed for them.

## Deploy sequence (Cloudflare dashboard)

1. Set Worker secrets/vars (see `.env.example`): `SESSION_SECRET`,
   `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `RESEND_API_KEY`
   (secrets), `EMAIL_FROM`, `CHECKER_BACKEND` (vars). Google OAuth
   redirect URI: `https://api.venomtechwrld.name.ng/auth/google/callback`,
   origin: `https://api.venomtechwrld.name.ng`.
2. Deploy `dist/worker.js` as the **api** Worker (single-file paste in
   the dashboard editor works; docs/dashboard embedded). Route
   `api.venomtechwrld.name.ng/*`.
3. Optionally deploy `pages/` to Pages project `venom-api-site`
   (docs only, no catalog.json) — the Worker route shadows it, but this
   removes the old catalog file from Pages too.
4. Verify live:
   - `GET /` docs say Free / optional free key; `/dashboard` sign-in loads
   - Google sign-in and email code sign-in both reach dashboard with a key
   - `GET /health` 200
   - `GET /catalog`, `/catalog.json`, `/ai/advanced` → 404 JSON
   - `POST /check/status` with no key → check result for `+1234567890`
   - check website guest + signed-in check, Mini App check, bot check
5. Rollback: restore previous api Worker version and old routes.

## Build and test

```bash
node build.mjs        # src/docs.html + template -> dist/worker.js, pages/index.html
node tests/test.mjs   # upstream mocked, no real numbers
```

## Known breakage by design

Anything using the old 700 endpoints (for example a chatbot calling
`/ai/*`) stops working. That is the approved focus change; repoint such
bots to the Ban Checker API or another provider before deploying if any
are still live.
