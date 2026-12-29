import { useEffect, useRef, useState } from "react";
import { QRCode } from "antd";
import JsBarcode from "jsbarcode";
import {
  barcodeValue, imageObjectFit, imageObjectPosition,
  JSBARCODE_FORMATS, safeReportImageSrc,
  type BarcodeSymbologyName, type ImageSizingMode,
} from "./reportMediaLogic";

/**
 * Real barcode/QR/image rendering for Pageless + designer canvas.
 * Drawing adopted: JsBarcode 3.12.3 (MIT, 1D symbologies SVG, no
 * deps), @zxing/library 0.21.3 (MIT, DataMatrix; lazy chunk so it
 * only loads when a DataMatrix element is on screen — the same
 * ZXing family the print renderer uses, so screen and print
 * encode identically) and antd QRCode (already pinned, SVG).
 * Values pass the
 * reportMedia gates first, so screen and print agree and no URL
 * image is ever fetched. Masked values never reach these
 * components: callers render the masked placeholder instead.
 */

export function ReportBarcode({ value, symbology, showText, label,
  invalidLabel }: {
  value: unknown;
  symbology: BarcodeSymbologyName;
  showText: boolean;
  label: string;
  invalidLabel: string;
}) {
  const ref = useRef<SVGSVGElement>(null);
  const [failed, setFailed] = useState(false);
  const [matrix, setMatrix] = useState<
    { width: number; height: number; cells: boolean[] } | null>(null);
  const normalized = barcodeValue(value, symbology);
  const text = normalized.ok ? normalized.text : null;
  const isDataMatrix = symbology === "DATAMATRIX";
  useEffect(() => {
    setFailed(false);
    setMatrix(null);
    if (!text) return;
    if (isDataMatrix) {
      let live = true;
      // Deep import: the package index re-exports every reader/
      // writer and tree-shaking kept a 416 kB chunk; only the
      // DataMatrix writer (plus its encoder) is needed here.
      Promise.all([
        import("@zxing/library/esm/core/datamatrix/DataMatrixWriter"),
        import("@zxing/library/esm/core/BarcodeFormat"),
      ]).then(([writerModule, formatModule]) => {
        if (!live) return;
        try {
          const bitMatrix = new writerModule.default().encode(
            text, formatModule.default.DATA_MATRIX, 0, 0);
          const cells: boolean[] = [];
          for (let y = 0; y < bitMatrix.getHeight(); y++) {
            for (let x = 0; x < bitMatrix.getWidth(); x++) {
              cells.push(bitMatrix.get(x, y));
            }
          }
          setMatrix({
            width: bitMatrix.getWidth(),
            height: bitMatrix.getHeight(), cells,
          });
        } catch {
          setFailed(true);
        }
      }).catch(() => { if (live) setFailed(true); });
      return () => { live = false; };
    }
    if (!ref.current) return;
    try {
      JsBarcode(ref.current, text, {
        format: JSBARCODE_FORMATS[symbology] ?? "CODE128",
        displayValue: showText,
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
  }, [text, symbology, showText, isDataMatrix]);
  if (!text || failed) {
    return (
      <div className="rd-pl-code rd-pl-code-invalid" role="img"
        aria-label={invalidLabel} data-barcode-invalid={symbology}>
        <span>{invalidLabel}</span>
      </div>
    );
  }
  if (isDataMatrix) {
    return (
      <div className="rd-pl-code" data-barcode={symbology}>
        {matrix ? (
          <svg role="img" aria-label={`${label}: ${text}`}
            viewBox={`-2 -2 ${matrix.width + 4} ${matrix.height + 4}`}
            width={112} height={112}
            style={{ background: "#ffffff" }}>
            {matrix.cells.map((on, i) => on ? (
              <rect key={i} x={i % matrix.width}
                y={Math.floor(i / matrix.width)}
                width={1} height={1} fill="#111111" />
            ) : null)}
          </svg>
        ) : (
          <span className="rd-pl-code-text">{text}</span>
        )}
        {showText && (
          <span className="rd-pl-code-text">{text}</span>
        )}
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
  size = 112 }: {
  value: unknown;
  showText: boolean;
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
    <div className="rd-pl-qr-wrap" data-barcode="QR">
      <QRCode type="svg" value={normalized.text} size={size}
        bordered={false} errorLevel="M"
        aria-label={`${label}: ${normalized.text}`} />
      {showText && (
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
