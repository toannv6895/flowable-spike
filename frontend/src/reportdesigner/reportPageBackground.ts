import type { CSSProperties } from "react";
import type { ReportDefinition } from "./reportTypes";

/** Page background pattern (G2-D case15): printed e-invoice forms
 * carry a guilloche security pattern + frame behind the content.
 * The PDF/print side generates the same geometry as vector
 * ellipses in the Jasper background band
 * (ReportPageBackground.java); canvas and pageless preview use
 * CSS gradients so what the author sees matches the export. */
export const PAGE_BACKGROUND_DEFAULT_COLOR = "#7fb3d9";

export function isGuillochePage(
  page: ReportDefinition["page"] | undefined,
): boolean {
  return page?.backgroundPattern === "GUILLOCHE";
}

export function pageBackgroundColor(
  page: ReportDefinition["page"] | undefined,
): string {
  const raw = page?.backgroundPatternColor;
  return raw && /^#[0-9a-fA-F]{6}$/.test(raw)
    ? raw : PAGE_BACKGROUND_DEFAULT_COLOR;
}

function blend(hex: string, towardWhite: number): string {
  const n = parseInt(hex.slice(1), 16);
  const ch = (v: number) => Math.round(v + (255 - v) * towardWhite);
  return `rgb(${ch(n >> 16)}, ${ch((n >> 8) & 255)}, ${ch(n & 255)})`;
}

/** Sheet style for canvas/pageless when the pattern is on. */
export function guillocheSheetStyle(
  page: ReportDefinition["page"] | undefined,
): CSSProperties | undefined {
  if (!isGuillochePage(page)) return undefined;
  const base = pageBackgroundColor(page);
  const weave = blend(base, 0.45);
  const faint = blend(base, 0.68);
  return {
    backgroundImage: [
      `repeating-radial-gradient(circle at 50% 42%, transparent 0 13px, ${faint} 13px 14px, transparent 14px 27px)`,
      `repeating-radial-gradient(circle at 18% 18%, transparent 0 9px, ${faint} 9px 10px, transparent 10px 19px)`,
      `repeating-radial-gradient(circle at 82% 82%, transparent 0 9px, ${faint} 9px 10px, transparent 10px 19px)`,
      `radial-gradient(circle at 50% 42%, ${blend(base, 0.88)} 0, transparent 62%)`,
    ].join(", "),
    boxShadow: `inset 0 0 0 2px ${weave}, inset 0 0 0 5px #fff, inset 0 0 0 6px ${weave}, 0 2px 12px rgba(36, 49, 58, .14)`,
  };
}
