#!/usr/bin/env node
// QA F / E2: chạy corpus/fuzz JSON(L) qua một evaluator JS, xuất JSONL
// {id,t,v,code?,position?} cho fuzz_compare.py.
//
//   node js_corpus_runner.mjs --module <path.mjs> --adapter spike  cases.jsonl
//   node js_corpus_runner.mjs --module <transpiled.mjs> --adapter formspike cases.jsonl
//
// adapter spike:     evaluate(text, convertScope(scope)) + encodeResult()
//                    (spike GĐ0 custom.mjs; lát B v2 phải giữ/đăng ký adapter tương đương)
// adapter formspike: evaluateExpression(text, scope) của expression.ts v1
//                    ($dec -> Number, tức mất chính xác có chủ đích để đo v1≠v2;
//                     file .ts cần transpile bằng toolchain frontend trước)
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const args = process.argv.slice(2);
const opt = (name) => args[args.indexOf(name) + 1];
const modPath = opt('--module');
const adapter = opt('--adapter') || 'spike';
const input = args[args.length - 1];
if (!modPath || !input) {
  console.error('dùng: js_corpus_runner.mjs --module <path> --adapter spike|formspike <cases.json|jsonl>');
  process.exit(2);
}
const mod = await import(pathToFileURL(resolve(modPath)).href);
const raw = readFileSync(input, 'utf8').trim();
const cases = raw.startsWith('{') && raw.includes('"cases"')
  ? JSON.parse(raw).cases
  : raw.split('\n').filter(Boolean).map((l) => JSON.parse(l));

function convertV1(v) {
  if (Array.isArray(v)) return v.map(convertV1);
  if (v && typeof v === 'object') {
    if (Object.keys(v).length === 1 && '$dec' in v) return Number(v.$dec);
    return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, convertV1(x)]));
  }
  return v;
}
function encodeV1(v) {
  if (v === null || v === undefined) return { t: 'null' };
  if (typeof v === 'number') return { t: 'dec', v: String(v) };
  if (typeof v === 'boolean') return { t: 'bool', v };
  return { t: 'str', v: String(v) };
}

for (const c of cases) {
  try {
    let out;
    if (adapter === 'spike') {
      out = mod.encodeResult(mod.evaluate(c.custom, mod.convertScope(c.scope || {})));
    } else {
      out = encodeV1(mod.evaluateExpression(c.custom, convertV1(c.scope || {})));
    }
    console.log(JSON.stringify({ id: c.id, ...out }));
  } catch (e) {
    console.log(JSON.stringify({
      id: c.id, t: 'error',
      code: e.code || e.errorCode || null,
      position: typeof e.position === 'number' ? e.position : null,
      message: String(e.message || e).slice(0, 200),
    }));
  }
}
