import { useEffect, useState } from 'react';
import { Input, Select } from 'antd';
import type { Identity } from '../api/types';
import { workApi } from '../formspike/api';
import { resolveLabel } from '../formspike/schema';
import { getLocale } from '../i18n';

/**
 * Form reference picker: shows the form's display name (like the SLA
 * picker) instead of the raw form key; falls back to a text input when
 * the form list cannot be loaded, keeping the current value editable.
 */
export function FormDefinitionPicker({ identity, value, onChange, ariaLabel }: {
  identity?: Identity;
  value?: string;
  onChange: (key: string | undefined) => void;
  ariaLabel: string;
}) {
  const [options, setOptions] = useState<
    { value: string; label: string }[] | null>(null);

  useEffect(() => {
    if (!identity) return;
    let cancelled = false;
    workApi.listFormDefinitions(identity)
      .then((defs) => {
        if (cancelled) return;
        const list = Array.isArray(defs) ? defs : [];
        setOptions(list.map((d) => ({
          value: d.key,
          label: resolveLabel(d.name, getLocale()) || d.key,
        })).filter((option) => option.value));
      })
      .catch(() => { if (!cancelled) setOptions(null); });
    return () => { cancelled = true; };
  }, [identity]);

  if (!identity || options === null) {
    return (
      <Input aria-label={ariaLabel} value={value ?? ''}
        onChange={(e) => onChange(e.target.value || undefined)} />
    );
  }
  const withCurrent = value && !options.some((o) => o.value === value)
    ? [{ value, label: value }, ...options] : options;
  return (
    <Select aria-label={ariaLabel} showSearch allowClear
      style={{ width: '100%' }}
      value={value || undefined} options={withCurrent}
      onChange={(key?: string) => onChange(key || undefined)} />
  );
}
