import {
  useCallback, useEffect, useMemo, useRef, useState,
} from "react";
import { designApi, DesignModel } from "../api/design";
import { Identity } from "../api/types";
import { recordBuilderApi } from "../api/recordBuilder";
import { EditorLoading, toastApiError, toastError, toastSuccess }
  from "../components/ui";
import { usePublishEditorVersion } from "../components/editorVersion";
import { useSaveAllRegistration } from "../components/saveAll";
import ReportDesigner, { type ReportExportFormat } from "./ReportDesigner";
import { createEmptyReport } from "./designerModel";
import {
  downloadBlob, parseReportDefinition, printBlob, renderReport,
} from "./reportApi";
import type { DatasetField, ReportDefinition } from "./reportTypes";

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
  const [dataSources, setDataSources] =
    useState<{ key: string; label: string }[]>([]);
  const previewUrlRef = useRef<string | null>(null);
  usePublishEditorVersion(`${model.type}/${model.key}`, version);

  useEffect(() => {
    let cancelled = false;
    designApi.getModel(identity, model.key, model.type)
      .then((full) => {
        if (cancelled) return;
        const parsed = parseReportDefinition(
          full.content, model.refKey, model.name)
          ?? createEmptyReport(model.refKey, model.name);
        setDefinition(parsed);
        setVersion(full.version);
        setSavedJson(JSON.stringify(parsed));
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
            label: d.labels?.vi ?? d.labels?.en ?? d.typeKey,
          })));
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

  const save = useCallback(async () => {
    if (!definition) return;
    setSaving(true);
    try {
      const saved = await designApi.saveModelContent(
        identity, model, JSON.stringify(definition), version);
      setVersion(saved.version);
      setSavedJson(JSON.stringify(definition));
      toastSuccess("Đã lưu");
    } catch (e) {
      toastApiError(e);
      throw e;
    } finally {
      setSaving(false);
    }
  }, [definition, identity, model, version]);

  useSaveAllRegistration(saveTabId, model.name, dirty, save);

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

  const preview = useCallback(async (def: ReportDefinition) => {
    setPreviewLoading(true);
    setPreviewError(null);
    try {
      const blob = await renderReport(identity, "preview", def);
      if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
      const url = URL.createObjectURL(blob);
      previewUrlRef.current = url;
      setPreviewUrl(url);
    } catch (e) {
      setPreviewError(e instanceof Error ? e.message : "Không tạo được bản xem trước");
    } finally {
      setPreviewLoading(false);
    }
  }, [identity]);

  const printReport = useCallback(async (def: ReportDefinition) => {
    try {
      printBlob(await renderReport(identity, "print", def));
    } catch (e) {
      toastError(e instanceof Error ? e.message : "Không in được báo cáo");
    }
  }, [identity]);

  const exportReport = useCallback(async (
    def: ReportDefinition, format: ReportExportFormat,
  ) => {
    try {
      const blob = await renderReport(identity, "export", def, format);
      downloadBlob(blob, `${def.key}.${format.toLowerCase()}`);
    } catch (e) {
      toastError(e instanceof Error ? e.message : "Không xuất được báo cáo");
    }
  }, [identity]);

  const onDataSourceChange = useCallback(async (sourceKey: string) => {
    try {
      const def = await recordBuilderApi.getType(identity, sourceKey);
      setDefinition((current) => current ? {
        ...current,
        dataset: {
          ...current.dataset,
          sourceType: "RECORD_TYPE",
          sourceKey,
          fields: def.fields
            .filter((f) => f.kind === "SCALAR")
            .map((f) => ({
              key: f.name,
              label: f.labels?.vi ?? f.labels?.en ?? f.name,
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

  if (!definition) return <EditorLoading centered />;

  return (
    <ReportDesigner
      value={definition}
      onChange={setDefinition}
      onSave={() => void save().catch(() => undefined)}
      dirty={dirty}
      saving={saving}
      onPreview={(def) => void preview(def)}
      onPrint={(def) => void printReport(def)}
      onExport={(def, format) => void exportReport(def, format)}
      previewUrl={previewUrl}
      previewLoading={previewLoading}
      previewError={previewError}
      dataSources={dataSources}
      onDataSourceChange={(key) => void onDataSourceChange(key)}
    />
  );
}
