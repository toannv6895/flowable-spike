import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  businessFieldLabel, moneyLikeRank, pickMoneyLikeField,
} from "./designerModel";

/** R8 seeded: canvas SPI label qua dictionary, picker khong
 *  rong + dedup giu picker total:, chart money rank (Don gia
 *  khong thang Thanh tien/Tong), sparse pitch cho dead. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const F = (key: string, label: string, type = "NUMBER") =>
  ({ key, label, type });

describe("R8 amount canvas label", () => {
  it("Tong cong -> Tong cong co dau, custom giu nguyen", () => {
    expect(businessFieldLabel("Tong cong")).toBe("Tổng cộng");
    expect(businessFieldLabel("Doanh thu thang"))
      .toBe("Doanh thu thang");
  });
  it("canvas SPI dung fieldDisplayLabel, khong field.label tho", () => {
    expect(designer).toContain("fieldDisplayLabel(field)}`");
    expect(designer).not.toContain("` · ${field.label}`");
  });
});

describe("R8 amount picker dedup", () => {
  it("chi mot picker Trường tổng tiền, giu option total:", () => {
    const hits = designer.match(
      /aria-label=\{t\('reportDesigner\.amountWordsField'\)\}/g)
      ?? [];
    // mot Select duy nhat (occurrence con lai la search index)
    expect(hits).toHaveLength(1);
    expect(designer).toContain("value: `total:${c.key}`");
    expect(designer).toContain('id: "amount-words.field"');
  });
});

describe("R8 money rank pairwise", () => {
  const donGia = F("don_gia", "Đơn giá");
  const thanhTien = F("thanh_tien", "Thành tiền");
  const tong = F("tong_cong", "Tong cong");
  it("thanh_tien thang don_gia ca hai thu tu", () => {
    expect(pickMoneyLikeField([donGia, thanhTien]))
      .toBe("thanh_tien");
    expect(pickMoneyLikeField([thanhTien, donGia]))
      .toBe("thanh_tien");
  });
  it("tong thang don_gia va thanh_tien ca hai thu tu", () => {
    expect(pickMoneyLikeField([donGia, tong])).toBe("tong_cong");
    expect(pickMoneyLikeField([tong, donGia])).toBe("tong_cong");
    expect(pickMoneyLikeField([thanhTien, tong]))
      .toBe("tong_cong");
    expect(pickMoneyLikeField([tong, thanhTien]))
      .toBe("tong_cong");
  });
  it("tien khac thang don_gia; don_gia mot minh van chon", () => {
    expect(pickMoneyLikeField(
      [donGia, F("doanh_thu", "Doanh thu")])).toBe("doanh_thu");
    expect(pickMoneyLikeField(
      [F("so_luong", "Số lượng"), donGia])).toBe("don_gia");
    expect(moneyLikeRank(donGia))
      .toBeGreaterThan(moneyLikeRank(thanhTien));
    expect(moneyLikeRank(F("diem", "Điểm")))
      .toBe(Number.POSITIVE_INFINITY);
  });
  it("label-only + MONEY type van theo rank", () => {
    expect(pickMoneyLikeField([
      F("f1", "Đơn giá", "MONEY"), F("f2", "Thành tiền"),
    ])).toBe("f2");
    expect(pickMoneyLikeField([
      F("f3", "Giá bán"), F("f4", "Số tiền"),
    ])).toBe("f4");
  });
});

describe("R8 sparse density pitch", () => {
  it("sparse row/summary pitch cao hon mac dinh", () => {
    expect(css).toContain(
      ".rd-prop-body--sparse .rd-row { min-height: 40px; }");
    expect(css).toContain(
      ".rd-prop-body--sparse .rd-prop-summary "
      + "{ min-height: 40px; }");
  });
});
