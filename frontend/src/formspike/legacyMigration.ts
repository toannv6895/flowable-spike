import {
  LEGACY_VARIANT_TYPES, PALETTE_BUSINESS_TYPES, migrateLegacyPatch,
} from './builder';
import type { ComponentType, FormComponent } from './schema';

/**
 * R61 quét/migrate definition type cũ an toàn.
 * - Type variant/preset cũ (LEGACY_VARIANT_TYPES): migrate sang
 *   control gốc + cấu hình bằng migrateLegacyPatch, giữ nhãn/biến.
 * - Type nghiệp vụ cũ (PALETTE_BUSINESS_TYPES): không tự migrate
 *   (đường đi là Custom block/plugin), chỉ đếm để báo cáo.
 * Dry-run mặc định ở tầng gọi: hàm này thuần, không ghi storage.
 * Chỉ xoá code type cũ khi quét definition lưu trữ = 0.
 */
export interface LegacyScanReport {
  totalComponents: number;
  legacyVariant: Partial<Record<ComponentType, number>>;
  business: Partial<Record<ComponentType, number>>;
  migratable: number;
  businessTotal: number;
}

function walk(
  components: FormComponent[],
  visit: (component: FormComponent) => FormComponent,
): FormComponent[] {
  return components.map((component) => {
    const next = visit(component);
    const clone: FormComponent = { ...next };
    if (clone.components) clone.components = walk(clone.components, visit);
    if (clone.tabs) {
      clone.tabs = clone.tabs.map((tab) => ({
        ...tab, components: walk(tab.components, visit),
      }));
    }
    for (const key of ['steps', 'sections'] as const) {
      if (clone[key]) {
        clone[key] = clone[key]!.map((section) => ({
          ...section, components: walk(section.components, visit),
        }));
      }
    }
    return clone;
  });
}

export function scanLegacyTypes(
  components: FormComponent[],
): LegacyScanReport {
  const report: LegacyScanReport = {
    totalComponents: 0, legacyVariant: {}, business: {},
    migratable: 0, businessTotal: 0,
  };
  walk(components, (component) => {
    report.totalComponents += 1;
    if (LEGACY_VARIANT_TYPES[component.type]) {
      report.legacyVariant[component.type] =
        (report.legacyVariant[component.type] ?? 0) + 1;
      report.migratable += 1;
    }
    if (PALETTE_BUSINESS_TYPES.includes(component.type)) {
      report.business[component.type] =
        (report.business[component.type] ?? 0) + 1;
      report.businessTotal += 1;
    }
    return component;
  });
  return report;
}

/** Migrate cây component: type cũ -> gốc + cấu hình. Idempotent:
 * chạy lần hai không đổi gì (type gốc không còn trong bảng cũ). */
export function migrateLegacyComponents(
  components: FormComponent[],
): FormComponent[] {
  return walk(components, (component) => {
    if (!LEGACY_VARIANT_TYPES[component.type]) return component;
    return { ...component, ...migrateLegacyPatch(component) };
  });
}

export function mergeScanReports(
  reports: LegacyScanReport[],
): LegacyScanReport {
  const merged: LegacyScanReport = {
    totalComponents: 0, legacyVariant: {}, business: {},
    migratable: 0, businessTotal: 0,
  };
  for (const report of reports) {
    merged.totalComponents += report.totalComponents;
    merged.migratable += report.migratable;
    merged.businessTotal += report.businessTotal;
    for (const [type, count] of Object.entries(report.legacyVariant)) {
      const key = type as ComponentType;
      merged.legacyVariant[key] = (merged.legacyVariant[key] ?? 0) + (count ?? 0);
    }
    for (const [type, count] of Object.entries(report.business)) {
      const key = type as ComponentType;
      merged.business[key] = (merged.business[key] ?? 0) + (count ?? 0);
    }
  }
  return merged;
}
