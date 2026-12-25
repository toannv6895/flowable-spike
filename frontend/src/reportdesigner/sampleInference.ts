/**
 * Design-time sample JSON inference (client mirror of the server
 * contract in SampleJsonInference.java). Sample data is only for
 * designing/previewing: it never becomes the real data source, and
 * the server re-validates everything before a sample render.
 */

import { modelT } from "./messages/modelMessages";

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
};

export type SampleInference = {
  rowsPath: string;
  rowCount: number;
  fields: SampleContractField[];
  problems: string[];
};

const ROWS_PATH = /^\$(\.[A-Za-z_][A-Za-z0-9_]{0,63})*(\[\*\])?$/;
const DANGEROUS = new Set(["__proto__", "constructor", "prototype"]);
const SENSITIVE = [
  "salary", "luong", "cccd", "cmnd", "password", "token", "secret",
  "bank", "mst", "tax_id", "phone", "email",
];
export const MAX_SAMPLE_ROWS = 1000;
export const MAX_SAMPLE_DEPTH = 8;

function checkShape(node: unknown, depth: number): void {
  if (depth > MAX_SAMPLE_DEPTH) {
    throw new Error(modelT("reportDesigner.sampleTooDeep"));
  }
  if (Array.isArray(node)) {
    node.forEach((item) => checkShape(item, depth + 1));
  } else if (node !== null && typeof node === "object") {
    for (const [key, value] of Object.entries(node)) {
      if (DANGEROUS.has(key)) {
        throw new Error(modelT("reportDesigner.sampleUnsafeKey", [key]));
      }
      checkShape(value, depth + 1);
    }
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
  checkShape(sample, 0);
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
  if (/^\d{4}-\d{2}-\d{2}$/.test(text)) return "DATE";
  if (/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}/.test(text)) return "DATETIME";
  return "STRING"; // numeric-looking codes stay strings
}

type Acc = {
  type: SampleFieldType | null;
  seen: number;
  nullable: boolean;
  conflict: boolean;
  childArrayWarned: boolean;
};

export function inferSample(
  sample: unknown,
  rowsPath: string,
): SampleInference {
  const rows = resolveSampleRows(sample, rowsPath);
  const byPath = new Map<string, Acc>();
  const problems: string[] = [];
  const collect = (
    row: Record<string, unknown>,
    prefix: string,
    depth: number,
  ) => {
    if (depth > MAX_SAMPLE_DEPTH) throw new Error(modelT("reportDesigner.sampleTooDeep"));
    for (const [key, value] of Object.entries(row)) {
      const path = prefix ? `${prefix}__${key}` : key;
      if (value !== null && typeof value === "object" && !Array.isArray(value)) {
        collect(value as Record<string, unknown>, path, depth + 1);
        continue;
      }
      const acc = byPath.get(path) ?? {
        type: null, seen: 0, nullable: false,
        conflict: false, childArrayWarned: false,
      };
      acc.seen += 1;
      if (Array.isArray(value)) {
        acc.type = acc.type ?? "STRING";
        if (!acc.childArrayWarned) {
          acc.childArrayWarned = true;
          problems.push(
            modelT("reportDesigner.sampleChildArray", [path]),
          );
        }
      } else if (value === null) {
        acc.nullable = true;
      } else {
        const next = typeOf(value);
        if (acc.type === null) acc.type = next;
        else if (acc.type !== next) acc.conflict = true;
      }
      byPath.set(path, acc);
    }
  };
  rows.forEach((row) => collect(row, "", 0));
  const used = new Set<string>();
  const fields: SampleContractField[] = [];
  for (const [path, acc] of byPath) {
    let fieldId = path.replace(/[^A-Za-z0-9_]/g, "_");
    if (!/^[A-Za-z]/.test(fieldId)) fieldId = `f_${fieldId}`;
    const base = fieldId;
    let suffix = 2;
    while (used.has(fieldId)) fieldId = `${base}_${suffix++}`;
    used.add(fieldId);
    if (acc.conflict) {
      problems.push(modelT("reportDesigner.sampleTypeConflict", [path]));
    }
    const last = path.includes("__") ? path.split("__").pop()! : path;
    const label = last
      .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
      .replace(/_/g, " ")
      .trim();
    fields.push({
      fieldId,
      label: label ? label[0].toUpperCase() + label.slice(1) : path,
      type: acc.type ?? "STRING",
      nullable: acc.nullable || acc.seen < rows.length,
      conflict: acc.conflict,
      sensitiveHint: SENSITIVE.some((hint) =>
        path.toLowerCase().includes(hint)),
      samplePath: `${rowsPath}.${path}`,
    });
  }
  if (rows.length === 0) {
    problems.push(modelT("reportDesigner.sampleEmpty"));
  }
  return { rowsPath, rowCount: rows.length, fields, problems };
}
