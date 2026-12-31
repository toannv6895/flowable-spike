import { describe, expect, it } from "vitest";
import { buildTableElement, createEmptyReport, validateLocal }
  from "./designerModel";
import { designerMessages } from "./messages/designerMessages";
import { mm } from "./reportTypes";

/** Dev-B seeded: scope GROUP label must read "Cộng nhóm" (VI) so it
 *  is distinguishable from the grand total; narrow-column headers
 *  that wrap at print warn instead of failing silently (G2 02/06/07). */
describe("devB group scope label + header wrap warning", () => {
  it("VI scope label is Cộng nhóm, printed default stays Cộng", () => {
    const vi = designerMessages.vi as Record<string, string>;
    const en = designerMessages.en as Record<string, string>;
    expect(vi["reportDesigner.groupSubtotalScope"]).toBe("Cộng nhóm");
    expect(en["reportDesigner.groupSubtotalScope"])
      .toBe("Group subtotal");
    expect(vi["reportDesigner.groupSubtotal"]).toBe("Cộng");
  });

  it("warns TABLE_HEADER_WRAP for long header in narrow column", () => {
    const def = createEmptyReport("devb", "DevB");
    // S8: a feasible one-line header is funded by the solver
    // (header-only profile, like print), so the warning case is
    // a header too long to fund at the 7.5pt floor, in a table
    // with no surplus width to grant.
    def.dataset.fields = [
      { key: "sl",
        label: "Số lượng theo chứng từ gốc đã đối chiếu với kho",
        type: "NUMBER" },
      { key: "tt", label: "Thành tiền", type: "MONEY" },
    ];
    const table = buildTableElement(def, ["sl", "tt"]);
    table.table!.columns[0].width = mm(22);
    table.table!.columns[1].width = mm(40);
    table.width = mm(62);
    def.bands.find((b) => b.type === "DETAIL")!.elements.push(table);
    const warned = validateLocal(def)
      .filter((i) => i.code === "TABLE_HEADER_WRAP");
    expect(warned.length).toBe(1);
    expect(warned[0].severity).toBe("warning");
    expect(warned[0].message).toContain(
      "Số lượng theo chứng từ gốc đã đối chiếu với kho");
    expect(warned[0].message).not.toContain("TABLE_HEADER_WRAP");
  });

  it("no warning when headers fit their columns", () => {
    const def = createEmptyReport("devb2", "DevB2");
    def.dataset.fields = [
      { key: "sl", label: "SL", type: "NUMBER" },
      { key: "tt", label: "Thành tiền", type: "MONEY" },
    ];
    const table = buildTableElement(def, ["sl", "tt"]);
    table.table!.columns[0].width = mm(30);
    table.table!.columns[1].width = mm(50);
    def.bands.find((b) => b.type === "DETAIL")!.elements.push(table);
    expect(validateLocal(def)
      .some((i) => i.code === "TABLE_HEADER_WRAP")).toBe(false);
  });
});
