import { useEffect, useState } from 'react';
import { Input, Select } from 'antd';
import { slaApi } from '../../api/client';
import type { Identity } from '../../api/types';

/**
 * Chọn SLA definition key cho properties BPMN/CMMN (ghi vào slaKey của
 * node, compile thành sla:reference). Không tải được danh sách (thiếu
 * quyền access-slas) thì quay về nhập tay như trước.
 */
export function SlaDefinitionPicker({ identity, value, onChange, ariaLabel = 'SLA' }: {
  identity?: Identity;
  value?: string;
  onChange: (key: string | undefined) => void;
  ariaLabel?: string;
}) {
  const [options, setOptions] = useState<{ value: string; label: string }[] | null>(null);

  useEffect(() => {
    if (!identity) return;
    let cancelled = false;
    slaApi.listDefinitions(identity)
      .then((defs) => {
        if (cancelled) return;
        setOptions(defs.map((d) => ({
          value: d.key,
          label: d.name ? `${d.key} · ${d.name}` : d.key,
        })));
      })
      .catch(() => { if (!cancelled) setOptions(null); });
    return () => { cancelled = true; };
  }, [identity]);

  if (!identity || options === null) {
    return (
      <Input aria-label={ariaLabel} placeholder="loanApplicationSLA"
        value={value ?? ''}
        onChange={(e) => onChange(e.target.value || undefined)} />
    );
  }
  const withCurrent = value && !options.some((o) => o.value === value)
    ? [{ value, label: value }, ...options] : options;
  return (
    <Select aria-label={ariaLabel} showSearch allowClear
      placeholder="loanApplicationSLA" style={{ width: '100%' }}
      value={value || undefined} options={withCurrent}
      onChange={(key?: string) => onChange(key || undefined)} />
  );
}
