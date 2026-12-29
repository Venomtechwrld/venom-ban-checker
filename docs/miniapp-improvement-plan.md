# VENOM BAN CHECKER — Mini App Improvement Plan

Date: 2026-12-21
Scope: Mini App site in `dist/` plus its TG Cloud endpoints in `tgcloud/endpoints/`.
Baseline: revision 51, 21 serverless modules, 26 static files (1.63 MB), working directory clean.

## What is already good

- Verified Telegram identity through TG Cloud endpoints; identity is never taken from client input.
- Fail-closed checker results: unverified responses are not presented as a status.
- Telegram integration: `ready()`, `expand()`, BackButton, theme changes, haptics, deep-link auto-check (`check_<number>`).
- 21 languages with RTL support for Arabic, Farsi, and Urdu.
- Reduced-motion handling for the background video, emoji, and scrolling.
- History, live stats with 7/30/90-day analytics, and an owner admin panel already exist.

## Findings that drive the plan

1. First load is heavy: `index.html` (27 KB) + `styles.css` (38 KB) + `app.js` (67 KB) +
   `guest-i18n.js` (91 KB, all 21 languages) + `vendor/lottie.min.js` (306 KB, loaded
   synchronously in `<head>`) + background video (824 KB, autoplay) + avatar (37 KB),
   before any emoji animation assets. `styles.css` also `@import`s Google Fonts,
   which blocks rendering on a third-party request.
2. Every static file is served `Cache-Control: public, max-age=0, must-revalidate`
   and the deployed `immutable` list is empty, so repeat visits revalidate everything.
3. The admin and stats screens ship in the initial HTML/JS for every user, even
   though only the owner ever sees the admin panel.
4. `getMiniAppData` returns up to 500 history records on startup, and the client
   reloads all app data after every check and every history open.
5. Live stats auto-refresh every 60 seconds in member mode even when the stats
   screen is not open.
6. `getMiniAppAnnouncements` and the announcement admin actions are deployed on
   the server, but the Mini App never calls them — there is no announcement UI.
7. Guest checks and browser sign-in depend on an external `checker backend` service,
   separate from TG Cloud.
8. Much of the UI text is 8–10 px (22 rules at 8 px, 20 at 9 px, 14 at 10 px),
   which hurts readability, especially for older users and in bright light.
9. No favicon, no copy/share action on results, no country-code picker, and no
   way to delete or export check history.

## Phase 1 — Speed (biggest user-visible win, low risk)

- Defer Lottie: load `vendor/lottie.min.js` lazily after first paint, or replace
  emoji animations with the existing WebM/fallback emoji until idle.
- Only animate emoji that are on screen (IntersectionObserver); pause off-screen
  Lottie/WebM animations.
- Background video: do not autoplay on slow connections or Data Saver
  (`navigator.connection`), use a compressed/poster-first version, and keep the
  current reduced-motion behaviour.
- Remove the Google Fonts `@import`; use the system font stack or self-host a
  subset WOFF2.
- Split `guest-i18n.js` per language and load only the selected language
  (members already receive translations from `getMiniAppData`).
- Lazy-load the admin and stats screens (separate JS modules loaded on open).
- Set `immutable` caching for `vendor/` and `assets/` in `tgcloud.jsonc`, and
  add a favicon.
- Acceptance: initial transfer before first interaction under ~300 KB on a cold
  load (excluding optional video), checker usable without waiting for Lottie,
  `tgcloud status` clean after push, no visual regression in Telegram.

## Phase 2 — Checker UX

- Country-code picker with flags and search, auto-detected from the user's
  locale/Telegram language; format the number as they type; handle pasted
  numbers with `00`, brackets, and spaces.
- Clear/paste buttons in the input; remember the last country code.
- Result actions: copy result, share to Telegram, and — for banned results —
  clear next steps (appeal guidance) instead of only raw fields.
- Keep the number after a check so “check again” and small corrections are easy;
  today retry clears the input.
- Recent numbers (last 3) as one-tap chips for members.
- Acceptance: a first-time user can check a number in under 10 seconds from
  opening the Mini App; invalid numbers explain exactly what to fix.

## Phase 3 — History, stats, announcements

- Paginate history (load 20, then more on scroll) instead of 500 up front;
  stop reloading all app data after each check — append the new result locally.
- History search/filter by status, tap-to-recheck, delete single/all history,
  and export. This is also a privacy improvement.
- Only auto-refresh stats while the stats screen is visible.
- Ship the announcement UI using the already-deployed
  `getMiniAppAnnouncements` endpoint: a dismissible banner/feed on the home
  screen, respecting language and search-count targeting.
- Acceptance: startup payload no longer grows with history size; announcements
  created in admin appear in the Mini App without a code change.

## Phase 4 — Reliability and independence

- Move guest checking and browser sign-in off the external `checker backend`
  dependency, or document it as a deliberate dependency with health checks and
  a fallback message when it is down.
- Add a timeout and one retry with backoff to the guest status call (the
  member endpoint call already times out at 12 s).
- Add lightweight error reporting from the client (endpoint + code only, no
  phone numbers) so failures are visible without user reports.
- Acceptance: Mini App still opens and explains itself if the guest API is
  down; no phone numbers in logs or analytics.

## Phase 5 — Readability and polish

- Raise minimum UI text to 11–12 px, enlarge tap targets to at least 44 px,
  and check muted-text contrast against the video background.
- Test light Telegram themes end-to-end (the design is dark-first; theme
  variables are applied but many colours are hard-coded).
- Skeleton loading state instead of disabled controls on startup.
- Acceptance: readable at arm's length outdoors; usable in Telegram light mode.

## Suggested order for today

1. Phase 1 performance items that need no server change (defer Lottie, video
   gating, fonts, immutable caching, favicon).
2. Phase 2 result actions (copy/share/appeal next steps).
3. Phase 3 announcement banner (server already supports it).
4. Re-measure, push once, verify in Telegram, then decide on the larger
   refactors (i18n split, admin/stats lazy load, guest API independence).

## Guardrails for every change

- Never push with an empty or partial `dist/` — it would replace the live site.
- Keep `tgcloud status` clean before and after each push; one push per phase.
- Do not change checker result semantics: unverified stays unverified.
- No phone numbers in logs, analytics, or error reports.
