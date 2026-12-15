import { useEffect, useState } from 'react';
import { registerRenderer } from './amis-selective';

// Custom renderer đặc thù: user/group picker.
// Chưa có API identity thật: datasource đi qua env.fetcher tới /spike/users,
// panel trả mock có ghi rõ. Khi có API user/group thật chỉ đổi URL.

interface PickerOption {
  label: string;
  value: string;
}

interface UserPickerProps {
  value?: string;
  onChange?: (value: string) => void;
  env?: {
    fetcher?: (config: { url: string; method?: string }) => Promise<{
      data?: { data?: { options?: PickerOption[] } };
    }>;
  };
  disabled?: boolean;
}

function UserPicker(props: UserPickerProps) {
  const [options, setOptions] = useState<PickerOption[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    let cancelled = false;
    const fetcher = props.env?.fetcher;
    if (!fetcher) {
      setLoading(false);
      return;
    }
    fetcher({ url: '/spike/users', method: 'get' })
      .then((result) => {
        if (!cancelled) {
          setOptions(result.data?.data?.options ?? []);
        }
      })
      .catch(() => undefined)
      .finally(() => {
        if (!cancelled) {
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <select
      className="cxd-Select"
      style={{ width: '100%', padding: '6px 8px' }}
      value={props.value ?? ''}
      disabled={props.disabled || loading}
      onChange={(event) => props.onChange?.(event.target.value)}
    >
      <option value="">{loading ? 'Loading users…' : 'Select user/group'}</option>
      {options.map((option) => (
        <option key={option.value} value={option.value}>
          {option.label}
        </option>
      ))}
    </select>
  );
}

let registered = false;

export function registerUserPicker(): void {
  if (registered) {
    return;
  }
  registered = true;
  registerRenderer({
    type: 'flw-user-picker',
    isFormItem: true,
    component: UserPicker as never,
  });
}
