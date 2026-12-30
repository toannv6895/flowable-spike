import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  bandFlowRows, evalSampleRow, mapBackgroundY, migrateFlowLayout,
  previewExpression,
} from "./designerModel";
import { mm, type ReportDefinition } from "./reportTypes";

const src = (name: string) =>
  readFileSync(new URL(name, import.meta.url), "utf8");

/** Paired C1 minor + Pageless (dev G, 2026-12-30):
 *  - separator LINE authored between money row and note must map
 *    through the flow transform, not stay at authored y while the
 *    note reflows up over it;
 *  - CONCAT("Ngay: ", FORMAT_DATE(ngay)) previews dd/MM/yyyy;
 *  - Pageless evaluates CONCAT/FORMAT_DATE and does not dump the
 *    raw fallback field table beside authored elements. */
describe("devG C1 line/note flow geometry", () => {
  const band = {
    key: "detail", type: "DETAIL", height: mm(60),
    elements: [
      { key: "name", type: "FIELD", x: mm(0), y: mm(0),
        width: mm(90), height: mm(7) },
      { key: "date", type: "FIELD", x: mm(90), y: mm(0),
        width: mm(90), height: mm(7) },
      { key: "money", type: "FIELD", x: mm(0), y: mm(12),
        width: mm(90), height: mm(8) },
      { key: "rate", type: "FIELD", x: mm(90), y: mm(12),
        width: mm(90), height: mm(8) },
      { key: "line", type: "LINE", x: mm(0), y: mm(28),
        width: mm(180), height: mm(1) },
      { key: "note", type: "TEXT", x: mm(0), y: mm(34),
        width: mm(180), height: mm(14), text: "Ghi chu" },
    ],
  } as never;

  it("line stays between money row and reflowed note", () => {
    const flow = bandFlowRows(band);
    expect(flow.yByElementKey.get("money")).toBe(12);
    // Gap clamp 6mm: note 34 -> 26 (authored gap 14).
    expect(flow.yByElementKey.get("note")).toBe(26);
    const lineY = flow.yByElementKey.get("line")!;
    // Was 28 (through the note text); mapped into the gap.
    expect(lineY).toBeGreaterThan(20);
    expect(lineY).toBeLessThan(26);
    expect(lineY).toBeCloseTo(23.43, 1);
  });

  it("migration is idempotent with the mapped line", () => {
    const def = {
      bands: [JSON.parse(JSON.stringify(band))], groups: [],
    } as unknown as ReportDefinition;
    const once = migrateFlowLayout(def);
    const twice = migrateFlowLayout(once);
    expect(JSON.stringify(twice)).toBe(JSON.stringify(once));
    const els = (once.bands[0].elements) as { key: string;
      y: { value: number } }[];
    const line = els.find((e) => e.key === "line")!;
    const note = els.find((e) => e.key === "note")!;
    expect(line.y.value).toBeLessThan(note.y.value);
  });

  it("background inside a row scales with the row", () => {
    // Shape authored over the money row keeps covering it.
    expect(mapBackgroundY(12, [[0, 7, 0, 7], [12, 20, 12, 20],
      [34, 48, 26, 40]])).toBe(12);
    expect(mapBackgroundY(20, [[0, 7, 0, 7], [12, 20, 12, 20],
      [34, 48, 26, 40]])).toBe(20);
  });
});

describe("devG C1 Ngay prefix expression", () => {
  const def = {
    locale: "vi-VN",
    dataset: { fields: [
      { key: "ngay", label: "Ngay", type: "DATE" },
    ] },
    bands: [], groups: [], parameters: [], variables: [],
  } as unknown as ReportDefinition;
  const expr = {
    kind: "FUNCTION" as const, function: "CONCAT",
    args: [
      { kind: "LITERAL" as const, value: "Ngày: " },
      { kind: "FUNCTION" as const, function: "FORMAT_DATE",
        args: [{ kind: "FIELD" as const, ref: "ngay" }] },
    ],
  };

  it("entered row previews dd/MM/yyyy with prefix", () => {
    expect(evalSampleRow(def, expr as never,
      { ngay: "2026-12-28" })).toBe("Ngày: 28/12/2026");
  });

  it("sample preview formats the date, never ISO", () => {
    const preview = previewExpression(def, expr as never);
    expect(preview.text).toMatch(/^Ngày: \d{2}\/\d{2}\/2026$/);
  });
});

describe("devG Pageless parity guards", () => {
  const pageless = src("./PagelessViewer.tsx");

  it("fallback raw table only for an empty DETAIL band", () => {
    expect(pageless).toContain("band.elements.length === 0");
  });

  it("exprRaw evaluates CONCAT and FORMAT_DATE", () => {
    expect(pageless).toContain('case "CONCAT":');
    expect(pageless).toContain('case "FORMAT_DATE":');
  });
});
