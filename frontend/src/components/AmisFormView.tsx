import { memo, useEffect, useMemo, useRef } from 'react';
import { Identity } from '../api/types';
import { pageToAmis, formToAmis } from '../formspike/adapter';
import { render as amisRender } from '../formspike/amis-selective';
import '../formspike/amis-theme.scss';
import 'amis/sdk/iconfont.css';
import { AmisEnvHandlers, createAmisEnv } from '../formspike/env';
import { normalizeInitialVariables } from '../formspike/normalize';
import { FormSchema, Locale, PageSchema } from '../formspike/schema';
import { registerCustomRenderers } from '../formspike/CustomRenderers';
import { registerUserPicker } from '../formspike/UserPicker';
import { amisLocale, registerAmisLocales } from '../formspike/amis-locale';

registerAmisLocales();
registerUserPicker();
registerCustomRenderers();

// Render schema của mình qua adapter + amis với env dùng chung.
// Memo để panel rerender (upload/submit state) không remount form amis
// làm mất dữ liệu đang nhập; handler luôn gọi bản mới nhất qua ref.
// Lỗi adapter (vd flw.* không hỗ trợ) hiển thị tại chỗ, không crash panel.

/**
 * Accessibility bù cho amis (Button không forward aria-label, form item
 * không gắn aria-invalid, submit fail không focus field lỗi):
 * - nút outcome/action (class flw-outcome-btn/flw-action-btn) nhận
 *   aria-label theo text hiển thị;
 * - control trong .is-error nhận aria-invalid="true", gỡ khi hết lỗi;
 * - bấm outcome mà validation fail thì focus control lỗi đầu tiên
 *   (kiểm tra sau 300ms cho amis validate xong; validator async chậm
 *   hơn có thể trễ nhịp này).
 */
function useFormAccessibility(rootRef: React.RefObject<HTMLDivElement>) {
  useEffect(() => {
    const root = rootRef.current;
    if (!root) return undefined;
    const sync = () => {
      root.querySelectorAll('.flw-outcome-btn, .flw-action-btn')
        .forEach((button) => {
          const label = button.textContent?.trim();
          if (label && button.getAttribute('aria-label') !== label) {
            button.setAttribute('aria-label', label);
          }
        });
      root.querySelectorAll('.is-error').forEach((item) => {
        item.querySelector('input, select, textarea, [contenteditable]')
          ?.setAttribute('aria-invalid', 'true');
      });
      root.querySelectorAll('[aria-invalid="true"]').forEach((control) => {
        if (!control.closest('.is-error')) {
          control.removeAttribute('aria-invalid');
        }
      });
    };
    sync();
    const observer = new MutationObserver(sync);
    observer.observe(root, {
      subtree: true, childList: true,
      attributes: true, attributeFilter: ['class'],
    });
    const onClick = (event: Event) => {
      const target = event.target as HTMLElement;
      if (!target.closest('.flw-outcome-btn')) return;
      window.setTimeout(() => {
        sync();
        const first = root.querySelector<HTMLElement>(
          '.is-error input, .is-error select, .is-error textarea, '
          + '.is-error [contenteditable]');
        first?.focus();
      }, 300);
    };
    root.addEventListener('click', onClick, true);
    return () => {
      observer.disconnect();
      root.removeEventListener('click', onClick, true);
    };
  }, [rootRef]);
}

function useStableEnv(identity: Identity, handlers?: AmisEnvHandlers) {
  const handlersRef = useRef(handlers);
  handlersRef.current = handlers;
  return useMemo(
    () => createAmisEnv(identity, {
      onSubmit: (result) => handlersRef.current?.onSubmit?.(result),
      onUpload: (file) => handlersRef.current?.onUpload?.(file),
      onApiError: (message) => handlersRef.current?.onApiError?.(message),
      // Chỉ khai khi panel thật sự có handler, để renderer list biết
      // mà dùng link API fallback khi không ai mở form hộ.
      ...(handlers?.onOpenWorkItem
        ? {
            onOpenWorkItem: (item: Parameters<
              NonNullable<AmisEnvHandlers['onOpenWorkItem']>>[0]) =>
              handlersRef.current?.onOpenWorkItem?.(item),
          }
        : {}),
    }),
    [identity],
  );
}

export interface AmisFormViewProps {
  identity: Identity;
  schema: FormSchema;
  locale: Locale;
  submitUrl?: string;
  initialData?: Record<string, unknown>;
  handlers?: AmisEnvHandlers;
  /** Dữ liệu form thay đổi (builder preview giữ dữ liệu nhập thử). */
  onDataChange?: (values: Record<string, unknown>) => void;
}

export const AmisFormView = memo(function AmisFormView({
  identity,
  schema,
  locale,
  submitUrl,
  initialData,
  handlers,
  onDataChange,
}: AmisFormViewProps) {
  const env = useStableEnv(identity, handlers);
  const rootRef = useRef<HTMLDivElement>(null);
  useFormAccessibility(rootRef);
  const onDataChangeRef = useRef(onDataChange);
  onDataChangeRef.current = onDataChange;
  try {
    const amisSchema = formToAmis(schema, locale, {
      onDataChange: onDataChange
        ? (values) => onDataChangeRef.current?.(values)
        : undefined,
      submitUrl,
      initialData: initialData
        ? normalizeInitialVariables(schema, initialData)
        : undefined,
      currentUser: identity.user,
    });
    return <div ref={rootRef}>{amisRender(amisSchema as never, { locale: amisLocale(locale) } as never, env as never)}</div>;
  } catch (error) {
    return (
      <div className="alert error">
        Không render được form: {error instanceof Error ? error.message : String(error)}
      </div>
    );
  }
}, (prev, next) => prev.identity === next.identity
  && prev.schema === next.schema
  && prev.locale === next.locale
  && prev.submitUrl === next.submitUrl
  && prev.initialData === next.initialData);

export interface AmisPageViewProps {
  identity: Identity;
  page: PageSchema;
  locale: Locale;
  handlers?: AmisEnvHandlers;
}

export const AmisPageView = memo(function AmisPageView({
  identity,
  page,
  locale,
  handlers,
}: AmisPageViewProps) {
  const env = useStableEnv(identity, handlers);
  try {
    return <div>{amisRender(pageToAmis(page, locale) as never, { locale: amisLocale(locale) } as never, env as never)}</div>;
  } catch (error) {
    return (
      <div className="alert error">
        Không render được page: {error instanceof Error ? error.message : String(error)}
      </div>
    );
  }
}, (prev, next) => prev.identity === next.identity
  && prev.page === next.page
  && prev.locale === next.locale);
