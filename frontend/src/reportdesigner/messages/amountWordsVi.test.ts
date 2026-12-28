import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { amountWordsVi } from "./amountWordsVi";

/** S14: FE preview must read the shared fixture exactly like the
 * BE runtime (ReportMath.amountWordsVi) — one oracle, two readers. */
const fixture = JSON.parse(readFileSync(
  new URL("./amountWordsVi.fixture.json", import.meta.url), "utf8",
)) as { cases: { value: number; words: string }[] };

describe("amountWordsVi shared fixture (S14)", () => {
  it("matches every shared case", () => {
    expect(fixture.cases.length).toBeGreaterThanOrEqual(25);
    for (const c of fixture.cases) {
      expect(amountWordsVi(c.value), String(c.value)).toBe(c.words);
    }
  });

  it("fail-closed outside the runtime range", () => {
    expect(amountWordsVi(Number.NaN)).toBeNull();
    expect(amountWordsVi(Number.POSITIVE_INFINITY)).toBeNull();
    expect(amountWordsVi(1e18)).toBeNull();
    expect(amountWordsVi(-1e18)).toBeNull();
    expect(amountWordsVi(0.12345678901)).toBeNull();
  });
});
