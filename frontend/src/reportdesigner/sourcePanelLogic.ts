/** Source tab pure logic (parity28-d D4): line-precise error
 *  mapping and overwrite-guard decisions, unit-testable without
 *  the designer shell. Mount point is owned by team A (shell);
 *  this logic + SourcePanel component are team D's deliverable. */

export type SourceError = {
  code: string;
  path: string;
  message: string;
  line: number;
  column: number;
};

export function definitionSourceText(definition: unknown): string {
  return JSON.stringify(definition, null, 2);
}

/** 1-based line of a JSON key in source text (best effort). */
export function lineOfKey(text: string, key: string): number {
  const index = text.indexOf(`"${key}"`);
  if (index < 0) return 1;
  return text.slice(0, index).split("\n").length;
}

export function errorsByLine(
  errors: SourceError[],
): Map<number, SourceError[]> {
  const byLine = new Map<number, SourceError[]>();
  for (const error of errors) {
    const line = Math.max(1, error.line || 1);
    byLine.set(line, [...(byLine.get(line) ?? []), error]);
  }
  return byLine;
}

/** H-9: applying source that differs from the open definition
 *  requires explicit overwrite confirmation. */
export function needsOverwriteConfirm(
  currentHash: string | null,
  nextHash: string | null,
): boolean {
  return Boolean(currentHash && nextHash && currentHash !== nextHash);
}

export type SpiDescriptor = {
  key: string;
  kind: "ELEMENT" | "FUNCTION";
  version: number;
  status: "DRAFT" | "APPROVED" | "REJECTED" | "REVOKED";
  tenantScope: string;
  binding: string;
  label: string | null;
  propertiesSchema: Record<string, unknown>;
  approvedBy: string | null;
  signatureValid: boolean;
};

/** Palette-visible descriptors: approved + signature valid only. */
export function paletteDescriptors(
  descriptors: SpiDescriptor[],
): SpiDescriptor[] {
  return descriptors.filter(
    (d) => d.status === "APPROVED" && d.signatureValid);
}
