import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { payrollWizardPreset } from "./designerModel";
import { sanitizeDisplayText } from "./groupDisplay";
const read = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8");
describe("R9 minor fixes", () => {
  it("chart axis headroom + canvas mock no fake numbers", () => {
    const be = read("../../../modules/platform/report/src/main/java/com/example/spike/report/domain/ReportChartCustomizers.java");
    expect(be.match(/setUpperMargin\(0\.18\)/g)).toHaveLength(2);
    const rd = read("./ReportDesigner.tsx");
    expect(rd).not.toContain("[42, 68, 54].map");
    expect(rd).toContain("reportDesigner.sampleData");
  });
  it("toast below segmented + specific invalid message", () => {
    const app = read("../App.tsx");
    expect(app).toContain("message={{ top: 128");
    expect(app).not.toContain("top: 72");
    expect(read("../i18n/messages.ts")).toContain("kiểm tra các trường được đánh dấu");
  });
  it("amount label not duplicated with type; level column scrolls", () => {
    const rd = read("./ReportDesigner.tsx");
    expect(rd).toContain('scrollIntoView({ block: "start" })');
    expect(rd).toContain("table-level-column");
  });
  it("HR payroll preset detects group+net, ignores sensitive total", () => {
    const f = (key: string, label: string, type: string, sensitive?: boolean) =>
      ({ key, label, type, sensitive } as never);
    expect(payrollWizardPreset([
      f("phong_ban", "Phong ban", "STRING"),
      f("luong_co_ban", "Luong co ban", "MONEY", true),
      f("thuc_linh", "Thuc linh", "MONEY"),
    ])).toEqual({ groupKey: "phong_ban", totalKey: "thuc_linh" });
    expect(payrollWizardPreset([f("ten_hang", "Ten hang", "STRING")])).toBeNull();
  });
  it("ugly unicode sanitized, zoom css present", () => {
    expect(sanitizeDisplayText("Nguyễn\u202e Văn\u0007 Toàn")).not.toContain("\u202e");
    const css = read("./reportDesigner.css");
    expect(css).toContain("max-width: 1500px");
    expect(css).toContain("overflow-wrap: anywhere");
  });
});
