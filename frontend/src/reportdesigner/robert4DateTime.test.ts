import { describe, expect, it } from "vitest";
import {
  formatCellValue, formatReportDatePattern, reportDateParts,
} from "./columnLayout";
import { formatPagelessCell } from "./pagelessWindow";
import type { DatasetField } from "./reportTypes";

const dt = { key: "at", label: "At", type: "DATETIME" } as DatasetField;
const date = { key: "d", label: "D", type: "DATE" } as DatasetField;

describe("robert4 datetime/timezone semantics", () => {
  it("instant at midnight boundary converts into report zone", () => {
    expect(reportDateParts("2026-01-01T17:30:00Z")?.d).toBe("02");
    expect(formatPagelessCell(dt, "2026-01-01T17:30:00Z", false, "vi-VN"))
      .toBe("02/01/2026 00:30");
    expect(formatPagelessCell(dt, "2026-01-01T17:30:00Z", false, "vi-VN", "UTC"))
      .toBe("01/01/2026 17:30");
    expect(formatPagelessCell(date, "2026-01-01T19:30:00+02:00", false, "vi-VN"))
      .toBe("02/01/2026");
  });
  it("naive is wall time, DATE is calendar date", () => {
    expect(formatCellValue("dd/MM/yyyy HH:mm", dt, "2026-01-01T00:30:00"))
      .toBe("01/01/2026 00:30");
    expect(formatPagelessCell(date, "2026-01-01", false, "vi-VN"))
      .toBe("01/01/2026");
  });
  it("custom formats honoured, unknown pattern null", () => {
    expect(formatReportDatePattern("dd-MM-yyyy", "2026-01-01T17:30:00Z"))
      .toBe("02-01-2026");
    expect(formatCellValue("HH:mm:ss", dt, "2026-01-01T17:30:00Z"))
      .toBe("00:30:00");
    expect(formatReportDatePattern("QQQQ", "2026-01-01")).toBeNull();
  });
});
