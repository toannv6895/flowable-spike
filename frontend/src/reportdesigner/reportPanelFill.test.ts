import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");

/** Regression cụm C 2026-12-25: panel trái/phải + canvas + status
 *  bar cùng đáy ở desktop; root fill container cha thay vì
 *  calc(100dvh - 104px)/min-height 600px làm trang cuộn thừa. */
describe("report designer panel fill", () => {
  it("rd-root fill container cha, không calc viewport/min-height cứng", () => {
    const root = css.slice(css.indexOf(".rd-root {"),
      css.indexOf("}", css.indexOf(".rd-root {")));
    expect(root).toContain("height: 100%");
    expect(root).toContain("min-height: 0");
    expect(root).toContain("flex: 1 1 auto");
    expect(css).not.toContain("calc(100dvh - 104px)");
    expect(css).not.toContain("min-height: 600px");
  });

  it("chuỗi chiều cao Design shell chỉ áp cho tab báo cáo đang hiện", () => {
    expect(css).toContain(
      ".app:has(> div > div:not([hidden]) > .design-editor");
    expect(css).toContain("height: 100dvh");
    expect(css).toContain(
      ".design-editor:has(> div:not([hidden]) .rd-root)");
    expect(css).toContain(".design-editor-chrome + div");
  });

  it("không còn panel Xuất riêng bên phải; Xuất ở toolbar mở dialog combobox", () => {
    expect(tsx).not.toContain(
      '<div className="rd-group-title">Xuất báo cáo</div>');
    // Chrome/text dedupe: toolbar opens the dialog directly; the
    // hard-error warning lives once inside it with a Xem vấn đề
    // action, and the dialog export button stays disabled while
    // strict issues exist (no banner behind the dialog).
    expect(tsx).toContain("onClick={() => setExportOpen(true)}>");
    expect(tsx).toContain("strictIssues.length > 0");
    expect(tsx).toContain("reportDesigner.viewIssues");
    // Dialog Xuất căn giữa desktop, không lệch trên (antd mặc định
    // top 100px khi thiếu centered).
    expect(tsx).toContain(
      "<Modal centered width={420} open={exportOpen} "
      + "title={t('reportDesigner.exportReport')}");
    expect(tsx).toContain(
      "aria-label={t('reportDesigner.exportFormat')}");
    // Combobox lấy nhãn từ EXPORT_LABEL: PDF / Excel / Word.
    const ui = readFileSync("src/reportdesigner/designerUi.ts", "utf8");
    expect(ui).toContain('PDF: "PDF", XLSX: "Excel", DOCX: "Word"');
  });
});

describe("report designer UI Gate 2026-12-25", () => {
  it("không có quyền: ẩn panel trái/phải và metadata", () => {
    expect(tsx).toContain("mode === \"design\" && !permissionDenied");
    expect(tsx).toContain("const rightPanel = permissionDenied ? null");
  });
  it("một mô hình section gập cho mọi element, không tab riêng bảng", () => {
    expect(tsx).toContain("<PropSection id=\"content\"");
    expect(tsx).not.toContain("propTab");
  });
  it("preview không panel phải; tham số ở thanh gọn trên canvas", () => {
    expect(tsx).toContain('mode === "preview" ? null');
    expect(tsx).toContain(
      "const previewParamBar = (value.parameters ?? []).length > 0");
  });
});
