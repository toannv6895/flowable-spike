/**
 * Design-time sample JSON inference (client mirror of the server
 * contract in SampleJsonInference.java). Sample data is only for
 * designing/previewing: it never becomes the real data source, and
 * the server re-validates everything before a sample render.
 *
 * Field identity is the segment list, not a joined string: a flat
 * key "a__b", a nested a.b and keys with dots/spaces/Unicode are
 * different fields. Order is first-appearance across all rows, so a
 * late-appearing field appends instead of reshuffling columns.
 */

import { modelT } from "./messages/modelT";

export type SampleFieldType =
  | "STRING" | "NUMBER" | "MONEY" | "BOOLEAN" | "DATE" | "DATETIME";

export type SampleContractField = {
  fieldId: string;
  label: string;
  type: SampleFieldType;
  nullable: boolean;
  conflict: boolean;
  sensitiveHint: boolean;
  samplePath: string;
  segments: string[];
};

export type SampleInference = {
  rowsPath: string;
  rowCount: number;
  fields: SampleContractField[];
  problems: string[];
};

const ROWS_PATH = /^\$(\.[A-Za-z_][A-Za-z0-9_]{0,63})*(\[\*\])?$/;
const DANGEROUS = new Set(["__proto__", "constructor", "prototype"]);
const SENSITIVE_TOKENS = new Set([
  "salary", "luong", "cccd", "cmnd", "password", "passwd", "token",
  "secret", "bank", "mst", "phone", "email", "account", "card",
]);
const SENSITIVE_PHRASES = [
  ["mat", "khau"], ["ngan", "hang"], ["tai", "khoan"],
  ["dien", "thoai"], ["so", "the"], ["tax", "id"],
];
export const MAX_SAMPLE_ROWS = 1000;
export const MAX_SAMPLE_DEPTH = 8;
export const MAX_SAMPLE_FIELDS = 200;
const MAX_KEY_LENGTH = 128;
const MAX_STRING_LENGTH = 10_000;
const MAX_NODES = 100_000;

function checkShape(node: unknown, depth: number, budget: { n: number }): void {
  budget.n += 1;
  if (budget.n > MAX_NODES) {
    throw new Error(modelT("reportDesigner.sampleTooLarge", [MAX_NODES]));
  }
  if (depth > MAX_SAMPLE_DEPTH) {
    throw new Error(modelT("reportDesigner.sampleTooDeep"));
  }
  if (Array.isArray(node)) {
    if (depth > MAX_SAMPLE_DEPTH) {
      throw new Error(modelT("reportDesigner.sampleTooDeep"));
    }
    if (node.length > MAX_SAMPLE_ROWS * 10) {
      throw new Error(modelT("reportDesigner.sampleTooLargePlain"));
    }
    node.forEach((item) => checkShape(item, depth + 1, budget));
  } else if (node !== null && typeof node === "object") {
    if (depth > MAX_SAMPLE_DEPTH) {
      throw new Error(modelT("reportDesigner.sampleTooDeep"));
    }
    for (const [key, value] of Object.entries(node)) {
      if (DANGEROUS.has(key)) {
        throw new Error(modelT("reportDesigner.sampleUnsafeKey", [key]));
      }
      if (!key.trim() || key.length > MAX_KEY_LENGTH
        || /[\u0000-\u001f\u007f]/.test(key)) {
        throw new Error(
          modelT("reportDesigner.sampleFieldNameTooLong", [MAX_KEY_LENGTH]),
        );
      }
      checkShape(value, depth + 1, budget);
    }
  } else if (typeof node === "string" && node.length > MAX_STRING_LENGTH) {
    throw new Error(modelT("reportDesigner.sampleStringTooLong"));
  } else if (typeof node === "number" && !Number.isFinite(node)) {
    throw new Error(modelT("reportDesigner.sampleNumberInvalid"));
  }
}

/** Restricted rows path only: $, $.data, $.data[*]. No filters/scripts. */
export function resolveSampleRows(
  sample: unknown,
  rowsPath: string,
): Record<string, unknown>[] {
  if (!ROWS_PATH.test(rowsPath)) {
    throw new Error(modelT("reportDesigner.sampleRowsPathInvalid", [rowsPath]));
  }
  checkShape(sample, 0, { n: 0 });
  let node: unknown = sample;
  let body = rowsPath.slice(1);
  if (body.endsWith("[*]")) body = body.slice(0, -3);
  if (body) {
    for (const segment of body.slice(1).split(".")) {
      if (
        node === null || typeof node !== "object" || Array.isArray(node)
        || !(segment in (node as Record<string, unknown>))
      ) {
        throw new Error(modelT("reportDesigner.sampleRowsPathMissing", [rowsPath]));
      }
      node = (node as Record<string, unknown>)[segment];
    }
  }
  if (Array.isArray(node)) {
    if (node.length > MAX_SAMPLE_ROWS) {
      throw new Error(modelT("reportDesigner.sampleTooManyRows", [MAX_SAMPLE_ROWS]));
    }
    return node.map((item) => {
      if (item === null || typeof item !== "object" || Array.isArray(item)) {
        throw new Error(modelT("reportDesigner.sampleRowMustBeObject"));
      }
      return item as Record<string, unknown>;
    });
  }
  if (node !== null && typeof node === "object") {
    return [node as Record<string, unknown>];
  }
  throw new Error(modelT("reportDesigner.sampleRowsPathType"));
}

function typeOf(value: unknown): SampleFieldType {
  if (typeof value === "boolean") return "BOOLEAN";
  if (typeof value === "number") return "NUMBER";
  const text = String(value);
  // Date/datetime hints must actually parse (2026-13-45 stays STRING);
  // numeric-looking codes stay strings.
  if (/^\d{4}-\d{2}-\d{2}$/.test(text)) {
    const d = new Date(`${text}T00:00:00Z`);
    return !Number.isNaN(d.getTime())
      && d.toISOString().slice(0, 10) === text ? "DATE" : "STRING";
  }
  if (/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}/.test(text)) {
    const d = new Date(text.replace(" ", "T"));
    return Number.isNaN(d.getTime()) ? "STRING" : "DATETIME";
  }
  return "STRING";
}

function sensitiveHint(segments: string[]): boolean {
  const tokens: string[] = [];
  for (const segment of segments) {
    const plain = segment.normalize("NFD")
      .replace(/[\u0300-\u036f]/g, "")
      .replace(/\u0111/g, "d").replace(/\u0110/g, "D")
      .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
      .toLowerCase();
    tokens.push(...plain.split(/[^a-z0-9]+/).filter(Boolean));
  }
  // R8: "so luong" is quantity, not salary — the token luong
  // right after so must not hide a quantity column. A luong
  // anywhere else (luong_co_ban, luong_thang) stays sensitive.
  const effective = tokens.filter(
    (t, i) => !(t === "luong" && tokens[i - 1] === "so"));
  if (effective.some((t) => SENSITIVE_TOKENS.has(t))) return true;
  return SENSITIVE_PHRASES.some((phrase) =>
    tokens.some((_, i) =>
      phrase.every((word, j) => tokens[i + j] === word)));
}

type Acc = {
  segments: string[];
  type: SampleFieldType | null;
  seen: number;
  nullable: boolean;
  conflict: boolean;
  childArrayWarned: boolean;
  emptyWarned: boolean;
};

const pathKey = (segments: string[]) => JSON.stringify(segments);

export function inferSample(
  sample: unknown,
  rowsPath: string,
): SampleInference {
  const rows = resolveSampleRows(sample, rowsPath);
  const byPath = new Map<string, Acc>();
  const objectPaths = new Set<string>();
  const problems: string[] = [];
  const accOf = (segments: string[]): Acc => {
    const key = pathKey(segments);
    let acc = byPath.get(key);
    if (!acc) {
      acc = {
        segments, type: null, seen: 0, nullable: false,
        conflict: false, childArrayWarned: false, emptyWarned: false,
      };
      byPath.set(key, acc);
    }
    return acc;
  };
  const merge = (acc: Acc, next: SampleFieldType) => {
    if (acc.type === null || acc.type === next) {
      acc.type = next;
    } else if (
      [acc.type, next].sort().join() === "DATE,DATETIME"
    ) {
      acc.type = "DATETIME"; // widen, not a conflict
    } else if ([acc.type, next].sort().join() === "MONEY,NUMBER") {
      acc.type = "MONEY";
    } else {
      acc.conflict = true;
    }
  };
  const collect = (
    row: Record<string, unknown>,
    prefix: string[],
    depth: number,
  ) => {
    if (depth > MAX_SAMPLE_DEPTH) throw new Error(modelT("reportDesigner.sampleTooDeep"));
    for (const [key, value] of Object.entries(row)) {
      const segments = [...prefix, key];
      const display = segments.join(".");
      if (value !== null && typeof value === "object"
        && !Array.isArray(value)) {
        const scalar = byPath.get(pathKey(segments));
        if (scalar) scalar.conflict = true;
        objectPaths.add(pathKey(segments));
        if (Object.keys(value).length === 0) {
          const acc = accOf(segments);
          acc.seen += 1;
          acc.nullable = true;
          if (!acc.emptyWarned) {
            acc.emptyWarned = true;
            problems.push(
              modelT("reportDesigner.sampleEmptyObject", [display]),
            );
          }
        } else {
          collect(value as Record<string, unknown>, segments, depth + 1);
        }
        continue;
      }
      const acc = accOf(segments);
      acc.seen += 1;
      if (objectPaths.has(pathKey(segments))) acc.conflict = true;
      if (Array.isArray(value)) {
        merge(acc, "STRING");
        if (!acc.childArrayWarned) {
          acc.childArrayWarned = true;
          const kind = value.some((v) => v !== null && typeof v === "object")
            ? (value.some((v) => v === null || typeof v !== "object")
              ? modelT("reportDesigner.sampleKindMixed") : modelT("reportDesigner.sampleKindObject"))
            : value.length ? modelT("reportDesigner.sampleKindScalar") : modelT("reportDesigner.sampleKindEmpty");
          problems.push(
            modelT("reportDesigner.sampleChildArray",
              [segments.join(".") + " (" + kind + ")"]),
          );
        }
      } else if (value === null) {
        acc.nullable = true;
      } else {
        merge(acc, typeOf(value));
      }
    }
  };
  rows.forEach((row) => collect(row, [], 1));
  if (byPath.size > MAX_SAMPLE_FIELDS) {
    throw new Error(modelT("reportDesigner.sampleTooManyFields", [MAX_SAMPLE_FIELDS]));
  }
  const used = new Set<string>();
  const fields: SampleContractField[] = [];
  for (const acc of byPath.values()) {
    let fieldId = acc.segments.join("__").replace(/[^A-Za-z0-9_]/g, "_");
    if (!/^[A-Za-z]/.test(fieldId)) fieldId = `f_${fieldId}`;
    if (fieldId.length > 64) {
      let hash = 0;
      const exact = acc.segments.join("\u001f");
      for (let i = 0; i < exact.length; i++) {
        hash = (Math.imul(hash, 31) + exact.charCodeAt(i)) | 0;
      }
      fieldId = `${fieldId.slice(0, 55)}_${(hash >>> 0).toString(16)}`;
    }
    const base = fieldId;
    let suffix = 2;
    while (used.has(fieldId)) {
      const tail = `_${suffix++}`;
      fieldId = base.slice(0, 64 - tail.length) + tail;
    }
    used.add(fieldId);
    if (acc.conflict) {
      problems.push(modelT("reportDesigner.sampleTypeConflict", [acc.segments.join(".")]));
    }
    const last = acc.segments[acc.segments.length - 1];
    const label = last
      .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
      .replace(/_/g, " ")
      .trim();
    fields.push({
      fieldId,
      label: label ? label[0].toUpperCase() + label.slice(1) : last,
      type: acc.type ?? "STRING",
      nullable: acc.nullable || acc.seen < rows.length,
      conflict: acc.conflict,
      sensitiveHint: sensitiveHint(acc.segments),
      samplePath: `${rowsPath}.${acc.segments.join(".")}`,
      segments: acc.segments,
    });
  }
  if (rows.length === 0) {
    problems.push(modelT("reportDesigner.sampleEmpty"));
  }
  return { rowsPath, rowCount: rows.length, fields, problems };
}

/** Flatten rows to contract field ids by exact segment path. Child
 *  arrays are dropped (child dataset), never multiplied into rows. */
export function flattenSampleRows(
  rows: Record<string, unknown>[],
  inference: SampleInference,
): Record<string, unknown>[] {
  const idByPath = new Map(
    inference.fields.map((f) => [pathKey(f.segments), f.fieldId]),
  );
  const walk = (
    row: Record<string, unknown>,
    prefix: string[],
    out: Record<string, unknown>,
  ) => {
    for (const [key, value] of Object.entries(row)) {
      const segments = [...prefix, key];
      if (value !== null && typeof value === "object"
        && !Array.isArray(value)) {
        walk(value as Record<string, unknown>, segments, out);
      } else if (!Array.isArray(value)) {
        const fieldId = idByPath.get(pathKey(segments));
        if (fieldId) out[fieldId] = value;
      }
    }
  };
  return rows.map((row) => {
    const out: Record<string, unknown> = {};
    walk(row, [], out);
    return out;
  });
}
