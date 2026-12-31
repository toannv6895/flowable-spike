import { Button, Input, Select, Switch } from "antd";
import { useEffect, useState } from "react";
import { t } from "../i18n";
import type { Identity } from "../api/types";
import { setSharedStyleCatalog } from "./designerModel";
import { PropRowGate } from "./PropSection";
import { styleKeyChanged } from "./propChanged";
import {
  fetchSharedStyles, fetchTenantFonts, publishSharedStyle,
  uploadTenantFont, type SharedStyleInfo, type TenantFontInfo,
} from "./reportApi";
import {
  REPORT_LIMITS, bookmarkApplies, clampLength, uniqueBookmarkAnchor,
} from "./reportLimits";
import {
  ROTATABLE_TYPES, ROTATION_DEGREES,
  type ReportDefinition, type ReportElement, type ReportStyle,
} from "./reportTypes";

/** PARITY28-E gap panel: named style library + PDF bookmark /
 * internal anchor. Mounted at one marked point in the designer
 * shell (integrator/A owns the shell); all edits go through the
 * same emit() history as every other property.
 *
 * Lane D adds: cross-report shared styles (tenant-scoped,
 * pinned version), tenant font upload/list, and element
 * rotation. Server-backed sections render only with identity. */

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

/** Latest version per shared-style key, for the picker. */
export function latestSharedStyles(
  styles: SharedStyleInfo[],
): SharedStyleInfo[] {
  const byKey = new Map<string, SharedStyleInfo>();
  for (const style of styles) {
    const current = byKey.get(style.key);
    if (!current || style.version > current.version) {
      byKey.set(style.key, style);
    }
  }
  return [...byKey.values()].sort((a, b) =>
    a.key.localeCompare(b.key));
}

type Props = {
  value: ReportDefinition;
  emit: (next: ReportDefinition, history?: boolean) => void;
  primary?: ReportElement;
  patchPrimary?: (patch: Partial<ReportElement>) => void;
  locked?: boolean;
  identity?: Identity;
  /** S6: PropSection's changed scan reads element props and
   *  cannot see inside this component, so the designer passes
   *  styleKeyChanged(primary) here for the section to surface
   *  in Basic; the row gate below uses the same predicate. */
  surfaceChanged?: boolean;
};

export function StyleBookmarkPanel({
  value, emit, primary, patchPrimary, locked, identity,
}: Props) {
  const [newKey, setNewKey] = useState("");
  const [shared, setShared] = useState<SharedStyleInfo[]>([]);
  const [fonts, setFonts] = useState<TenantFontInfo[]>([]);
  const [fontKey, setFontKey] = useState("");
  const [failed, setFailed] = useState(false);
  const styles = value.styles ?? [];

  useEffect(() => {
    if (!identity) return;
    let live = true;
    fetchSharedStyles(identity)
      .then((list) => {
        if (!live) return;
        setShared(list);
        setSharedStyleCatalog(list.map((s) => ({
          key: s.key, version: s.version,
          props: s.props as Partial<ReportStyle>,
        })));
      })
      .catch(() => { if (live) setFailed(true); });
    fetchTenantFonts(identity)
      .then((list) => { if (live) setFonts(list); })
      .catch(() => { if (live) setFailed(true); });
    return () => { live = false; };
  }, [identity]);

  if (!primary) {
    // Report level: named style library (create / delete unused),
    // shared styles, tenant fonts.
    return (
      <div data-parity28-e="style-library">
        {styles.map((style) => {
          const used = styleUsage(value, style.key);
          return (
            <div className="rd-row" key={style.key}>
              <span className="rd-grow">
                {style.key} · {used}
                {style.sharedRef
                  ? ` · ${style.sharedRef.key}@v${style.sharedRef.version}`
                  : ""}
              </span>
              {identity && !style.sharedRef && (
                <Button size="small" disabled={locked}
                  aria-label={`${t("reportPanels.sharedStylePublish")} ${style.key}`}
                  onClick={() => {
                    const { key: _k, sharedRef: _r, ...props } =
                      style;
                    publishSharedStyle(identity,
                      style.key.toLowerCase()
                        .replace(/[^a-z0-9-]/g, "-"),
                      style.key,
                      props as Record<string, unknown>)
                      .then(() => fetchSharedStyles(identity))
                      .then(setShared)
                      .catch(() => setFailed(true));
                  }}>
                  {t("reportPanels.sharedStylePublish")}
                </Button>
              )}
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
            placeholder={t('reportDesigner.styleNamePlaceholder')}
            value={newKey}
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
        {identity && (
          <>
            <div className="rd-row">
              <span className="rd-grow">
                {t("reportPanels.sharedStyles")}
              </span>
            </div>
            {latestSharedStyles(shared).map((style) => (
              <div className="rd-row"
                key={`${style.key}@${style.version}`}>
                <span className="rd-grow">
                  {style.label ?? style.key} · v{style.version}
                </span>
                <Button size="small" disabled={locked}
                  aria-label={`${t("reportPanels.sharedStyleAdd")} ${style.key}`}
                  onClick={() => {
                    const key = nextStyleKey(value);
                    emit({
                      ...value,
                      styles: [...styles, {
                        key,
                        sharedRef: {
                          key: style.key,
                          version: style.version,
                        },
                      }],
                    });
                  }}>
                  {t("reportPanels.sharedStyleAdd")}
                </Button>
              </div>
            ))}
            <div className="rd-row">
              <span className="rd-grow">
                {t("reportPanels.tenantFonts")}
              </span>
            </div>
            {fonts.map((font) => (
              <div className="rd-row"
                key={`${font.key}@${font.version}`}>
                <span className="rd-grow">
                  {font.familyName} · v{font.version}
                </span>
                <Button size="small" disabled={locked}
                  aria-label={`${t("reportPanels.tenantFontSetDefault")} ${font.familyName}`}
                  onClick={() => emit({
                    ...value, defaultFontFamily: font.ref,
                  })}>
                  {t("reportPanels.tenantFontSetDefault")}
                </Button>
              </div>
            ))}
            <div className="rd-row">
              <Input size="small" className="rd-grow"
                disabled={locked}
                aria-label={t("reportPanels.tenantFontKey")}
                placeholder={t("reportPanels.tenantFontKey")}
                value={fontKey}
                onChange={(e) => setFontKey(e.target.value)} />
              <label className="rd-grow">
                <span className="rd-sr-only">
                  {t("reportPanels.tenantFontUpload")}
                </span>
                <input type="file" accept=".ttf,.otf"
                  disabled={locked || !fontKey.trim()}
                  aria-label={t("reportPanels.tenantFontUpload")}
                  onChange={(e) => {
                    const file = e.target.files?.[0];
                    if (!file) return;
                    uploadTenantFont(identity,
                      fontKey.trim().toLowerCase()
                        .replace(/[^a-z0-9-]/g, "-"), file)
                      .then(() => fetchTenantFonts(identity))
                      .then((list) => {
                        setFonts(list);
                        setFontKey("");
                      })
                      .catch(() => setFailed(true));
                    e.target.value = "";
                  }} />
              </label>
            </div>
            {failed && (
              <div className="rd-row" role="alert">
                <span className="rd-grow">
                  {t("reportPanels.sharedAssetFailed")}
                </span>
              </div>
            )}
          </>
        )}
      </div>
    );
  }

  const bookmark = primary.bookmark;
  const anchors = bookmarkAnchors(value);
  const styleChanged = styleKeyChanged(primary);
  return (
    <div data-parity28-e="element">
      <PropRowGate label={t("reportPanels.gapStyleName")}
        surfaceChanged={styleChanged}>
      <div className="rd-row" data-ui-gate-prop="element.style-key"
        data-ui-gate-prop-changed={styleChanged ? "" : undefined}
        data-ui-gate-prop-surface={styleChanged ? "" : undefined}>
        <span>
          {styleChanged && (
            <i className="rd-prop-marker" aria-hidden
              title={t('reportDesigner.propChanged')}
              data-ui-gate-prop-marker="" />
          )}
          {t("reportPanels.gapStyleName")}
        </span>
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
      </PropRowGate>
      {ROTATABLE_TYPES.has(primary.type) && (
        <PropRowGate label={t("reportPanels.elementRotation")}>
        <div className="rd-row">
          <span>{t("reportPanels.elementRotation")}</span>
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t("reportPanels.elementRotation")}
            value={primary.rotationDeg ?? 0}
            options={ROTATION_DEGREES.map((deg) => ({
              value: deg, label: `${deg}°`,
            }))}
            onChange={(deg) => patchPrimary?.({
              rotationDeg: deg === 0 ? undefined : deg,
            })} />
        </div>
        </PropRowGate>
      )}
      {bookmarkApplies(primary.type) && (
      <PropRowGate label={t("reportPanels.gapBookmark")}>
      <div className="rd-row">
        <span>{t("reportPanels.gapBookmark")}</span>
        <Switch size="small" disabled={locked} style={{ flex: "none", width: 44 }}
          aria-label={t("reportPanels.gapBookmark")}
          checked={!!bookmark}
          onChange={(v) => patchPrimary?.({
            bookmark: v ? {
              anchor: uniqueBookmarkAnchor(
                primary.key.replace(/[^A-Za-z0-9_-]/g, "_"),
                anchors),
              label: clampLength(primary.text ?? "",
                REPORT_LIMITS.bookmarkLabelMaxLength)
                || clampLength(primary.key,
                  REPORT_LIMITS.bookmarkLabelMaxLength),
              level: 1,
            } : undefined,
          })} />
      </div>
      </PropRowGate>
      )}
      {bookmark && (
        <PropRowGate label={t("reportPanels.gapBookmarkLabel")}>
          <div className="rd-row">
            <Input size="small" className="rd-grow" disabled={locked}
              maxLength={REPORT_LIMITS.bookmarkLabelMaxLength}
              aria-label={t("reportPanels.gapBookmarkLabel")}
              value={bookmark.label}
              onChange={(e) => patchPrimary?.({
                bookmark: { ...bookmark, label: e.target.value },
              })} />
            <Select size="small" disabled={locked}
              aria-label={t("reportPanels.gapBookmarkLevel")}
              value={bookmark.level ?? 1}
              options={Array.from({
                length: REPORT_LIMITS.tocMaxLevel.max
                  - REPORT_LIMITS.tocMaxLevel.min + 1,
              }, (_v, i) => REPORT_LIMITS.tocMaxLevel.min + i)
                .map((n) => ({ value: n, label: n }))}
              onChange={(level) => patchPrimary?.({
                bookmark: { ...bookmark, level: level as 1 | 2 | 3 },
              })} />
          </div>
        </PropRowGate>
      )}
      {primary.type === "HYPERLINK" && anchors.length > 0 && (
        <PropRowGate label={t("reportPanels.gapInternalAnchor")}>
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
        </PropRowGate>
      )}
    </div>
  );
}
