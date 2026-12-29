import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

const designer = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");
const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const host = readFileSync(
  "src/reportdesigner/ReportModelEditor.tsx", "utf8");
const trap = readFileSync(
  "src/reportdesigner/modalFocusTrap.ts", "utf8");

/** Regression QA Accessibility/Keyboard/Persona 2026-12-25.
 * Bằng chứng runtime (Chromium harness + axe) ở báo cáo đội QA;
 * test này chốt contract để không tái phát. */
describe("report a11y keyboard/persona", () => {
  it("phím tắt canvas không bắn khi focus ở control/modal", () => {
    // Backspace trên nút Xuất từng xoá phần tử đang chọn (5 -> 4).
    expect(designer).toContain("const interactive = inModal");
    expect(designer).toContain(
      "&& (!interactive || onCanvasElement)) {\n"
      + "        e.preventDefault(); deleteSelection();");
    expect(designer).toContain('e.key === "Escape" && !inModal');
  });

  it("phần tử canvas role=button kích hoạt bằng Enter/Space", () => {
    expect(designer).toContain('e.key !== "Enter"');
    expect(designer).toContain('e.key !== " ")) return;');
    // Nội dung hiển thị là trang trí với screen reader: tên truy cập
    // lấy từ aria-label, tránh axe label-content-name-mismatch.
    expect(designer).toContain('className="rd-element-body"');
  });

  it("trường dữ liệu thêm được bằng bàn phím, tên tham số phân biệt", () => {
    expect(designer).toContain(
      "t('reportDesigner.addFieldToBand')");
    expect(designer).toContain(
      "aria-label={`${t('reportDesigner.editParameter')} ${param.label}`}");
    expect(designer).toContain(
      "aria-label={`${t('reportDesigner.deleteParameter')} ${param.label}`}");
  });

  it("modal giữ focus, trạng thái lưu là live region", () => {
    expect(designer).toContain("useModalFocusTrap(exportOpen");
    expect(trap).toContain("trapTabWithinModal");
    expect(designer).toContain('role="status" aria-live="polite"');
    expect(designer).toContain('role="toolbar"');
  });

  it("không có quyền: ẩn palette/properties, không lộ cấu trúc", () => {
    expect(designer).toContain("mode === \"design\" && !permissionDenied");
    expect(designer).toContain("{!permissionDenied && rightPanel}");
    expect(css).toContain(".rd-workspace-denied");
  });

  it("zoom 200%: toolbar xuống dòng, không cắt Xuất/Lưu", () => {
    expect(css).toContain("@media (max-width: 980px)");
    expect(css).toContain(".rd-toolbar { flex-wrap: wrap;");
  });

  it("host truyền readOnly/permissionDenied theo permission thật", () => {
    expect(host).toContain("readOnly={!canUpdate}");
    expect(host).toContain(
      'permissionDenied={permissionState.status === "ready" && !canView}');
    expect(host).toContain('"report:report:update"');
  });
});

import { formatPagelessCell, formatPagelessTotal }
  from "./pagelessWindow";
import { sampleValue } from "./designerModel";

describe("report i18n format theo locale báo cáo", () => {
  const money = { key: "amount", label: "Số tiền", type: "MONEY" } as never;
  const date = { key: "due", label: "Hạn", type: "DATE" } as never;
  const bool = { key: "ok", label: "Đạt", type: "BOOLEAN" } as never;
  it("số/tiền VI dấu chấm, EN dấu phẩy", () => {
    expect(formatPagelessCell(money, "1250000", false, "vi-VN"))
      .toBe("1.250.000");
    expect(formatPagelessCell(money, "1250000", false, "en-US"))
      .toBe("1,250,000");
    expect(formatPagelessTotal("4510000", "en-US")).toBe("4,510,000");
    // Vòng8: money sample follows field semantics/offset.
    expect(sampleValue(money, 0, "en-US")).toBe("2,400,000");
  });
  it("ngày VI dd/MM/yyyy, EN MM/dd/yyyy; boolean Có/Yes", () => {
    expect(formatPagelessCell(date, "2026-12-05", false, "vi-VN"))
      .toBe("05/12/2026");
    expect(formatPagelessCell(date, "2026-12-05", false, "en-US"))
      .toBe("12/05/2026");
    expect(formatPagelessCell(bool, true, false, "vi-VN")).toBe("Có");
    expect(formatPagelessCell(bool, true, false, "en-US")).toBe("Yes");
  });
});
