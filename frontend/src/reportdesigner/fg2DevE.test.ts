import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addElement, defaultElement, fillTocAnchors,
} from "./designerModel";

const mm = (value: number) => ({ value, unit: "mm" as const });
import type { ReportDefinition } from "./reportTypes";

// Dev-E paired C5/C6/C7 seeded regressions.
const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");

function baseDef(): ReportDefinition {
  return {
    schemaVersion: 1, key: "deve", name: "deve", locale: "vi-VN",
    page: { size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(15), right: mm(15),
        bottom: mm(15), left: mm(15) } },
    dataset: { sourceType: "RECORD_TYPE", sourceKey: "cong_no",
      fields: [{ key: "amount", label: "Số tiền",
        type: "MONEY" }] },
    bands: [
      { key: "title", type: "TITLE", height: mm(60),
        elements: [] },
      { key: "detail", type: "DETAIL", height: mm(12),
        elements: [] },
      { key: "summary", type: "SUMMARY", height: mm(12),
        elements: [] },
    ],
  } as unknown as ReportDefinition;
}

describe("devE TOC anchors", () => {
  it("fills default anchors as bands gain first elements", () => {
    let def = baseDef();
    const toc = defaultElement("TOC", def);
    def = addElement(def, "title", toc);
    const entries0 = def.bands[0].elements[0].toc!.entries;
    // TITLE anchor is not the TOC itself; DETAIL/SUMMARY empty.
    expect(entries0![0].anchorKey).toBeUndefined();
    expect(entries0![1].anchorKey).toBeUndefined();

    const overview = { ...defaultElement("TEXT", def),
      text: "1. Tổng quan", y: mm(52) };
    def = addElement(def, "title", overview);
    const table = defaultElement("TABLE", def);
    def = addElement(def, "detail", table);
    const note = { ...defaultElement("TEXT", def),
      text: "3. Ghi chú" };
    def = addElement(def, "summary", note);

    const entries = def.bands[0].elements
      .find((e) => e.type === "TOC")!.toc!.entries;
    expect(entries![0].anchorKey).toBe(overview.key);
    expect(entries![1].anchorKey).toBe(table.key);
    expect(entries![2].anchorKey).toBe(note.key);
    // Idempotent: authored anchors are never rewritten.
    expect(fillTocAnchors(def)).toBe(def);
  });
});

describe("devE panel affordances", () => {
  it("expression chip is a button opening the editor", () => {
    expect(designer).toContain(
      '<button type="button"\n      className={`rd-expr-chip');
    expect(designer).toContain("printWhenAlways");
  });

  it("computed column is only emitted on modal OK", () => {
    const at = designer.indexOf("addComputedTableColumn(");
    const seg = designer.slice(at, at + 2600);
    expect(seg).not.toContain("runColumnOp(result)");
    expect(seg).toContain("Escape/cancel must not leave");
  });

  it("upload logo is a real button", () => {
    expect(designer).toContain(
      '<button type="button" className="rd-file-btn"');
  });
});
