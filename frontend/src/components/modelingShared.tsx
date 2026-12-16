import { ModelingProblem } from '../api/modeling';
import { describeError } from '../formspike/api';

/** Tải XML xuống máy (export) không cần backend. */
export function downloadText(filename: string, text: string): void {
  const url = URL.createObjectURL(
    new Blob([text], { type: 'application/xml;charset=utf-8' }),
  );
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  URL.revokeObjectURL(url);
}

export function readFileText(file: File): Promise<string> {
  return file.text();
}

/** Danh sách problems từ validate backend + kiểm tra nhanh phía client. */
export function ProblemsList({ problems, local }: {
  problems: ModelingProblem[];
  local: string[];
}) {
  if (problems.length === 0 && local.length === 0) return null;
  return (
    <ul className="modeling-problems" aria-label="Problems">
      {local.map((message) => (
        <li key={`local-${message}`} className="warning">
          <span className="badge">client</span> {message}
        </li>
      ))}
      {problems.map((problem, index) => (
        <li key={`${problem.id}-${index}`}
          className={problem.severity?.toLowerCase() === 'error' ? 'error' : 'warning'}>
          <span className="badge">{problem.severity || 'problem'}</span>{' '}
          {problem.id && <code>{problem.id}</code>} {problem.message}
        </li>
      ))}
    </ul>
  );
}

export { describeError };

/** Parse variables JSON cho evaluate/start; ném lỗi dễ đọc nếu sai. */
export function parseVariables(text: string): Record<string, unknown> {
  const trimmed = text.trim();
  if (!trimmed) return {};
  const parsed: unknown = JSON.parse(trimmed);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('Variables phải là JSON object, vd {"salary": 6000}.');
  }
  return parsed as Record<string, unknown>;
}
