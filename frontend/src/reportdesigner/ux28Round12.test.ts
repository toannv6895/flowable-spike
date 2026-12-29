import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  businessFieldLabel, nextZoomStep, sampleNumber, sampleValue,
} from "./designerModel";
import type { DatasetField } from "./reportTypes";

/** R12 seeded regression (qa-r7 minors on ee024ecb, merged over
 * devfix lot1/lot2 80a4bac2 which already fixed Don vi, sample
 * semantics, zoom ladder, 1280 margin, chip strip, amount picker
 * index/quantity): this file pins the merged behaviour plus the
 * R12 remainder — preview DOM headers, palette at 1280, sample
 * tag wording, amount picker system fields. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const preview = read("./PreviewPane.tsx");
const messages = read("./messages/designerMessages.ts");

const F = (key: string, label: string,
  type: DatasetField["type"] = "STRING"): DatasetField =>
  ({ key, label, type });

describe("ux28 round12 merged", () => {
  it("Don vi label and sample semantics from devfix hold", () => {
    expect(businessFieldLabel("Don vi")).toBe("Đơn vị");
    expect(businessFieldLabel("Ghi chu noi bo"))
      .toBe("Ghi chú nội bộ");
    const stt = F("stt", "STT", "NUMBER");
    expect([0, 1, 2].map((r) => sampleValue(stt, r)))
      .toEqual(["1", "2", "3"]);
    expect(sampleNumber(F("so_luong", "So luong", "NUMBER"), 0))
      .toBe(2);
    expect(sampleValue(F("don_vi", "Don vi"), 0)).toBe("Cái"); // v7 semantic unit sample
  });

  it("zoom ladder includes 125%", () => {
    expect(nextZoomStep(1, 1)).toBe(1.1);
    expect(nextZoomStep(1.1, 1)).toBe(1.25);
    expect(nextZoomStep(1.25, -1)).toBe(1.1);
  });

  it("1280 sheet margin and palette one column", () => {
    expect(css).toContain("margin: 12px 4px 32px");
    expect(css).toContain("R12 palette1280");
    expect(css).toContain("@media (max-width: 1400px)");
  });

  it("wide preview DOM carries readable column headers", () => {
    expect(designer).toContain("columnHeaders={value.bands.flatMap");
    expect(preview).toContain("columnHeaders?: string[]");
    expect(preview).toContain('className="rd-sr-only" role="note"');
  });

  it("amount picker excludes system fields, sample tag honest", () => {
    expect(designer).toContain("!SYSTEM_FIELD_KEYS.has(fld.key)");
    expect(messages).toContain(
      "Hàng mẫu — chưa có dữ liệu thật");
    expect(messages).not.toContain("Chưa có mẫu — hàng trống");
  });
});
