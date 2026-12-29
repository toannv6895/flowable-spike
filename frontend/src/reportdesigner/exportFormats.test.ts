import { afterEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import {
  EXPORT_FORMATS, EXPORT_LABEL, exportExtension, exportLabel,
} from "./designerUi";
import { createEmptyReport } from "./designerModel";
import { renderReport } from "./reportApi";

// MISSING-A: RTF/TEXT/ODT/PPTX offered in the designer export
// dialog, sent verbatim to /export, downloaded with the real
// file extension (TEXT -> .txt). Server grant/gate is covered by
// ReportMissingExportFormatsTest.
const identity = {
  tenant: "default", user: "user-a", groups: "access-design",
};

afterEach(() => vi.restoreAllMocks());

describe("export formats RTF/TEXT/ODT/PPTX", () => {
  it("dialog offers every format with a label", () => {
    expect(EXPORT_FORMATS).toEqual([
      "PDF", "XLSX", "DOCX", "HTML", "CSV", "PNG",
      "RTF", "TEXT", "ODT", "PPTX",
    ]);
    for (const format of EXPORT_FORMATS) {
      expect(exportLabel(format).length).toBeGreaterThan(0);
      expect(EXPORT_LABEL[format]).toBe(exportLabel(format));
    }
    expect(exportLabel("PPTX")).toBe("PowerPoint");
    const tsx = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    for (const format of ["RTF", "TEXT", "ODT", "PPTX"]) {
      expect(tsx).toContain(
        `{ value: "${format}", label: EXPORT_LABEL.${format} }`);
    }
  });

  it("download extension matches the real file type", () => {
    expect(exportExtension("TEXT")).toBe("txt");
    expect(exportExtension("RTF")).toBe("rtf");
    expect(exportExtension("ODT")).toBe("odt");
    expect(exportExtension("PPTX")).toBe("pptx");
    expect(exportExtension("PDF")).toBe("pdf");
    const host = readFileSync(
      "src/reportdesigner/ReportModelEditor.tsx", "utf8");
    expect(host).toContain("exportExtension(format)");
  });

  it("export request carries each new format verbatim", async () => {
    const fetchMock = vi.fn(async (_url: string,
        _init?: RequestInit) =>
      new Response(new Blob(["x"]), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    for (const format of ["RTF", "TEXT", "ODT", "PPTX"] as const) {
      await renderReport(identity, "export",
        createEmptyReport("r", "R"), format);
      const call = fetchMock.mock.calls.at(-1)!;
      expect(String(call[0])).toBe("/api/report-templates/export");
      const body = JSON.parse(String(
        (call[1] as RequestInit).body));
      expect(body.format).toBe(format);
    }
  });
});
