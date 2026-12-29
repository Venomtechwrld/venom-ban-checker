# Check site Telegram login and account

Local build only. Nothing in this package deploys itself.

## What was fixed

- Telegram ID tokens are verified server-side against Telegram JWKS.
- Supported signing algorithms: RS256, ES256, and EdDSA.
- ES256K returns a distinct error because Cloudflare WebCrypto does not support secp256k1. Keep BotFather Login Widget signing algorithm on RS256.
- Audience may be a string, number, or array.
- Telegram user ID comes from `id` first, then `sub`.
- Unicode Telegram names no longer break session creation.
- Login, expiry, audience, issuer, key, signature, and session failures return distinct safe error codes/messages. No secrets are returned.
- Anti-bot is first-visit only (2026-12-27): a new browser passes Turnstile once in the checker area (`POST /api/antibot/verify`), then a signed HttpOnly `venom_antibot_passed` cookie (180 days) remembers it — `/api/config` returns no site key and no challenge is shown again until the cookie expires or is cleared. Logout does not clear it. Public APIs (`api.venomtechwrld.name.ng/check/status`), auth, account, settings and internal bot-sync routes are never gated. Worker env: `TURNSTILE_SITE_KEY` plus secret as `TURNSTILE_SECRET_KEY` or `TURNSTILE_SECRET` (both accepted).
- Website account profile, history, total checks, and settings are stored in Worker KV. The `RATE` binding is primary, with keys prefixed `venom-check:` (e.g. `venom-check:account:<telegram-id>`, `venom-check:sync-requests`, `venom-check:owner-notifications`) so they never collide with rate-limit keys. `ACCOUNT_KV` is a legacy fallback: reads fall through to its original unprefixed keys and writes use it only if `RATE` is missing/throws, so a broken `ACCOUNT_KV` binding no longer blocks account/sync/owner queues. Storage failures return a safe diagnostic `detail`/`ownerNotifyDetail` (binding name + sanitized error, no secrets).
- Signed-in website checks save to account history when Save my checks is on.
- Session cookie is Secure, HttpOnly, SameSite=Lax, and persists for 7 days across refresh.

## Endpoints

- `GET /api/config`
- `POST /api/auth/telegram`
- `GET /api/auth/me`
- `POST /api/auth/logout`
- `GET /api/account/history`
- `GET /api/account/settings`
- `POST|PUT|PATCH /api/account/settings`
- `POST /api/check`
- `POST /api/antibot/verify` (first-visit Turnstile pass, sets remember cookie)
- `POST /api/internal/bot-sync` (bot/Mini App sync hub, Bearer secret)

## Exact Cloudflare deploy steps

1. Confirm the existing `check` Worker has the `RATE` KV binding (primary storage now; no new namespace needed).
2. Optional legacy fallback: Workers & Pages → `check` Worker → Settings → Bindings → KV namespace variable name `ACCOUNT_KV`. Existing unprefixed data there is still read and migrates to `RATE` on next write.
3. Confirm Worker variables/secrets:
   - `SESSION_SECRET` — secret, long random value; do not change it after users sign in unless forcing everyone to sign in again
   - `BOT_DATA_SECRET` — secret, required for bot/Mini App sync (value in tgcloud/lib/website-sync.js)
   - `BOT_DATA_URL` — leave unset (legacy optional pull hook)
4. Confirm Worker route: `check.venomtechwrld.name.ng/api/*` → `check` Worker.
5. Replace the `check` Worker code with `worker.js` from `check-auth-worker.zip`, then Deploy.
6. Upload `check-site-final.zip` to Pages project `venom-check-site`, Production environment. Worker code is also provided separately as `worker-code.txt` inside `check-worker-code.zip` for dashboard paste deployment; do not upload that txt to Pages.
7. BotFather → `@venom_mod_bot` → Login Widget:
   - Trusted Origin: `https://check.venomtechwrld.name.ng/`
   - Redirect URI: `https://check.venomtechwrld.name.ng/`
   - Signing algorithm: RS256
8. Test on the live site:
   - Log in with Telegram.
   - Confirm profile/history/settings appear.
   - Refresh and confirm still signed in.
   - Run a check; refresh, and confirm it appears in history.
   - Change theme/settings, save, refresh, and confirm they remain.

## Mini App / bot data sync

Real sync is implemented; full design and deploy steps are in
`~/workspace/venom_mod_bot/docs/website-sync.md`. Summary:

- TGCloud endpoints cannot be called server-to-server (verified initData
  required, otherwise 401), so the bot side syncs outbound to this Worker.
- `POST /api/internal/bot-sync` (Bearer `BOT_DATA_SECRET`, required secret;
  must equal `WEBSITE_SYNC_SECRET` in
  `venom_mod_bot/tgcloud/lib/website-sync.js`): bot/Mini App pushes
  `{ telegramId, profile, settings, history, totalSearches, watches,
  ackEventIds }`; Worker stores the snapshot in KV, clears acked events,
  and returns `{ pendingEvents, account }`.
- Signed-in website checks/settings queue as pending events and are
  imported into bot history/settings on the next bot/Mini App sync
  (deduped by event id). Website account responses merge the bot snapshot:
  history, total, settings, watches, `botAvailable`, `account.sync`.
- `BOT_DATA_URL` remains a legacy optional pull hook; leave it unset.

## KV read reduction (2026-12-27)
- Guests with no profile hint never call `/api/auth/me`; no session = zero KV reads.
- Worker caches accounts in-isolate for 60s; repeated `auth/me` polls cost no KV reads. Writes/bot-sync refresh the cache.
- Queue reads never fall through to legacy `ACCOUNT_KV` when `RATE` is reachable (no double reads); legacy fallback remains only for account migration reads.
- Scheduled task runs every 5 minutes and uses one combined `GET /api/internal/pull` + one ack POST for sync requests and owner notifications. Owner messages and login sync therefore land within ~5 minutes (instantly on Mini App interaction).
- Frontend sync polling is every 15s while pending; focus/visibility refresh only after 5 minutes.

## KV write-quota fix (2026-12-29)
- Root cause was writes, not CAPTCHA: free KV allows 1,000 writes/day.
  API rate counters spent 2 writes/check, bot-sync wrote on every Mini App
  open/check even when unchanged, owner/sync queues were separate keys,
  and a failed RATE put retried on ACCOUNT_KV.
- CAPTCHA/Turnstile is stateless: signed HttpOnly cookie (180 days),
  in-memory rate limit, zero KV reads/writes (tested).
- Fixes: memory-only API/check rate limits; unchanged bot snapshot =
  0 writes; single `queues-v2` key (pull 1 read, ack 1 write, legacy
  keys migrated once); primary-only puts; KV-limit circuit breaker
  (memory + Cache API marker until UTC reset, checker still works);
  sync queue only when snapshot >6h stale; account cache 10 min;
  frontend sync poll 60s x8; scheduled pull every 15 min.
- Expected: scheduled pull 96 reads/day + ack writes only when queued;
  website guest check 1 write (owner queue); signed-in check 2 writes;
  Mini App open 0 writes; bot check with changed history 1 write.
  At 300 website checks + 300 bot checks/day ≈ 750 writes worst case,
  under the 1,000/day free limit; typical days far lower. No paid
  upgrade needed unless sustained volume roughly doubles.
