import { afterEach, describe, expect, it, vi } from "vitest";
import { createEmptyReport } from "./designerModel";
import {
  fetchPagelessRows, fetchReportDataset, parseReportDefinition,
  parseReportVersions, parseReportWarnings, saveReportDraft,
  renderReport, renderReportWithMeta, ReportApiError,
  validateReport,
} from "./reportApi";

// Integrator 2026-12-25: contract /api/report-templates/*, preview
// that khong gui rows, sample chi o preview/sample.
const identity = { tenant: "default", user: "user-a", groups: "access-design" };

afterEach(() => vi.restoreAllMocks());

describe("reportApi", () => {
  it("preview/print gui definition+parameters, khong rows", async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(new Blob(["%PDF"], { type: "application/pdf" }),
        { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    const def = createEmptyReport("invoice", "Hoa don");
    const blob = await renderReport(identity, "preview", def);
    expect(blob.type).toContain("pdf");
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe("/api/report-templates/preview");
    const body = JSON.parse(String(
      (fetchMock.mock.calls[0][1] as RequestInit).body));
    expect(body.definition.key).toBe("invoice");
    expect(body.parameters).toEqual({});
    expect(body.rows).toBeUndefined();
    await renderReport(identity, "print", def);
    expect(String(fetchMock.mock.calls[1][0]))
      .toBe("/api/report-templates/print");
  });

  it("export kem format XLSX", async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(new Blob(["x"]), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    await renderReport(identity, "export",
      createEmptyReport("r", "R"), "XLSX");
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe("/api/report-templates/export");
    const body = JSON.parse(String(
      (fetchMock.mock.calls[0][1] as RequestInit).body));
    expect(body.format).toBe("XLSX");
  });

  it("sample gui rows, validate/datasets dung duong", async () => {
    const fetchMock = vi.fn(async (url: string, _init?: RequestInit) =>
      String(url).includes("/validate")
        ? new Response(JSON.stringify({ valid: true, errors: [] }),
          { status: 200, headers: { "Content-Type": "application/json" } })
        : String(url).includes("/datasets/")
          ? new Response(JSON.stringify({ fields: [
            { key: "customer", label: "Khach", type: "STRING",
              sensitive: false, masked: false }] }),
            { status: 200,
              headers: { "Content-Type": "application/json" } })
          : new Response(new Blob(["%PDF"]), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    const def = createEmptyReport("invoice", "Hoa don");
    await renderReport(identity, "preview/sample", def, "PDF", {},
      [{ customer: "A" }]);
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe("/api/report-templates/preview/sample");
    const body = JSON.parse(String(
      (fetchMock.mock.calls[0][1] as RequestInit).body));
    expect(body.rows).toEqual([{ customer: "A" }]);
    const checked = await validateReport(identity, def);
    expect(checked.valid).toBe(true);
    expect(String(fetchMock.mock.calls[1][0]))
      .toBe("/api/report-templates/validate");
    const fields = await fetchReportDataset(identity, "invoice");
    expect(fields[0].key).toBe("customer");
    expect(String(fetchMock.mock.calls[2][0]))
      .toBe("/api/report-templates/datasets/invoice");
  });

  it("X-Report-Mode sample duoc doc thanh nhan mau", async () => {
    vi.stubGlobal("fetch", vi.fn(async () =>
      new Response(new Blob(["%PDF"]), { status: 200, headers: {
        "X-Report-Mode": "sample", "X-Report-Sample": "true",
        "X-Report-Rows": "3", "X-Report-Truncated": "false",
      } })));
    const result = await renderReportWithMeta(
      identity, "preview", createEmptyReport("r", "R"));
    expect(result.mode).toBe("sample");
    expect(result.sample).toBe(true);
    expect(result.rowCount).toBe(3);
    expect(result.truncated).toBe(false);
  });

  it("pageless rows: cursor/search/sort/totals, khong rows", async () => {
    const fetchMock = vi.fn(async (_url: string,
      _init?: RequestInit) => new Response(JSON.stringify({
        mode: "real",
        rows: [{ __rowId: "id-1", customer: "Khách A",
          amount: "1000", salary: null }],
        nextCursor: "cursor-2", totalCount: 5,
        maskedFields: ["salary"],
        totals: { amount: "15000", salary: null },
        totalsTruncated: false,
      }), { status: 200,
        headers: { "Content-Type": "application/json" } }));
    vi.stubGlobal("fetch", fetchMock);
    const page = await fetchPagelessRows(identity,
      createEmptyReport("invoice", "Hoa don"), { minAmount: 2000 },
      { cursor: null, pageSize: 200, search: "Khách",
        sort: { field: "amount", direction: "DESC" },
        includeTotals: true });
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe("/api/report-templates/pageless/rows");
    const body = JSON.parse(String(
      (fetchMock.mock.calls[0][1] as RequestInit).body));
    expect(body.rows).toBeUndefined();
    expect(body.search).toBe("Khách");
    expect(body.sort).toEqual(
      { field: "amount", direction: "DESC" });
    expect(body.includeTotals).toBe(true);
    expect(page.totalCount).toBe(5);
    expect(page.nextCursor).toBe("cursor-2");
    expect(page.maskedFields).toEqual(["salary"]);
    expect(page.totals.amount).toBe("15000");
  });

  it("pageless 403 giu status de fallback mau", async () => {
    vi.stubGlobal("fetch", vi.fn(async () =>
      new Response(JSON.stringify({
        errorCode: "REPORT_REFUSED",
        message: "Không có quyền xuất dữ liệu",
      }), { status: 403,
        headers: { "Content-Type": "application/json" } })));
    const error = await fetchPagelessRows(identity,
      createEmptyReport("invoice", "Hoa don"), {}, {})
      .catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ReportApiError);
    expect((error as ReportApiError).status).toBe(403);
  });

  it("parse definition hop le / hong", () => {
    const def = createEmptyReport("invoice", "Hoa don");
    expect(parseReportDefinition(JSON.stringify(def), "x", "X")?.key)
      .toBe("invoice");
    expect(parseReportDefinition("{hong", "x", "X")).toBeNull();
    expect(parseReportDefinition("{\"schemaVersion\":2}", "x", "X"))
      .toBeNull();
    expect(parseReportDefinition(null, "x", "X")).toBeNull();
  });
});

describe("parseReportVersions", () => {
  it("keeps well-formed versions, drops malformed entries", () => {
    expect(parseReportVersions({ versions: [
      { version: 2, status: "published" },
      { version: "3", status: "draft" },
      null, { status: "draft" }, { version: 1 },
    ] })).toEqual([
      { version: 2, status: "published" }, { version: 1, status: "" },
    ]);
    expect(parseReportVersions(null)).toEqual([]);
    expect(parseReportVersions({})).toEqual([]);
  });
});

describe("S12 warnings in save/validate responses", () => {
  it("parseReportWarnings drops malformed entries", () => {
    expect(parseReportWarnings({ warnings: [
      { code: "REPORT_ENGINE_MIXED", path: "$.bands",
        message: "mixed" },
      { path: "$.bands" },
      "junk",
    ] })).toEqual([{
      code: "REPORT_ENGINE_MIXED", path: "$.bands",
      message: "mixed",
    }]);
    expect(parseReportWarnings({})).toEqual([]);
    expect(parseReportWarnings(null)).toEqual([]);
  });

  it("saveReportDraft returns server warnings", async () => {
    const fetchMock = vi.fn(async () =>
      new Response(JSON.stringify({
        version: 2, status: "draft",
        warnings: [{ code: "REPORT_ENGINE_DEPRECATED",
          path: "$.bands[0].elements[0].table.engine",
          message: "deprecated" }],
      }), { status: 200,
        headers: { "Content-Type": "application/json" } }));
    vi.stubGlobal("fetch", fetchMock);
    const saved = await saveReportDraft(identity,
      createEmptyReport("invoice", "Hoa don"));
    expect(saved.version).toBe(2);
    expect(saved.warnings.map((warning) => warning.code))
      .toEqual(["REPORT_ENGINE_DEPRECATED"]);
  });
});
