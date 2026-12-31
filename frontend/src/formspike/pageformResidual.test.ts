import { describe, expect, it } from "vitest";
import {
  applyValidationPreset, blankDefinition, CCCD_PATTERN,
  sampleKpiValue, samplePreviewValues, sampleRows,
  withSamplePreviewSchema,
} from "./pageformResidual";
import { validateComponents } from "./validation";
import type { FormComponent, FormSchema } from "./schema";

describe("R1 blankDefinition", () => {
  it("Page/Form trống không tự bảng/Tiêu đề/trường", () => {
    const form = blankDefinition("f1", "F", "form");
    const page = blankDefinition("p1", "P", "page");
    expect(form.components).toEqual([]);
    expect(page.components).toEqual([]);
    expect(form.outcomes).toHaveLength(1);
    expect(page.outcomes).toEqual([]);
    expect(page.modelType).toBe("page");
  });
});

const schema: FormSchema = {
  key: "s", name: { vi: "S", en: "S" }, outcomes: [],
  components: [
    { id: "a", type: "text", label: { vi: "Tên", en: "Name" }, variable: "name" },
    { id: "b", type: "number", label: { vi: "Số", en: "Amount" }, variable: "amount" },
    { id: "c", type: "badge", label: { vi: "Trạng thái", en: "Status" } },
    { id: "d", type: "kpi", label: { vi: "Tổng", en: "Total" }, aggregate: "sum" },
    { id: "e", type: "datatable", label: { vi: "Bảng", en: "Table" },
      columns: [
        { name: "code", label: { vi: "Mã", en: "Code" } },
        { name: "amount", label: { vi: "Số tiền", en: "Amount" } },
        { name: "status", label: { vi: "Trạng thái", en: "Status" } },
      ] },
  ],
};

describe("R2 sample preview", () => {
  it("giá trị mẫu theo biến, badge mẫu không sửa schema gốc", () => {
    expect(samplePreviewValues(schema)).toMatchObject({
      name: "Dữ liệu mẫu", amount: 1250000,
    });
    const preview = withSamplePreviewSchema(schema);
    expect(preview.components[2].text).toEqual({ vi: "Mẫu", en: "Sample" });
    expect(schema.components[2].text).toBeUndefined();
  });
  it("KPI/bảng mẫu xác định theo cột/aggregate", () => {
    expect(sampleKpiValue(schema.components[3])).toBe(4500000);
    const rows = sampleRows(schema.components[4]);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toMatchObject({ code: "MAU-001", amount: 1500000 });
    expect(rows[0].status).toBeTruthy();
  });
});

describe("R4 validation preset", () => {
  it("CCCD một chạm idempotent + lỗi inline đúng field", () => {
    const rules = applyValidationPreset([], "cccd");
    expect(applyValidationPreset(rules, "cccd")).toHaveLength(1);
    expect(rules[0].pattern).toBe(CCCD_PATTERN);
    const field: FormComponent = {
      id: "cccd", type: "text", variable: "cccd",
      label: { vi: "CCCD", en: "Citizen ID" }, validations: rules,
    };
    const bad = validateComponents([field], { cccd: "123" }, "vi");
    expect(bad).toHaveLength(1);
    expect(bad[0].variable).toBe("cccd");
    expect(bad[0].message).toContain("12 số");
    expect(validateComponents(
      [field], { cccd: "001234567890" }, "vi")).toEqual([]);
  });
  it("hạn mức một chạm idempotent + lỗi đúng field khi vượt", () => {
    const rules = applyValidationPreset([], "limit");
    expect(applyValidationPreset(rules, "limit")).toHaveLength(1);
    const field: FormComponent = {
      id: "amt", type: "number", variable: "amount",
      label: { vi: "Số tiền", en: "Amount" }, validations: rules,
    };
    const bad = validateComponents([field], { amount: 200_000_000 }, "vi");
    expect(bad).toHaveLength(1);
    expect(bad[0].variable).toBe("amount");
    expect(validateComponents([field], { amount: 1000 }, "vi")).toEqual([]);
  });
});
