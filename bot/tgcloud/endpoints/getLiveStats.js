import { EndpointError } from 'sdk';
import { getGlobalStats, getUsageAnalytics } from '../lib/state.js';

export default async function (input, ctx) {
  if (!ctx?.initData?.user?.id) {
    throw new EndpointError('Open this Mini App from Telegram to view live stats.', { code: 'TELEGRAM_USER_REQUIRED' });
  }
  const [stats, analytics] = await Promise.all([getGlobalStats(), getUsageAnalytics(input?.days)]);
  return { ...stats, analytics };
}
