import { getLocale, t } from "../../i18n";
import { modelMessages } from "./modelMessages";

/** Runtime helpers for the model-layer message fragment.
 * Kept apart from modelMessages.ts (pure data) so messages.ts can
 * spread the fragment without a circular import through i18n. */
export type ModelMessageKey = keyof typeof modelMessages.vi;

/**
 * Resolve a model-layer message in the current locale.
 *
 * Goes through the central `t()` once the integrator has spread
 * `modelMessages` into messages.ts. Until then `t()` falls back to
 * the key itself, so fall back to this fragment (same source text)
 * to keep this branch usable and testable on its own. After the
 * spread the central dictionary wins and the fallback never fires
 * for a present key.
 */
export function modelT(
  key: ModelMessageKey,
  params?: readonly unknown[],
): string {
  const central = t(key as never, params);
  if (central !== key) return central;
  const template = modelMessages[getLocale()][key]
    ?? modelMessages.en[key] ?? key;
  if (!params?.length) return template;
  return template.replace(/\{(\d+)\}/g, (match, index: string) => {
    const value = params[Number(index)];
    return value === undefined ? match : String(value);
  });
}

/**
 * Live label record: `record[key]` resolves through `labelOf` at
 * read time, so a module-level constant never freezes the locale
 * that was active at import. `Object.keys/entries`, spread and
 * `in` behave like a plain record with the given keys. Prefer the
 * getter functions (bandLabel, elementLabel, ...) in new code;
 * these records keep existing direct readers working unchanged.
 */
export function liveRecord<K extends string>(
  keys: readonly K[],
  labelOf: (key: K) => string,
): Record<K, string> {
  const keySet = new Set<string>(keys);
  return new Proxy({} as Record<K, string>, {
    get: (_target, prop) =>
      typeof prop === "string" && keySet.has(prop)
        ? labelOf(prop as K)
        : undefined,
    has: (_target, prop) =>
      typeof prop === "string" && keySet.has(prop),
    ownKeys: () => [...keys],
    getOwnPropertyDescriptor: (_target, prop) =>
      typeof prop === "string" && keySet.has(prop)
        ? {
          enumerable: true, configurable: true,
          value: labelOf(prop as K),
        }
        : undefined,
  });
}

/**
 * Live label array: every read rebuilds through `build`, so labels
 * follow the current locale. map/filter/find/length/spread/iterate
 * behave like the freshly built array. Prefer the getter functions
 * (functionCatalog, elementGroups, ...) in new code.
 */
export function liveArray<T>(build: () => T[]): T[] {
  return new Proxy([] as T[], {
    get: (_target, prop) => {
      const arr = build();
      const value = Reflect.get(arr, prop, arr);
      return typeof value === "function" ? value.bind(arr) : value;
    },
    has: (_target, prop) => Reflect.has(build(), prop),
    ownKeys: () => Reflect.ownKeys(build()),
    getOwnPropertyDescriptor: (_target, prop) =>
      Reflect.getOwnPropertyDescriptor(build(), prop),
  });
}
