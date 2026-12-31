import { describe, expect, it } from "vitest";
import { parseFormDefinition } from "../formspike/antdAdapter";
import { normalizeFormDefinition } from "../formspike/normalize";

// C4 oracle: JSON -> parse -> stringify -> parse phải diff rỗng,
// gồm top-level allowedGroups/version + field chưa biết (forward-compat).
const oracle = {
  key: "leave",
  name: { vi: "Nghỉ phép", en: "Leave" },
  description: { vi: "Đơn nghỉ", en: "Leave request" },
  allowedGroups: ["hr", "manager"],
  version: 3,
  modelType: "form",
  schemaVersion: 2,
  expressionSemanticsVersion: 2,
  favorite: true,
  scopeType: "none",
  enterprise: { showDirty: true, draftKey: "leave-draft" },
  futureTopLevel: { nested: [1, "hai", { deep: true }], flag: false },
  futureFlag: "giữ nguyên",
  components: [
    { id: "reason", type: "text", variable: "reason", label: "Lý do",
      futureComponentField: { keep: true } },
  ],
  outcomes: [{ value: "submit", label: "Gửi", primary: true }],
};

describe("C4 JSON round-trip giữ top-level + unknown", () => {
  it("parse giữ allowedGroups/version/description/enterprise/unknown", () => {
    const parsed = parseFormDefinition(JSON.stringify(oracle));
    expect(parsed.error).toBeNull();
    expect(parsed.schema).toEqual(oracle);
  });
  it("oracle round-trip hai vòng diff rỗng", () => {
    const once = parseFormDefinition(JSON.stringify(oracle)).schema;
    const twice = parseFormDefinition(JSON.stringify(once)).schema;
    expect(twice).toEqual(oracle);
  });
  it("allowedGroups bẩn được lọc về string[] để UI không crash", () => {
    const parsed = parseFormDefinition(JSON.stringify({
      ...oracle, allowedGroups: ["hr", 7, "", null],
    }));
    expect(parsed.schema?.allowedGroups).toEqual(["hr"]);
  });
  it("normalize khi mở definition giữ enterprise (known field)", () => {
    const normalized = normalizeFormDefinition(oracle, "leave");
    expect(normalized?.enterprise).toEqual(oracle.enterprise);
    expect(normalized?.allowedGroups).toEqual(["hr", "manager"]);
    expect(normalized?.version).toBe(3);
  });
  it("JSON hỏng -> error, schema null (C5 chặn deploy bản cũ)", () => {
    const parsed = parseFormDefinition("{ hong");
    expect(parsed.schema).toBeNull();
    expect(parsed.error).toBeTruthy();
  });
});
