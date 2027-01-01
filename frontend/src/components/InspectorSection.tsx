import { t as tr } from '../i18n';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Select } from 'antd';
import { MoreOutlined } from '@ant-design/icons';
import {
  foldInspectorSearch, inspectorSection, shortSelectLabel,
  type InspectorSectionId,
} from '../formspike/inspector';

/** Chấm đã đổi amber (token --ds-changed-dot) luôn kèm tooltip
 *  chữ — màu một mình không đủ nghĩa (contrast non-text sát
 *  ngưỡng). Kế thừa = chấm rỗng mờ, phân biệt với đã đổi đặc. */
export function ChangedDot({ inherited = false }: {
  inherited?: boolean;
}) {
  const label = inherited
    ? tr('formBuilder.propInherited')
    : tr('formBuilder.propChanged');
  return (
    <i
      className={`insp-dot${inherited ? ' insp-dot-inherited' : ''}`}
      role="img"
      aria-label={label}
      title={label}
      data-insp-marker={inherited ? 'inherited' : 'changed'}
    />
  );
}

/**
 * Một section inspector một cột (P1-B): gập bằng details/summary,
 * search xuyên section đóng (query ép mở, title-match liệt kê cả
 * nhóm, hàng khớp liệt kê hàng đó, section không khớp ẩn hẳn),
 * chấm đã đổi + reset ở gutter 28px trên tiêu đề.
 * Hàng con là .field/.insp-row/check trực tiếp trong body; hàng
 * phức tạp (editor lồng) khớp theo textContent của chính nó.
 */
export function InspectorSection({
  id, title, query, changed, onReset, defaultOpen, children,
}: {
  id: InspectorSectionId;
  title: string;
  query: string;
  changed: boolean;
  onReset?: () => void;
  /** Mở sẵn khi editor chính của thành phần nằm trong mục này
   *  (vd scopeDetail) — không giấu dưới mục gập. */
  defaultOpen?: boolean;
  children: ReactNode;
}) {
  const def = inspectorSection(id);
  const [open, setOpen] = useState(defaultOpen ?? def.defaultOpen);
  const searching = query.trim().length > 0;
  const ref = useRef<HTMLDetailsElement>(null);
  const titleText = `${title} ${def.searchText}`;

  useEffect(() => {
    const root = ref.current;
    if (!root) return;
    const body = root.querySelector(
      ':scope > .insp-section-body') as HTMLElement | null;
    if (!body) return;
    if (!searching) {
      root.hidden = false;
      body.querySelectorAll(':scope > .insp-search-hidden')
        .forEach((el) => el.classList.remove('insp-search-hidden'));
      return;
    }
    const q = foldInspectorSearch(query);
    const titleMatches = foldInspectorSearch(titleText).includes(q);
    let any = false;
    for (const child of Array.from(body.children) as HTMLElement[]) {
      const match = titleMatches
        || foldInspectorSearch(child.textContent ?? '').includes(q);
      child.classList.toggle('insp-search-hidden', !match);
      if (match) any = true;
    }
    root.hidden = !any;
  });

  return (
    <details
      ref={ref}
      className="insp-section"
      data-insp-section={id}
      data-insp-tier={def.tier}
      data-insp-changed={changed ? '' : undefined}
      open={searching || open}
      onToggle={(event) => {
        if (!searching) setOpen(event.currentTarget.open);
      }}
    >
      <summary className="insp-section-summary">
        <span className="insp-section-title">
          {changed && <ChangedDot />}
          {title}
        </span>
        <span className="insp-gutter">
          {changed && onReset && (
            <button
              type="button"
              className="insp-reset"
              aria-label={`${tr('formBuilder.propResetSection')}: ${title}`}
              title={tr('formBuilder.propResetSection')}
              data-insp-reset={id}
              onClick={(event) => {
                event.preventDefault();
                event.stopPropagation();
                onReset();
              }}
            >
              <MoreOutlined aria-hidden />
            </button>
          )}
        </span>
      </summary>
      <div className="insp-section-body">{children}</div>
    </details>
  );
}

/**
 * Hàng thuộc tính geometry chốt: nhãn 96 + gap 12 + control 160
 * + gutter 28 (marker/reset). Reset chỉ hiện khi đã đổi; kế thừa
 * hiện chấm rỗng mờ, ghi đè tại chỗ thành chấm đặc.
 */
export function InspectorRow({
  label, htmlFor, changed, inherited, onReset, children,
}: {
  label: string;
  htmlFor?: string;
  changed?: boolean;
  inherited?: boolean;
  onReset?: () => void;
  children: ReactNode;
}) {
  return (
    <div
      className="insp-row field"
      data-insp-row={label}
      data-insp-changed={changed ? '' : undefined}
      data-insp-inherited={inherited && !changed ? '' : undefined}
    >
      <label className="insp-row-label" htmlFor={htmlFor} title={label}>
        {label}
      </label>
      <span className="insp-row-control">{children}</span>
      <span className="insp-gutter">
        {changed ? <ChangedDot />
          : inherited ? <ChangedDot inherited /> : null}
        {changed && onReset && (
          <button
            type="button"
            className="insp-reset"
            aria-label={`${tr('formBuilder.propReset')}: ${label}`}
            title={tr('formBuilder.propReset')}
            data-insp-row-reset={label}
            onClick={onReset}
          >
            <MoreOutlined aria-hidden />
          </button>
        )}
      </span>
    </div>
  );
}

/**
 * Select paired (~74px trong control 160): nhãn ngắn khi đóng,
 * nhãn đầy đủ ở dropdown + title + aria — không cắt mất nghĩa,
 * không phá gutter/mép phải. Ant Select labelRender/optionRender
 * tách hai nhãn; value vẫn chuỗi như SelectField native.
 */
export function PairedSelect({
  id, ariaLabel, value, options, onChange,
}: {
  id?: string;
  ariaLabel: string;
  value: string;
  options: { value: string; label: string; short?: string }[];
  onChange: (value: string) => void;
}) {
  const current = options.find((o) => o.value === value);
  // Ant Select không render selection-item cho value rỗng:
  // sentinel nội bộ để nhãn ngắn khi đóng vẫn hiện, value
  // ngoài vẫn là chuỗi gốc (rỗng = kế thừa).
  const SENTINEL = "__insp_empty__";
  const toAnt = (v: string) => (v === "" ? SENTINEL : v);
  const fromAnt = (v: string) => (v === SENTINEL ? "" : v);
  return (
    <Select
      id={id}
      className="insp-paired-select"
      aria-label={current
        ? `${ariaLabel}: ${current.label}` : ariaLabel}
      title={current?.label}
      value={toAnt(value)}
      onChange={(v) => onChange(fromAnt(v))}
      options={options.map((o) => ({
        value: toAnt(o.value),
        label: o.label,
        title: o.label,
      }))}
      labelRender={(props) => {
        const option = options.find((o) => toAnt(o.value) === props.value);
        return option
          ? shortSelectLabel(option.label, option.short)
          : props.label;
      }}
      optionRender={(option) => (
        <span title={String(option.label)}>{option.label}</span>
      )}
      popupMatchSelectWidth={false}
    />
  );
}
