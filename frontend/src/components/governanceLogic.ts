import type {
  GovApproval, GovChange, GovRevision,
} from '../api/governance';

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

/** Trường nội bộ không bao giờ hiện cho người duyệt. */
const INTERNAL_SEGMENTS = new Set([
  'tenantId', 'workspaceKey', 'appKey', 'hash', 'registryVersion',
  // Bookkeeping that changes on every deploy/save, not content the
  // approver decides on.
  'version', 'engineDeploymentId', 'deployedAt', 'seedHash',
  'seedManaged', 'createdAt', 'updatedAt', 'definitionVersion',
]);

export function isInternalChange(change: GovChange): boolean {
  return change.path.split(/[.[\]]/)
    .some((segment) => INTERNAL_SEGMENTS.has(segment.trim()));
}

export interface DiffFieldSummary {
  label: string;
  kind: GovChange['kind'];
  before?: string;
  after?: string;
}

export interface DiffGroupSummary {
  label: string;
  added: number;
  removed: number;
  changed: number;
  fields: DiffFieldSummary[];
  totalFields: number;
}

const MAX_SUMMARY_FIELDS = 6;

/** camelCase / snake_case -> chữ đọc được ("labelsVi" -> "Labels vi"). */
export function humanizeSegment(segment: string): string {
  const text = segment
    .replace(/[_-]+/g, ' ')
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .trim();
  return text ? text[0].toUpperCase() + text.slice(1) : segment;
}

/**
 * Tóm tắt diff cho người duyệt: gom theo phần tử có identity trong
 * path (`types[name=Customer].fields[name=email].labels.vi` ->
 * nhóm "Customer › email", trường "Labels › vi"). Path kỹ thuật đầy
 * đủ chỉ nằm ở phần chi tiết thu gọn của UI.
 */
export function summarizeChanges(
  changes: GovChange[],
  labelSegment: (segment: string) => string = humanizeSegment,
): DiffGroupSummary[] {
  const groups = new Map<string, DiffGroupSummary>();
  for (const change of changes) {
    if (isInternalChange(change)) continue;
    const identities = [...change.path.matchAll(
      /\[(?:id|key|name)=([^\]]+)\]/g)].map((m) => m[1]);
    const tail = change.path.replace(/^.*\]/, '').replace(/^\./, '');
    const tailSegments = (identities.length ? tail : change.path)
      .split('.').filter(Boolean)
      .map((segment) => segment.replace(/\[[^\]]*\]/g, ''))
      .filter(Boolean);
    const groupLabel = identities.length
      ? identities.join(' › ')
      : labelSegment(tailSegments[0] ?? change.path);
    const fieldSegments = identities.length
      ? tailSegments : tailSegments.slice(1);
    const fieldLabel = fieldSegments.length
      ? fieldSegments.map(labelSegment).join(' › ')
      : groupLabel;
    let group = groups.get(groupLabel);
    if (!group) {
      group = {
        label: groupLabel, added: 0, removed: 0, changed: 0,
        fields: [], totalFields: 0,
      };
      groups.set(groupLabel, group);
    }
    group[change.kind] += 1;
    group.totalFields += 1;
    if (group.fields.length < MAX_SUMMARY_FIELDS
      && !group.fields.some((f) => f.label === fieldLabel
        && f.kind === change.kind)) {
      group.fields.push({
        label: fieldLabel, kind: change.kind,
        before: change.before, after: change.after,
      });
    }
  }
  return [...groups.values()];
}

/** Nhãn version phân biệt được hai phía: seq + thời gian + người + nguồn. */
export function revisionLabel(
  revision: GovRevision,
  sourceLabel: (source: string) => string = (s) => s,
): string {
  const date = new Date(revision.createdAt);
  const pad = (n: number) => String(n).padStart(2, '0');
  const when = Number.isNaN(date.getTime()) ? ''
    : `${pad(date.getDate())}/${pad(date.getMonth() + 1)} `
      + `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  return [
    `v${revision.seq}`,
    when,
    revision.actor ?? '',
    revision.source ? sourceLabel(revision.source) : '',
  ].filter(Boolean).join(' · ');
}

/** `user:alice` -> { type: 'user', name: 'alice' } để UI hiện icon+tên. */
export function subjectDisplay(
  subjectType: string, subjectKey: string,
): { type: string; name: string } {
  return { type: subjectType, name: subjectKey };
}
