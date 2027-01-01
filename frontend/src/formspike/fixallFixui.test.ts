import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { createEmptyReport, defaultElement }
  from "../reportdesigner/designerModel";
import { propSearchMatches }
  from "../reportdesigner/propertiesRegistry";

const read = (path: string) => readFileSync(path, "utf8");

// Seeded regression FIX-UI 2027-01-01 (L04/L25/UX plateau).
describe("L04 mount menu không chicken-egg", () => {
  const fb = read("src/components/FormBuilder.tsx");
  it("nguồn chọn app là Design listApps, không chỉ runtime", () => {
    expect(fb).toContain("designApi.listApps(identity)");
    expect(fb).toContain("runtimeByKey");
  });
  it("mount lấy urlSegment từ config (app 0 page chưa có runtime)", () => {
    expect(fb).toContain("pageHash(config.urlSegment, result.pageUrl)");
  });
  it("gắn trang đầu tiên bật luôn ứng dụng (mặc định chưa bật)", () => {
    expect(fb).toContain("...result.config, enabled: true,");
  });
  it("nút gắn có icon, không trông như nhãn", () => {
    expect(fb).toContain("<PlusOutlined aria-hidden />");
    expect(fb).toContain("<EyeOutlined aria-hidden />");
  });
});

describe("L25 pie/scopeDetail/menu", () => {
  const fb = read("src/components/FormBuilder.tsx");
  it("canvas vẽ tròn khi chartType=pie, đường khi line", () => {
    expect(fb).toContain("mock-chart-pie");
    expect(fb).toContain("component.chartType === 'line'");
  });
  it("scopeDetail mở sẵn mục Nguồn dữ liệu", () => {
    expect(fb).toContain("defaultOpen={['scopeDetail'");
    const inspector = read("src/formspike/inspector.ts");
    expect(inspector).toContain("'scopeType', 'scopeFormKey', 'columns'");
  });
  it("runtime không hiện chữ kỹ thuật scopeId/process", () => {
    const messages = read("src/i18n/messages.ts");
    expect(messages).not.toContain("kèm scopeId");
    expect(messages).not.toContain("with a scopeId");
    expect(messages).toContain("Mở trang mẫu từ hồ sơ để xem chi tiết");
  });
  it("nhãn menu xuống dòng thay vì cắt", () => {
    const css = read("src/styles.css");
    expect(css).toContain(".workspace-app-item > .workspace-app-item-label{white-space:normal");
  });
});

describe("UX report rẻ", () => {
  it("QR mặc định không bịa example.com", () => {
    // HYPERLINK giữ placeholder URL: trống là hard error
    // HYPERLINK_URL, vi phạm invariant palette-default-saveable
    // (placementUx28) — finding chỉ nêu QR.
    const def = createEmptyReport("r1", "R1");
    const qr = defaultElement("QR_CODE", def);
    expect(JSON.stringify(qr)).not.toContain("example.com");
  });
  it("literal boolean hiện switch Có/Không, không chữ false thô", () => {
    const eb = read("src/reportdesigner/ExpressionBuilder.tsx");
    expect(eb).toContain('typeof value?.value === "boolean"');
    expect(eb).toContain("reportDesigner.no");
  });
  it("search thuộc tính khớp đầu từ", () => {
    expect(propSearchMatches("Lề trái", "lề")).toBe(true);
    expect(propSearchMatches("Khổ giấy", "kho giay")).toBe(true);
    // "le" giữa từ không còn kéo hàng không khớp vào
    expect(propSearchMatches("Tiêu đề bảng", "lề")).toBe(false);
    expect(propSearchMatches("Căn dọc ô", "can doc")).toBe(true);
    expect(propSearchMatches("Khổ giấy", "xyz-khong-co")).toBe(false);
  });
});
