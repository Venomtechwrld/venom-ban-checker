import { EndpointError } from 'sdk';
import { buildBotSnapshot, syncWebsiteAccount } from '../lib/website-sync.js';

// Secure bot-data endpoint for website <-> Mini App/bot sync.
//
// Identity comes only from platform-verified initData; a caller can never
// name another Telegram ID. Calling it imports queued website checks/
// settings into bot history/settings and pushes the fresh bot snapshot to
// the check website Worker, then returns the account the website merges:
// { profile, settings, history, totalSearches, watches }.
//
// Note: TGCloud rejects endpoint calls without valid initData (401, this
// module never runs), so the website Worker cannot call this server-to-
// server. The live sync path is the outbound exchange in
// lib/website-sync.js, triggered here and from Mini App open / checks /
// settings changes. See docs/website-sync.md.
export default async function (input, ctx) {
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open this Mini App from Telegram.', { code: 'TELEGRAM_USER_REQUIRED' });
  const result = await syncWebsiteAccount(user.id);
  const snapshot = await buildBotSnapshot(user.id);
  return {
    synced: Boolean(result),
    account: {
      profile: snapshot.profile,
      settings: snapshot.settings,
      history: snapshot.history,
      totalSearches: snapshot.totalSearches,
      watches: snapshot.watches,
    },
  };
}
