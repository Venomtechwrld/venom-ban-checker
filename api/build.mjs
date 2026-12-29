import { readFileSync, writeFileSync, copyFileSync, mkdirSync } from 'node:fs';
const docs = readFileSync(new URL('./src/docs.html', import.meta.url), 'utf8');
if (/manus\.space|catalog\.json|700 endpoints|700-endpoint|api_key_required/.test(docs)) throw new Error('docs must not contain old backend/catalog wording');
const template = readFileSync(new URL('./src/worker.template.js', import.meta.url), 'utf8');
mkdirSync(new URL('./dist', import.meta.url), { recursive: true });
mkdirSync(new URL('./pages', import.meta.url), { recursive: true });
writeFileSync(new URL('./dist/worker.js', import.meta.url), template.replace('__DOCS_HTML__', JSON.stringify(docs)));
copyFileSync(new URL('./src/docs.html', import.meta.url), new URL('./pages/index.html', import.meta.url));
console.log('built dist/worker.js + pages/index.html', docs.length, 'bytes docs');
