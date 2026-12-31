import { describe, expect, it } from "vitest";
import { parseAuthoredNumber } from "./decimal";

/** L36: canonical decimals must never parse as vi-grouped (x100). */
describe("parseAuthoredNumber (L36)", () => {
  it("canonical dot-decimal stays unscaled", () => {
    expect(parseAuthoredNumber("1.5")).toBe(1.5);
    expect(parseAuthoredNumber("0.005")).toBe(0.005);
    expect(parseAuthoredNumber("125500000.50")).toBe(125500000.5);
    expect(parseAuthoredNumber("-2.5")).toBe(-2.5);
  });
  it("vi comma decimal and dot grouping still parse", () => {
    expect(parseAuthoredNumber("1.234,56")).toBe(1234.56);
    expect(parseAuthoredNumber("1,5")).toBe(1.5);
    expect(parseAuthoredNumber("1.234.567")).toBe(1234567);
  });
  it("rejects non-numbers", () => {
    expect(parseAuthoredNumber("")).toBeNull();
    expect(parseAuthoredNumber("abc")).toBeNull();
    expect(parseAuthoredNumber("1.2.3,4,5")).toBeNull();
  });
});
