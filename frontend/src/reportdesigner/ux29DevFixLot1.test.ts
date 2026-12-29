import { describe, expect, it } from "vitest";
import {
  addPaletteElement, businessFieldLabel, createEmptyReport,
  defaultElement, nextZoomStep, placementBandKey, placementNotice,
  sampleNumber, sampleValue,
} from "./designerModel";
import type { DatasetField } from "./reportTypes";

/**
 * Seeded regression — dev-fix queue lot 1 (2026-12-29):
 * ELE-02 major (static label repeated per DETAIL row) plus
 * round-6 minors (raw "Don vi" label, sample 12/8/25 in every
 * numeric column, zoom ladder without 125%).
 */
const field = (key: string, label: string,
  type: DatasetField["type"] = "NUMBER"): DatasetField =>
  ({ key, label, type });

describe("ELE-02 static once-only placement", () => {
  it("palette click (implicit) keeps TEXT out of DETAIL", () => {
    const def = createEmptyReport("ele02", "ELE02");
    expect(placementBandKey(def, "detail", "TEXT",
      { implicit: true })).toBe("title");
    expect(placementBandKey(def, "detail", "SIGNATURE",
      { implicit: true })).toBe("summary");
    // ELE-07: image/barcode/QR palette click prints once.
    expect(placementBandKey(def, "detail", "IMAGE",
      { implicit: true })).toBe("title");
    expect(placementBandKey(def, "detail", "BARCODE",
      { implicit: true })).toBe("summary");
    expect(placementBandKey(def, "detail", "QR_CODE",
      { implicit: true })).toBe("summary");
    const notice = placementNotice(def, "detail", "TEXT",
      { implicit: true });
    expect(notice.redirected).toBe(true);
    expect(notice.once).toBe(true);
    const next = addPaletteElement(def, "detail",
      defaultElement("TEXT", def), { implicit: true });
    const detail = next.bands.find((b) => b.type === "DETAIL")!;
    expect(detail.elements.some((e) => e.type === "TEXT"))
      .toBe(false);
  });

  it("explicit drop into DETAIL keeps per-row placement", () => {
    const def = createEmptyReport("ele02b", "ELE02B");
    expect(placementBandKey(def, "detail", "TEXT")).toBe("detail");
    expect(placementNotice(def, "detail", "TEXT").once)
      .toBeFalsy();
  });

  it("per-row types stay in DETAIL even on palette click", () => {
    const def = createEmptyReport("ele02c", "ELE02C");
    for (const type of ["FIELD", "CHECKBOX"] as const) {
      expect(placementBandKey(def, "detail", type,
        { implicit: true }), type).toBe("detail");
    }
  });
});

describe("round-6 minors", () => {
  it("business labels restore Don vi and friends", () => {
    expect(businessFieldLabel("Don vi")).toBe("Cái"); // vòng7 semantic unit sample
    expect(businessFieldLabel("Ghi chu noi bo"))
      .toBe("Ghi chú nội bộ");
    expect(businessFieldLabel("Nhom")).toBe("Nhóm");
    // Authored wording is never rewritten.
    expect(businessFieldLabel("Đơn vị tính riêng"))
      .toBe("Đơn vị tính riêng");
  });

  it("sample numbers follow field semantics", () => {
    const stt = field("stt", "STT");
    expect([0, 1, 2].map((r) => sampleNumber(stt, r)))
      .toEqual([1, 2, 3]);
    const qty = field("so_luong", "So luong");
    expect(sampleNumber(qty, 0)).toBe(2);
    const total = field("tong_cong", "Tong cong");
    expect(sampleNumber(total, 0)).toBeGreaterThan(100000);
    expect(sampleValue(field("don_vi", "Don vi", "STRING"), 0))
      .toBe("Đơn vị");
  });

  it("zoom ladder lands on 125% both ways", () => {
    expect(nextZoomStep(1, 1)).toBe(1.1);
    expect(nextZoomStep(1.1, 1)).toBe(1.25);
    expect(nextZoomStep(1.25, -1)).toBe(1.1);
    expect(nextZoomStep(0.75, 1)).toBe(0.9);
    expect(nextZoomStep(1.6, 1)).toBe(1.6);
    expect(nextZoomStep(0.5, -1)).toBe(0.5);
    // Fit-zoom values snap to the next standard step.
    expect(nextZoomStep(0.83, 1)).toBe(0.9);
    expect(nextZoomStep(0.83, -1)).toBe(0.75);
  });
});
