// Deprecation/version/migration metadata. Đợt này chỉ chốt metadata +
// kế hoạch migration; transform definition thật + impact report đếm
// definition đang dùng là đợt riêng (cần truy vấn phía server).
import { REGISTRY_VERSION } from './types';

export interface MigrationMeta {
  id: string;
  fromVersion: string;
  toVersion: string;
  /** Breaking = đổi default/appearance/ARIA/data-attribute hoặc xoá prop/enum. */
  breaking: boolean;
  descriptionKey: string;
  /** Tên transform thuần sẽ chạy khi migration được duyệt; chưa chạy tự động. */
  transform: string;
}

export const MIGRATIONS: readonly MigrationMeta[] = Object.freeze([
  {
    id: 'style-hex-to-tone',
    fromVersion: REGISTRY_VERSION,
    toVersion: '2.0.0',
    breaking: true,
    descriptionKey: 'elementRegistry.warning.deprecatedProp',
    transform: 'mapStyleHexToTone',
  },
]);

function parseSemver(version: string): [number, number, number] | null {
  const match = /^(\d+)\.(\d+)\.(\d+)$/.exec(version);
  if (!match) return null;
  return [Number(match[1]), Number(match[2]), Number(match[3])];
}

export function compareSemver(a: string, b: string): number {
  const pa = parseSemver(a);
  const pb = parseSemver(b);
  if (!pa || !pb) throw new Error(`elementRegistry.error.invalidVersion:${!pa ? a : b}`);
  for (let i = 0; i < 3; i += 1) {
    if (pa[i] !== pb[i]) return pa[i] - pb[i];
  }
  return 0;
}

/** Các migration cần chạy để đi từ fromVersion tới toVersion (theo thứ tự version). */
export function planMigration(fromVersion: string, toVersion: string): readonly MigrationMeta[] {
  if (compareSemver(fromVersion, toVersion) >= 0) return Object.freeze([]);
  return Object.freeze(
    MIGRATIONS
      .filter((m) => compareSemver(m.fromVersion, fromVersion) >= 0
        && compareSemver(m.toVersion, toVersion) <= 0)
      .sort((a, b) => compareSemver(a.toVersion, b.toVersion)),
  );
}
