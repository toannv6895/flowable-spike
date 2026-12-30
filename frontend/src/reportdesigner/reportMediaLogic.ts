/**
 * Pageless/designer media gates, mirroring the server renderers so
 * the screen never shows what print would refuse (or vice versa):
 *  - ReportImageSource (BE): inline data:image/png|jpeg|gif;base64
 *    only, magic bytes must match the declared mime, 5 MB cap.
 *    URL/file/blob/svg values are never fetched or rendered, so a
 *    data row cannot turn the viewer into an SSRF/tracking oracle.
 *  - ReportBarcodeRenderer (BE): CODE128/EAN13/QR, 2000-char cap,
 *    EAN13 12 digits get the check digit, 13 are verified.
 * Barcode drawing is adopted from JsBarcode (MIT, no deps);
 * QR drawing reuses antd QRCode already in the bundle.
 */

export const MAX_REPORT_IMAGE_BYTES = 5 * 1024 * 1024;
export const MAX_BARCODE_VALUE_LENGTH = 2000;

/** J-01/J-05b: normalise stored barcode props; legacy reports
 *  without the new keys keep M level and showText caption. */
export function qrErrorLevelOf(
  barcode?: { errorLevel?: string } | null,
): "L" | "M" | "Q" | "H" {
  const level = barcode?.errorLevel;
  return level === "L" || level === "Q" || level === "H"
    ? level : "M";
}
export function captionPositionOf(
  barcode?: { captionPosition?: string; showText?: boolean } | null,
  fallbackShowText = true,
): "BELOW" | "ABOVE" | "NONE" {
  const pos = barcode?.captionPosition;
  if (pos === "ABOVE" || pos === "BELOW" || pos === "NONE") {
    return pos;
  }
  return (barcode?.showText ?? fallbackShowText)
    ? "BELOW" : "NONE";
}

const IMAGE_MIMES = ["image/png", "image/jpeg", "image/gif"] as const;

function sniffMime(bytes: Uint8Array): string | null {
  if (bytes.length >= 8 && bytes[0] === 0x89 && bytes[1] === 0x50
      && bytes[2] === 0x4e && bytes[3] === 0x47) return "image/png";
  if (bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8
      && bytes[2] === 0xff) return "image/jpeg";
  if (bytes.length >= 6 && bytes[0] === 0x47 && bytes[1] === 0x49
      && bytes[2] === 0x46) return "image/gif";
  return null;
}

/**
 * Returns a renderable img src, or undefined when the value is not
 * an inline PNG/JPEG/GIF data URI within the size cap whose magic
 * bytes match the declared mime. Never returns a URL.
 */
export function safeReportImageSrc(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const trimmed = raw.trim();
  const lower = trimmed.toLowerCase();
  const declared = IMAGE_MIMES.find(
    (mime) => lower.startsWith(`data:${mime};base64,`));
  if (!declared) return undefined;
  const payload = trimmed.slice(trimmed.indexOf(",") + 1)
    .replace(/\s/g, "");
  if (!payload || payload.length % 4 !== 0
      || !/^[A-Za-z0-9+/]+={0,2}$/.test(payload)) return undefined;
  const approxBytes = (payload.length / 4) * 3;
  if (approxBytes > MAX_REPORT_IMAGE_BYTES) return undefined;
  let head: string;
  try {
    head = atob(payload.slice(0, 16));
  } catch {
    return undefined;
  }
  const bytes = Uint8Array.from(head, (ch) => ch.charCodeAt(0));
  if (sniffMime(bytes) !== declared) return undefined;
  return trimmed;
}

export type BarcodeValue =
  | { ok: true; text: string }
  | { ok: false; reason: "empty" | "tooLong" | "ean13" | "charset" };

/** EAN13 check digit for the first 12 digits (BE normaliseEan13). */
export function ean13CheckDigit(twelve: string): number {
  let sum = 0;
  for (let i = 0; i < 12; i++) {
    const digit = twelve.charCodeAt(i) - 48;
    sum += i % 2 === 0 ? digit : digit * 3;
  }
  return (10 - (sum % 10)) % 10;
}

/**
 * Normalises a barcode/QR value exactly like the print renderer:
 * trimmed, length-capped, EAN13 completed/verified, CODE128
 * restricted to printable ASCII (ZXing/JsBarcode charset).
 */
export function barcodeValue(
  raw: unknown,
  symbology: "CODE128" | "EAN13" | "QR",
): BarcodeValue {
  if (raw == null) return { ok: false, reason: "empty" };
  const text = String(raw).trim();
  if (!text) return { ok: false, reason: "empty" };
  if (text.length > MAX_BARCODE_VALUE_LENGTH) {
    return { ok: false, reason: "tooLong" };
  }
  if (symbology === "EAN13") {
    if (!/^\d{12,13}$/.test(text)) return { ok: false, reason: "ean13" };
    const check = ean13CheckDigit(text.slice(0, 12));
    if (text.length === 13 && Number(text[12]) !== check) {
      return { ok: false, reason: "ean13" };
    }
    return { ok: true, text: text.slice(0, 12) + check };
  }
  if (symbology === "CODE128" && !/^[\x20-\x7e]+$/.test(text)) {
    return { ok: false, reason: "charset" };
  }
  return { ok: true, text };
}

/** Paired C5 F-C5-1: CSS mirror of the Jasper scale modes so
 * canvas, Pageless and print agree on the same frame. */
export type ImageSizingMode =
  | "FIT" | "FIT_PROPORTIONAL" | "STRETCH" | "CLIP";

export function imageObjectFit(
  sizing: ImageSizingMode | undefined,
): "contain" | "cover" | "fill" | "none" {
  switch (sizing) {
    case "FIT": return "cover";
    case "STRETCH": return "fill";
    case "CLIP": return "none";
    default: return "contain";
  }
}

export function imageObjectPosition(
  alignH: "LEFT" | "CENTER" | "RIGHT" | undefined,
  alignV: "TOP" | "MIDDLE" | "BOTTOM" | undefined,
): string {
  const x = alignH === "LEFT" ? "left"
    : alignH === "RIGHT" ? "right" : "center";
  const y = alignV === "TOP" ? "top"
    : alignV === "BOTTOM" ? "bottom" : "center";
  return `${x} ${y}`;
}

/** Keep-ratio is derived from sizing (single source of truth):
 * every mode except STRETCH preserves the image ratio. */
export function imageKeepRatio(
  sizing: ImageSizingMode | undefined,
): boolean {
  return sizing !== "STRETCH";
}
