import { useMemo, useRef } from 'react';
import { Tooltip } from 'antd';
import { AppstoreOutlined, CodeOutlined } from '@ant-design/icons';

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

export type ModelingEditMode = 'canvas' | 'xml';

/** Toggle segmented icon Canvas | XML trên toolbar editor. */
export function CanvasXmlToggle({ mode, onMode, canvasLabel = 'Canvas' }: {
  mode: ModelingEditMode;
  onMode: (mode: ModelingEditMode) => void;
  canvasLabel?: string;
}) {
  return (
    <span className="builder-mode-toggle" role="group" aria-label="Chế độ sửa">
      <Tooltip title={canvasLabel}>
        <button type="button" aria-label={canvasLabel}
          aria-pressed={mode === 'canvas'}
          className={mode === 'canvas' ? 'active' : ''}
          onClick={() => onMode('canvas')}>
          <AppstoreOutlined aria-hidden />
        </button>
      </Tooltip>
      <Tooltip title="XML">
        <button type="button" aria-label="XML" aria-pressed={mode === 'xml'}
          className={mode === 'xml' ? 'active' : ''}
          onClick={() => onMode('xml')}>
          <CodeOutlined aria-hidden />
        </button>
      </Tooltip>
    </span>
  );
}

function escapeHtml(text: string): string {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

/** Highlight XML nhẹ: comment, tag, attribute, chuỗi. */
export function highlightXml(xml: string): string {
  return escapeHtml(xml).replace(
    /(&lt;!--[\s\S]*?--&gt;)|(&lt;\/?)([\w:.-]+)|([\w:.-]+)(=)("(?:[^"]*)")/g,
    (match, comment, bracket, tag, attr, eq, value) => {
      if (comment) return `<span class="xml-comment">${comment}</span>`;
      if (tag) return `${bracket}<span class="xml-tag">${tag}</span>`;
      if (attr) {
        return `<span class="xml-attr">${attr}</span>${eq}`
          + `<span class="xml-value">${value}</span>`;
      }
      return match;
    },
  );
}

/** Editor XML: số dòng, highlight nhẹ, Tab chèn 2 khoảng trắng. */
export function XmlCodeEditor({ value, onChange, ariaLabel }: {
  value: string;
  onChange: (value: string) => void;
  ariaLabel: string;
}) {
  const gutterRef = useRef<HTMLPreElement>(null);
  const highlightRef = useRef<HTMLPreElement>(null);
  const lineCount = useMemo(() => value.split('\n').length, [value]);
  const highlighted = useMemo(() => highlightXml(value), [value]);
  const syncScroll = (target: HTMLTextAreaElement) => {
    if (gutterRef.current) gutterRef.current.scrollTop = target.scrollTop;
    if (highlightRef.current) {
      highlightRef.current.scrollTop = target.scrollTop;
      highlightRef.current.scrollLeft = target.scrollLeft;
    }
  };
  return (
    <div className="xml-code-editor">
      <pre ref={gutterRef} className="xml-code-gutter" aria-hidden>
        {Array.from({ length: lineCount }, (_, i) => i + 1).join('\n')}
      </pre>
      <div className="xml-code-main">
        <pre ref={highlightRef} className="xml-code-highlight" aria-hidden
          dangerouslySetInnerHTML={{ __html: `${highlighted}\n` }} />
        <textarea className="xml-code-input" value={value} spellCheck={false}
          aria-label={ariaLabel} wrap="off"
          onChange={(e) => onChange(e.target.value)}
          onScroll={(e) => syncScroll(e.currentTarget)}
          onKeyDown={(e) => {
            if (e.key !== 'Tab') return;
            e.preventDefault();
            const target = e.currentTarget;
            const start = target.selectionStart;
            const next = `${value.slice(0, start)}  ${value.slice(target.selectionEnd)}`;
            onChange(next);
            requestAnimationFrame(() => {
              target.selectionStart = start + 2;
              target.selectionEnd = start + 2;
            });
          }} />
      </div>
    </div>
  );
}
