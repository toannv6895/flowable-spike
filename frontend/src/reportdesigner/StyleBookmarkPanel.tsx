import { Button, Input, InputNumber, Select, Switch } from "antd";
import { useState } from "react";
import { t } from "../i18n";
import type {
  ReportDefinition, ReportElement, ReportStyle,
} from "./reportTypes";

/** PARITY28-E gap panel: named style library + PDF bookmark /
 * internal anchor. Mounted at one marked point in the designer
 * shell (integrator/A owns the shell); all edits go through the
 * same emit() history as every other property. */

export function styleUsage(
  def: ReportDefinition, styleKey: string,
): number {
  let count = 0;
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.styleKey === styleKey) count += 1;
      for (const child of element.container?.children
        ?? element.container?.elements ?? []) {
        if (child.styleKey === styleKey) count += 1;
      }
    }
  }
  return count;
}

export function nextStyleKey(def: ReportDefinition): string {
  const used = new Set((def.styles ?? []).map((s) => s.key));
  let n = 1;
  while (used.has(`style_${n}`)) n += 1;
  return `style_${n}`;
}

export function bookmarkAnchors(def: ReportDefinition): string[] {
  const anchors: string[] = [];
  for (const band of def.bands) {
    for (const element of band.elements) {
      if (element.bookmark?.anchor) anchors.push(element.bookmark.anchor);
    }
  }
  return anchors;
}

type Props = {
  value: ReportDefinition;
  emit: (next: ReportDefinition, history?: boolean) => void;
  primary?: ReportElement;
  patchPrimary?: (patch: Partial<ReportElement>) => void;
  patchStyle?: (patch: Partial<ReportStyle>) => void;
  locked?: boolean;
};

export function StyleBookmarkPanel({
  value, emit, primary, patchPrimary, patchStyle, locked,
}: Props) {
  const [newKey, setNewKey] = useState("");
  const styles = value.styles ?? [];
  const primaryStyle = primary
    ? styles.find((s) => s.key === primary.styleKey) : undefined;

  if (!primary) {
    // Report level: named style library (create / delete unused).
    return (
      <div className="rd-prop-section" data-parity28-e="style-library">
        <div className="rd-group-title">
          {t("reportPanels.gapStyleLibrary")}
        </div>
        {styles.map((style) => {
          const used = styleUsage(value, style.key);
          return (
            <div className="rd-row" key={style.key}>
              <span className="rd-grow">
                {style.key} · {used}
              </span>
              <Button size="small" disabled={locked || used > 0}
                aria-label={`${t("reportDesigner.delete")} ${style.key}`}
                onClick={() => emit({
                  ...value,
                  styles: styles.filter((s) => s.key !== style.key),
                })}>
                {t("reportDesigner.delete")}
              </Button>
            </div>
          );
        })}
        <div className="rd-row">
          <Input size="small" className="rd-grow" disabled={locked}
            aria-label={t("reportPanels.gapStyleName")}
            placeholder={nextStyleKey(value)} value={newKey}
            onChange={(e) => setNewKey(e.target.value)} />
          <Button size="small" disabled={locked}
            onClick={() => {
              const key = (newKey.trim() || nextStyleKey(value))
                .replace(/[^A-Za-z0-9_-]/g, "_");
              if (styles.some((s) => s.key === key)) return;
              emit({ ...value, styles: [...styles, { key }] });
              setNewKey("");
            }}>
            {t("reportDesigner.add")}
          </Button>
        </div>
      </div>
    );
  }

  const bookmark = primary.bookmark;
  const anchors = bookmarkAnchors(value);
  return (
    <div className="rd-prop-section" data-parity28-e="element">
      <div className="rd-group-title">
        {t("reportPanels.gapStyleLibrary")}
      </div>
      <div className="rd-row">
        <span>{t("reportPanels.gapStyleName")}</span>
        <Select size="small" className="rd-grow" disabled={locked}
          aria-label={t("reportPanels.gapStyleName")}
          value={primary.styleKey ?? ""}
          options={[
            { value: "", label: t("reportDesigner.nonePlaceholder") },
            ...styles.map((s) => ({ value: s.key, label: s.key })),
          ]}
          onChange={(key) => patchPrimary?.({
            styleKey: key || undefined,
          })} />
      </div>
      <div className="rd-row">
        <span>{t("reportDesigner.underline")}</span>
        <Switch size="small" disabled={locked} style={{ flex: "none", width: 44 }}
          aria-label={t("reportDesigner.underline")}
          checked={!!primaryStyle?.underline}
          onChange={(v) => patchStyle?.({ underline: v })} />
        <span>{t("reportPanels.gapStrikethrough")}</span>
        <Switch size="small" disabled={locked} style={{ flex: "none", width: 44 }}
          aria-label={t("reportPanels.gapStrikethrough")}
          checked={!!primaryStyle?.strikethrough}
          onChange={(v) => patchStyle?.({ strikethrough: v })} />
      </div>
      <div className="rd-row">
        <span>{t("reportPanels.gapLineSpacing")}</span>
        <InputNumber size="small" disabled={locked} min={0.8} max={3}
          step={0.1} aria-label={t("reportPanels.gapLineSpacing")}
          value={primaryStyle?.lineSpacing ?? 1}
          onChange={(v) => patchStyle?.({
            lineSpacing: typeof v === "number" ? v : undefined,
          })} />
      </div>
      <div className="rd-group-title">
        {t("reportPanels.gapBookmark")}
      </div>
      <div className="rd-row">
        <span>{t("reportPanels.gapBookmark")}</span>
        <Switch size="small" disabled={locked} style={{ flex: "none", width: 44 }}
          aria-label={t("reportPanels.gapBookmark")}
          checked={!!bookmark}
          onChange={(v) => patchPrimary?.({
            bookmark: v ? {
              anchor: primary.key.replace(/[^A-Za-z0-9_-]/g, "_"),
              label: primary.text?.slice(0, 200) || primary.key,
              level: 1,
            } : undefined,
          })} />
      </div>
      {bookmark && (
        <>
          <div className="rd-row">
            <Input size="small" className="rd-grow" disabled={locked}
              aria-label={t("reportPanels.gapBookmarkLabel")}
              value={bookmark.label}
              onChange={(e) => patchPrimary?.({
                bookmark: { ...bookmark, label: e.target.value },
              })} />
            <Select size="small" disabled={locked}
              aria-label={t("reportPanels.gapBookmarkLevel")}
              value={bookmark.level ?? 1}
              options={[1, 2, 3].map((n) => ({ value: n, label: n }))}
              onChange={(level) => patchPrimary?.({
                bookmark: { ...bookmark, level: level as 1 | 2 | 3 },
              })} />
          </div>
          <div className="rd-row">
            <span>{bookmark.anchor}</span>
          </div>
        </>
      )}
      {primary.type === "HYPERLINK" && anchors.length > 0 && (
        <div className="rd-row">
          <span>{t("reportPanels.gapInternalAnchor")}</span>
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t("reportPanels.gapInternalAnchor")}
            value={primary.hyperlink?.anchor ?? ""}
            options={[
              { value: "", label: t("reportDesigner.nonePlaceholder") },
              ...anchors.map((a) => ({ value: a, label: a })),
            ]}
            onChange={(anchor) => patchPrimary?.({
              hyperlink: anchor ? { anchor }
                : { url: primary.hyperlink?.url ?? "https://example.com" },
            })} />
        </div>
      )}
    </div>
  );
}
