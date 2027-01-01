import {
  useCallback, useEffect, useMemo, useRef, useState,
} from "react";
import { designApi, DesignModel } from "../api/design";
import { Identity } from "../api/types";
import { recordBuilderApi } from "../api/recordBuilder";
import {
  canWriteDesignGroups, hasAnyPermission, usePermissions,
} from "../api/rbacPermissions";
import {
  EditorLoading, toastApiError, toastError, toastSuccess,
  toastWarning,
} from "../components/ui";
import { usePublishEditorVersion } from "../components/editorVersion";
import { useSaveAllRegistration } from "../components/saveAll";
import ReportDesigner, { type ReportExportFormat } from "./ReportDesigner";
import { exportExtension } from "./designerUi";
import {
  changeDataSource, createEmptyReport, isLiteralOnlyReport,
  draftBlockingIssues,
  mergeAclEntries, migrateFlowLayout, permissionsFromAclEntries,
  validateLocal,
} from "./designerModel";
import { sanitizeErrorForUi } from "../api/errorSanitize";
import {
  applyReportSource, downloadBlob, exportReportJrxml,
  fetchPagelessRows, fetchReportAcl,
  fetchReportDataset, fetchReportVersions, parseReportDefinition,
  importReportJrxml, printBlob, publishReport, renderReport,
  renderReportWithMeta,
  replaceReportAcl, saveReportDraft, validateReport,
  validateReportSource,
  type ReportValidationIssue,
} from "./reportApi";
import { sampleValue } from "./designerModel";
import type { DatasetField, ReportDefinition } from "./reportTypes";
import { getLocale, t, useLocale } from "../i18n";

/**
 * Host Báo cáo trong Design shell: definition lưu ở content của
 * model registry (expectedVersion chống ghi đè), nguồn dữ liệu là
 * Loại bản ghi thật, preview/export gọi API server (RBAC + audit).
 */

const FIELD_TYPE: Record<string, DatasetField["type"]> = {
  string: "STRING", text: "STRING", number: "NUMBER",
  decimal: "MONEY", money: "MONEY", boolean: "BOOLEAN",
  date: "DATE", datetime: "DATETIME",
};

/** S12 findings from save/publish: one warning toast per
 *  finding kind, labelled in the UI language — the raw server
 *  code/message never reaches the user. Unknown codes are
 *  dropped rather than shown untranslated. */
const ENGINE_WARNING_KEYS: Record<string, string> = {
  REPORT_ENGINE_DEPRECATED:
    "reportPanels.engineWarningDeprecated",
  REPORT_ENGINE_MIXED: "reportPanels.engineWarningMixed",
  REPORT_ENGINE_MERGE_FLATTEN:
    "reportPanels.engineWarningMergeFlatten",
};

function toastEngineWarnings(
  warnings: ReportValidationIssue[],
) {
  const shown = new Set<string>();
  for (const warning of warnings) {
    const key = ENGINE_WARNING_KEYS[warning.code];
    if (!key || shown.has(key)) continue;
    shown.add(key);
    toastWarning(t(key as never));
  }
}

export function ReportModelEditor({ identity, model, saveTabId,
  onDirtyChange, onCreateDataSource }: {
  identity: Identity;
  model: DesignModel;
  saveTabId?: string;
  onDirtyChange?: (dirty: boolean) => void;
  onCreateDataSource?: () => void;
}) {
  const [definition, setDefinition] = useState<ReportDefinition | null>(null);
  // Mirror of the latest definition for async paths (source switch
  // fetches a catalog first): computing from the ref outside a
  // setState updater keeps side effects (the dropped-bindings
  // toast) synchronous and exactly-once — React does not run
  // updaters synchronously, so reading a value assigned inside an
  // updater right after setDefinition always sees the stale value
  // (QA28 DES-1). Every definition write goes through
  // updateDefinition so the ref can never lag the state.
  const definitionRef = useRef<ReportDefinition | null>(null);
  // L59: hash của bản nháp report-store lần lưu gần nhất trong phiên
  // này; lần lưu sau gửi kèm làm precondition, người khác lưu chen
  // giữa thì server trả 409 thay vì ghi đè lặng lẽ.
  const draftHashRef = useRef<string | null>(null);
  const updateDefinition = useCallback((
    next: ReportDefinition | null
      | ((current: ReportDefinition | null) => ReportDefinition | null),
  ) => {
    const value = typeof next === "function"
      ? (next as (current: ReportDefinition | null)
          => ReportDefinition | null)(definitionRef.current)
      : next;
    definitionRef.current = value;
    setDefinition(value);
  }, []);
  const [version, setVersion] = useState(model.version);
  const [savedJson, setSavedJson] = useState("");
  const [saving, setSaving] = useState(false);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [previewMode, setPreviewMode] = useState<string | null>(null);
  // Persona (QA 2026-12-25): reader chỉ xem — trước đây host không
  // truyền readOnly/permissionDenied nên reader sửa được trên UI,
  // lưu/xuất mới bị server 403. Fail-closed khi permission đang tải.
  const permissionState = usePermissions(identity);
  const canUpdate = permissionState.status === "ready"
    && (hasAnyPermission(permissionState.permissions, [
      "report:report:update", "design:model:update",
    ]) || canWriteDesignGroups(identity.groups));
  const canView = permissionState.status === "ready"
    && (canUpdate || hasAnyPermission(permissionState.permissions, [
      "report:report:view", "design:report:view", "design:model:view",
    ]));
  const locale = useLocale();
  // ACL replacement is tenant-admin only on the server; the
  // designer section mirrors that instead of collecting edits
  // the save would refuse.
  const canManageReportAcl = (identity.groups ?? "")
    .split(",").map((g) => g.trim()).includes("admin");
  // Đã biết sự thật ACL đã lưu chưa: definition có khối
  // permissions, hoặc đã nạp ACL thành công. Chưa biết thì
  // không đồng bộ khối trống (tránh xoá nhầm khi nạp lỗi/
  // chưa xong); đã biết mà khối trống = reset thật, phải
  // đồng bộ để quyền cũ không hiện lại sau nạp lại.
  const aclLoadedRef = useRef(false);
  const [dataSources, setDataSources] =
    useState<{ key: string; labels?: Record<string, string> }[]>([]);
  const [subreportOptions, setSubreportOptions] =
    useState<{ key: string; label?: string; labels?: Record<string, string>;
      parameters?: { key: string; label: string }[] }[]>([]);
  const [subreportOptionsLoading, setSubreportOptionsLoading] =
    useState(true);
  const previewUrlRef = useRef<string | null>(null);
  usePublishEditorVersion(`${model.type}/${model.key}`, version);

  useEffect(() => {
    let cancelled = false;
    designApi.getModel(identity, model.key, model.type)
      .then((full) => {
        if (cancelled) return;
        // Legacy definitions enter the designer as flow IR, so
        // canvas geometry, preview and export share one layout.
        // savedJson below uses the migrated form: opening a legacy
        // report is not itself an unsaved edit.
        const parsed = migrateFlowLayout(parseReportDefinition(
          full.content, model.refKey, model.name)
          ?? createEmptyReport(model.refKey, model.name));
        updateDefinition(parsed);
        setVersion(full.version);
        setSavedJson(JSON.stringify(parsed));
        // Stored ACL is the enforced truth; surface its group
        // allows in the designer when the definition carries no
        // permissions block yet. savedJson moves with it, so
        // opening the report is not itself an unsaved edit.
        if (parsed.permissions) aclLoadedRef.current = true;
        if (!parsed.permissions) {
          fetchReportAcl(identity, parsed.key)
            .then((entries) => {
              aclLoadedRef.current = true;
              if (cancelled) return;
              const permissions = permissionsFromAclEntries(entries);
              if (!permissions) return;
              const withAcl = { ...parsed, permissions };
              updateDefinition((current) => current
                && JSON.stringify(current) === JSON.stringify(parsed)
                ? withAcl : current);
              setSavedJson((current) => current
                === JSON.stringify(parsed)
                ? JSON.stringify(withAcl) : current);
            })
            .catch(() => undefined);
        }
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        const empty = createEmptyReport(model.refKey, model.name);
        updateDefinition(empty);
        setSavedJson(JSON.stringify(empty));
        toastApiError(e);
      });
    // L59: seed precondition từ hash bản nháp đang lưu, để lần lưu
    // đầu tiên trong phiên cũng bị chặn 409 nếu người khác đã lưu
    // chen từ lúc mở (trước đây hash chỉ có sau lần lưu đầu).
    fetchReportVersions(identity, model.refKey)
      .then((versions) => {
        if (cancelled || draftHashRef.current) return;
        const draft = versions.find((v) => v.status === "draft");
        if (draft?.contentHash) draftHashRef.current = draft.contentHash;
      })
      // Not silent (L06 ratchet): a failed seed means the first
      // save loses its CAS precondition, so surface it. A report
      // with no versions yet already resolves [] in reportApi.
      .catch((e: unknown) => {
        if (!cancelled) toastApiError(e);
      });
    recordBuilderApi.listTypes(identity)
      .then((defs) => {
        if (cancelled) return;
        setDataSources(defs
          .filter((d) => d.status === "PUBLISHED")
          .map((d) => ({
            key: d.typeKey,
            labels: d.labels,
          })));
      })
      .catch(() => undefined);
    designApi.listModels(identity, { type: "report" })
      .then(async (models) => {
        // QAD-D4: the picker used to wait for 2N requests
        // (versions + definition per report) before showing any
        // option, so >10 reports timed out. Options now appear
        // as each report is confirmed published; parameters load
        // in the background and merge in, never blocking the list.
        // Published report-store versions are the picker truth:
        // design-model deployedVersion/status track app deploy,
        // not report publish, and stayed null after publish.
        const loadParameters = async (
          m: (typeof models)[number]) => {
          try {
            const full = m.content ? m
              : await designApi.getModel(identity, m.key, m.type);
            const parsed = parseReportDefinition(
              full.content, m.refKey, m.name);
            const parameters = (parsed?.parameters ?? []).map(
              (p) => ({ key: p.key, label: p.label || p.key }));
            if (!cancelled) setSubreportOptions((current) =>
              current.map((o) => o.key === m.refKey
                ? { ...o, parameters } : o));
          } catch { /* parameters stay empty, option still usable */ }
        };
        const confirm = async (m: (typeof models)[number]) => {
          if (m.deployedVersion == null
              && m.status !== "deployed") {
            try {
              const versions = await fetchReportVersions(
                identity, m.refKey);
              if (!versions.some((v) => v.status === "published")) {
                return;
              }
            } catch { return; }
          }
          if (cancelled) return;
          setSubreportOptions((current) =>
            current.some((o) => o.key === m.refKey) ? current
              : [...current, { key: m.refKey, label: m.name }]
                .sort((a, b) => (a.label ?? a.key)
                  .localeCompare(b.label ?? b.key)));
          void loadParameters(m);
        };
        await Promise.all(models.map(confirm));
        if (!cancelled) setSubreportOptionsLoading(false);
      })
      .catch(() => { if (!cancelled) {
        setSubreportOptionsLoading(false); } });
    return () => { cancelled = true; };
  }, [identity, model.key, model.type, model.refKey, model.name,
    updateDefinition]);

  useEffect(() => () => {
    if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
  }, []);

  const dirty = useMemo(
    () => definition != null && JSON.stringify(definition) !== savedJson,
    [definition, savedJson]);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);

  // Permissions authored in the designer only take effect via
  // the ACL store; sync on save/publish (admin only, deny and
  // per-user entries preserved). A refused sync fails the save
  // loudly instead of leaving a metadata-only illusion.
  const syncAcl = useCallback(async (def: ReportDefinition) => {
    if (!canManageReportAcl) return;
    if (def.permissions === undefined && !aclLoadedRef.current) {
      return;
    }
    // Nạp ACL lỗi thì lưu phải fail rõ, không thay bằng danh
    // sách trống làm mất entry deny/theo người dùng đã lưu.
    const existing = await fetchReportAcl(identity, def.key);
    await replaceReportAcl(identity, def.key,
      mergeAclEntries(existing, def.permissions));
  }, [identity, canManageReportAcl]);

  // Pre-validate before ANY persist (QA28-D-4): the old order
  // saved the design model first and validated in the draft
  // store second, so a refused save still persisted half the
  // definition and wedged the editor in "Chưa lưu". Local issues
  // name the element to fix; the server /validate is authoritative.
  const assertValid = useCallback(async (def: ReportDefinition) => {
    const local = validateLocal(def)
      .filter((issue) => issue.severity === "error");
    if (local.length > 0) {
      toastError(local[0].message);
      throw new Error(local[0].message);
    }
    const result = await validateReport(identity, def);
    if (!result.valid && result.errors.length > 0) {
      const message = sanitizeErrorForUi(
        new Error(result.errors[0].message));
      toastError(message);
      throw new Error(message);
    }
  }, [identity]);

  const save = useCallback(async () => {
    if (!definition) return;
    // R10 toast draft: clicking "Luu nhap" on an already-saved
    // no-source report used to re-run the server save, fail in
    // the report store and show a generic invalid-data toast
    // while the state said "Da luu" - contradictory signals.
    // Nothing to persist: answer specifically, state stands.
    if (!dirty && !definition.dataset.sourceKey
        && !isLiteralOnlyReport(definition)) {
      toastWarning(t('reportPanels.modelDraftNoSource'));
      return;
    }
    if (!dirty) return;
    setSaving(true);
    try {
      // R7 BLIND-01: draft save tolerates no-source / wide-table
      // layout (nháp != phát hành/xuất); every other hard error
      // still blocks, and a fully valid definition still goes
      // through the authoritative server validation.
      const draftBlocking = draftBlockingIssues(definition);
      if (draftBlocking.length > 0) {
        toastError(draftBlocking[0].message);
        throw new Error(draftBlocking[0].message);
      }
      const strict = validateLocal(definition)
        .filter((issue) => issue.severity === "error");
      if (strict.length === 0) {
        await assertValid(definition);
      }
      const saved = await designApi.saveModelContent(
        identity, model, JSON.stringify(definition), version);
      // Keep the report-store draft in sync: render-by-key and
      // subreports resolve from there, not the design model.
      // A no-source draft cannot render by key and the report
      // store rejects it; the design model above is its home,
      // so that rejection must not turn a saved draft into a
      // generic error toast (R10). With a source it still fails
      // loudly.
      let draftWarnings: Awaited<ReturnType<typeof saveReportDraft>>["warnings"] = [];
      try {
        const draft = await saveReportDraft(
          identity, definition, draftHashRef.current);
        if (draft.contentHash) draftHashRef.current = draft.contentHash;
        draftWarnings = draft.warnings;
      } catch (e) {
        if (definition.dataset.sourceKey
            || isLiteralOnlyReport(definition)) throw e;
      }
      await syncAcl(definition);
      setVersion(saved.version);
      setSavedJson(JSON.stringify(definition));
      if (!definition.dataset.sourceKey
          && !isLiteralOnlyReport(definition)) {
        toastWarning(t('reportPanels.modelDraftNoSource'));
      } else if (strict.length > 0) {
        // Draft saved with layout issues: say so, never a plain
        // success that hides the publish/export block.
        toastWarning(t('reportPanels.modelSavedWithIssues',
          [strict.length]));
      } else {
        toastSuccess(t('reportPanels.modelSaved'));
      }
      toastEngineWarnings(draftWarnings);
    } catch (e) {
      // assertValid already showed the actionable message.
      if (!(e instanceof Error)
        || !validateLocal(definition).some(
          (issue) => issue.message === e.message)) {
        toastApiError(e);
      }
      throw e;
    } finally {
      setSaving(false);
    }
  }, [definition, dirty, identity, model, version, syncAcl,
    assertValid]);

  useSaveAllRegistration(saveTabId, model.name, dirty, save);

  const publish = useCallback(async () => {
    if (!definition) return;
    setSaving(true);
    try {
      await assertValid(definition);
      if (dirty) {
        const saved = await designApi.saveModelContent(
          identity, model, JSON.stringify(definition), version);
        setVersion(saved.version);
      }
      const draft = await saveReportDraft(
        identity, definition, draftHashRef.current);
      if (draft.contentHash) draftHashRef.current = draft.contentHash;
      setSavedJson(JSON.stringify(definition));
      await syncAcl(definition);
      const published = await publishReport(
        identity, definition.key);
      toastSuccess(t('reportPanels.modelPublished'));
      toastEngineWarnings(
        [...draft.warnings, ...published.warnings]);
    } catch (e) {
      toastApiError(e);
    } finally {
      setSaving(false);
    }
  }, [definition, dirty, identity, model, version, syncAcl, assertValid]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "s") {
        e.preventDefault();
        if (dirty && !saving) void save().catch(() => undefined);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [dirty, saving, save]);

  const preview = useCallback(async (
    def: ReportDefinition, parameters: Record<string, unknown> = {},
  ) => {
    setPreviewLoading(true);
    setPreviewError(null);
    try {
      // Chua chon nguon/truong: preview mau (quyen update, rows mau
      // sinh tu truong da khai). Co nguon that: preview du lieu
      // that (quyen view), server resolve + masking.
      // Literal-only (C5 F-C5-2) previews for real: no dataset,
      // no synthetic rows, no sample watermark.
      const useSample = !isLiteralOnlyReport(def)
        && (!def.dataset.sourceKey
          || def.dataset.fields.length === 0);
      const sampleRows = useSample
        ? [0, 1, 2].map((row) => Object.fromEntries(
          def.dataset.fields.map((f) => [f.key, sampleValue(f, row)])))
        : undefined;
      const result = await renderReportWithMeta(
        identity, useSample ? "preview/sample" : "preview",
        def, "PDF", parameters, sampleRows);
      // Server may fall back to synthetic rows (no EXPORT grant):
      // X-Report-Mode: sample must reach the UI label.
      setPreviewMode(result.sample ? "sample" : result.mode);
      if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
      const url = URL.createObjectURL(result.blob);
      previewUrlRef.current = url;
      setPreviewUrl(url);
    } catch (e) {
      // R7 BLIND-09: banner names the field/column limit from
      // local validation instead of a truncated server string.
      const local = validateLocal(def)
        .find((issue) => issue.severity === "error");
      const message = local?.message ?? sanitizeErrorForUi(e);
      setPreviewError(message);
      toastError(message);
    } finally {
      setPreviewLoading(false);
    }
  }, [identity]);

  const samplePreview = useCallback(async (
    def: ReportDefinition, rows: Record<string, unknown>[],
  ) => {
    setPreviewLoading(true);
    setPreviewError(null);
    try {
      const result = await renderReportWithMeta(
        identity, "preview/sample",
        { ...def, page: { ...def.page,
          watermark: def.page.watermark ?? t('reportPanels.modelSampleWatermark') } },
        "PDF", {}, rows);
      setPreviewMode("sample");
      if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
      const url = URL.createObjectURL(result.blob);
      previewUrlRef.current = url;
      setPreviewUrl(url);
    } catch (e) {
      const message = sanitizeErrorForUi(e);
      setPreviewError(message);
      toastError(message);
    } finally {
      setPreviewLoading(false);
    }
  }, [identity]);

  // One export/print at a time (QA28-G-2): a double-click used to
  // fire two requests and download twice. The guard lives here,
  // shared by every export/print path.
  const exportInFlight = useRef(false);
  const exportReport = useCallback(async (
    def: ReportDefinition, format: ReportExportFormat,
    parameters: Record<string, unknown> = {},
  ) => {
    if (exportInFlight.current) return;
    const local = validateLocal(def)
      .filter((issue) => issue.severity === "error");
    if (local.length > 0) { toastError(local[0].message); return; }
    exportInFlight.current = true;
    try {
      const blob = await renderReport(
        identity, "export", def, format, parameters);
      downloadBlob(blob, `${def.key}.${exportExtension(format)}`);
    } catch (e) {
      toastApiError(e, t('reportPanels.modelExportFailed'));
    } finally {
      exportInFlight.current = false;
    }
  }, [identity]);

  const printReport = useCallback(async (
    def: ReportDefinition,
    parameters: Record<string, unknown> = {},
  ) => {
    if (exportInFlight.current) return;
    const local = validateLocal(def)
      .filter((issue) => issue.severity === "error");
    if (local.length > 0) { toastError(local[0].message); return; }
    exportInFlight.current = true;
    try {
      const blob = await renderReport(
        identity, "print", def, "PDF", parameters);
      printBlob(blob);
    } catch (e) {
      toastApiError(e, t('reportPanels.modelPrintFailed'));
    } finally {
      exportInFlight.current = false;
    }
  }, [identity]);

  const onDataSourceChange = useCallback(async (sourceKey: string) => {
    try {
      // Catalog server: sensitive/masked suy tu record type + RBAC,
      // khong tin khai bao client. Loi thi fallback record builder.
      const catalog = await fetchReportDataset(identity, sourceKey)
        .catch(() => null);
      const applySource = (fields: DatasetField[]) => {
        const current = definitionRef.current;
        if (!current) return;
        // Compute from the current definition BEFORE setState:
        // a value assigned inside a setState updater is not yet
        // set when read after the call, which made this toast
        // unreachable and the prune silent (QA28 DES-1).
        const result = changeDataSource(current, sourceKey, fields);
        updateDefinition(result.def);
        // Pruned bindings are announced, never silent (QA28-E-1).
        if (result.dropped > 0) {
          toastWarning(
            t('reportPanels.sourceSwitchDropped', [result.dropped]));
        }
      };
      if (catalog && catalog.length > 0) {
        applySource(catalog.map((f) => ({
          key: f.key,
          label: f.label,
          type: (FIELD_TYPE[f.type.toLowerCase()]
            ?? f.type) as DatasetField["type"],
          sensitive: f.sensitive || undefined,
          sortable: f.sortable,
        })));
        return;
      }
      const def = await recordBuilderApi.getType(identity, sourceKey);
      applySource(def.fields
        .filter((f) => f.kind === "SCALAR")
        .map((f) => ({
          key: f.name,
          label: f.labels?.[getLocale()] ?? f.labels?.vi ?? f.labels?.en ?? f.name,
          type: FIELD_TYPE[(f.typeRef ?? "string").toLowerCase()]
            ?? "STRING",
          sensitive: f.sensitive || undefined,
          sortable: Boolean(f.indexed || f.searchable
            || f.aggregatable || f.unique),
        })));
    } catch (e) {
      toastApiError(e);
    }
  }, [identity, updateDefinition]);

  const pagelessFeed = useCallback(
    (def: ReportDefinition, parameters: Record<string, unknown>,
      request: Parameters<typeof fetchPagelessRows>[3]) =>
      fetchPagelessRows(identity, def, parameters, request),
    [identity]);

  const validateSource = useCallback(
    (text: string) => validateReportSource(identity, text),
    [identity]);
  const applySource = useCallback(
    (text: string, currentHash: string | null,
      confirmOverwrite: boolean) => applyReportSource(
        identity, text, currentHash, confirmOverwrite),
    [identity]);

  if (!definition) return <EditorLoading centered />;

  return (
    <ReportDesigner
      identity={identity}
      readOnly={!canUpdate}
      permissionDenied={permissionState.status === "ready" && !canView}
      value={definition}
      onChange={updateDefinition}
      onSave={() => void save().catch(() => undefined)}
      onPublish={() => void publish()}
      onLoadVersions={() => fetchReportVersions(identity, definition.key)}
      onLoadJrxml={(def) => exportReportJrxml(identity, def)}
      onValidateSource={validateSource}
      onApplySource={applySource}
      onImportJrxml={canManageReportAcl ? async (jrxml) => {
        // Preview only: the designer shows inventory/loss/findings
        // and applies on explicit confirm (with undo). Permissions
        // are stripped again client-side so an imported definition
        // can never reach syncAcl on save/publish.
        const result = await importReportJrxml(identity, jrxml);
        if (result.definition?.permissions) {
          const { permissions: _stripped, ...rest } =
            result.definition;
          return { ...result, definition: rest };
        }
        return result;
      } : undefined}
      dirty={dirty}
      saving={saving}
      onCreateDataSource={onCreateDataSource}
      draftKey={`rd-draft:${identity.tenant}:${identity.user}:${model.key}`}
      onPreview={(def, parameters) => void preview(def, parameters)}
      onSamplePreview={(def, rows) => void samplePreview(def, rows)}
      onExport={(def, format, parameters) =>
        exportReport(def, format, parameters)}
      onPrint={(def, parameters) => printReport(def, parameters)}
      previewUrl={previewUrl}
      previewMode={previewMode}
      previewLoading={previewLoading}
      previewError={previewError}
      dataSources={dataSources.map((d) => ({
        key: d.key,
        label: d.labels?.[locale] ?? d.labels?.vi ?? d.labels?.en ?? d.key,
      }))}
      onDataSourceChange={(key) => void onDataSourceChange(key)}
      onLoadTableSourceFields={async (sourceKey) => {
        const catalog = await fetchReportDataset(
          identity, sourceKey).catch(() => null);
        if (catalog && catalog.length > 0) {
          return catalog.map((f) => ({
            key: f.key, label: f.label,
            type: (FIELD_TYPE[f.type.toLowerCase()]
              ?? f.type) as DatasetField["type"],
            sensitive: f.sensitive || undefined,
            sortable: f.sortable,
          }));
        }
        const typeDef = await recordBuilderApi
          .getType(identity, sourceKey).catch(() => null);
        return (typeDef?.fields ?? [])
          .filter((f) => f.kind === "SCALAR")
          .map((f) => ({
            key: f.name,
            label: f.labels?.[getLocale()] ?? f.labels?.vi
              ?? f.labels?.en ?? f.name,
            type: FIELD_TYPE[(f.typeRef ?? "string")
              .toLowerCase()] ?? "STRING",
            sensitive: f.sensitive || undefined,
            sortable: Boolean(f.indexed || f.searchable
              || f.aggregatable || f.unique),
          }));
      }}
      pagelessFeed={pagelessFeed}
      canManageReportAcl={canManageReportAcl}
      subreportOptionsLoading={subreportOptionsLoading}
      onLoadSubreportParameters={async (reportKey) => {
        const cached = subreportOptions
          .find((o) => o.key === reportKey)?.parameters;
        if (cached) return cached;
        const full = await designApi.getModel(
          identity, reportKey, "report");
        const parsed = parseReportDefinition(
          full.content, reportKey, reportKey);
        const parameters = (parsed?.parameters ?? []).map(
          (p) => ({ key: p.key, label: p.label || p.key }));
        setSubreportOptions((current) => current.map((o) =>
          o.key === reportKey ? { ...o, parameters } : o));
        return parameters;
      }}
      subreportOptions={subreportOptions.map((o) => ({
        key: o.key,
        label: o.labels?.[locale] ?? o.labels?.vi ?? o.labels?.en ?? o.label ?? o.key,
        parameters: o.parameters,
      }))}
    />
  );
}

