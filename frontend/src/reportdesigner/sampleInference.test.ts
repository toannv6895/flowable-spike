import { describe, expect, it } from "vitest";
import { inferSample, resolveSampleRows } from "./sampleInference";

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
});
