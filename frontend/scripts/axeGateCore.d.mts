export interface AxeExemption {
  storyId: string;
  rule: string;
  reason: string;
  issue: string;
  /** Ngày hết hạn YYYY-MM-DD; quá hạn cổng đỏ. */
  expires: string;
}

export interface AxeViolationLike {
  id: string;
  impact?: string | null;
  help?: string;
  nodes?: unknown[];
}

export function validateExemptions(
  exemptions: unknown,
  today?: Date,
): string[];

export function applyExemptions<V extends AxeViolationLike>(
  storyId: string,
  violations: V[],
  exemptions: AxeExemption[],
  used?: Set<string>,
): { blocking: V[]; exempted: (V & { exemption: AxeExemption })[] };

export function unusedExemptions(
  exemptions: AxeExemption[],
  used: Set<string>,
): AxeExemption[];
