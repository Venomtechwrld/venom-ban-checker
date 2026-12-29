// Minimal sdk/db stub: schema DSL + eq/desc markers for the fake db in
// sdk-stub.mjs. Only the surface tgcloud/schema.js and lib/state.js use.
function column(name) {
  return {
    _columnName: name,
    _field: null,
    primaryKey() { this._primary = true; return this; },
    notNull() { return this; },
  };
}
export const integer = column;
export const text = column;
export function index(name) {
  return { name, on: (...cols) => ({ name, cols }) };
}
export function table(name, columns, indexes) {
  const result = { _tableName: name, _columns: columns };
  for (const [field, col] of Object.entries(columns)) {
    col._field = field;
    result[field] = col;
  }
  if (indexes) indexes(result);
  return result;
}
export const eq = (col, value) => ({ _eq: true, field: col._field, value });
export const desc = col => ({ _desc: true, field: col._field });
export const sql = () => { throw new Error('sql stub not implemented'); };
