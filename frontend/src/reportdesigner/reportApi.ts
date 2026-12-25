import { Identity } from "../api/types";
import { sanitizeApiErrorMessage } from "../api/errorSanitize";
import { identityHeaders } from "../formspike/api";
import type { ReportDefinition } from "./reportTypes";
import type { ReportExportFormat } from "./ReportDesigner";

/**
 * Render client tren prefix rieng /api/report-templates (RBAC
 * report:report:view/update/export o server):
 * - preview: du lieu that, quyen view, client khong gui rows.
 * - preview/sample: rows mau khi chua chon nguon, quyen update;
 *   print/export tu choi sample o server.
 * - print/export: quyen export + grant EXPORT tren nguon du lieu.
 * - validate: quyen update; datasets: quyen view, field server suy
 *   sensitive/masked tu record type.
 */

export type ReportRenderAction =
  | "preview" | "preview/sample" | "print" | "export";

async function reportFetch(
  identity: Identity,
  path: string,
  init: RequestInit,
): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(`/api/report-templates${path}`, {
      credentials: "same-origin",
      headers: {
        ...identityHeaders(identity),
        "Content-Type": "application/json",
      },
      ...init,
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
  return response;
}

export type ReportRenderResult = {
  blob: Blob;
  /** X-Report-Mode from the server: "sample" when the preview fell
   * back to synthetic rows; the UI must label it as sample data. */
  mode: string | null;
  sample: boolean;
  rowCount: number | null;
  truncated: boolean;
};

export async function renderReportWithMeta(
  identity: Identity,
  action: ReportRenderAction,
  definition: ReportDefinition,
  format: ReportExportFormat = "PDF",
  parameters: Record<string, unknown> = {},
  sampleRows?: Record<string, unknown>[],
): Promise<ReportRenderResult> {
  const response = await reportFetch(identity, `/${action}`, {
    method: "POST",
    body: JSON.stringify({
      definition,
      parameters,
      ...(action === "export" ? { format } : {}),
      ...(action === "preview/sample"
        ? { rows: sampleRows ?? [] } : {}),
    }),
  });
  const rows = response.headers.get("X-Report-Rows");
  return {
    blob: await response.blob(),
    mode: response.headers.get("X-Report-Mode"),
    sample: response.headers.get("X-Report-Sample") === "true"
      || response.headers.get("X-Report-Mode") === "sample",
    rowCount: rows == null ? null : Number(rows),
    truncated: response.headers.get("X-Report-Truncated") === "true",
  };
}

export async function renderReport(
  identity: Identity,
  action: ReportRenderAction,
  definition: ReportDefinition,
  format: ReportExportFormat = "PDF",
  parameters: Record<string, unknown> = {},
  sampleRows?: Record<string, unknown>[],
): Promise<Blob> {
  const result = await renderReportWithMeta(
    identity, action, definition, format, parameters, sampleRows);
  return result.blob;
}

export type ReportValidationIssue = {
  code: string;
  path: string;
  message: string;
};

export async function validateReport(
  identity: Identity,
  definition: ReportDefinition,
): Promise<{ valid: boolean; errors: ReportValidationIssue[] }> {
  const response = await reportFetch(identity, "/validate", {
    method: "POST",
    body: JSON.stringify({ definition }),
  });
  return response.json() as Promise<{
    valid: boolean; errors: ReportValidationIssue[];
  }>;
}

export type ReportDatasetField = {
  key: string;
  label: string;
  type: string;
  sensitive: boolean;
  masked: boolean;
};

export async function fetchReportDataset(
  identity: Identity,
  sourceKey: string,
): Promise<ReportDatasetField[]> {
  const response = await reportFetch(
    identity,
    `/datasets/${encodeURIComponent(sourceKey)}`,
    { method: "GET" });
  const body = await response.json() as {
    fields?: ReportDatasetField[];
  };
  return body.fields ?? [];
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
