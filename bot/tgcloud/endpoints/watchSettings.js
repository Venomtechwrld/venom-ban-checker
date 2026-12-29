import { EndpointError } from 'sdk';
import {
  addWatch, removeWatch, listWatches, getNotifyUnban, setNotifyUnban, MAX_WATCHES_PER_USER,
} from '../lib/watches.js';
import { syncWebsiteAccount } from '../lib/website-sync.js';

export default async function (input, ctx) {
  const user = ctx?.initData?.user;
  if (!user?.id) throw new EndpointError('Open this Mini App from Telegram.', { code: 'TELEGRAM_USER_REQUIRED' });
  const action = String(input?.action || 'get');

  if (action === 'setNotify') {
    const enabled = await setNotifyUnban(user.id, input?.enabled === true);
    await syncWebsiteAccount(user.id);
    return { notifyUnban: enabled, watches: await listWatches(user.id) };
  }
  if (action === 'add') {
    const digits = String(input?.number ?? '').replace(/\D/g, '');
    if (!/^\d{7,15}$/.test(digits)) throw new EndpointError('Enter a valid international phone number.', { code: 'INVALID_NUMBER' });
    await setNotifyUnban(user.id, true);
    const rawMeta = input?.meta && typeof input.meta === 'object' ? input.meta : null;
    const meta = rawMeta ? {
      banType: rawMeta.banType, appealStatus: rawMeta.appealStatus,
      appealCreatedAt: rawMeta.appealCreatedAt, banDate: rawMeta.banDate, canAppeal: rawMeta.canAppeal,
    } : null;
    const result = await addWatch(user.id, digits, meta);
    if (!result.ok && result.reason === 'limit') {
      throw new EndpointError(`You can watch up to ${MAX_WATCHES_PER_USER} numbers. Remove one first.`, { code: 'WATCH_LIMIT' });
    }
    await syncWebsiteAccount(user.id);
    return { notifyUnban: true, watches: result.watches };
  }
  if (action === 'remove') {
    const watches = await removeWatch(user.id, input?.number);
    await syncWebsiteAccount(user.id);
    return { notifyUnban: await getNotifyUnban(user.id), watches };
  }
  if (action === 'get') {
    return { notifyUnban: await getNotifyUnban(user.id), watches: await listWatches(user.id) };
  }
  throw new EndpointError('Unknown settings action.', { code: 'UNKNOWN_ACTION' });
}
