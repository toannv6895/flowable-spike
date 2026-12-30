import { describe, expect, it } from "vitest";
import type { FormSchema } from "../formspike/schema";
import {
  builderDraftKey, decideBuilderDraft, parseBuilderDraft,
  serializeBuilderDraft,
} from "./formBuilderDraft";

const base: FormSchema = {
  key: "qaPage", name: { vi: "Trang", en: "Page" },
  components: [{ id: "title", type: "heading", label: "Trang" }],
  outcomes: [],
};
const edited: FormSchema = {
  ...base,
  components: [...base.components,
    { id: "note", type: "text", variable: "note", label: "Ghi chú" }],
};

describe("formBuilderDraft (Robert autosave seeded)", () => {
  it("key tách tenant/user/model/key", () => {
    expect(builderDraftKey("t1", "u1", "page", "qaPage"))
      .toBe("builder-draft:t1:u1:page:qaPage");
    expect(builderDraftKey("t1", "u1", "form", "qaPage"))
      .not.toBe(builderDraftKey("t1", "u1", "page", "qaPage"));
  });

  it("serialize/parse round-trip giữ component chưa deploy", () => {
    const draft = parseBuilderDraft(serializeBuilderDraft(edited, 3, 123));
    expect(draft?.baseVersion).toBe(3);
    expect(draft?.schema.components.map((c) => c.id))
      .toEqual(["title", "note"]);
  });

  it("parse hỏng/thiếu components -> null, không crash restore", () => {
    expect(parseBuilderDraft(null)).toBeNull();
    expect(parseBuilderDraft("{hong")).toBeNull();
    expect(parseBuilderDraft(JSON.stringify({ schema: { key: "x" } })))
      .toBeNull();
  });

  it("nháp cùng base khác nội dung -> restore (reload không mất)", () => {
    const draft = parseBuilderDraft(serializeBuilderDraft(edited, 3, 1));
    expect(decideBuilderDraft(draft, base, 3)).toBe("restore");
  });

  it("chưa deploy bao giờ (base null) -> restore", () => {
    const draft = parseBuilderDraft(serializeBuilderDraft(edited, null, 1));
    expect(decideBuilderDraft(draft, base, null)).toBe("restore");
  });

  it("nháp base cũ hơn version đã tải -> discard-stale, không ghi đè", () => {
    const draft = parseBuilderDraft(serializeBuilderDraft(edited, 2, 1));
    expect(decideBuilderDraft(draft, base, 5)).toBe("discard-stale");
  });

  it("nháp từng 409 base cũ -> restore-conflict, không bỏ việc", () => {
    const draft = parseBuilderDraft(serializeBuilderDraft(edited, 2, 1, true));
    expect(draft?.conflict).toBe(true);
    expect(decideBuilderDraft(draft, base, 5)).toBe("restore-conflict");
  });

  it("nháp trùng bản đã tải -> discard-same; khác key -> none", () => {
    const same = parseBuilderDraft(serializeBuilderDraft(base, 3, 1));
    expect(decideBuilderDraft(same, base, 3)).toBe("discard-same");
    const other = parseBuilderDraft(serializeBuilderDraft(
      { ...edited, key: "khac" }, 3, 1));
    expect(decideBuilderDraft(other, base, 3)).toBe("none");
    expect(decideBuilderDraft(null, base, 3)).toBe("none");
  });
});
