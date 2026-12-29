# Website <-> bot/Mini App data sync

## Why data did not sync before

The check website (`check.venomtechwrld.name.ng`) stored its own account in
Cloudflare KV. The bot/Mini App history, total and settings live in TGCloud
(`bot_users`, `check_history`, `bot_state.search_counts`). The Worker had an
optional `BOT_DATA_URL`/`BOT_DATA_SECRET` merge hook, but nothing was ever
configured on the bot side, so the website only ever showed website-created
data (history 0, total 0 for a fresh website login).

A plain server-to-server bot-data endpoint cannot fix that on TGCloud:
endpoints only run with platform-verified Telegram initData — a call from
the website Worker gets `401` and the endpoint module never runs. TGCloud
also has no env/secret store.

## How sync works now

Cloudflare KV is the hub; the bot side syncs outbound
(`tgcloud/lib/website-sync.js`):

1. Bot/Mini App pushes its snapshot (profile, settings, history up to 500,
   total searches, watches) to
   `POST https://check.venomtechwrld.name.ng/api/internal/bot-sync`
   with `Authorization: Bearer <BOT_DATA_SECRET>`.
2. The Worker returns queued website events: checks and settings changes
   made while signed in on the website.
3. The bot imports them — website checks go into `check_history` with their
   original time, `search_counts` and the `website` source counter;
   settings apply language/theme/save-results/notify-unban. Imports are
   deduped by event id (`website_sync_imported:<telegram-id>` in
   `bot_state`), so a retry never doubles history.
4. The bot pushes a fresh snapshot with `ackEventIds`; the Worker clears
   the imported events.

Sync triggers (all fail-open, never break the user action):

- Mini App open (`endpoints/getMiniAppData.js`)
- Mini App check (`endpoints/checkStatus.js`)
- Mini App language/watch settings (`setMiniAppLanguage`, `watchSettings`)
- Bot checks in private/group/inline/guest/bulk (`lib/app.js` recordResult)
- Bot language and notify-unban toggles (`lib/app.js` callbacks)
- Explicit `endpoints/botDataSync.js` (initData-verified; returns the
  account shape `{ profile, settings, history, totalSearches, watches }`)

Honest timing: website data appears in the bot/Mini App on the next bot or
Mini App interaction, and bot/Mini App data appears on the website as of the
last bot/Mini App interaction. There is no push channel into TGCloud, so
instant both-ways sync is not possible on this platform. Nothing is faked:
`botAvailable`/`account.sync` in Worker responses reflect real snapshots
and queued events.

Conflict rule: a queued website settings change wins until the bot imports
it; after that, bot/Mini App settings are the synced truth. History is
append-only on both sides and merged/deduped by number+time+status.

## Secret

`WEBSITE_SYNC_SECRET` in `tgcloud/lib/website-sync.js` (server-side only,
never shipped to the Mini App frontend) must equal the `BOT_DATA_SECRET`
secret on the Cloudflare `check` Worker. Rotate by changing both and
redeploying both sides.

## Exact deploy steps (nothing deployed yet)

1. Cloudflare dashboard → Workers & Pages → `check` Worker → Settings →
   Variables and Secrets:
   - `BOT_DATA_SECRET` (secret) = the `WEBSITE_SYNC_SECRET` value from
     `tgcloud/lib/website-sync.js`
   - `SESSION_SECRET` (secret, already set), `ACCOUNT_KV` binding (already
     set), route `check.venomtechwrld.name.ng/api/*` (already set)
   - `BOT_DATA_URL` is no longer needed for this sync path (legacy optional
     pull hook in the Worker; leave unset).
2. Replace the `check` Worker code with `~/workspace/check-auth-worker/worker.js`
   and Deploy.
3. TGCloud: from `~/workspace/venom_mod_bot`, with the TG Cloud key/link
   restored (`npx tgcloud login` if `npx tgcloud status` says not linked):
   - `npx tgcloud status` — confirm only the sync files changed; never push
     with an empty/partial `dist/` (run `npm run build:frontend` first if
     `dist/` is stale, or push only the changed modules:
     `npx tgcloud push tgcloud/lib/website-sync.js tgcloud/lib/state.js tgcloud/lib/app.js tgcloud/endpoints/botDataSync.js tgcloud/endpoints/getMiniAppData.js tgcloud/endpoints/checkStatus.js tgcloud/endpoints/watchSettings.js tgcloud/endpoints/setMiniAppLanguage.js`)
   - No schema change, so no `npx tgcloud migrate` is needed.
4. Verify end to end:
   - Open the Mini App once (pushes the bot snapshot), then refresh
     `check.venomtechwrld.name.ng` signed in: bot history/total/settings
     must show.
   - Check a number on the website signed in, then open the Mini App:
     the website check must appear in Mini App history and total.
   - Change language/notify on the website, save, open the Mini App:
     settings must match. Change them in the Mini App, refresh the
     website: they must match there too.
