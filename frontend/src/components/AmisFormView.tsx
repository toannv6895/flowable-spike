import { memo, useMemo, useRef } from 'react';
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

function useStableEnv(identity: Identity, handlers?: AmisEnvHandlers) {
  const handlersRef = useRef(handlers);
  handlersRef.current = handlers;
  return useMemo(
    () => createAmisEnv(identity, {
      onSubmit: (result) => handlersRef.current?.onSubmit?.(result),
      onUpload: (file) => handlersRef.current?.onUpload?.(file),
      onApiError: (message) => handlersRef.current?.onApiError?.(message),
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
    return <div>{amisRender(amisSchema as never, { locale: amisLocale(locale) } as never, env as never)}</div>;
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
