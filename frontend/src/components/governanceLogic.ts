import type { GovApproval, GovChange } from '../api/governance';

/** Sign + colour class for one structural change row. */
export function changeMark(kind: GovChange['kind']): {
  sign: string; className: string;
} {
  if (kind === 'added') return { sign: '+', className: 'gov-added' };
  if (kind === 'removed') return { sign: '−', className: 'gov-removed' };
  return { sign: '~', className: 'gov-changed' };
}

/** UI mirror of the backend rule: requester never decides own request. */
export function canDecide(approval: GovApproval, user: string,
  myPermissions: string[]): boolean {
  return approval.status === 'PENDING'
    && approval.requester !== user
    && myPermissions.includes('approve');
}

export function diffSummary(diff: {
  added: number; removed: number; changed: number;
}): string {
  return `+${diff.added} −${diff.removed} ~${diff.changed}`;
}
