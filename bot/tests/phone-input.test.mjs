// Regression tests: pasting a complete international number must
// never lose digits (2026-12-22 bug: maxlength="16" on the phone
// input truncated a spaced paste before cleanPhoneValue ran).
// Run: node tests/phone-input.test.mjs
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const html = readFileSync(join(root, 'dist/index.html'), 'utf8');
const appJs = readFileSync(join(root, 'frontend-src/app.js'), 'utf8');

let passed = 0, failed = 0;
function eq(expected, actual, label) {
  if (expected === actual) { passed++; }
  else { failed++; console.log(`FAIL: ${label} expected=<${expected}> actual=<${actual}>`); }
}
function ok(cond, label) { eq(true, !!cond, label); }

// The phone input must not truncate a formatted paste.
const phoneTag = html.match(/<input[^>]*id="phone-number"[^>]*>/)?.[0] || '';
ok(phoneTag, 'phone input exists');
ok(!/maxlength/.test(phoneTag), 'phone input has no maxlength (paste truncation bug)');

// Pull the real cleaning/submission logic out of dist/app.js.
function extract(name) {
  const start = appJs.indexOf(`function ${name}(`);
  if (start < 0) throw new Error(`missing ${name}`);
  let depth = 0;
  for (let i = appJs.indexOf('{', start); i < appJs.length; i++) {
    if (appJs[i] === '{') depth++;
    if (appJs[i] === '}' && --depth === 0) return appJs.slice(start, i + 1);
  }
  throw new Error(`unterminated ${name}`);
}
const cleanPhoneValue = eval(`(${extract('cleanPhoneValue')})`);
const cleanDigitsValue = eval(`(${extract('cleanDigitsValue')})`);

// Simulate a paste: browser inserts raw text, then the input
// handler cleans it. No maxlength may cut it first.
const paste = raw => cleanPhoneValue(raw);

eq('+1234567890', paste('+234 801 234 5678'), '+234 13-digit spaced paste complete');
eq('+1234567890', paste('+234-801-234-5678'), '+234 dashed paste complete');
eq('+1234567890', paste('+234 (801) 234 5678'), '+234 bracket paste complete');
eq('+1234567890', paste('00234 801 234 5678'), '00234 paste complete');
eq('+1234567890', paste('+1234567890'), '+234 unspaced paste complete');
eq('+14155550123', paste('+1 (415) 555-0123'), '+1 paste complete');
eq('+442071234567', paste('+44 20 7123 4567'), '+44 paste complete');
eq('+971501234567', paste('+971 50 123 4567'), '+971 paste complete');
eq('+123456789012345', paste('+123 456 789 012 345'), '15-digit max paste complete');
eq('08012345678', paste('0801 234 5678'), 'trunk-0 national paste complete');
eq('+1234567890', paste('call +234 801 234 5678 now'), 'letters stripped, digits complete');

// Typing digit by digit (cleaning after every keystroke).
let typed = '';
for (const ch of '+234 801 234 5678') typed = cleanPhoneValue(typed + ch);
eq('+1234567890', typed, 'typing full international digit by digit complete');

// History search paste.
eq('2348012345678', cleanDigitsValue('+234 801 234 5678'), 'history search paste complete');

// Submission: fullNumberFromInput with stubs.
let numberInput = { value: '' };
let selectedCountry = { code: '234', iso: 'NG' };
const fullNumberFromInput = eval(`(${extract('fullNumberFromInput')})`);
function submit(value, code = '234') {
  numberInput = { value: cleanPhoneValue(value) };
  selectedCountry = { code, iso: 'XX' };
  return fullNumberFromInput();
}
eq('2348012345678', submit('+234 801 234 5678'), 'submit +234 complete, no double code');
eq('2348012345678', submit('00234 801 234 5678'), 'submit 00234 complete');
eq('2348012345678', submit('0801 234 5678'), 'submit trunk-0 national complete');
eq('2348012345678', submit('8012345678'), 'submit national complete');
eq('14155550123', submit('+1 (415) 555-0123', '1'), 'submit +1 complete');
eq('442071234567', submit('+44 20 7123 4567', '44'), 'submit +44 complete');

console.log(`phone-input: ${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
