import { fetchWithTimeout } from '../api/http';
import { Identity } from "../api/types";
import { sanitizeApiErrorMessage } from "../api/errorSanitize";
import { identityHeaders } from "../formspike/api";
import type { ReportDefinition } from "./reportTypes";
import type { ReportAclEntry } from "./designerModel";
import type {
  PagelessFeedPage, PagelessFeedRequest,
} from "./pagelessWindow";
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

/** Loi API kem HTTP status de UI phan biet 403 (thieu quyen
 * EXPORT -> fallback mau co nhan) voi loi khac. */
export class ReportApiError extends Error {
  readonly status: number;
  constructor(message: string, status: number) {
    super(message);
    this.status = status;
  }
}

async function reportFetch(
  identity: Identity,
  path: string,
  init: RequestInit,
): Promise<Response> {
  let response: Response;
  try {
    response = await fetchWithTimeout(`/api/report-templates${path}`, {
      credentials: "same-origin",
      headers: {
        ...identityHeaders(identity),
        "Content-Type": "application/json",
      },
      ...init,
    });
  } catch {
    throw new ReportApiError(sanitizeApiErrorMessage("", 0), 0);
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
    throw new ReportApiError(safe, response.status);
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

/**
 * Mot trang Pageless du lieu that: POST /pageless/rows (RBAC
 * report:report:export + grant EXPORT tren nguon o server).
 * Client khong gui rows; cursor/search/sort/totals deu server.
 * Thieu quyen thi server 403 (ReportApiError.status) de viewer
 * fallback mau co nhan ro.
 */
export async function fetchPagelessRows(
  identity: Identity,
  definition: ReportDefinition,
  parameters: Record<string, unknown>,
  request: PagelessFeedRequest,
): Promise<PagelessFeedPage> {
  const response = await reportFetch(identity, "/pageless/rows", {
    method: "POST",
    body: JSON.stringify({
      definition,
      parameters,
      cursor: request.cursor ?? null,
      pageSize: request.pageSize ?? 200,
      search: request.search ?? "",
      sort: request.sort ?? null,
      includeTotals: request.includeTotals ?? false,
      tableQueries: request.tableQueries ?? {},
    }),
  });
  const body = await response.json() as Partial<PagelessFeedPage>;
  return {
    mode: body.mode ?? "real",
    rows: body.rows ?? [],
    nextCursor: body.nextCursor ?? null,
    totalCount: body.totalCount ?? 0,
    maskedFields: body.maskedFields ?? [],
    totals: body.totals ?? {},
    totalsTruncated: body.totalsTruncated ?? false,
    tableRows: body.tableRows ?? {},
  };
}

export type ReportValidationIssue = {
  code: string;
  path: string;
  message: string;
};

/** Parse S12 non-blocking findings defensively: malformed
 *  entries are dropped, never shown as fake warnings. */
export function parseReportWarnings(
  body: unknown,
): ReportValidationIssue[] {
  const warnings = (body as { warnings?: unknown })?.warnings;
  if (!Array.isArray(warnings)) return [];
  return warnings.flatMap((w) => {
    const item = w as { code?: unknown; path?: unknown;
      message?: unknown };
    return typeof item?.code === "string"
      ? [{ code: item.code,
          path: typeof item.path === "string" ? item.path : "",
          message: typeof item.message === "string"
            ? item.message : "" }]
      : [];
  });
}

export type ReportSaveResult = {
  version?: number;
  status?: string;
  contentHash?: string;
  warnings: ReportValidationIssue[];
};

/** Draft/publish lifecycle in the report store: designer save
 *  syncs the draft here so render-by-key/subreport see the same
 *  definition the designer saved; publish stamps a version.
 *  Both return the server's S12 warnings (mixed/deprecated
 *  table engine) so the override is shown, never silent. */
export async function saveReportDraft(
  identity: Identity, definition: ReportDefinition,
  expectedContentHash?: string | null,
): Promise<ReportSaveResult> {
  const response = await reportFetch(identity,
    `/definitions/${encodeURIComponent(definition.key)}/draft`, {
      method: "PUT",
      body: JSON.stringify({
        definition: expectedContentHash
          ? { ...definition, expectedContentHash }
          : definition,
      }),
    });
  const body = await response.json() as {
    version?: number; status?: string; contentHash?: string };
  return { ...body, warnings: parseReportWarnings(body) };
}

export async function publishReport(
  identity: Identity, key: string,
): Promise<ReportSaveResult> {
  const response = await reportFetch(identity,
    `/definitions/${encodeURIComponent(key)}/publish`, {
      method: "POST", body: "{}",
    });
  const body = await response.json() as {
    version?: number; status?: string };
  return { ...body, warnings: parseReportWarnings(body) };
}

/** Stored per-report ACL. The definition's permissions block is
 *  metadata only; this store is what the server enforces.
 *  Replace is tenant-admin only server-side. */
export async function fetchReportAcl(
  identity: Identity, key: string,
): Promise<ReportAclEntry[]> {
  const response = await reportFetch(identity,
    `/definitions/${encodeURIComponent(key)}/acl`,
    { method: "GET" });
  const body = await response.json() as {
    entries?: ReportAclEntry[];
  };
  return Array.isArray(body.entries) ? body.entries : [];
}

export async function replaceReportAcl(
  identity: Identity, key: string, entries: ReportAclEntry[],
): Promise<ReportAclEntry[]> {
  const response = await reportFetch(identity,
    `/definitions/${encodeURIComponent(key)}/acl`, {
      method: "PUT", body: JSON.stringify({ entries }),
    });
  const body = await response.json() as {
    entries?: ReportAclEntry[];
  };
  return Array.isArray(body.entries) ? body.entries : entries;
}

export type ReportVersionInfo = {
  version: number; status: string; contentHash?: string;
};

/** Parse the versions payload defensively: malformed entries are
 *  dropped, never rendered as fake history. */
export function parseReportVersions(body: unknown): ReportVersionInfo[] {
  const versions = (body as { versions?: unknown })?.versions;
  if (!Array.isArray(versions)) return [];
  return versions.flatMap((v) => {
    const item = v as {
      version?: unknown; status?: unknown; contentHash?: unknown };
    return typeof item?.version === "number"
      ? [{ version: item.version,
          status: typeof item.status === "string" ? item.status : "",
          ...(typeof item.contentHash === "string"
            ? { contentHash: item.contentHash } : {}) }]
      : [];
  });
}

export async function fetchReportVersions(
  identity: Identity, key: string,
): Promise<ReportVersionInfo[]> {
  try {
    const response = await reportFetch(identity,
      `/definitions/${encodeURIComponent(key)}/versions`,
      { method: "GET" });
    return parseReportVersions(await response.json());
  } catch (e) {
    // A report never saved into the report store has no versions
    // yet (server 404/422), which is an empty history, not an error.
    if (e instanceof ReportApiError
      && (e.status === 404 || e.status === 422)) return [];
    throw e;
  }
}

export async function validateReport(
  identity: Identity,
  definition: ReportDefinition,
): Promise<{ valid: boolean; errors: ReportValidationIssue[];
  warnings: ReportValidationIssue[] }> {
  const response = await reportFetch(identity, "/validate", {
    method: "POST",
    body: JSON.stringify({ definition }),
  });
  const body = await response.json() as {
    valid: boolean; errors: ReportValidationIssue[];
  };
  return { ...body, warnings: parseReportWarnings(body) };
}

export type ReportDatasetField = {
  key: string;
  label: string;
  type: string;
  sensitive: boolean;
  masked: boolean;
  sortable?: boolean;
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

/** Designer JRXML file (embeds definition + schema; server
 *  gates it like every export: dataset EXPORT + ACL + tenant). */
export type ReportJrxmlExport = {
  jrxml: string;
  losses: string[];
};

export async function exportReportJrxml(
  identity: Identity, definition: ReportDefinition,
): Promise<ReportJrxmlExport> {
  const response = await reportFetch(identity, "/jrxml/export", {
    method: "POST",
    body: JSON.stringify({ definition, reportKey: definition.key }),
  });
  // Robert-3: server declares export losses in a header;
  // surface them in the designer, never drop silently.
  let losses: string[] = [];
  const encoded = response.headers.get("X-Report-Jrxml-Losses");
  if (encoded) {
    try {
      const bytes = Uint8Array.from(atob(encoded),
        (c) => c.charCodeAt(0));
      const parsed = JSON.parse(
        new TextDecoder().decode(bytes)) as unknown;
      if (Array.isArray(parsed)) {
        losses = parsed.filter(
          (item): item is string => typeof item === "string");
      }
    } catch {
      losses = [];
    }
  }
  return { jrxml: await response.text(), losses };
}

export type ReportJrxmlImport = {
  definition: ReportDefinition | null;
  inventory: Record<string, unknown>;
  losses: string[];
  findings: string[];
};

/** Admin JRXML import preview: inventory/loss/findings, plus the
 *  embedded canonical definition when the file came from here. */
export async function importReportJrxml(
  identity: Identity, jrxml: string,
): Promise<ReportJrxmlImport> {
  const response = await reportFetch(identity, "/jrxml/import", {
    method: "POST", body: JSON.stringify({ jrxml }),
  });
  const body = await response.json() as Partial<ReportJrxmlImport>;
  return {
    definition: body.definition ?? null,
    inventory: body.inventory ?? {},
    losses: body.losses ?? [],
    findings: body.findings ?? [],
  };
}

/** SPI descriptors for the palette (parity28-d D5): server
 *  returns tenant-visible descriptors; palette shows approved. */
export async function fetchSpiDescriptors(
  identity: Identity,
): Promise<import("./sourcePanelLogic").SpiDescriptor[]> {
  const response = await reportFetch(identity, "/spi/descriptors", {
    method: "GET",
  });
  const body = await response.json() as {
    descriptors?: import("./sourcePanelLogic").SpiDescriptor[];
  };
  return body.descriptors ?? [];
}

/** Source tab validate (parity28-d D4): line-precise errors. */
/** Cross-report shared style (tenant-scoped, versioned). */
export type SharedStyleInfo = {
  key: string; version: number; tenantScope: string;
  label?: string | null;
  props: Record<string, unknown>;
};

export async function fetchSharedStyles(
  identity: Identity,
): Promise<SharedStyleInfo[]> {
  const response = await reportFetch(identity, "/shared-styles", {
    method: "GET",
  });
  const body = await response.json() as {
    styles?: SharedStyleInfo[];
  };
  return body.styles ?? [];
}

export async function publishSharedStyle(
  identity: Identity, key: string, label: string,
  props: Record<string, unknown>,
): Promise<SharedStyleInfo> {
  const response = await reportFetch(identity, "/shared-styles", {
    method: "POST", body: JSON.stringify({ key, label, props }),
  });
  return response.json();
}

/** Tenant-uploaded font (metadata; bytes stay server-side). */
export type TenantFontInfo = {
  key: string; version: number; tenantScope: string;
  familyName: string; format: string; glyphCount: number;
  ref: string;
};

export async function fetchTenantFonts(
  identity: Identity,
): Promise<TenantFontInfo[]> {
  const response = await reportFetch(identity, "/tenant-fonts", {
    method: "GET",
  });
  const body = await response.json() as {
    fonts?: TenantFontInfo[];
  };
  return body.fonts ?? [];
}

export async function uploadTenantFont(
  identity: Identity, key: string, file: File,
): Promise<TenantFontInfo> {
  const bytes = new Uint8Array(await file.arrayBuffer());
  let binary = "";
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode(
      ...bytes.subarray(i, i + 0x8000));
  }
  const response = await reportFetch(identity, "/tenant-fonts", {
    method: "POST",
    body: JSON.stringify({
      key, contentBase64: btoa(binary),
    }),
  });
  return response.json();
}

export async function validateReportSource(
  identity: Identity, text: string,
): Promise<{
  valid: boolean;
  errors: import("./sourcePanelLogic").SourceError[];
  contentHash: string | null;
}> {
  const response = await reportFetch(identity, "/source/validate", {
    method: "POST", body: JSON.stringify({ text }),
  });
  return response.json();
}

/** Source tab apply with H-9 overwrite confirmation flag. */
export async function applyReportSource(
  identity: Identity, text: string,
  currentHash: string | null, confirmOverwrite: boolean,
): Promise<{
  definition: ReportDefinition;
  contentHash: string;
  notes: string[];
}> {
  const response = await reportFetch(identity, "/source/apply", {
    method: "POST",
    body: JSON.stringify({ text, currentHash, confirmOverwrite }),
  });
  return response.json();
}
