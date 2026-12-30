import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  createEmptyReport, defaultElement, isCodeLikeField,
  sampleNumber,
} from "./designerModel";
import {
  captionPositionOf, qrErrorLevelOf,
} from "./reportMediaLogic";
import type { ReportDefinition } from "./reportTypes";

/** R9 seeded: J-01 QR level, J-03 checkbox editor/label,
 *  J-04 matrix measure editor, J-05a no quantity auto-bind,
 *  J-05b caption, J-06 bound, J-07 focus, J-08 section pitch,
 *  J-09 subreport params, R8Q-01/02 sparse+SPI, R8Q-03 sample
 *  money coherence, consensus font12/radius4/pad10. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const media = read("./ReportMedia.tsx");
function defWith(fields: ReportDefinition["dataset"]["fields"]):
    ReportDefinition {
  const def = createEmptyReport("r9", "R9");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "x", maxRows: 10000,
    fields,
  };
  return def;
}
const F = (key: string, label: string, type = "MONEY") =>
  ({ key, label, type } as never);

describe("R9 J-01 QR error level + J-05b caption", () => {
  it("legacy defaults M/BELOW-or-NONE, stored values win", () => {
    expect(qrErrorLevelOf(undefined)).toBe("M");
    expect(qrErrorLevelOf({ errorLevel: "H" })).toBe("H");
    expect(qrErrorLevelOf({ errorLevel: "X" })).toBe("M");
    expect(captionPositionOf({ showText: true })).toBe("BELOW");
    expect(captionPositionOf({ showText: false })).toBe("NONE");
    expect(captionPositionOf(
      { showText: true, captionPosition: "ABOVE" })).toBe("ABOVE");
  });
  it("panel Basic + render eat level/caption both sides", () => {
    expect(designer).toContain("reportDesigner.qrErrorLevel");
    expect(designer).toContain("reportDesigner.codeCaptionAbove");
    expect(media).toContain("errorLevel={errorLevel}");
    expect(media).toContain('textPosition: captionPosition === "ABOVE"');
    const qr = defaultElement("QR_CODE", defWith([
      { key: "so_hoa_don", label: "Số hoá đơn", type: "STRING" },
    ]));
    expect(qr.barcode).toEqual({ symbology: "QR", showText: false,
      errorLevel: "M", captionPosition: "NONE" });
    // schema round-trip keeps level/caption
    const back = JSON.parse(JSON.stringify(
      { ...qr, barcode: { ...qr.barcode, errorLevel: "Q",
        captionPosition: "ABOVE", showText: true } }));
    expect(back.barcode.errorLevel).toBe("Q");
    expect(captionPositionOf(back.barcode)).toBe("ABOVE");
  });
});

describe("R9 J-05a barcode/QR never auto-bind quantity", () => {
  it("so_luong/so_tien not code-like, so_hoa_don is", () => {
    expect(isCodeLikeField("so_luong")).toBe(false);
    expect(isCodeLikeField("so_tien")).toBe(false);
    expect(isCodeLikeField("so_hoa_don")).toBe(true);
    expect(isCodeLikeField("ma_hang")).toBe(true);
  });
  it("tile add with only quantity falls back to literal", () => {
    const def = defWith([
      { key: "so_luong", label: "Số lượng", type: "NUMBER" },
      { key: "thanh_tien", label: "Thành tiền", type: "MONEY" },
    ]);
    expect(defaultElement("BARCODE", def).expression?.kind)
      .toBe("LITERAL");
    expect(defaultElement("QR_CODE", def).expression?.ref)
      .not.toBe("so_luong");
  });
});

describe("R9 J-03 checkbox editor + label sync", () => {
  it("bound boolean label follows field, unbound neutral", () => {
    const bound = defaultElement("CHECKBOX", defWith([
      { key: "da_duyet", label: "Đã duyệt", type: "BOOLEAN" },
    ]));
    expect(bound.expression?.ref).toBe("da_duyet");
    expect(bound.checkbox?.label).toBe("Đã duyệt");
    const free = defaultElement("CHECKBOX", defWith([
      { key: "ten", label: "Tên", type: "STRING" },
    ]));
    expect(free.expression).toEqual(
      { kind: "LITERAL", value: false });
    expect(free.checkbox?.label).not.toBe("Đã duyệt");
  });
  it("panel has field picker + state segmented, no raw chip", () => {
    expect(designer).toContain("reportDesigner.checkboxField");
    expect(designer).toContain("reportDesigner.checkboxState");
    expect(designer).not.toContain(
      '|| primary.type === "GAUGE" || primary.type === "CHECKBOX"');
  });
});

describe("R9 J-04 matrix measure editor synced crosstab", () => {
  it("matrix measure select before aggregation, fx kept", () => {
    const matrix = designer.slice(
      designer.indexOf('primary.type === "MATRIX"'),
      designer.indexOf('primary.type === "CROSSTAB"'));
    expect(matrix).toContain("reportDesigner.measureField");
    expect(matrix.indexOf("reportDesigner.measureField"))
      .toBeLessThan(matrix.indexOf(
        "propRow(t('reportDesigner.aggregation')"));
    expect(matrix).toContain("fxButton");
    expect(matrix).not.toContain("expressionRow(t('reportDesigner.value')");
  });
});

describe("R9 J-06/J-07/J-08 + consensus CSS", () => {
  it("bound menu/dot always visible, focus ring all controls", () => {
    expect(css).toContain(".rd-row .rd-prop-menu.bound");
    expect(css).toContain("opacity: 1");
    expect(css).toContain(".ant-segmented-item:focus-visible");
    expect(css).toContain(".ant-switch:focus-visible");
    expect(css).toContain(".ant-btn:focus-visible");
    expect(designer).toContain('id: "matrix.measure"');
    expect(designer).toContain('id: "checkbox.field"');
  });
  it("section pitch 40, sparse 44/40, label12 radius4 pad10", () => {
    expect(css).toContain(
      ".rd-properties .rd-prop-summary { min-height: 36px; }");
    expect(css).toContain(
      ".rd-prop-body--sparse .rd-row { min-height: 48px; }");
    expect(css).toContain("font-size: 12px");
    expect(css).toContain("border-radius: 4px");
    expect(css).toContain("padding-left: 10px");
  });
  it("SPI out of sparse (R8Q-02), table/image stay sparse", () => {
    expect(designer).toContain('"SPI", "CHECKBOX", "MATRIX"');
    expect(designer).toContain("rd-prop-body--table");
  });
});

describe("R9 J-09 subreport params always visible", () => {
  it("header count + empty reason rendered", () => {
    expect(designer).toContain("data-subreport-params");
    expect(designer).toContain("subreportParamsNeedReport");
    expect(designer).toContain("subreportParamsNone");
  });
});

describe("R9 R8Q-03 sample money coherence", () => {
  it("don_gia x so_luong = thanh_tien = tong_cong per row", () => {
    for (let r = 0; r < 5; r++) {
      const qty = sampleNumber(F("so_luong", "Số lượng", "NUMBER"), r);
      const price = sampleNumber(F("don_gia", "Đơn giá"), r);
      expect(sampleNumber(F("thanh_tien", "Thành tiền"), r))
        .toBe(qty * price);
      expect(sampleNumber(F("tong_cong", "Tổng cộng"), r))
        .toBe(qty * price);
    }
  });
  it("thuc_linh ~= luong + phu_cap - khau_tru, never << luong", () => {
    for (let r = 0; r < 5; r++) {
      const luong = sampleNumber(F("luong_co_ban", "Lương cơ bản"), r);
      const thuc = sampleNumber(F("thuc_linh", "Thực lĩnh"), r);
      const phu = sampleNumber(F("phu_cap", "Phụ cấp"), r);
      const khau = sampleNumber(F("khau_tru", "Khấu trừ"), r);
      expect(thuc).toBe(luong + phu - khau);
      expect(thuc).toBeGreaterThan(luong * 0.8);
    }
  });
});
