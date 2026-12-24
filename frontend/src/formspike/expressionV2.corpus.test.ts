import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import {
  Decimal, ExprDate, ExprTimestamp, ExpressionErrorV2, ExprTypeV2,
  SchemaViewV2, checkExpressionV2, evaluateExpressionV2,
} from './expressionV2';

// Corpus chung là một nguồn sự thật duy nhất (contracts/expression/
// README.md): test TS đọc thẳng file hợp đồng, không copy bản riêng,
// chạy cùng cách runner Java (CorpusTest): ca có schema thì
// type-check trước (so cả mã lỗi), ca type so kiểu trả về, còn lại
// evaluate và so giá trị chính xác.

interface CorpusCase {
  id: string;
  cat: string;
  custom: string;
  scope: Record<string, unknown>;
  schema?: {
    fields?: Record<string, string>;
    child?: Record<string, Record<string, string>>;
    reference?: Record<string, Record<string, string>>;
  };
  expected: { t: string; v: unknown; code?: string };
  note?: string;
}

const corpusPath = join(
  dirname(fileURLToPath(import.meta.url)),
  '..', '..', '..', 'contracts', 'expression', 'corpus.json',
);
const corpus = JSON.parse(readFileSync(corpusPath, 'utf8')) as {
  cases: CorpusCase[];
};

/** Giá trị scope mã hoá trong corpus: {$dec}/{$date}/{$ts} -> kiểu v2. */
function decode(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(decode);
  if (value && typeof value === 'object') {
    const record = value as Record<string, unknown>;
    const keys = Object.keys(record);
    if (keys.length === 1 && keys[0] === '$dec') {
      return Decimal.parse(String(record.$dec));
    }
    if (keys.length === 1 && keys[0] === '$date') {
      return ExprDate.parse(String(record.$date));
    }
    if (keys.length === 1 && keys[0] === '$ts') {
      return ExprTimestamp.parse(String(record.$ts));
    }
    return Object.fromEntries(
      Object.entries(record).map(([k, v]) => [k, decode(v)]));
  }
  return value;
}

function schemaView(schema: NonNullable<CorpusCase['schema']>): SchemaViewV2 {
  const fields = schema.fields ?? {};
  const child = schema.child ?? {};
  const reference = schema.reference ?? {};
  return {
    fieldType: (field) => fields[field] as ExprTypeV2 | undefined,
    childFieldType: (collection, field) => (
      child[collection]?.[field] as ExprTypeV2 | undefined),
    referenceFieldType: (field, targetField) => (
      reference[field]?.[targetField] as ExprTypeV2 | undefined),
  };
}

function matches(actual: unknown, expected: CorpusCase['expected']): boolean {
  switch (expected.t) {
    case 'dec':
      return actual instanceof Decimal
        && actual.toString() === String(expected.v);
    case 'str': return actual === expected.v;
    case 'bool': return actual === expected.v;
    case 'date':
      return actual instanceof ExprDate && actual.iso === expected.v;
    case 'datetime':
      return actual instanceof ExprTimestamp
        && actual.toString() === expected.v;
    case 'null': return actual === null;
    default: return false;
  }
}

describe('expression v2 corpus hợp đồng', () => {
  it('corpus đạt trần mở rộng GĐ1 (>= 500 ca)', () => {
    expect(corpus.cases.length).toBeGreaterThanOrEqual(500);
  });

  it('đạt 100% corpus (type-check + evaluate + mã lỗi)', () => {
    const failures: string[] = [];
    for (const testCase of corpus.cases) {
      const scope = decode(testCase.scope) as Record<string, unknown>;
      const expected = testCase.expected;
      try {
        if (testCase.schema) {
          const checked = checkExpressionV2(
            testCase.custom, schemaView(testCase.schema));
          if (expected.t === 'type') {
            if (checked !== expected.v) {
              failures.push(
                `${testCase.id} ${testCase.custom}: cần type `
                + `${String(expected.v)}, nhận ${checked}`);
            }
            continue;
          }
          if (expected.t === 'error') {
            failures.push(
              `${testCase.id} ${testCase.custom}: cần lỗi `
              + `${expected.code ?? ''} nhưng type-check qua: ${checked}`);
            continue;
          }
        } else if (expected.t === 'type') {
          failures.push(`${testCase.id}: ca type thiếu schema`);
          continue;
        }
        const actual = evaluateExpressionV2(testCase.custom, scope);
        if (expected.t === 'error') {
          failures.push(
            `${testCase.id} ${testCase.custom}: cần lỗi `
            + `${expected.code ?? ''}, nhận ${String(actual)}`);
        } else if (!matches(actual, expected)) {
          failures.push(
            `${testCase.id} ${testCase.custom}: cần `
            + `${expected.t}:${String(expected.v)}, nhận ${String(actual)}`);
        }
      } catch (error) {
        if (expected.t !== 'error') {
          failures.push(
            `${testCase.id} ${testCase.custom}: ném lỗi `
            + `${error instanceof Error ? error.message : String(error)}, `
            + `cần ${expected.t}:${String(expected.v)}`);
        } else if (expected.code
          && (!(error instanceof ExpressionErrorV2)
            || error.code !== expected.code)) {
          failures.push(
            `${testCase.id} ${testCase.custom}: cần mã ${expected.code}, `
            + `nhận ${error instanceof ExpressionErrorV2
              ? error.code : String(error)}`);
        }
      }
    }
    expect(failures).toEqual([]);
  });
});
