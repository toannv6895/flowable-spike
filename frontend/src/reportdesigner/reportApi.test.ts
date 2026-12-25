import { afterEach, describe, expect, it, vi } from "vitest";
import { createEmptyReport } from "./designerModel";
import { parseReportDefinition, renderReport } from "./reportApi";

// Integrator 2026-12-25: test tu nhanh FE, contract designer
// /api/design/reports/*, client khong gui rows (server resolve).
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
      .toBe("/api/design/reports/preview");
    const body = JSON.parse(String(
      (fetchMock.mock.calls[0][1] as RequestInit).body));
    expect(body.definition.key).toBe("invoice");
    expect(body.parameters).toEqual({});
    expect(body.rows).toBeUndefined();
    await renderReport(identity, "print", def);
    expect(String(fetchMock.mock.calls[1][0]))
      .toBe("/api/design/reports/print");
  });

  it("export kem format XLSX", async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(new Blob(["x"]), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    await renderReport(identity, "export",
      createEmptyReport("r", "R"), "XLSX");
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe("/api/design/reports/export");
    const body = JSON.parse(String(
      (fetchMock.mock.calls[0][1] as RequestInit).body));
    expect(body.format).toBe("XLSX");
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
