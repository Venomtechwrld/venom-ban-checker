// In-memory TGCloud sdk stub for local integration tests.
// Implements only what lib/state.js, lib/app-sync.js, lib/website-sync.js
// and lib/watches.js touch: db select/insert/run/all/$count over Maps,
// api.getUserProfilePhotos/getFileContent, and fetch capturing ntfy
// publishes (exported as __published for assertions).

export const __published = []; // {url, body}
export const __ownerMessages = []; // sendRichMessage payloads
// Telegram OIDC test controls: keys served as the JWKS document and the
// bot id api.getMe reports (the expected id_token audience).
export const __oidc = { keys: [], botId: 123456789, jwksStatus: 200 };
export const __tables = {
  bot_state: new Map(),
  bot_users: new Map(),
  check_history: [],
  cached_results: new Map(),
};
let historySeq = 0;

const primaryField = {
  bot_state: 'key',
  bot_users: 'telegramId',
  cached_results: 'cacheId',
};

function rowsOf(table) {
  const store = __tables[table._tableName];
  return Array.isArray(store) ? store : [...store.values()];
}

function selectChain(table) {
  let condition = null;
  let order = [];
  let limit = null;
  const chain = {
    where(cond) { condition = cond; return chain; },
    orderBy(...cols) { order = cols; return chain; },
    limit(n) { limit = n; return chain; },
    async get() { return (await chain.all())[0] || null; },
    async all() {
      let rows = rowsOf(table);
      if (condition?._eq) {
        rows = rows.filter(row => String(row[condition.field]) === String(condition.value));
      }
      for (const col of [...order].reverse()) {
        if (col?._desc) {
          rows = [...rows].sort((a, b) => (Number(b[col.field]) || 0) - (Number(a[col.field]) || 0));
        }
      }
      if (limit !== null) rows = rows.slice(0, limit);
      return rows;
    },
  };
  return chain;
}

export const db = {
  select: () => ({ from: table => selectChain(table) }),
  insert: table => ({
    values: value => ({
      onConflictDoUpdate: ({ set }) => ({
        async run() {
          const store = __tables[table._tableName];
          const field = primaryField[table._tableName];
          const key = String(value[field]);
          const prior = store.get(key);
          store.set(key, prior ? { ...prior, ...set } : { ...value });
        },
      }),
      async run() {
        const store = __tables[table._tableName];
        if (Array.isArray(store)) {
          historySeq += 1;
          store.push({ id: historySeq, ...value });
        } else {
          const field = primaryField[table._tableName];
          store.set(String(value[field]), { ...value });
        }
      },
    }),
  }),
  async run(sqlText, params = {}) {
    if (/DELETE FROM check_history/.test(sqlText)) {
      const id = String(params[':id']);
      const cap = Number(params[':cap']) || 500;
      const mine = __tables.check_history
        .filter(row => String(row.telegramId) === id)
        .sort((a, b) => b.checkedAt - a.checkedAt || b.id - a.id);
      const keep = new Set(mine.slice(0, cap).map(row => row.id));
      __tables.check_history = __tables.check_history
        .filter(row => String(row.telegramId) !== id || keep.has(row.id));
      return { rowsAffected: 1 };
    }
    throw new Error(`db.run stub: unhandled SQL ${String(sqlText).slice(0, 60)}`);
  },
  async all(sqlText, params = {}) {
    if (/search_counts/.test(sqlText) && /json_extract/.test(sqlText)) {
      const row = __tables.bot_state.get('search_counts');
      let counts = {};
      try { counts = JSON.parse(row?.value || '{}'); } catch {}
      return [{ checks: Number(counts[String(params[':id'])]) || 0 }];
    }
    throw new Error(`db.all stub: unhandled SQL ${String(sqlText).slice(0, 60)}`);
  },
  async $count(table) { return rowsOf(table).length; },
};

export const api = {
  async getMe() {
    return { id: __oidc.botId, is_bot: true, first_name: 'Test', username: 'venom_mod_bot' };
  },
  async getUserProfilePhotos() {
    return {
      total_count: 1,
      photos: [[
        { file_id: 'photo-small', file_unique_id: 'uniq-small', width: 160, height: 160, file_size: 120 },
        { file_id: 'photo-big', file_unique_id: 'uniq-big', width: 640, height: 640, file_size: 9000 },
      ]],
    };
  },
  async getFileContent(fileId) {
    if (fileId !== 'photo-small') throw new Error('unexpected file id');
    return new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3]);
  },
  async sendRichMessage(payload) {
    __ownerMessages.push(payload);
    return { message_id: __ownerMessages.length };
  },
};

export async function fetch(url, options = {}) {
  const body = typeof options.body === 'string' ? options.body : '';
  if (String(url).includes('oauth.telegram.org/.well-known/jwks.json')) {
    return {
      ok: __oidc.jwksStatus >= 200 && __oidc.jwksStatus < 300,
      status: __oidc.jwksStatus,
      async json() { return { keys: __oidc.keys }; },
      async text() { return JSON.stringify({ keys: __oidc.keys }); },
    };
  }
  __published.push({ url: String(url), body });
  return {
    ok: true,
    status: 200,
    async json() { return { ok: true, pendingEvents: [] }; },
    async text() { return ''; },
  };
}
fetch.body = { text: value => String(value) };

export const cache = {
  async add() { return true; },
  async incr() { return 1; },
  async get() { return null; },
  async set() {},
};
export const kv = cache;
export const tasks = { async enqueue() {} };
export class EndpointError extends Error {
  constructor(message, options = {}) {
    super(message);
    this.code = options.code;
  }
}
export class BotApiError extends Error {}
export class InputFile {
  constructor(bytes, filename, options) {
    this.bytes = bytes; this.filename = filename; this.options = options;
  }
}
