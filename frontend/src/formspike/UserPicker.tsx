import { useEffect, useState } from 'react';
import { registerFormItem } from './amis-selective';
import { IDENTITY_GROUPS_URL, IDENTITY_USERS_URL } from './constants';
import { IdentityOption } from './normalize';
import { PickerKind } from './schema';

// Custom renderer: user/group picker lấy từ API identity thật.
// Đăng ký bằng registerFormItem (không phải registerRenderer): chỉ
// registerFormItem mới bọc asFormItem để amis render label/required/
// validation — registerRenderer isFormItem không bọc nên label Approver
// từng không hiển thị (phát hiện test browser 2026-12-15).
// (GET /api/identity/users|groups -> {items:[{id,label}]}; env.fetcher
// chuyển thành options, group mang tiền tố group:). Lỗi API hiển thị
// trong select thay vì crash form.

interface UserPickerProps {
  value?: string;
  onChange?: (value: string) => void;
  pickerKind?: PickerKind;
  env?: {
    fetcher?: (config: { url: string; method?: string }) => Promise<{
      status?: number;
      data?: { status?: number; msg?: string; data?: { options?: IdentityOption[] } };
    }>;
  };
  disabled?: boolean;
  locale?: string;
}

function UserPicker(props: UserPickerProps) {
  const kind = props.pickerKind ?? 'userGroup';
  const [options, setOptions] = useState<IdentityOption[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    const fetcher = props.env?.fetcher;
    if (!fetcher) {
      setLoading(false);
      setError('Không có fetcher để tải user/group.');
      return;
    }
    const urls = kind === 'user'
      ? [IDENTITY_USERS_URL]
      : kind === 'group'
        ? [IDENTITY_GROUPS_URL]
        : [IDENTITY_USERS_URL, IDENTITY_GROUPS_URL];
    Promise.all(urls.map(async (url) => {
      const result = await fetcher({ url, method: 'get' });
      if ((result.data?.status ?? 0) !== 0) {
        throw new Error(result.data?.msg ?? `HTTP ${result.status ?? '?'}`);
      }
      // amis có thể bọc/gỡ một lớp envelope trước khi đưa fetcher cho
      // custom renderer: nhận cả data.data.options lẫn data.options
      // (phát hiện khi test browser thật 2026-12-15: options rỗng).
      const envelope = result.data as
        | { data?: { options?: IdentityOption[] }; options?: IdentityOption[] }
        | undefined;
      return envelope?.data?.options ?? envelope?.options ?? [];
    }))
      .then((lists) => {
        if (!cancelled) {
          setOptions(lists.flat());
          setError(null);
        }
      })
      .catch((loadError: unknown) => {
        if (!cancelled) {
          setOptions([]);
          setError(loadError instanceof Error ? loadError.message : String(loadError));
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
    // Fetcher ổn định theo identity ở panel; chỉ tải lại khi đổi loại picker.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [kind]);

  // Giá trị hiện tại có thể không nằm trong options (user đã bị xóa...):
  // vẫn hiện để không mất dữ liệu khi submit.
  const knownValues = new Set(options.map((option) => option.value));
  const en = props.locale === 'en-US';
  const placeholder = loading
    ? (en ? 'Loading users/groups…' : 'Đang tải user/group…')
    : error
      ? (en ? `Failed to load users/groups: ${error}` : `Lỗi tải user/group: ${error}`)
      : (en ? 'Select user/group' : 'Chọn user/group');

  return (
    <select
      className="cxd-Select"
      style={{ width: '100%', padding: '6px 8px' }}
      value={props.value ?? ''}
      disabled={props.disabled || loading}
      onChange={(event) => props.onChange?.(event.target.value)}
    >
      <option value="">{placeholder}</option>
      {props.value && !knownValues.has(props.value) && (
        <option value={props.value}>{props.value}</option>
      )}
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
  registerFormItem({
    type: 'flw-user-picker',
    isFormItem: true,
    component: UserPicker as never,
  });
}
