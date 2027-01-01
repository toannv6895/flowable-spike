import type {
  ComponentValidation, FormComponent, FormSchema,
} from "./schema";
import { getLocale } from "../i18n";

// Page/Form P2 residual (Robert): tạo trống thật, dữ liệu mẫu preview
// một chạm, preset kiểm tra CCCD/hạn mức. Thuần, không ghi thật:
// sample chỉ biến đổi bản preview + initialData cục bộ.

/** R1: định nghĩa mới trống — không tự chèn bảng/Tiêu đề/trường nào.
 *  Form giữ một outcome Gửi để luồng chính sửa được ngay (R3);
 *  Page outcomes rỗng. Deploy bản trống vẫn bị validator chặn
 *  (components non-empty) cho tới khi người thiết kế thêm thành phần. */
export function blankDefinition(
  key: string, name: string, modelType: "form" | "page",
): FormSchema {
  return {
    key,
    name: { vi: name, en: name },
    expressionSemanticsVersion: 2,
    components: [],
    outcomes: modelType === "page" ? []
      : [{ value: "submit", label: { vi: "Gửi", en: "Submit" }, primary: true }],
    ...(modelType === "page"
      ? { modelType: "page" as const, schemaVersion: 2 } : {}),
  };
}

function walkComponents(
  components: FormComponent[], visit: (c: FormComponent) => void,
): void {
  for (const component of components) {
    visit(component);
    walkComponents(component.components ?? [], visit);
    walkComponents(component.detailComponents ?? [], visit);
    for (const section of [
      ...(component.tabs ?? []), ...(component.steps ?? []),
      ...(component.sections ?? []),
    ]) walkComponents(section.components, visit);
  }
}

/** Paired vi/en sample-preview copy, resolved by UI locale. */
const SAMPLE_TEXT = {
  value: { vi: "Dữ liệu mẫu", en: "Sample data" },
  processing: { vi: "Đang xử lý", en: "Processing" },
  done: { vi: "Hoàn thành", en: "Completed" },
  sample: { vi: "Mẫu", en: "Sample" },
};

/** R2: giá trị mẫu theo biến/kiểu, chỉ seed initialData preview. */
export function samplePreviewValues(
  schema: FormSchema,
): Record<string, unknown> {
  const values: Record<string, unknown> = {};
  walkComponents(schema.components, (component) => {
    const variable = component.variable;
    if (!variable || variable in values) return;
    switch (component.type) {
      case "number": case "currency": case "slider":
        values[variable] = 1250000; break;
      case "checkbox": case "switch":
        values[variable] = true; break;
      case "date":
        values[variable] = "2026-12-31"; break;
      case "select": case "radio": {
        const options = (component.datasource as
          { options?: { value: string }[] } | undefined)?.options;
        if (options?.length) values[variable] = options[0].value;
        break;
      }
      case "text": case "textarea": case "password": case "masked":
        values[variable] = SAMPLE_TEXT.value[getLocale()];
        break;
      default:
        break;
    }
  });
  return values;
}

/** R2: dòng mẫu cho bảng/danh sách theo cột đã khai (không gọi API). */
export function sampleRows(
  component: FormComponent,
): Record<string, unknown>[] {
  const columns = component.columns?.length
    ? component.columns
    : [{ name: "key" }, { name: "name" }, { name: "status" }];
  return [1, 2, 3].map((index) => {
    const row: Record<string, unknown> = { id: `sample-${index}` };
    for (const column of columns) {
      const name = column.name;
      if (/amount|total|value|price|quantity|count/i.test(name)) {
        row[name] = index * 1500000;
      } else if (/status|state/i.test(name)) {
        row[name] = index === 1
          ? SAMPLE_TEXT.processing[getLocale()]
          : SAMPLE_TEXT.done[getLocale()];
      } else if (/date|time/i.test(name)) {
        row[name] = "2026-12-31";
      } else if (/key|code|id/i.test(name)) {
        row[name] = `MAU-00${index}`;
      } else {
        row[name] = `${SAMPLE_TEXT.sample[getLocale()]} ${index}`;
      }
    }
    return row;
  });
}

/** R2: số KPI mẫu xác định theo aggregate (không gọi API). */
export function sampleKpiValue(component: FormComponent): number {
  return component.aggregate === "avg" ? 42.5
    : component.aggregate === "sum" ? 4500000 : 128;
}

/** R2: bản preview khi bật dữ liệu mẫu — badge chưa có chữ hiện
 *  nhãn mẫu; schema gốc không bị sửa (không ghi thật). */
export function withSamplePreviewSchema(schema: FormSchema): FormSchema {
  const mapList = (components: FormComponent[]): FormComponent[] =>
    components.map((component) => {
      const next: FormComponent = { ...component };
      if (component.type === "badge"
        && !(typeof component.text === "string"
          ? component.text.trim()
          : component.text?.vi?.trim() || component.text?.en?.trim())) {
        next.text = { vi: "Mẫu", en: "Sample" };
      }
      if (component.components) next.components = mapList(component.components);
      if (component.detailComponents) {
        next.detailComponents = mapList(component.detailComponents);
      }
      return next;
    });
  return { ...schema, components: mapList(schema.components) };
}

export type ValidationPreset = "cccd" | "limit";

export const CCCD_PATTERN = "^[0-9]{12}$";
export const LIMIT_DEFAULT_MAX = 100_000_000;

/** R4: preset một chạm, idempotent — bấm lại không nhân đôi luật.
 *  CCCD: đúng 12 số. Hạn mức: trần mặc định sửa được ngay ở luật
 *  max vừa thêm (không tự quyết hạn mức nghiệp vụ). */
export function applyValidationPreset(
  rules: ComponentValidation[], preset: ValidationPreset,
): ComponentValidation[] {
  if (preset === "cccd") {
    if (rules.some((rule) => rule.type === "pattern"
      && rule.pattern === CCCD_PATTERN)) return rules;
    return [...rules, {
      type: "pattern", pattern: CCCD_PATTERN,
      message: {
        vi: "CCCD phải gồm đúng 12 số",
        en: "Citizen ID must be exactly 12 digits",
      },
    }];
  }
  if (rules.some((rule) => rule.type === "max"
    && rule.value === LIMIT_DEFAULT_MAX)) return rules;
  return [...rules, {
    type: "max", value: LIMIT_DEFAULT_MAX,
    message: {
      vi: "Vượt hạn mức cho phép",
      en: "Exceeds the allowed limit",
    },
  }];
}
