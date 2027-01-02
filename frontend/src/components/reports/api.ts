import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';

// Client cho Search index + Reports (contract: docs/archive/search-reports-status.md).
// Identity header X-Tenant/X-User/X-Groups do requestJson gắn như Work.

export type WorkItemType = 'case' | 'process' | 'task';

export interface SearchItem {
  id: string;
  type: WorkItemType;
  definitionKey?: string | null;
  definitionName?: string | null;
  name?: string | null;
  businessKey?: string | null;
  businessStatus?: string | null;
  state?: string | null;
  status?: string | null;
  assignee?: string | null;
  owner?: string | null;
  startedBy?: string | null;
  candidateUsers?: string[];
  candidateGroups?: string[];
  participants?: string[];
  watchers?: string[];
  parentId?: string | null;
  scopeType?: string | null;
  startTime?: string | null;
  endTime?: string | null;
  dueDate?: string | null;
  completed?: boolean;
  variables?: Record<string, unknown>;
}

export interface SearchPage {
  items: SearchItem[];
  total: number;
  page: number;
  perPage: number;
}

export interface ReportSummary {
  key: string;
  name: string;
  category?: string;
  type?: string;
}

export interface ReportGroup {
  key: string | null;
  label: string;
  count: number;
  open?: number;
  completed?: number;
  overdue?: number;
}

export interface ReportResult {
  key: string;
  total: number;
  from?: string | null;
  to?: string | null;
  groupBy?: string;
  groups?: ReportGroup[];
  items?: SearchItem[];
  page?: number;
  perPage?: number;
  bucket?: string;
  rows?: { key: string | null; label: string }[];
  cols?: { key: string; label: string }[];
  cells?: { row: string | null; col: string; count: number; intensity: number }[];
  matrix?: number[][];
  max?: number;
}

export interface ReportParams {
  from?: string;
  to?: string;
  groupBy?: string;
  bucket?: string;
  type?: string;
  definitionKey?: string;
  state?: string;
  status?: string;
  assignee?: string;
  page?: number;
  perPage?: number;
}

export interface SearchParams {
  q?: string;
  type?: string;
  definitionKey?: string;
  state?: string;
  status?: string;
  assignee?: string;
  from?: string;
  to?: string;
  page?: number;
  perPage?: number;
}

export interface RebuildJob {
  id: string;
  tenantId?: string;
  status: string;
  indexed?: { case?: number; process?: number; task?: number; total?: number };
  error?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
}

export interface IndexStatus {
  tenantId?: string;
  total: number;
  byType?: Record<string, number>;
  byStatus?: Record<string, number>;
  lastRebuild?: RebuildJob | null;
}

function queryString(params: Record<string, string | number | undefined>): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && String(value).trim() !== '') {
      search.set(key, String(value));
    }
  }
  const text = search.toString();
  return text ? `?${text}` : '';
}

export const searchReportsApi = {
  searchWork(identity: Identity, params: SearchParams): Promise<SearchPage> {
    return requestJson<SearchPage>(
      identity, `/api/search/work${queryString({ ...params })}`);
  },
  listReports(identity: Identity): Promise<{ items: ReportSummary[] }> {
    return requestJson<{ items: ReportSummary[] }>(identity, '/api/reports');
  },
  runReport(identity: Identity, key: string,
    params: ReportParams): Promise<ReportResult> {
    return requestJson<ReportResult>(
      identity, `/api/reports/${encodeURIComponent(key)}${queryString({ ...params })}`);
  },
  indexStatus(identity: Identity): Promise<IndexStatus> {
    return requestJson<IndexStatus>(identity, '/api/search/index/status');
  },
  rebuildIndex(identity: Identity): Promise<RebuildJob> {
    return requestJson<RebuildJob>(identity, '/api/search/index/rebuild',
      { method: 'POST' });
  },
};
