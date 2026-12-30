import { useEffect, useRef, useState } from "react";
import { QRCode } from "antd";
import JsBarcode from "jsbarcode";
import {
  barcodeValue, imageObjectFit, imageObjectPosition,
  safeReportImageSrc, type ImageSizingMode,
} from "./reportMediaLogic";

/**
 * Real barcode/QR/image rendering for Pageless + designer canvas.
 * Drawing adopted: JsBarcode 3.12.3 (MIT, CODE128/EAN13 SVG, no
 * deps) and antd QRCode (already pinned, SVG). Values pass the
 * reportMedia gates first, so screen and print agree and no URL
 * image is ever fetched. Masked values never reach these
 * components: callers render the masked placeholder instead.
 */

export function ReportBarcode({ value, symbology, showText, label,
  invalidLabel, captionPosition }: {
  value: unknown;
  symbology: "CODE128" | "EAN13";
  showText: boolean;
  captionPosition?: "BELOW" | "ABOVE" | "NONE";
  label: string;
  invalidLabel: string;
}) {
  const ref = useRef<SVGSVGElement>(null);
  const [failed, setFailed] = useState(false);
  const normalized = barcodeValue(value, symbology);
  const text = normalized.ok ? normalized.text : null;
  useEffect(() => {
    setFailed(false);
    if (!text || !ref.current) return;
    try {
      JsBarcode(ref.current, text, {
        format: symbology,
        displayValue: captionPosition
          ? captionPosition !== "NONE" : showText,
        textPosition: captionPosition === "ABOVE"
          ? "top" : "bottom",
        width: 2,
        height: 44,
        margin: 4,
        fontSize: 13,
        background: "#ffffff",
        lineColor: "#111111",
      });
    } catch {
      setFailed(true);
    }
  }, [text, symbology, showText, captionPosition]);
  if (!text || failed) {
    return (
      <div className="rd-pl-code rd-pl-code-invalid" role="img"
        aria-label={invalidLabel} data-barcode-invalid={symbology}>
        <span>{invalidLabel}</span>
      </div>
    );
  }
  return (
    <div className="rd-pl-code" data-barcode={symbology}>
      <svg ref={ref} role="img"
        aria-label={`${label}: ${text}`} />
    </div>
  );
}

export function ReportQrCode({ value, showText, label, invalidLabel,
  size = 112, errorLevel = "M", captionPosition }: {
  value: unknown;
  showText: boolean;
  errorLevel?: "L" | "M" | "Q" | "H";
  captionPosition?: "BELOW" | "ABOVE" | "NONE";
  label: string;
  invalidLabel: string;
  size?: number;
}) {
  const normalized = barcodeValue(value, "QR");
  if (!normalized.ok) {
    return (
      <div className="rd-pl-code rd-pl-code-invalid" role="img"
        aria-label={invalidLabel} data-barcode-invalid="QR">
        <span>{invalidLabel}</span>
      </div>
    );
  }
  return (
    <div className="rd-pl-qr-wrap" data-barcode="QR"
      data-qr-error-level={errorLevel}
      data-caption-position={captionPosition
        ?? (showText ? "BELOW" : "NONE")}>
      {(captionPosition === "ABOVE") && (
        <span className="rd-pl-code-text">{normalized.text}</span>
      )}
      <QRCode type="svg" value={normalized.text} size={size}
        bordered={false} errorLevel={errorLevel}
        aria-label={`${label}: ${normalized.text}`} />
      {(captionPosition ? captionPosition === "BELOW" : showText) && (
        <span className="rd-pl-code-text">{normalized.text}</span>
      )}
    </div>
  );
}

export function ReportImage({ value, label, fallback, sizing,
  alignH, alignV, altText }: {
  value: unknown;
  label: string;
  fallback: React.ReactNode;
  sizing?: ImageSizingMode;
  alignH?: "LEFT" | "CENTER" | "RIGHT";
  alignV?: "TOP" | "MIDDLE" | "BOTTOM";
  altText?: string;
}) {
  const src = safeReportImageSrc(value);
  if (!src) return <>{fallback}</>;
  return <img className="rd-pl-img" src={src}
    alt={altText?.trim() ? altText : label}
    data-report-image="inline"
    data-image-sizing={sizing ?? "FIT_PROPORTIONAL"}
    style={{
      objectFit: imageObjectFit(sizing),
      objectPosition: imageObjectPosition(alignH, alignV),
    }} />;
}
