# Direct Android app Telegram login/sync — held server side

Status: **held locally, not pushed/deployed/released.** This replaces the
removed 6-digit linking design with a direct deep-link login. No
Cloudflare is involved. The Android client side is separate work; this
document is the exact contract it must implement.

## Transport (existing encrypted ntfy relay)

- App -> server: one AES-256-GCM encrypted JSON event per message on the
  existing reports topic, same `v1.<base64(iv||ciphertext||tag)>`
  envelope and shared relay key as install/check reports
  (`tgcloud/lib/apk-relay.js`). The scheduled `apkReports` task polls it
  every minute, so expect up to ~60 s latency per round trip.
- Server -> app: encrypted response **chunks** on a per-session topic,
  never the shared stats topic:
  `venom-app-<first 32 hex of sha256hex("topic:" + sessionTokenHash)>`
  where `sessionTokenHash = sha256hex(sessionToken)` (lowercase hex).
  Poll `GET https://ntfy.sh/<topic>/json?poll=1&since=<unixSeconds-60>`
  (NDJSON; take lines with `event="message"`), decrypt each envelope,
  keep objects with `type="app_response_chunk"`, group by `responseId`,
  order by `seq` (0..total-1), concatenate `part`, base64-decode the
  result as UTF-8 JSON. That JSON is the logical response (below).
  Duplicate chunks (relay retry) share `responseId`+`seq`; dedupe them.
  Every logical response carries its OWN `responseId` (pending ack,
  result, error, trimmed fallback and each republish all differ):
  sharing one id between the 1-chunk `login_pending` and the
  multi-chunk `login_result` made the result unassemblable in the
  app (fixed 2026-12-27; the app assembler also tolerates reused
  ids defensively).
  ntfy caches messages ~12 h; responses are also recoverable any time
  with `app_sync_pull`.
- Every app event needs a fresh `eventId` (8-64 chars
  `[A-Za-z0-9_-]`). Retries must use a **new** `eventId`; the operations
  themselves are idempotent (history entry ids, merge stamps). Reusing
  an `eventId` is deduped server-side and gets no second response.
- Envelope plaintext cap is 4096 bytes; keep each event JSON under
  ~3.5 KB (batch history/favorites accordingly; caps below).

## Login flow

1. App generates, with a CSPRNG:
   - `code`: 16-48 chars `[A-Za-z0-9_-]` (recommend 32), one-time.
   - `sessionToken`: 32-128 chars `[A-Za-z0-9_-]` (recommend 43 =
     base64url of 32 random bytes). Store it in app-private secure
     storage. It is the session credential; the server only ever stores
     `sha256hex(sessionToken)`.
2. App sends relay event:
   ```json
   {"v":1,"type":"app_login_request","eventId":"...","installId":"...",
    "codeHash":"<sha256hex(code)>",
    "sessionTokenHash":"<sha256hex(sessionToken)>",
    "appVersion":"5.4.0","deviceName":"..."}
   ```
   (`appVersion`/`deviceName` optional, bounded server-side.)
3. App opens `https://t.me/venom_mod_bot?start=app_<code>` and starts
   polling its response topic. Order of 2/3 does not matter: if the user
   taps Start in Telegram before the relay poll sees the request, the
   bot records a claim and the login completes when the request is
   polled; if the request lands first, the bot completes it on /start.
   Code and claim expire after 10 minutes; the code is consumed on use.
4. Responses on the session topic:
   - `{"v":1,"kind":"login_pending","ok":true,"connected":false,
     "inReplyTo":"<eventId>","expiresAt":<ms>,"serverTime":<ms>}` —
     request received, waiting for Telegram confirmation.
   - `{"v":1,"kind":"login_result","ok":true,"connected":true,
     "telegramId":"...","installId":"...","sessionExpiresAt":<ms>,
     ...snapshot}` — connected; snapshot shape below (includes history
     and profile photo). `responseId` is `login-<codeHash[0:24]>`.
   - `{"v":1,"kind":"login_result","ok":false,
     "error":"rate_limited"|"login_conflict","inReplyTo":"<eventId>",
     "serverTime":<ms>}`.
   If no `login_result` arrives (publish failure), send `app_sync_pull`;
   a `sync_snapshot` response proves the session is live.
5. The bot replies in Telegram with the confirmed name/username/ID.
   Login bypasses the force-join gate and language picker (private chat
   only); banned accounts and maintenance mode still apply.
6. One live session per `installId`: a fresh login invalidates the
   previous token for that install. Different installs may hold
   separate sessions for the same Telegram account. Sessions expire
   after 180 days without an authenticated event (sliding).

## Widget login (Telegram Login / OIDC) — alternative to the code flow

The app may instead obtain an `id_token` from Telegram Login (Login
library / native Android SDK, **profile scope required**) and relay it
directly; no bot /start round trip is needed:

```json
{"v":1,"type":"app_widget_login","eventId":"...","installId":"...",
 "id_token":"<JWT from Telegram Login>",
 "sessionTokenHash":"<sha256hex(sessionToken)>",
 "appVersion":"5.4.0","deviceName":"..."}
```

(`appVersion`/`deviceName` optional. The whole event must still fit the
4096-byte relay plaintext cap; `id_token` is capped at 3072 chars
server-side, which a normal RS256/ES256 profile token fits easily.)

Server verification (`tgcloud/lib/telegram-oidc.js`), before anything
in the token is trusted:

- Signature against Telegram's JWKS
  (`https://oauth.telegram.org/.well-known/jwks.json`, cached 1 h,
  refetched once on an unknown `kid` for key rotation). Accepted
  algorithms: RS256 (Telegram default), RS384, RS512, PS256, PS384,
  PS512, ES256, ES384, EdDSA. `none`/HMAC are never accepted.
  Verification uses WebCrypto when the isolate provides it and a
  pure-JS RSA/ECDSA fallback otherwise (EdDSA has no pure fallback and
  fails safe without WebCrypto).
- `iss` must be `https://oauth.telegram.org`; `aud` must be this bot's
  own ID (the BotFather Login Widget Client ID), resolved server-side
  via `getMe` and cached — never taken from the event; `exp` must be
  in the future (60 s clock skew; `iat`/`nbf` checked when present).
- The account id is the numeric `id` claim (profile scope). `sub` is
  opaque and per-bot and is never used as the account id, so an
  openid-only token — including EdDSA/ES256K tokens, which Telegram
  restricts to the openid scope — cannot log in. Request profile scope
  and keep the BotFather signing algorithm on RS256 or ES256.
- Name/username come from `name`/`preferred_username`; the profile
  photo is fetched server-side exactly as in the code login.

On success the server creates the **same** direct session and returns
the same `login_result` + snapshot as the code flow (with
`inReplyTo` set to the eventId), and push/pull/disconnect work
identically. One live session per `installId` still applies.

Each `id_token` is **single-use**: its SHA-256 is recorded
(`app_widget_token:<sha256hex(id_token)>`), so a captured token cannot
be replayed onto another install or session. The one exception is an
exact retry (same `installId` + `sessionTokenHash`) after a lost
`login_result`, which republishes the snapshot for the still-live
session; if that session is gone, log in again with a fresh token.

Errors: every token problem (bad signature, wrong iss/aud, expired,
missing profile `id`, replay) returns the same generic
`{"kind":"login_result","ok":false,"error":"invalid_id_token",...}` —
no detail that would help forge a token. Widget logins share the
30/hour/install login rate limit (`rate_limited`). A JWKS or `getMe`
outage throws server-side so the relay retry budget re-runs the event
and the token is not consumed; the app should simply keep polling /
retry with a new `eventId` (same `id_token` is fine until it succeeds
once or expires).

Setup still required outside this code (held): BotFather → bot →
Login Widget: register the Allowed URLs/origins the app/website login
runs from, confirm the Client ID, keep RS256 (or ES256). No client
secret is needed server-side for id_token verification.

## Authenticated events

All carry `{"v":1,"eventId","installId","sessionToken"}` plus:

- `app_sync_pull`: optional `historySinceId` (server history id cursor,
  default 0 = retained history, newest 500) and `includePhoto` (bool).
  Response `kind:"sync_snapshot"`, `ok:true`, `connected:true`,
  `inReplyTo`, `telegramId`, `installId`, `sessionExpiresAt`, plus
  snapshot.
- `app_sync_push`: any subset of:
  - `history`: up to 25 entries
    `{"id":"<client entry id>","number":"<digits>","status":"banned"|
    "not_banned"|"active"|"blocked"|"failed","checkedAt":<ms>}`.
    Append-only; deduped by entry `id` and by number+checkedAt+status
    against retained server history. Unknown statuses import as
    `failed` (never an invented verdict).
  - `totalChecks`: app lifetime total. Merged monotonically:
    `max(serverTotal + newlyImported, min(appTotal, 10000000))`.
  - `favorites`: up to 100 entries
    `{"number","addedAt":<ms>,"updatedAt":<ms>,"deleted":bool}`.
    Per-number last-writer-wins; send `deleted:true` tombstones for
    removals. Server stores at most 200 (active first).
  - `watches`: up to 25 entries `{"number","updatedAt":<ms>,
    "deleted":bool, optional "banType","appealStatus",
    "appealCreatedAt","banDate","canAppeal"}`. Explicit tombstones
    remove; absence never removes. Server cap 20 active watches
    (existing limit); excess reported in the ack. Adding a watch turns
    notify on unless the same push explicitly sets `notify:false`, in
    which case watch additions are skipped.
  - `settings`: `{"language":"<bot language code>","theme":"auto"|
    "light"|"dark","notify":bool,"saveResults":bool,
    "updatedAt":<ms>}` (any subset of fields; one stamp). Per-field
    last-writer-wins against bot/Mini App/website changes, which are
    stamped when app sync next observes them. Theme is stored as the
    shared website theme, so app and website agree.
  - `profile`: `{"name":"<display name>","updatedAt":<ms>}`.
    Last-writer-wins display name; the Telegram name is always returned
    separately as `profile.telegramName` and is never overwritten.
  Response `kind:"sync_ack"`, `ok:true`, `inReplyTo`,
  `accepted:{"historyNew","historyDuplicates","favoritesChanged",
  "watchesAdded","watchesRemoved","watchesRejected",
  "settingsApplied":[...field names]}`, plus snapshot with
  `history:null` (use pull for history).
- `app_disconnect`: response `kind:"disconnected"`, `ok:true`,
  `connected:false`, then the session token is invalidated server-side.
  Later events with it get `invalid_session`.

Errors (any authenticated event, and malformed events when a topic can
be derived): `{"v":1,"kind":"error","ok":false,
"error":"invalid_session"|"session_expired"|"rate_limited"|
"invalid_event","inReplyTo":"<eventId>","serverTime":<ms>}`.
Widget login failures use `kind:"login_result"` with
`error:"invalid_id_token"|"rate_limited"` (above).
Rate limits: 30 login requests/hour/install; 180 sync events/hour and
1500/day/session. All timestamps are ms epoch; future merge stamps are
clamped to server time + 5 minutes.

## Snapshot shape (login_result / sync_snapshot / sync_ack)

```json
{
  "profile": {"telegramId":"...","name":"<display or Telegram name>",
    "telegramName":"...","username":"...|null",
    "photo":"data:image/jpeg;base64,...|null",
    "photoFileId":"...|null","photoUniqueId":"...|null"},
  "settings": {"language":"en","theme":"auto","notify":false,
    "saveResults":true},
  "settingsUpdatedAt": {"language":<ms>,"theme":<ms>,"notify":<ms>,
    "saveResults":<ms>},
  "favorites": [{"number":"<digits>","addedAt":<ms>,"updatedAt":<ms>,
    "deleted":false}],
  "watches": [{"number":"<digits>","createdAt":<ms>,"lastCheckedAt":<ms>,
    "lastStatus":"banned","nextCheckAt":<ms>,"watchReason":"...",
    "banType":null,"appealStatus":null,"appealCreatedAt":null,
    "updatedAt":<ms|null>,"deleted":false},
    {"number":"<digits>","updatedAt":<ms>,"deleted":true}],
  "history": [{"id":<server id>,"number":"<digits>",
    "status":"banned"|"not_banned"|"blocked"|"failed",
    "checkedAt":<ms>}] | null,
  "historyCursor": <max server history id returned>,
  "totalSearches": <int>,
  "serverTime": <ms>
}
```

- Numbers are digits only (no `+`) everywhere in sync payloads.
- `profile.photo` is present only in `login_result` and in
  `sync_snapshot` when `includePhoto:true`; it is the Telegram profile
  photo fetched server-side via `getUserProfilePhotos` +
  `getFileContent`, smallest avatar-sharp size, capped at 16 KB
  (null when no photo or over cap). No bot-token file URL is ever sent.
- History retained server-side is the newest 500 entries per account
  (existing cap); `totalSearches` is the lifetime total and only grows.
- Favorites have no bot/Mini App UI yet; they sync app <-> server
  account, so every connected install of the account converges.
  History, watches, language, notify and profile name are the same data
  the bot/Mini App use; theme/saveResults are shared with the website.
  After a push or login the server also runs the existing website sync,
  so the check website converges too.

## Server state (bot_state keys, no schema change)

`app_direct_pending:<codeHash>`, `app_direct_claim:<codeHash>`,
`app_direct_session:<sessionTokenHash>`,
`app_direct_account:<telegramId>` (favorites, merge stamps,
display name, imported history entry ids),
`app_direct_install:<installId>` (login rate + live session pointer),
`app_widget_token:<sha256hex(id_token)>` (single-use widget tokens;
small records, kept for replay protection), `bot_id` (cached getMe id
used as the OIDC audience).
Old inert `app_link_*`/`app_sync:*` keys from the removed design are
not read. Owner install/check reports are unchanged by this work;
old removed event types (`link_request`, `link_start`, `sync_push`,
`sync_pull`, `disconnect`) are still marked handled and ignored.

## Honest limits

- The relay AES key is embedded in the app (existing design), so relay
  encryption is obfuscation against casual observers, not proof against
  someone who extracted the key. The per-session topic + session token
  hash still gate account data: forging sync for an account requires
  its session token, and the login code is one-time and short-lived.
- Round trips ride the one-minute relay poll; this is sync, not
  real-time push. Nothing is faked: a response is only published after
  the merge is stored.

## Release rule

Held only. Do not push/deploy/release until the owner says so; the
Android client must implement the contract above first, then verify
end to end on a real device (login both orders, push/pull merge,
disconnect invalidation) before any release.
