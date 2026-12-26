import { describe, expect, it } from "vitest";
import {
  barcodeValue, ean13CheckDigit, safeReportImageSrc,
} from "./reportMediaLogic";

// 1x1 transparent PNG / GIF, minimal JPEG header bytes.
const PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFAAH/q842iQAAAABJRU5ErkJggg==";
const GIF = "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7";
const JPEG = "data:image/jpeg;base64,/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////2wBDAf//////////////////////////////////////////////////////////////////////////////////////wAARCAABAAEDASIAAhEBAxEB/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/xAAUAQEAAAAAAAAAAAAAAAAAAAAA/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAwDAQACEQMRAD8AvwH/2Q==";

describe("safeReportImageSrc (mirror BE ReportImageSource)", () => {
  it("accepts inline png/jpeg/gif with matching magic", () => {
    expect(safeReportImageSrc(PNG)).toBe(PNG);
    expect(safeReportImageSrc(GIF)).toBe(GIF);
    expect(safeReportImageSrc(JPEG)).toBe(JPEG);
  });
  it("never returns a URL/path/blob/svg (SSRF/tracking gate)", () => {
    for (const bad of [
      "https://169.254.169.254/latest/meta-data/",
      "http://internal.example/logo.png",
      "//evil.example/x.png",
      "file:///etc/passwd",
      "blob:https://example/123",
      "data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=",
      "data:image/webp;base64,UklGRg==",
      "javascript:alert(1)",
      "/var/www/logo.png",
      "",
      null,
      42,
    ]) {
      expect(safeReportImageSrc(bad)).toBeUndefined();
    }
  });
  it("rejects mime/magic mismatch and broken base64", () => {
    // PNG bytes declared as jpeg.
    expect(safeReportImageSrc(
      PNG.replace("image/png", "image/jpeg"))).toBeUndefined();
    expect(safeReportImageSrc(
      "data:image/png;base64,!!!not-base64!!!")).toBeUndefined();
    expect(safeReportImageSrc(
      "data:image/png;base64,iVBORw0KGgo")).toBeUndefined();
  });
  it("rejects payloads over the 5 MB cap", () => {
    const big = "data:image/png;base64,iVBORw0KGgo="
      + "A".repeat(7_200_000);
    expect(safeReportImageSrc(big)).toBeUndefined();
  });
});

describe("barcodeValue (mirror BE ReportBarcodeRenderer)", () => {
  it("CODE128 trims and rejects non-ASCII/control", () => {
    expect(barcodeValue(" HD-2026/001-A ", "CODE128"))
      .toEqual({ ok: true, text: "HD-2026/001-A" });
    expect(barcodeValue("Hóa đơn", "CODE128"))
      .toEqual({ ok: false, reason: "charset" });
    expect(barcodeValue("a\u0001b", "CODE128").ok).toBe(false);
  });
  it("EAN13 completes 12 digits and verifies 13", () => {
    expect(ean13CheckDigit("590123412345")).toBe(7);
    expect(barcodeValue("590123412345", "EAN13"))
      .toEqual({ ok: true, text: "5901234123457" });
    expect(barcodeValue("5901234123457", "EAN13").ok).toBe(true);
    expect(barcodeValue("5901234123458", "EAN13"))
      .toEqual({ ok: false, reason: "ean13" });
    expect(barcodeValue("12345", "EAN13").ok).toBe(false);
  });
  it("QR accepts unicode, empty/too-long rejected for all", () => {
    expect(barcodeValue("Hóa đơn HD-1", "QR").ok).toBe(true);
    expect(barcodeValue("  ", "QR"))
      .toEqual({ ok: false, reason: "empty" });
    expect(barcodeValue(null, "CODE128").ok).toBe(false);
    expect(barcodeValue("x".repeat(2001), "QR"))
      .toEqual({ ok: false, reason: "tooLong" });
  });
});
