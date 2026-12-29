import { describe, expect, it } from "vitest";
import { chartColors, pieGradient } from "./PagelessViewer";

describe("teamB4 pageless chart series colours", () => {
  it("authored colours win, absent keeps palette", () => {
    expect(chartColors(["#ff00ff", "#00ffff"]))
      .toEqual(["#ff00ff", "#00ffff"]);
    expect(chartColors(undefined).length).toBeGreaterThan(2);
    expect(chartColors([])).toEqual(chartColors(undefined));
    expect(chartColors(["", "  "]))
      .toEqual(chartColors(undefined));
  });
  it("pie gradient uses authored colours in order", () => {
    const gradient = pieGradient(
      [{ label: "01", value: 1 }, { label: "02", value: 3 }],
      ["#ff00ff", "#00ffff"]);
    expect(gradient).toContain("#ff00ff 0% 25%");
    expect(gradient).toContain("#00ffff 25% 100%");
  });
});
