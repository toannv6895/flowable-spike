import { Identity } from "../api/types";
import { sanitizeApiErrorMessage } from "../api/errorSanitize";
import { identityHeaders } from "../formspike/api";
import type { ReportDefinition } from "./reportTypes";
import type { ReportExportFormat } from "./ReportDesigner";

/**
 * Render client: POST /api/design/reports/preview|export with the
 * definition only. Rows are resolved server-side under the caller's
 * tenant/RBAC/ABAC; the client never sends data rows.
 */

export async function renderReport(
  identity: Identity,
  action: "preview" | "print" | "export",
  definition: ReportDefinition,
  format: ReportExportFormat = "PDF",
): Promise<Blob> {
  let response: Response;
  try {
    response = await fetch(`/api/design/reports/${action}`, {
      method: "POST",
      credentials: "same-origin",
      headers: {
        ...identityHeaders(identity),
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        definition,
        parameters: {},
        ...(action === "export" ? { format } : {}),
      }),
    });
  } catch {
    throw new Error(sanitizeApiErrorMessage("", 0));
  }
  if (!response.ok) {
    const text = await response.text().catch(() => "");
    let raw = text;
    try {
      const body = JSON.parse(text) as { message?: string };
      raw = body.message ?? text;
    } catch { /* plain text/HTML: sanitize by status */ }
    const safe = sanitizeApiErrorMessage(raw, response.status);
    if (raw && raw !== safe) {
      console.debug("[report-render]", response.status, raw);
    }
    throw new Error(safe);
  }
  return response.blob();
}

export function parseReportDefinition(
  text: string | null | undefined,
  key: string,
  name: string,
): ReportDefinition | null {
  if (!text?.trim()) return null;
  try {
    const parsed = JSON.parse(text) as Partial<ReportDefinition>;
    if (parsed.schemaVersion !== 1 || !Array.isArray(parsed.bands)
      || !parsed.page || !parsed.dataset
      || !Array.isArray(parsed.dataset.fields)) {
      return null;
    }
    return {
      ...(parsed as ReportDefinition),
      key: parsed.key || key,
      name: parsed.name || name,
    };
  } catch {
    return null;
  }
}

export function downloadBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** In PDF blob qua iframe an; trinh duyet chan thi mo tab moi. */
export function printBlob(blob: Blob): void {
  const url = URL.createObjectURL(blob);
  const frame = document.createElement("iframe");
  frame.style.display = "none";
  frame.src = url;
  frame.onload = () => {
    try {
      frame.contentWindow?.focus();
      frame.contentWindow?.print();
    } catch {
      window.open(url, "_blank", "noopener");
    }
    window.setTimeout(() => {
      frame.remove();
      URL.revokeObjectURL(url);
    }, 60000);
  };
  document.body.appendChild(frame);
}
