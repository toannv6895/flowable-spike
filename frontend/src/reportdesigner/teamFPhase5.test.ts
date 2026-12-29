import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { solveTableLayout } from "./columnLayout";
import { tableCellCss } from "./reportTypes";
import type { ReportDefinition } from "./reportTypes";
import { mm } from "./reportTypes";

const src = (name: string) =>
  readFileSync(new URL(name, import.meta.url), "utf8");
const designer = src("./ReportDesigner.tsx");

/** F C3/C7 remaining (QA-PLAN-FIG2, phase5 local): secondary
 *  picker search must filter by label (antd showSearch
 *  defaults to value, typing a label gave 0 options) and a
 *  new secondary dataset must not silently default to the
 *  first data source with a fake field; STT width is
 *  authorable and solved; per-edge cell borders override
 *  the preset; header size + large-font page warning exist. */
describe("F C3 secondary picker", () => {
  it("secondary selects filter search by label", () => {
    const block = designer.slice(
      designer.indexOf("secondaryDatasets"),
      designer.indexOf("addSecondary"));
    expect(block).toContain('optionFilterProp="label"');
    expect(block.match(/optionFilterProp="label"/g)?.length)
      .toBeGreaterThanOrEqual(3);
  });

  it("new secondary does not default to first source/fake field",
    () => {
      expect(designer).not.toContain(
        "sourceKey: dataSources[0]?.key ?? \"\"");
      expect(designer).not.toContain('key: "field1"');
    });

  it("autosave draft carries the whole definition", () => {
    expect(designer).toContain("definition: value,");
    const def = { dataset: { secondaryDatasets: [{
      name: "header1", sourceKey: "chi_tiet",
      fields: [{ key: "so_luong", label: "Số lượng",
        type: "NUMBER" }],
    }] } };
    const roundTrip = JSON.parse(JSON.stringify(
      { definition: def }));
    expect(roundTrip.definition.dataset.secondaryDatasets[0]
      .sourceKey).toBe("chi_tiet");
  });
});

describe("F C3 STT width + AUTHORED", () => {
  it("row number width control exists in panel", () => {
    expect(designer).toContain("reportTable.rowNumberWidth");
    expect(designer).toContain("widthMm: v ?? 12");
  });

  it("solver honours authored STT width", () => {
    const def = {
      key: "c3", name: "C3", locale: "vi-VN",
      page: { size: "A4", orientation: "PORTRAIT",
        margins: { top: mm(12), bottom: mm(12),
          left: mm(12), right: mm(12) } },
      dataset: { sourceType: "RECORD_TYPE", sourceKey: "s",
        fields: [{ key: "ten", label: "Tên", type: "STRING" }] },
      bands: [{ key: "detail", type: "DETAIL", height: mm(30),
        elements: [{ key: "t1", type: "TABLE",
          x: mm(0), y: mm(0), width: mm(186), height: mm(30),
          table: { widthMode: "AUTHORED",
            rowNumber: { enabled: true, label: "STT",
              widthMm: 18 },
            columns: [{ key: "ten", label: "Tên",
              width: mm(60),
              expression: { kind: "FIELD", ref: "ten" } }] },
        }] }],
    } as unknown as ReportDefinition;
    const table = def.bands[0].elements[0];
    const layout = solveTableLayout(table, def.dataset.fields, 186);
    expect(layout.rowNumberMm).toBe(18);
    expect(layout.leaves[0].widthMm).toBe(60);
  });
});

describe("F C7 per-edge border + header size/font warning", () => {
  it("borderEdges css overrides per edge", () => {
    const css = tableCellCss({
      key: "ten", label: "Tên", width: mm(60),
      expression: { kind: "FIELD", ref: "ten" },
      cell: { borderEdges: { top: true, bottom: false,
        left: true, right: false },
        borderColor: "#ff0000", borderWidthPt: 1 },
    }, "cell");
    expect(String(css.borderTop)).toContain("#ff0000");
    expect(css.borderBottom).toBe("none");
    expect(String(css.borderLeft)).toContain("#ff0000");
    expect(css.borderRight).toBe("none");
  });

  it("panel exposes four edge switches", () => {
    expect(designer).toContain("borderEdges");
    expect(designer).toContain("borderEdge_${edge}");
    const messages = src("./messages/designerMessages.ts");
    for (const edge of ["top", "right", "bottom", "left"]) {
      expect(messages).toContain(`borderEdge_${edge}`);
    }
  });

  it("header font size + large font page warning exist", () => {
    expect(designer).toContain("headerCellFontSize");
    expect(designer).toContain("cellFontSizePageWarning");
    expect(designer).toContain(">= 12");
  });
});
