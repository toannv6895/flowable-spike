import type {
  ParameterOption, ReportParameter,
} from "./reportTypes";

/**
 * Runtime parameter prompt logic shared by the PDF preview bar
 * and the Pageless viewer, so both surfaces bind the same values
 * the server policy accepts: multi-select binds a list,
 * DATE_RANGE binds {from, to}, and changing a cascade parent
 * resets every descendant (the server re-checks the child
 * against the parent fail-closed; resetting here is UX, not the
 * security gate).
 */

export type ParameterValues = Record<string, unknown>;

function canonical(value: unknown): string {
  if (typeof value === "number" && Number.isFinite(value)) {
    return `N:${value}`;
  }
  return `${typeof value}:${String(value)}`;
}

/** Options a cascading child may pick under the bound parent. */
export function visibleParameterOptions(
  param: ReportParameter, values: ParameterValues,
): ParameterOption[] {
  const options = param.options ?? [];
  if (!param.dependsOn) return options;
  const parent = values[param.dependsOn];
  const parentValues = new Set(
    (Array.isArray(parent) ? parent : [parent])
      .filter((v) => v !== null && v !== undefined && v !== "")
      .map(canonical));
  if (parentValues.size === 0) return [];
  return options.filter((option) =>
    option.parentValue !== undefined
    && parentValues.has(canonical(option.parentValue)));
}

/** Empty value shape per parameter kind (cascade reset target). */
export function emptyParameterValue(
  param: ReportParameter,
): unknown {
  if (param.multiValue) return [];
  if (param.type === "DATE_RANGE") return null;
  return "";
}

/**
 * Set one parameter and reset its cascade descendants
 * transitively: a district chosen under the old province must
 * never survive a province change into the next render.
 */
export function applyParameterChange(
  params: readonly ReportParameter[],
  values: ParameterValues,
  key: string, value: unknown,
): ParameterValues {
  const next: ParameterValues = { ...values, [key]: value };
  const queue = [key];
  const reset = new Set<string>();
  while (queue.length > 0) {
    const parent = queue.shift()!;
    for (const param of params) {
      if (param.dependsOn === parent && !reset.has(param.key)) {
        reset.add(param.key);
        next[param.key] = emptyParameterValue(param);
        queue.push(param.key);
      }
    }
  }
  return next;
}

/** Required-and-empty check for the prompt bar. */
export function isParameterMissing(
  param: ReportParameter, value: unknown,
): boolean {
  if (!param.required) return false;
  if (value === null || value === undefined || value === "") {
    return true;
  }
  if (Array.isArray(value)) {
    return value.length === 0
      || value.every((item) => item === null || item === "");
  }
  if (param.type === "DATE_RANGE"
      && typeof value === "object") {
    const range = value as { from?: unknown; to?: unknown };
    return !range.from && !range.to;
  }
  return false;
}

/**
 * Values as sent to the server (PDF preview and Pageless feed
 * alike): an untouched parameter is omitted, never sent as the
 * empty string the prompt state uses for "not chosen yet"
 * (QA MISSING F-02: previewing before picking a cascade child
 * sent "" and the server refused it as out-of-options, leaking
 * the raw parameter key). The server treats "" as unset too;
 * omitting here keeps the wire shape honest. A chosen value,
 * including false/0 and an empty multi-select list, passes
 * through unchanged.
 */
export function parameterSubmitValues(
  params: readonly ReportParameter[],
  values: ParameterValues,
): ParameterValues {
  const out: ParameterValues = { ...values };
  for (const param of params) {
    const value = out[param.key];
    if (value === "" || value === null || value === undefined) {
      delete out[param.key];
      continue;
    }
    if (param.type === "DATE_RANGE") {
      const range = value && typeof value === "object"
        && !Array.isArray(value)
        ? value as { from?: unknown; to?: unknown }
        : null;
      if (!range || (!range.from && !range.to)) {
        delete out[param.key];
      }
    }
  }
  return out;
}

/** Initial prompt values from declared defaults. */
export function initialParameterValues(
  params: readonly ReportParameter[],
): ParameterValues {
  return Object.fromEntries(params.map((param) => [
    param.key,
    param.defaultValue ?? emptyParameterValue(param),
  ]));
}
