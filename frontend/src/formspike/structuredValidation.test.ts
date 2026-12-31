import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { ELEMENT_REGISTRY } from "../element-registry";
import { validateDefinitionTree } from "../element-registry/validate";
import {
  mergeLocalTreeProblems, problemDisplayText,
} from "../components/builderLifecycle";
import type { FormComponent } from "./schema";
import {
  buildSemanticRegistry, renderSemanticRegistryJson,
} from "./semanticRegistry";
import {
  VALIDATION_RULE_CATALOG, validateComponents, validateValue,
  validateValueStructured,
} from "./validation";

const text = (patch: Partial<FormComponent> = {}): FormComponent => ({
  id: "c1", type: "text", label: { vi: "Mã", en: "Code" },
  variable: "code", ...patch,
});

describe("V2 structured errors — code/path/message/suggestion", () => {
  it("validateValueStructured giữ nguyên message cũ, thêm code+suggestion", () => {
    const c = text({ required: true });
    const structured = validateValueStructured(c, "", {}, "vi");
    expect(structured).toHaveLength(1);
    expect(structured[0].code).toBe("required");
    expect(structured[0].message).toBe("Mã là bắt buộc.");
    expect(structured[0].suggestion).toContain("Mã");
    expect(validateValue(c, "", {}, "vi"))
      .toEqual(structured.map((e) => e.message));
  });

  it("rule pattern/min/email có code riêng, suggestion không lộ mã thô", () => {
    const c = text({ validations: [
      { type: "pattern", pattern: "A[0-9]+" },
      { type: "email" },
    ] });
    const errors = validateValueStructured(c, "x", {}, "en");
    expect(errors.map((e) => e.code)).toEqual(["pattern", "email"]);
    for (const e of errors) {
      expect(e.suggestion).not.toContain(e.code);
      expect(e.suggestion.length).toBeGreaterThan(10);
    }
  });

  it("path đúng element lồng panel + subform row", () => {
    const components: FormComponent[] = [
      { id: "p1", type: "panel", label: "P", components: [
        text({ id: "n1", variable: "nested", required: true }),
      ] },
      { id: "s1", type: "subform", label: "Rows", variable: "rows",
        repeat: true, components: [
          text({ id: "r1", variable: "name", required: true }),
        ] },
    ];
    const errors = validateComponents(
      components, { nested: "", rows: [{ name: "ok" }, { name: "" }] }, "en");
    expect(errors.map((e) => [e.code, e.path])).toEqual([
      ["required", "components[0].components[0]"],
      ["required", "components[1].components[0]"],
    ]);
    expect(errors[1].label).toContain("2");
  });

  it("UI mapping: hiện message+suggestion, không lộ code/path/problemId thô", () => {
    const shown = problemDisplayText({
      code: "invalidComponent", problemId: "invalidComponent",
      path: "components[0].components[2]",
      message: "Thành phần chưa hợp lệ.",
      suggestion: "Mở thành phần được đánh dấu và sửa cấu hình.",
      description: "[invalidComponent] components[0] HTTP 400",
    });
    expect(shown).toContain("Thành phần chưa hợp lệ.");
    expect(shown).toContain("Mở thành phần");
    expect(shown).not.toContain("invalidComponent");
    expect(shown).not.toContain("components[0]");
    expect(shown).not.toContain("HTTP");
    expect(problemDisplayText({ problemId: "x", description: "x" })).toBeNull();
  });
});

describe("V1 shared validator — permission/precedence (khớp BE suppressRequired)", () => {
  it("permission-hidden suppress required; match/admin vẫn bắt; thiếu userGroups giữ legacy", () => {
    const c = [text({ required: true, permissionGroups: ["hr"] })];
    expect(validateComponents(c, { code: "" }, "en", undefined,
      { userGroups: ["sales"] })).toEqual([]);
    expect(validateComponents(c, { code: "" }, "en", undefined,
      { userGroups: ["hr"] }).map((e) => e.code)).toEqual(["required"]);
    expect(validateComponents(c, { code: "" }, "en", undefined,
      { userGroups: ["admin"] }).map((e) => e.code)).toEqual(["required"]);
    expect(validateComponents(c, { code: "" }, "en")
      .map((e) => e.code)).toEqual(["required"]);
  });

  it("container permission-hidden suppress required của con", () => {
    const components: FormComponent[] = [
      { id: "p1", type: "panel", label: "HR", permissionGroups: ["hr"],
        components: [text({ required: true })] },
    ];
    expect(validateComponents(components, { code: "" }, "en", undefined,
      { userGroups: ["sales"] })).toEqual([]);
    expect(validateComponents(components, { code: "" }, "en", undefined,
      { userGroups: ["hr"] })).toHaveLength(1);
  });

  it("exhaustive validator×permission×precedence 96/96 cell", () => {
    const permissions = ["none", "match", "mismatch", "admin"] as const;
    const values = ["empty", "valid", "invalid"] as const;
    let cells = 0;
    for (const permission of permissions) {
      for (const visible of [true, false]) {
        for (const disabled of [false, true]) {
          for (const required of [false, true]) {
            for (const valueKind of values) {
              cells += 1;
              const component = text({
                required, disabled,
                permissionGroups: permission === "none" ? undefined : ["hr"],
                visibleWhen: visible ? undefined
                  : { op: "eq", variable: "channel", value: "branch" },
                validations: [{ type: "pattern", pattern: "A[0-9]+" }],
              });
              const userGroups = permission === "match" ? ["hr"]
                : permission === "admin" ? ["admin"] : ["sales"];
              const value = valueKind === "empty" ? ""
                : valueKind === "valid" ? "A1" : "x";
              const errors = validateComponents([component],
                { code: value, channel: "web" }, "en", undefined,
                { userGroups });
              const suppressed = !visible || disabled
                || permission === "mismatch";
              const expected = suppressed ? []
                : valueKind === "empty" ? (required ? ["required"] : [])
                : valueKind === "valid" ? [] : ["pattern"];
              expect(errors.map((e) => e.code),
                JSON.stringify({ permission, visible, disabled, required, valueKind }))
                .toEqual(expected);
              for (const e of errors) {
                expect(e.path).toBe("components[0]");
                expect(e.suggestion.length).toBeGreaterThan(0);
              }
            }
          }
        }
      }
    }
    expect(cells).toBe(96);
  });
});

describe("V1 definition tree validator dùng chung Page/Form", () => {
  it("pageOnly trên form là error có path; trên page hợp lệ; trùng id + enum lạ error", () => {
    const definition = [
      { id: "t1", type: "datatable", label: "Bảng" },
      { id: "x1", type: "text", label: "Tên", variable: "name", tone: "hot" },
      { id: "x1", type: "text", label: "Tên 2", variable: "name2" },
    ];
    const formIssues = validateDefinitionTree(definition, ELEMENT_REGISTRY, "form");
    const codes = formIssues.filter((i) => i.severity === "error")
      .map((i) => [i.code, i.path]);
    expect(codes).toContainEqual(["scope-mismatch", "components[0]"]);
    expect(codes).toContainEqual(["invalid-enum", "components[1]"]);
    expect(codes).toContainEqual(["duplicate-id", "components[2]"]);
    const pageIssues = validateDefinitionTree(definition, ELEMENT_REGISTRY, "page");
    expect(pageIssues.map((i) => i.code)).not.toContain("scope-mismatch");
    for (const issue of formIssues) {
      expect(issue.suggestionKey).toContain("elementRegistry.");
    }
  });

  it("exhaustive modelType×scope×duplicate×nested 24/24 cell", () => {
    let cells = 0;
    for (const modelType of ["form", "page"] as const) {
      for (const kind of ["both", "pageOnly", "unknown"] as const) {
        for (const duplicate of [false, true]) {
          for (const nested of [false, true]) {
            cells += 1;
            const type = kind === "both" ? "text"
              : kind === "pageOnly" ? "datatable" : "nopeX";
            const leaf = { id: "a1", type, label: "X", variable: "x" };
            const second = duplicate
              ? { id: "a1", type: "text", label: "Y", variable: "y" }
              : { id: "a2", type: "text", label: "Y", variable: "y" };
            const components = nested
              ? [{ id: "p1", type: "panel", label: "P",
                  components: [leaf, second] }]
              : [leaf, second];
            const issues = validateDefinitionTree(
              components, ELEMENT_REGISTRY, modelType);
            const errorCodes = issues.filter((i) => i.severity === "error")
              .map((i) => i.code);
            const leafPath = nested
              ? "components[0].components[0]" : "components[0]";
            if (kind === "unknown") {
              expect(errorCodes).toContain("unknown-type");
              expect(issues.find((i) => i.code === "unknown-type")?.path)
                .toBe(leafPath);
            } else if (kind === "pageOnly" && modelType === "form") {
              expect(errorCodes).toContain("scope-mismatch");
            } else {
              expect(errorCodes).not.toContain("scope-mismatch");
              expect(errorCodes).not.toContain("unknown-type");
            }
            expect(errorCodes.includes("duplicate-id")).toBe(duplicate);
          }
        }
      }
    }
    expect(cells).toBe(24);
  });
});

describe("V3 semantic registry sinh từ validator + drift", () => {
  it("manifest khớp file commit; rule codes = catalog; đủ element", () => {
    const manifest = buildSemanticRegistry();
    expect(manifest.rules.map((r) => r.code))
      .toEqual(VALIDATION_RULE_CATALOG.map((r) => r.code));
    expect(manifest.elements).toHaveLength(ELEMENT_REGISTRY.length);
    expect(readFileSync("docs/validation-semantic-registry.json", "utf8"))
      .toBe(renderSemanticRegistryJson());
  });

  it("drift seeded: sửa catalog mà không regen manifest thì khác file commit", () => {
    const mutated = buildSemanticRegistry([
      ...VALIDATION_RULE_CATALOG,
      { code: "seededDrift", severity: "error", scope: "both",
        suggestion: { vi: "Sửa.", en: "Fix it." } } as never,
    ]);
    expect(JSON.stringify(mutated))
      .not.toBe(readFileSync("docs/validation-semantic-registry.json", "utf8")
        .replace(/\n$/, ""));
    expect(mutated.rules.map((r) => r.code)).toContain("seededDrift");
  });

  it("applicable rules theo binding/valueType: text có required+pattern, display không rule giá trị", () => {
    const manifest = buildSemanticRegistry();
    const textEl = manifest.elements.find((e) => e.type === "text");
    expect(textEl?.applicableRuleCodes).toContain("required");
    expect(textEl?.applicableRuleCodes).toContain("pattern");
    const datatable = manifest.elements.find((e) => e.type === "datatable");
    expect(datatable?.scope).toBe("page");
    expect(datatable?.applicableRuleCodes).toEqual([]);
  });
});

describe("V1 merge local tree + backend problems (builder Kiểm tra)", () => {
  it("lỗi local scope/enum hiện thêm; trùng code+path với BE không nhân đôi", () => {
    const components = [
      { id: "t1", type: "datatable", label: "Bảng" },
      { id: "x1", type: "text", label: "Tên", variable: "name" },
      { id: "x1", type: "text", label: "Tên 2", variable: "name2" },
    ];
    const backend = [{
      problemId: "duplicateComponentId", code: "duplicateComponentId",
      path: "components[2]", message: "Duplicate component id x1",
      description: "Duplicate component id x1",
      suggestion: "Rename one of the duplicated components.",
    }];
    const merged = mergeLocalTreeProblems(backend, components, "form", "vi");
    expect(merged.filter((p) => p.code === "duplicateComponentId"))
      .toHaveLength(1);
    const scope = merged.find((p) => p.code === "scope-mismatch");
    expect(scope?.path).toBe("components[0]");
    expect(scope?.message).toContain("datatable");
    expect(scope?.suggestion).not.toContain("scope-mismatch");
    expect(problemDisplayText(scope!)).not.toContain("components[0]");
  });
});
