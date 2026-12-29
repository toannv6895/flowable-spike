import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import { setLocale } from "../i18n";
import {
  AGGREGATE_LABEL, FUNCTION_CATALOG, OPERATOR_CATALOG, TEMPLATE_LABEL,
} from "./designerModel";
import {
  BAND_LABEL, ELEMENT_LABEL, FORMAT_PRESETS, PARAM_TYPE_LABEL,
} from "./designerUi";
import { ELEMENT_GROUPS } from "./elementCatalog";
import { modelMessages } from "./messages/modelMessages";
import { PAGELESS_ROW_OPTIONS } from "./pagelessWindow";
import { ELEMENT_LABELS, OVERFLOW_POLICIES } from "./reportTypes";

/**
 * i18n gate for the report designer: no hard-coded Vietnamese
 * (diacritics) in string literals, template literals, regex
 * literals or JSX text anywhere under src/reportdesigner, except
 * the message fragments under messages/ (the dictionary itself)
 * and test files. Comments are stripped before scanning. Visible
 * text must go through t()/modelT() with a reportDesigner.* key.
 *
 * Limitation: Vietnamese written without diacritics cannot be
 * detected reliably and is out of scope for this gate.
 */

const VI_DIACRITIC =
  /[àáâãèéêìíĩòóôõùúũýăđơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]/i;

type Finding = { file: string; line: number; text: string };

/** Exact-token exemptions, each with its reason. Keep minimal: a
 * new entry needs a reason why the text is not user-visible UI. */
const ALLOWLIST: { file: string; text: string; reason: string }[] = [
  {
    file: "designerModel.ts", text: "đ",
    reason: "normalizeSearch strips đ when folding search text",
  },
  {
    file: "designerModel.ts", text: "Đ",
    reason: "normalizeSearch strips Đ when folding search text",
  },
  {
    file: "designerModel.ts", text: "lat|vĩ",
    reason: "MAP default matches user field keys/labels, not UI text",
  },
  {
    file: "designerModel.ts",
    text: "(phong_ban|phòng ban|bo_phan|bộ phận|department|nhom|nhóm|group)",
    reason: "payroll preset matches user field keys/labels, not UI text",
  },
  {
    file: "designerModel.ts",
    text: "(thuc_linh|thực lĩnh|tong|tổng|net_|_net)",
    reason: "payroll preset matches user field keys/labels, not UI text",
  },
  {
    file: "elementCatalog.ts", text: "đ",
    reason: "catalog search strips đ when folding search text",
  },
  {
    file: "designerUi.ts", text: '#,##0" đ"',
    reason: "number-format pattern offered to the engine, not UI prose",
  },
  {
    file: "designerUi.ts", text: "12.345.678 đ",
    reason: "format-pattern example value, same in both locales",
  },
  {
    file: "columnLayout.ts", text: '#,##0" đ"',
    reason: "number-format pattern key for width estimation",
  },
  {
    file: "columnLayout.ts", text: "đ",
    reason: "detects the đ suffix inside a user format pattern",
  },
  {
    file: "columnLayout.ts", text: "12.345.678 đ",
    reason: "format-pattern sample for width estimation",
  },
  {
    file: "elementRender.ts",
    text: "^(?:tháng|thang|t)s*(d{1,2})(?:s*[-/](d{4}))?$",
    reason: "S8 domain-order matches user month labels, not UI text",
  },
  {
    file: "elementRender.ts",
    text: "^(?:>|≥|>=)?s*(d+)s*(?:[-–]s*(d+)|+)?s*(?:ngày|ngay|days?)?$",
    reason: "S8 domain-order matches user aging labels, not UI text",
  },
];

function isAllowlisted(finding: Finding): boolean {
  return ALLOWLIST.some((entry) =>
    entry.file === finding.file && entry.text === finding.text);
}

const REGEX_AFTER = new Set([..."(=[:,!&|?{};+-*%<>^~"]);
const REGEX_AFTER_WORD = new Set([
  "return", "typeof", "case", "in", "of", "new", "delete", "void",
  "instanceof", "yield", "await",
]);

/**
 * Scan one source file. Returns findings for Vietnamese diacritics
 * in string/template/regex literals and (for .tsx) JSX text.
 * Comments never produce findings.
 */
export function scanSource(source: string, file: string): Finding[] {
  const findings: Finding[] = [];
  const masked = source.split("");
  const mask = (from: number, to: number) => {
    for (let i = from; i < to; i += 1) {
      if (masked[i] !== "\n") masked[i] = " ";
    }
  };
  const report = (text: string, line: number) => {
    if (VI_DIACRITIC.test(text)) findings.push({ file, line, text });
  };

  let i = 0;
  let line = 1;
  let prev = ""; // last significant code char (or "str"/"regex")
  let prevWord = "";
  // Stack for template literals: entering ${ pushes an expr frame.
  const stack: ({ kind: "template" } | { kind: "expr"; depth: number })[] = [];

  const advance = (to: number) => {
    while (i < to) {
      if (source[i] === "\n") line += 1;
      i += 1;
    }
  };

  while (i < source.length) {
    const c = source[i];
    const inTemplate = stack.length > 0
      && stack[stack.length - 1].kind === "template";

    if (inTemplate) {
      // Literal part of a template until ` or ${.
      const start = i;
      const startLine = line;
      while (i < source.length && source[i] !== "`"
        && !(source[i] === "$" && source[i + 1] === "{")) {
        if (source[i] === "\\") i += 1;
        if (i < source.length && source[i] === "\n") line += 1;
        i += 1;
      }
      report(source.slice(start, i), startLine);
      mask(start, i);
      if (source[i] === "`") {
        mask(i, i + 1);
        i += 1;
        stack.pop();
        prev = "str";
        prevWord = "";
      } else if (i < source.length) {
        mask(i, i + 2);
        i += 2;
        stack.push({ kind: "expr", depth: 1 });
        prev = "{";
        prevWord = "";
      }
      continue;
    }

    if (c === "\n") { line += 1; i += 1; continue; }
    if (c === " " || c === "\t" || c === "\r") { i += 1; continue; }

    // Comments: strip, never report.
    if (c === "/" && source[i + 1] === "/") {
      const start = i;
      while (i < source.length && source[i] !== "\n") i += 1;
      mask(start, i);
      continue;
    }
    if (c === "/" && source[i + 1] === "*") {
      const start = i;
      const end = source.indexOf("*/", i + 2);
      advance(end === -1 ? source.length : end + 2);
      mask(start, i);
      continue;
    }

    // String literals.
    if (c === '"' || c === "'") {
      const start = i;
      const startLine = line;
      i += 1;
      let text = "";
      while (i < source.length && source[i] !== c && source[i] !== "\n") {
        if (source[i] === "\\") { text += source[i + 1] ?? ""; i += 2; }
        else { text += source[i]; i += 1; }
      }
      report(text, startLine);
      i = Math.min(i + 1, source.length);
      mask(start, i);
      prev = "str";
      prevWord = "";
      continue;
    }

    // Template literal start.
    if (c === "`") {
      mask(i, i + 1);
      i += 1;
      stack.push({ kind: "template" });
      continue;
    }

    // Regex literal (heuristic by previous token; JSX closing tags
    // </div> are not regexes).
    const regexAllowed = (prev === "" || REGEX_AFTER.has(prev)
      || REGEX_AFTER_WORD.has(prevWord))
      && !(prev === "<" && /[A-Za-z>]/.test(source[i + 1] ?? ""));
    if (c === "/" && regexAllowed) {
      const start = i;
      const startLine = line;
      i += 1;
      let text = "";
      let inClass = false;
      while (i < source.length && source[i] !== "\n") {
        const ch = source[i];
        if (ch === "\\") { text += source[i + 1] ?? ""; i += 2; continue; }
        if (ch === "[") inClass = true;
        if (ch === "]") inClass = false;
        if (ch === "/" && !inClass) break;
        text += ch;
        i += 1;
      }
      report(text, startLine);
      i = Math.min(i + 1, source.length);
      while (i < source.length && /[a-z]/i.test(source[i])) i += 1;
      mask(start, i);
      prev = "regex";
      prevWord = "";
      continue;
    }

    // Template expression braces.
    const top = stack[stack.length - 1];
    if (top?.kind === "expr" && (c === "{" || c === "}")) {
      top.depth += c === "{" ? 1 : -1;
      mask(i, i + 1);
      i += 1;
      if (top.depth === 0) stack.pop();
      prev = c;
      prevWord = "";
      continue;
    }

    if (/[A-Za-z_$]/.test(c)) {
      const start = i;
      while (i < source.length && /[A-Za-z0-9_$]/.test(source[i])) i += 1;
      prevWord = source.slice(start, i);
      prev = "word";
      continue;
    }
    if (/[0-9]/.test(c)) {
      while (i < source.length && /[0-9A-Za-z._]/.test(source[i])) i += 1;
      prev = "num";
      prevWord = "";
      continue;
    }
    prev = c;
    prevWord = "";
    i += 1;
  }

  // JSX text: between > and < in the masked source (strings and
  // comments already blanked), ignoring {expressions}.
  if (file.endsWith(".tsx")) {
    const text = masked.join("");
    for (const match of text.matchAll(/>([^<>]+)</g)) {
      const inner = match[1].replace(/\{[^{}]*\}/g, " ");
      if (!VI_DIACRITIC.test(inner)) continue;
      const at = (match.index ?? 0) + 1;
      const findingLine = text.slice(0, at).split("\n").length;
      findings.push({
        file, line: findingLine, text: inner.trim().slice(0, 80),
      });
    }
  }

  return findings.filter((finding) => !isAllowlisted(finding));
}

function collectFiles(dir: string, prefix: string): string[] {
  const out: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const rel = prefix ? `${prefix}/${entry.name}` : entry.name;
    if (entry.isDirectory()) {
      if (rel === "messages") continue; // dictionary fragments
      out.push(...collectFiles(join(dir, entry.name), rel));
    } else if (/\.(ts|tsx|css|json)$/.test(entry.name)
      && !/\.test\.(ts|tsx)$/.test(entry.name)) {
      out.push(rel);
    }
  }
  return out;
}

describe("report designer i18n gate", () => {
  it("no hard-coded Vietnamese outside messages/ and tests", () => {
    const root = "src/reportdesigner";
    const findings = collectFiles(root, "").flatMap((rel) =>
      scanSource(readFileSync(join(root, rel), "utf8"), rel));
    const report = findings
      .map((f) => `${f.file}:${f.line} ${JSON.stringify(f.text)}`)
      .join("\n");
    expect(findings, report).toEqual([]);
  });

  it("scanner catches seeded hard-coded Vietnamese", () => {
    expect(scanSource('const a = "Tổng cộng";', "x.ts"))
      .toEqual([{ file: "x.ts", line: 1, text: "Tổng cộng" }]);
    expect(scanSource("const a = `Nhãn ${x} chữ`;", "x.ts")
      .map((f) => f.text)).toEqual(["Nhãn ", " chữ"]);
    expect(scanSource("const a = <span>Xin chào</span>;", "x.tsx")
      .map((f) => f.text)).toEqual(["Xin chào"]);
    expect(scanSource('<div title="Đóng">ok</div>', "x.tsx")
      .map((f) => f.text)).toEqual(["Đóng"]);
    expect(scanSource("const r = /tiếng việt/;", "x.ts")
      .map((f) => f.text)).toEqual(["tiếng việt"]);
  });

  it("scanner ignores comments, English and allowlisted tokens", () => {
    expect(scanSource("// Tổng cộng\nconst a = 'Total';", "x.ts"))
      .toEqual([]);
    expect(scanSource("/* Nhãn chữ */ const a = `Label ${x}`;", "x.ts"))
      .toEqual([]);
    expect(scanSource('const a = modelT("reportDesigner.bandTitle");',
      "x.ts")).toEqual([]);
    expect(scanSource("const r = /đ/g;", "designerModel.ts")).toEqual([]);
    expect(scanSource("const r = /đ/g;", "other.ts")).toHaveLength(1);
    expect(scanSource("const a = b / c / d;", "x.ts")).toEqual([]);
  });

  it("model fragment vi/en keys and placeholders match", () => {
    const viKeys = Object.keys(modelMessages.vi).sort();
    const enKeys = Object.keys(modelMessages.en).sort();
    expect(viKeys).toEqual(enKeys);
    expect(viKeys.length).toBeGreaterThan(100);
    const placeholders = (text: string) =>
      [...text.matchAll(/\{(\d+)\}/g)].map((m) => m[1]).sort();
    for (const key of viKeys) {
      expect(key).toMatch(/^reportDesigner\.[a-zA-Z0-9_]+$/);
      const vi = modelMessages.vi[key as keyof typeof modelMessages.vi];
      const en = modelMessages.en[key as keyof typeof modelMessages.en];
      expect(vi.trim(), key).not.toBe("");
      expect(en.trim(), key).not.toBe("");
      expect(placeholders(vi), key).toEqual(placeholders(en));
    }
  });
});

describe("model labels follow the current locale", () => {
  afterEach(() => setLocale("vi"));

  it("legacy records/arrays resolve at read time, not import time", () => {
    setLocale("vi");
    expect(BAND_LABEL.DETAIL).toBe("Chi tiết");
    expect(ELEMENT_LABEL.TABLE).toBe("Bảng");
    expect(ELEMENT_LABELS.TEXT).toBe("Nhãn");
    expect(AGGREGATE_LABEL.SUM).toBe("Tổng");
    expect(TEMPLATE_LABEL.invoice).toBe("Hoá đơn");
    expect(FUNCTION_CATALOG[0].label).toBe("Tổng");
    expect(OPERATOR_CATALOG.find((o) => o.key === "AND")?.symbol)
      .toBe("và");
    expect(ELEMENT_GROUPS.map((g) => g.label)).toContain("Chữ");
    expect(OVERFLOW_POLICIES[0].label).toBe("Báo lỗi thiết kế");
    expect(FORMAT_PRESETS[0].label).toBe("Mặc định");
    expect(PAGELESS_ROW_OPTIONS[1].label).toBe("1.000 dòng");
    expect(Object.entries(PARAM_TYPE_LABEL)).toContainEqual(
      ["ENUM", "Chọn một"]);

    setLocale("en");
    expect(BAND_LABEL.DETAIL).toBe("Detail");
    expect(ELEMENT_LABEL.TABLE).toBe("Table");
    expect(ELEMENT_LABELS.TEXT).toBe("Label");
    expect(AGGREGATE_LABEL.SUM).toBe("Sum");
    expect(TEMPLATE_LABEL.invoice).toBe("Invoice");
    expect(FUNCTION_CATALOG[0].label).toBe("Sum");
    expect(OPERATOR_CATALOG.find((o) => o.key === "AND")?.symbol)
      .toBe("and");
    expect(ELEMENT_GROUPS.map((g) => g.label)).toContain("Text");
    expect(OVERFLOW_POLICIES[0].label).toBe("Report a design error");
    expect(FORMAT_PRESETS[0].label).toBe("Default");
    expect(PAGELESS_ROW_OPTIONS[1].label).toBe("1,000 rows");
    expect(Object.entries(PARAM_TYPE_LABEL)).toContainEqual(
      ["ENUM", "Single choice"]);
    // Unknown keys stay undefined so `?? fallback` callers work.
    expect(PARAM_TYPE_LABEL.NOPE).toBeUndefined();
  });
});
