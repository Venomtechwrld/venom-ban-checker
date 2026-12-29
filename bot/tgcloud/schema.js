import { table, integer, text, index } from 'sdk/db';

// Logical relations are enforced by the application; TGCloud does not support FKs.
export const botState = table('bot_state', {
  key: text('key').primaryKey(),
  value: text('value').notNull(),
  updatedAt: integer('updated_at').notNull(),
}, (t) => ({ updatedIdx: index('bot_state_updated_idx').on(t.updatedAt) }));

export const botUsers = table('bot_users', {
  telegramId: text('telegram_id').primaryKey(),
  profile: text('profile').notNull(),
  createdAt: integer('created_at').notNull(),
  updatedAt: integer('updated_at').notNull(),
}, (t) => ({ updatedIdx: index('bot_users_updated_idx').on(t.updatedAt) }));

export const checkHistory = table('check_history', {
  id: integer('id').primaryKey({ autoIncrement: true }),
  telegramId: text('telegram_id').notNull(),
  number: text('number').notNull(),
  status: text('status').notNull(),
  checkedAt: integer('checked_at').notNull(),
}, (t) => ({
  userTimeIdx: index('check_history_user_time_idx').on(t.telegramId, t.checkedAt),
  checkedAtIdx: index('check_history_checked_at_idx').on(t.checkedAt),
}));

export const cachedResults = table('cached_results', {
  cacheId: text('cache_id').primaryKey(),
  html: text('html').notNull(),
  createdAt: integer('created_at').notNull(),
});
