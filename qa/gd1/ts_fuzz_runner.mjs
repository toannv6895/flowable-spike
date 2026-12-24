#!/usr/bin/env node
// QA cổng GĐ1 E2: chạy fuzz/corpus JSONL qua evaluator TS v2 thật
// (frontend/src/formspike/expressionV2.ts, bundle bằng esbuild ra
// /tmp trước khi chạy — xem gd1-gate.md). Xuất JSONL {id,t,v,code?}
// cho fuzz_compare.py đối chiếu oracle + phía Java.
//
//   frontend/node_modules/.bin/esbuild \
//     frontend/src/formspike/expressionV2.ts --bundle --format=esm \
//     --outfile=/tmp/expressionV2.mjs
//   node qa/gd1/ts_fuzz_runner.mjs /tmp/expressionV2.mjs \
//     qa/gd1/results/fuzz-10000.jsonl > qa/gd1/results/fuzz-ts.jsonl
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const [modPath, input] = process.argv.slice(2);
if (!modPath || !input) {
  console.error('dùng: ts_fuzz_runner.mjs <expressionV2.mjs> <cases.jsonl>');
  process.exit(2);
}
const mod = await import(pathToFileURL(resolve(modPath)).href);
const { Decimal, ExprDate, ExprTimestamp, evaluateExpressionV2 } = mod;

function decode(value) {
  if (Array.isArray(value)) return value.map(decode);
  if (value && typeof value === 'object') {
    const keys = Object.keys(value);
    if (keys.length === 1 && keys[0] === '$dec') {
      return Decimal.parse(String(value.$dec));
    }
    if (keys.length === 1 && keys[0] === '$date') {
      return ExprDate.parse(String(value.$date));
    }
    if (keys.length === 1 && keys[0] === '$ts') {
      return ExprTimestamp.parse(String(value.$ts));
    }
    return Object.fromEntries(
      Object.entries(value).map(([k, v]) => [k, decode(v)]));
  }
  return value;
}

function encode(v) {
  if (v === null || v === undefined) return { t: 'null' };
  if (v instanceof Decimal) return { t: 'dec', v: v.toString() };
  if (v instanceof ExprDate) return { t: 'date', v: v.iso };
  if (v instanceof ExprTimestamp) return { t: 'datetime', v: v.toString() };
  if (typeof v === 'boolean') return { t: 'bool', v };
  return { t: 'str', v: String(v) };
}

const raw = readFileSync(input, 'utf8').trim();
const cases = raw.startsWith('{') && raw.includes('"cases"')
  ? JSON.parse(raw).cases
  : raw.split('\n').filter(Boolean).map((l) => JSON.parse(l));

for (const c of cases) {
  try {
    const out = evaluateExpressionV2(c.custom, decode(c.scope || {}));
    console.log(JSON.stringify({ id: c.id, ...encode(out) }));
  } catch (e) {
    console.log(JSON.stringify({
      id: c.id, t: 'error',
      code: e.code || e.errorCode || null,
      position: typeof e.position === 'number' ? e.position : null,
      message: String(e.message || e).slice(0, 200),
    }));
  }
}
