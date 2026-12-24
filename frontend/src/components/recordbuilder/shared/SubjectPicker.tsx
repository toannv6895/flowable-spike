import { useEffect, useState } from 'react';
import { useLocale } from '../../../i18n';
import { CheckboxField, SelectField } from '../../../ui';
import {
  recordBuilderApi, type DirectoryItem,
} from '../../../api/recordBuilder';
import type { Identity } from '../../../api/types';
import { builderLabel } from '../labels';

/**
 * Chọn chủ thể từ danh bạ identity/org (hợp đồng §3.1): không gõ
 * mã tay. Danh bạ thiếu loại chủ thể (tự động hoá/tác nhân) thì
 * hiện gap có tên để báo integrator, không mở đường gõ mã vòng.
 */
export type SubjectKind =
  | 'group' | 'user' | 'orgUnit' | 'tenantRole' | 'automation' | 'agent';

export interface SubjectPickerProps {
  identity: Identity;
  kind: SubjectKind;
  value: string;
  onChange: (key: string, item?: DirectoryItem) => void;
  label?: string;
}

export function SubjectPicker({
  identity, kind, value, onChange, label,
}: SubjectPickerProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [items, setItems] = useState<DirectoryItem[]>([]);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let cancelled = false;
    const load = kind === 'user'
      ? recordBuilderApi.directoryUsers(identity)
      : kind === 'orgUnit'
        ? recordBuilderApi.orgUnits(identity)
        : kind === 'group' || kind === 'tenantRole'
          ? recordBuilderApi.directoryGroups(identity)
          : Promise.resolve([]);
    load.then((list) => {
      if (!cancelled) {
        setItems(list);
        setFailed(false);
      }
    }).catch(() => {
      if (!cancelled) setFailed(true);
    });
    return () => { cancelled = true; };
  }, [identity, kind]);

  if (kind === 'automation' || kind === 'agent' || failed
      || (items.length === 0 && !value)) {
    return (
      <div>
        <SelectField
          label={label ?? t('pickSubject')}
          value={value}
          options={value ? [{ value, label: value }] : []}
          placeholder={t('pickSubject')}
          disabled
          onChange={() => undefined}
        />
        <p className="rb-muted">{t('directoryGap')}</p>
      </div>
    );
  }
  const options = items.map((item) => ({
    value: item.id,
    label: item.label === item.id ? item.id : `${item.label} (${item.id})`,
  }));
  if (value && !options.some((option) => option.value === value)) {
    options.unshift({ value, label: value });
  }
  return (
    <SelectField
      label={label ?? t('pickSubject')}
      value={value}
      placeholder={t('pickSubject')}
      options={options}
      onChange={(event) => {
        const item = items.find((entry) => entry.id === event.target.value);
        onChange(event.target.value, item);
      }}
    />
  );
}

/** Chọn nhiều nhóm từ danh bạ (nhóm gọi hành động/chuyển đổi/loại). */
export function GroupMultiPicker({
  identity, value, onChange, label,
}: {
  identity: Identity;
  value: string[];
  onChange: (groups: string[]) => void;
  label?: string;
}) {
  const locale = useLocale();
  const [items, setItems] = useState<DirectoryItem[]>([]);
  useEffect(() => {
    let cancelled = false;
    recordBuilderApi.directoryGroups(identity)
      .then((list) => { if (!cancelled) setItems(list); })
      .catch(() => { if (!cancelled) setItems([]); });
    return () => { cancelled = true; };
  }, [identity]);
  const known = new Set(items.map((item) => item.id));
  const all = [
    ...items,
    ...value.filter((group) => !known.has(group))
      .map((group) => ({ id: group, label: group })),
  ];
  return (
    <div>
      <p className="rb-muted">{label ?? builderLabel(locale, 'groups')}</p>
      <div className="rb-checks">
        {all.map((item) => (
          <CheckboxField
            key={item.id}
            label={item.label}
            checked={value.includes(item.id)}
            onChange={(event) => onChange(event.target.checked
              ? [...value, item.id]
              : value.filter((group) => group !== item.id))}
          />
        ))}
        {all.length === 0 && (
          <span className="rb-muted">{builderLabel(locale, 'directoryGap')}</span>
        )}
      </div>
    </div>
  );
}
