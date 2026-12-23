// Cửa duy nhất của icon registry hành động (F3). Màn import từ
// `../icons` / `../../icons`, không import sâu registry.ts — trừ
// linter/test đọc dữ liệu thuần qua chính cửa này.
export {
  CanonicalIcon, DOMAIN_ICON_CROSSWALK, ICON_ALIASES,
  ICON_REGISTRY_DATA, dataIconFor, iconFor,
} from './registry';
export type {
  CanonicalAction, DomainIconPair, IconAlias, IconContext,
} from './registry';
