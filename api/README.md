# 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — Slim Ban Checker API

One product only: the Ban Checker API. **Completely free, no API key,
no signup.** The old 700-endpoint catalog, `catalog.json`, and every
other route are removed. Unknown paths return 404 JSON.

## Surface

| Route | Access | Notes |
|---|---|---|
| `GET /` | Free | Beautiful docs (white/black, royal blue), support@ + api@ links |
| `GET /health` | Free | Health JSON |
| `GET /openapi.json` | Free | OpenAPI 3.1, check + health only, no security scheme |
| `GET|POST /check/status` | **Free, no API key** | Anyone can check. Fair-use limits below |

```bash
curl -X POST https://api.venomtechwrld.name.ng/check/status \
  -H "content-type: application/json" \
  -d '{"number":"+1234567890"}'
```

Public examples use only `https://api.venomtechwrld.name.ng/check/status`
with sample number `+1234567890`. No old backend or catalog links
appear in public docs.

## Limits (abuse prevention only)

- **Per IP:** 30 requests/minute (`IP_BURST_LIMIT`).
- **Per number checked:** 10 requests/minute (`NUMBER_BURST_LIMIT`).
- Memory counters per isolate — no KV reads/writes per check, so the
  Cloudflare KV daily write quota is untouched. Rate headers:
  `X-RateLimit-Limit/Remaining/Reset`, `Retry-After` on 429.
- No daily cap, no key, no account. The check website, bot, Mini App
  and Android app keep working exactly as before; the website server
  route needs no secret header anymore.

## Deploy sequence (Cloudflare dashboard)

1. Deploy `dist/worker.js` as the **api** Worker (single-file paste in
   the dashboard editor works; docs are embedded). No secrets to set.
   Set route `api.venomtechwrld.name.ng/*` and remove the old narrow
   routes (catalog/ai/search/download/image/voice/tools/…).
2. Optionally deploy `pages/` to Pages project `venom-api-site`
   (docs only, no catalog.json) — the Worker route shadows it, but this
   removes the old catalog file from Pages too.
3. Verify live:
   - `GET /` docs say Free / No API key, no 700/catalog claims
   - `GET /health` 200
   - `GET /catalog`, `/catalog.json`, `/ai/advanced` → 404 JSON
   - `POST /check/status` with no key → check result for `+1234567890`
   - check website guest + signed-in check, Mini App check, bot check
4. Rollback: restore previous api Worker version and old routes.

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
