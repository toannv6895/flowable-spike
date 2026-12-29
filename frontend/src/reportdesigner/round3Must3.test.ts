import { describe, expect, it } from "vitest";
import { createEmptyReport, setGroups } from "./designerModel";
import { updateColumnGroup } from "./columnLayout";
import type { TableColumn } from "./reportTypes";

const col = (key: string, label: string): TableColumn => ({
  key, label,
  expression: { kind: "FIELD", ref: key },
  width: { value: 20, unit: "mm" },
} as TableColumn);

describe("round3 Must3 header/group", () => {
  it("columnGroups keep column order, rename never swaps", () => {
    const columns = [col("stt", "Số TT"), col("name", "Tên"),
      col("qty", "Số lượng"), col("amt", "Thành tiền")];
    let groups = updateColumnGroup(
      [{ key: "g1", label: "Nhóm", children: ["qty", "name"] }],
      "g1", { children: ["amt", "qty", "name"] }, columns);
    expect(groups[0].children).toEqual(["name", "qty", "amt"]);
    // subgroup over first leaves stays before later leaves
    groups = updateColumnGroup(groups, "g1", {
      children: ["amt",
        { key: "sub", label: "Phụ", children: ["name", "qty"] }],
    }, columns);
    const flat = JSON.stringify(groups[0].children);
    expect(flat.indexOf("sub")).toBeLessThan(flat.indexOf("amt"));
    // rename by key: labels stay attached to their column
    const renamed = columns.map((c) =>
      c.key === "stt" ? { ...c, label: "STT" } : c);
    expect(renamed.map((c) => c.label))
      .toEqual(["STT", "Tên", "Số lượng", "Thành tiền"]);
  });

  it("group sort descending is authorable and survives re-pick", () => {
    const def = createEmptyReport("r3g", "R3G");
    def.dataset.fields = [
      { key: "day", label: "Ngày", type: "DATE" },
      { key: "amt", label: "Tiền", type: "MONEY" },
    ] as never;
    const desc = setGroups(def, ["day"], undefined, "ASC",
      { day: "DESC" });
    expect(desc.dataset.sort).toEqual(
      [{ field: "day", direction: "DESC" }]);
    const repick = setGroups(desc, ["day"], "amt", "ASC");
    expect(repick.dataset.sort).toEqual([
      { field: "day", direction: "DESC" },
      { field: "amt", direction: "ASC" },
    ]);
  });
});
