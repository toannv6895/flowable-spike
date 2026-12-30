import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
const rd = readFileSync(new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
describe("teamF lot5", () => {
  it("pageless toggle defaults on like ensurePagelessView (C7-F9)", () => {
    expect(rd).toContain("value.views?.pageless?.enabled ?? true");
  });
});
