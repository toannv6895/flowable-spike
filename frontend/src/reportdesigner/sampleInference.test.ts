import { describe, expect, it } from "vitest";
import {
  flattenSampleRows, inferSample, resolveSampleRows,
} from "./sampleInference";

describe("sampleInference", () => {
  it("merges keys and types across rows", () => {
    const result = inferSample(
      {
        data: [
          { tenHang: "Gạch", soLuong: 10, maHang: "00123", ghiChu: null },
          { tenHang: "Xi măng", soLuong: 2.5, maHang: "00456" },
        ],
      },
      "$.data[*]",
    );
    const byId = Object.fromEntries(
      result.fields.map((f) => [f.fieldId, f]),
    );
    expect(result.rowCount).toBe(2);
    expect(byId.soLuong.type).toBe("NUMBER");
    expect(byId.maHang.type).toBe("STRING");
    expect(byId.ghiChu.nullable).toBe(true);
  });

  it("refuses unrestricted rows paths and dangerous keys", () => {
    expect(() => resolveSampleRows({ data: [] }, "$.data[?(@.a>0)]"))
      .toThrow();
    expect(() => inferSample(JSON.parse('[{"__proto__":{"x":1}}]'), "$[*]")).toThrow();
  });

  it("unicode/dot/space keys and late fields keep own values", () => {
    const sample = [
      { "tên hàng": "Gạch", "a.b": 1, "a b": 2, a__b: 3, a: { b: 4 },
        "lương": 9, amstel: "bia" },
      { "tên hàng": "Xi măng", truongMuon: true },
    ];
    const result = inferSample(sample, "$[*]");
    const ids = result.fields.map((f) => f.fieldId);
    expect(new Set(ids).size).toBe(ids.length);
    const flat = flattenSampleRows(
      resolveSampleRows(sample, "$[*]"), result);
    expect(Object.values(flat[0])).toEqual(
      expect.arrayContaining(["Gạch", 1, 2, 3, 4]));
    expect(result.fields[result.fields.length - 1].fieldId)
      .toBe("truongMuon");
    expect(result.fields.find((f) => f.segments[0] === "lương")
      ?.sensitiveHint).toBe(true);
    expect(result.fields.find((f) => f.fieldId === "amstel")
      ?.sensitiveHint).toBe(false);
  });

  it("date+datetime widen, invalid dates stay string", () => {
    const result = inferSample([
      { luc: "2026-01-15", xau: "2026-13-45" },
      { luc: "2026-01-16T09:30:00", xau: "2026-02-01" },
    ], "$[*]");
    const byId = Object.fromEntries(
      result.fields.map((f) => [f.fieldId, f]));
    expect(byId.luc.type).toBe("DATETIME");
    expect(byId.luc.conflict).toBe(false);
    expect(byId.xau.conflict).toBe(true);
  });
});
