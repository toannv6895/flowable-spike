/**
 * Pageless/designer media gates, mirroring the server renderers so
 * the screen never shows what print would refuse (or vice versa):
 *  - ReportImageSource (BE): inline data:image/png|jpeg|gif;base64
 *    only, magic bytes must match the declared mime, 5 MB cap.
 *    URL/file/blob/svg values are never fetched or rendered, so a
 *    data row cannot turn the viewer into an SSRF/tracking oracle.
 *  - ReportBarcodeRenderer (BE): CODE128/CODE39/EAN13/EAN8/UPC-A/
 *    UPC-E/ITF/DataMatrix/QR, 2000-char cap, GS1 check digits
 *    completed/verified exactly like the print renderer.
 * Barcode drawing is adopted from JsBarcode (MIT, no deps) for the
 * 1D symbologies and @zxing/library (MIT) for DataMatrix; QR
 * drawing reuses antd QRCode already in the bundle.
 */

export const MAX_REPORT_IMAGE_BYTES = 5 * 1024 * 1024;
export const MAX_BARCODE_VALUE_LENGTH = 2000;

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

export type BarcodeSymbologyName =
  | "CODE128" | "CODE39" | "EAN13" | "EAN8" | "UPCA" | "UPCE"
  | "ITF" | "DATAMATRIX" | "QR";

export type BarcodeValue =
  | { ok: true; text: string }
  | { ok: false; reason: "empty" | "tooLong" | "ean13" | "charset"
      | "digits" };

/** GS1 check digit over the payload (BE normaliseDigits). */
export function gs1CheckDigit(payload: string, firstWeight: 1 | 3): number {
  let sum = 0;
  for (let i = 0; i < payload.length; i++) {
    const weight = i % 2 === 0 ? firstWeight : 4 - firstWeight;
    sum += (payload.charCodeAt(i) - 48) * weight;
  }
  return (10 - (sum % 10)) % 10;
}

/** EAN13 check digit for the first 12 digits (BE normaliseEan13). */
export function ean13CheckDigit(twelve: string): number {
  return gs1CheckDigit(twelve, 1);
}

function gs1Value(
  text: string, payload: number, firstWeight: 1 | 3,
): BarcodeValue {
  const re = new RegExp(`^\\d{${payload},${payload + 1}}$`);
  if (!re.test(text)) return { ok: false, reason: "digits" };
  const check = gs1CheckDigit(text.slice(0, payload), firstWeight);
  if (text.length === payload + 1 && Number(text[payload]) !== check) {
    return { ok: false, reason: "digits" };
  }
  return { ok: true, text: text.slice(0, payload) + check };
}

/** UPC-E check digit via the UPC-A expansion (BE normaliseUpcE). */
export function upcECheckDigit(seven: string): number {
  const ns = seven[0];
  const body = seven.slice(1, 7);
  const last = body[5];
  const expanded = last <= "2"
    ? ns + body.slice(0, 2) + last + "0000" + body.slice(2, 5)
    : last === "3"
      ? ns + body.slice(0, 3) + "00000" + body.slice(3, 5)
      : last === "4"
        ? ns + body.slice(0, 4) + "00000" + body[4]
        : ns + body.slice(0, 5) + "0000" + last;
  return gs1CheckDigit(expanded, 3);
}

const CODE39_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%";

/**
 * Normalises a barcode/QR value exactly like the print renderer:
 * trimmed, length-capped, GS1 check digits completed/verified,
 * CODE39 upper-cased to its alphabet, ITF even digits, DataMatrix
 * Latin-1 only (ZXing limitation, Vietnamese text uses QR).
 */
export function barcodeValue(
  raw: unknown,
  symbology: BarcodeSymbologyName,
): BarcodeValue {
  if (raw == null) return { ok: false, reason: "empty" };
  const text = String(raw).trim();
  if (!text) return { ok: false, reason: "empty" };
  if (text.length > MAX_BARCODE_VALUE_LENGTH) {
    return { ok: false, reason: "tooLong" };
  }
  switch (symbology) {
    case "EAN13": {
      const v = gs1Value(text, 12, 1);
      return v.ok ? v : { ok: false, reason: "ean13" };
    }
    case "EAN8": return gs1Value(text, 7, 3);
    case "UPCA": return gs1Value(text, 11, 3);
    case "UPCE": {
      if (!/^[01]\d{6,7}$/.test(text)) {
        return { ok: false, reason: "digits" };
      }
      const check = upcECheckDigit(text.slice(0, 7));
      if (text.length === 8 && Number(text[7]) !== check) {
        return { ok: false, reason: "digits" };
      }
      return { ok: true, text: text.slice(0, 7) + check };
    }
    case "ITF":
      return /^\d{2,80}$/.test(text) && text.length % 2 === 0
        ? { ok: true, text } : { ok: false, reason: "digits" };
    case "CODE39": {
      const code = text.toUpperCase();
      return code.length <= 80
        && [...code].every((c) => CODE39_CHARS.includes(c))
        ? { ok: true, text: code } : { ok: false, reason: "charset" };
    }
    case "DATAMATRIX":
      return text.length <= 1000
        && [...text].every((c) => c.charCodeAt(0) <= 0xff)
        ? { ok: true, text } : { ok: false, reason: "charset" };
    case "CODE128":
      return /^[\x20-\x7e]+$/.test(text)
        ? { ok: true, text } : { ok: false, reason: "charset" };
    default:
      return { ok: true, text };
  }
}

/** JsBarcode format name per symbology (DataMatrix/QR drawn elsewhere). */
export const JSBARCODE_FORMATS: Record<string, string> = {
  CODE128: "CODE128",
  CODE39: "CODE39",
  EAN13: "EAN13",
  EAN8: "EAN8",
  UPCA: "UPC",
  UPCE: "UPCE",
  ITF: "ITF",
};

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
