import { FileRef, FormProblem } from './normalize';

// Handler chung giữa renderer antd và panel cha: báo kết quả submit/upload,
// lỗi API và yêu cầu mở work item từ list component.

export type SubmitKind = 'form' | 'task' | 'start' | 'processScope' | 'caseScope';

export interface SubmitResult {
  kind: SubmitKind;
  url: string;
  ok: boolean;
  status: number;
  body: unknown;
  problems: FormProblem[];
  outcome?: string;
}

export interface OpenWorkItem {
  kind: 'task' | 'process' | 'case';
  id: string;
  row?: Record<string, unknown>;
}

export interface FormHandlers {
  onSubmit?: (result: SubmitResult) => void;
  onUpload?: (file: FileRef) => void;
  onApiError?: (message: string) => void;
  onOpenWorkItem?: (item: OpenWorkItem) => void;
}

export function classifySubmitUrl(url: string): SubmitKind | null {
  const path = url.split('?')[0];
  if (/^\/api\/forms\/start\/[^/]+\/submit$/.test(path)) return 'start';
  if (/^\/api\/forms\/process-instances\/[^/]+\/submit$/.test(path)) return 'processScope';
  if (/^\/api\/forms\/case-instances\/[^/]+\/submit$/.test(path)) return 'caseScope';
  if (/^\/api\/forms\/tasks\/[^/]+\/submit$/.test(path)) return 'task';
  if (/^\/api\/forms\/[^/]+\/submit$/.test(path)) return 'form';
  return null;
}
