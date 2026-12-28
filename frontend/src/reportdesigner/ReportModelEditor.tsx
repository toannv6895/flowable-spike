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
import {
  createEmptyReport, mergeAclEntries, migrateFlowLayout,
  permissionsFromAclEntries,
} from "./designerModel";
import {
  downloadBlob, exportReportJrxml, fetchPagelessRows, fetchReportAcl,
  fetchReportDataset, fetchReportVersions, parseReportDefinition,
  importReportJrxml, printBlob, publishReport, renderReport,
  renderReportWithMeta,
  replaceReportAcl, saveReportDraft,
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
  onDirtyChange }: {
  identity: Identity;
  model: DesignModel;
  saveTabId?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [definition, setDefinition] = useState<ReportDefinition | null>(null);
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
  const [dataSources, setDataSources] =
    useState<{ key: string; labels?: Record<string, string> }[]>([]);
  const [subreportOptions, setSubreportOptions] =
    useState<{ key: string; labels?: Record<string, string> }[]>([]);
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
        setDefinition(parsed);
        setVersion(full.version);
        setSavedJson(JSON.stringify(parsed));
        // Stored ACL is the enforced truth; surface its group
        // allows in the designer when the definition carries no
        // permissions block yet. savedJson moves with it, so
        // opening the report is not itself an unsaved edit.
        if (!parsed.permissions) {
          fetchReportAcl(identity, parsed.key)
            .then((entries) => {
              if (cancelled) return;
              const permissions = permissionsFromAclEntries(entries);
              if (!permissions) return;
              const withAcl = { ...parsed, permissions };
              setDefinition((current) => current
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
        setDefinition(empty);
        setSavedJson(JSON.stringify(empty));
        toastApiError(e);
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
      .then((models) => {
        if (cancelled) return;
        setSubreportOptions(models
          .filter((m) => m.deployedVersion != null
            || m.status === "deployed")
          .map((m) => ({ key: m.refKey, label: m.name })));
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity, model.key, model.type, model.refKey, model.name]);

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
    if (!canManageReportAcl || def.permissions === undefined) return;
    const existing = await fetchReportAcl(identity, def.key)
      .catch(() => []);
    await replaceReportAcl(identity, def.key,
      mergeAclEntries(existing, def.permissions));
  }, [identity, canManageReportAcl]);

  const save = useCallback(async () => {
    if (!definition) return;
    setSaving(true);
    try {
      const saved = await designApi.saveModelContent(
        identity, model, JSON.stringify(definition), version);
      // Keep the report-store draft in sync: render-by-key and
      // subreports resolve from there, not the design model.
      const draft = await saveReportDraft(identity, definition);
      await syncAcl(definition);
      setVersion(saved.version);
      setSavedJson(JSON.stringify(definition));
      toastSuccess(t('reportPanels.modelSaved'));
      toastEngineWarnings(draft.warnings);
    } catch (e) {
      toastApiError(e);
      throw e;
    } finally {
      setSaving(false);
    }
  }, [definition, identity, model, version, syncAcl]);

  useSaveAllRegistration(saveTabId, model.name, dirty, save);

  const publish = useCallback(async () => {
    if (!definition) return;
    setSaving(true);
    try {
      if (dirty) {
        const saved = await designApi.saveModelContent(
          identity, model, JSON.stringify(definition), version);
        setVersion(saved.version);
        setSavedJson(JSON.stringify(definition));
      }
      const draft = await saveReportDraft(identity, definition);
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
  }, [definition, dirty, identity, model, version, syncAcl]);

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
      const useSample = !def.dataset.sourceKey
        || def.dataset.fields.length === 0;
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
      const message = e instanceof Error
        ? e.message : t('reportPanels.modelPreviewFailed');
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
      const message = e instanceof Error
        ? e.message : t('reportPanels.modelSamplePreviewFailed');
      setPreviewError(message);
      toastError(message);
    } finally {
      setPreviewLoading(false);
    }
  }, [identity]);

  const exportReport = useCallback(async (
    def: ReportDefinition, format: ReportExportFormat,
    parameters: Record<string, unknown> = {},
  ) => {
    try {
      const blob = await renderReport(
        identity, "export", def, format, parameters);
      downloadBlob(blob, `${def.key}.${format.toLowerCase()}`);
    } catch (e) {
      toastError(e instanceof Error ? e.message : t('reportPanels.modelExportFailed'));
    }
  }, [identity]);

  const printReport = useCallback(async (
    def: ReportDefinition,
    parameters: Record<string, unknown> = {},
  ) => {
    try {
      const blob = await renderReport(
        identity, "print", def, "PDF", parameters);
      printBlob(blob);
    } catch (e) {
      toastError(e instanceof Error ? e.message : t('reportPanels.modelPrintFailed'));
    }
  }, [identity]);

  const onDataSourceChange = useCallback(async (sourceKey: string) => {
    try {
      // Catalog server: sensitive/masked suy tu record type + RBAC,
      // khong tin khai bao client. Loi thi fallback record builder.
      const catalog = await fetchReportDataset(identity, sourceKey)
        .catch(() => null);
      if (catalog && catalog.length > 0) {
        setDefinition((current) => current ? {
          ...current,
          dataset: {
            ...current.dataset,
            sourceType: "RECORD_TYPE",
            sourceKey,
            // Child rows/sort/filters referenced the old source;
            // keeping them would fail validation or, worse,
            // bind same-named fields of the new source.
            detail: undefined,
            sort: undefined,
            filters: undefined,
            fields: catalog.map((f) => ({
              key: f.key,
              label: f.label,
              type: (FIELD_TYPE[f.type.toLowerCase()]
                ?? f.type) as DatasetField["type"],
              sensitive: f.sensitive || undefined,
            })),
          },
        } : current);
        return;
      }
      const def = await recordBuilderApi.getType(identity, sourceKey);
      setDefinition((current) => current ? {
        ...current,
        dataset: {
          ...current.dataset,
          sourceType: "RECORD_TYPE",
          sourceKey,
          detail: undefined,
          sort: undefined,
          filters: undefined,
          fields: def.fields
            .filter((f) => f.kind === "SCALAR")
            .map((f) => ({
              key: f.name,
              label: f.labels?.[getLocale()] ?? f.labels?.vi ?? f.labels?.en ?? f.name,
              type: FIELD_TYPE[(f.typeRef ?? "string").toLowerCase()]
                ?? "STRING",
              sensitive: f.sensitive || undefined,
            })),
        },
      } : current);
    } catch (e) {
      toastApiError(e);
    }
  }, [identity]);

  const pagelessFeed = useCallback(
    (def: ReportDefinition, parameters: Record<string, unknown>,
      request: Parameters<typeof fetchPagelessRows>[3]) =>
      fetchPagelessRows(identity, def, parameters, request),
    [identity]);

  if (!definition) return <EditorLoading centered />;

  return (
    <ReportDesigner
      readOnly={!canUpdate}
      permissionDenied={permissionState.status === "ready" && !canView}
      value={definition}
      onChange={setDefinition}
      onSave={() => void save().catch(() => undefined)}
      onPublish={() => void publish()}
      onLoadVersions={() => fetchReportVersions(identity, definition.key)}
      onLoadJrxml={(def) => exportReportJrxml(identity, def)}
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
      onPreview={(def, parameters) => void preview(def, parameters)}
      onSamplePreview={(def, rows) => void samplePreview(def, rows)}
      onExport={(def, format, parameters) =>
        void exportReport(def, format, parameters)}
      onPrint={(def, parameters) => void printReport(def, parameters)}
      previewUrl={previewUrl}
      previewMode={previewMode}
      previewLoading={previewLoading}
      previewError={previewError}
      dataSources={dataSources.map((d) => ({
        key: d.key,
        label: d.labels?.[locale] ?? d.labels?.vi ?? d.labels?.en ?? d.key,
      }))}
      onDataSourceChange={(key) => void onDataSourceChange(key)}
      pagelessFeed={pagelessFeed}
      canManageReportAcl={canManageReportAcl}
      subreportOptions={subreportOptions.map((o) => ({
        key: o.key,
        label: o.labels?.[locale] ?? o.labels?.vi ?? o.labels?.en ?? o.key,
      }))}
    />
  );
}
