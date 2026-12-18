import {
  memo, useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import {
  Alert, Button, Card, Checkbox, Col, Collapse, ConfigProvider, DatePicker,
  Divider, Form, Image, Input, InputNumber, Modal, Progress, Radio, Row,
  Select, Slider, Space, Steps, Switch, Tabs, Tag, Typography, theme,
} from 'antd';
import type { FormInstance } from 'antd';
import viVN from 'antd/locale/vi_VN';
import enUS from 'antd/locale/en_US';
import dayjs from 'dayjs';
import { Identity } from '../api/types';
import { identityHeaders, requestJson } from '../formspike/api';
import {
  collectPayload, effectiveDatasource, fieldNames,
  isDatasourceComplete, isDisabled, isRequired, isVisible,
  safeHref, staticOptions, userEventPayload, Values,
} from '../formspike/antdAdapter';
import {
  applyDefaultValues, componentActions, computeComputedValues,
  flatFormComponents, hasButtonPermission, OnChangeGuard, runActionChain,
  safeNavigationUrl,
} from '../formspike/actions';
import {
  applyResponseMapping, evaluateExpression, isEmptyValue,
  isValidExpression, parseAssignments, resolveTemplateValue,
} from '../formspike/expression';
import {
  FieldValidationError, numericBounds, validateComponents, validateValue,
} from '../formspike/validation';
import {
  CREATE_INSTANCE_ACTION_URL, DATA_OBJECT_DATASOURCE_URL, EVENT_PUBLISH_URL,
  SERVICE_REGISTRY_DATASOURCE_URL, USER_EVENT_ACTION_URL, formSubmitUrl,
  masterDataDatasourceUrl,
} from '../formspike/constants';
import { classifySubmitUrl, FormHandlers } from '../formspike/env';
import {
  extractProblems, identityItemsToOptions, isRecord,
  normalizeInitialVariables,
} from '../formspike/normalize';
import {
  FormAction, FormComponent, FormOutcome, FormSchema, layoutOffset,
  layoutSpan, Locale, resolveLabel,
} from '../formspike/schema';
import { evaluateCondition, validateWizardStep } from '../formspike/wizard';
import {
  AttachmentListView, ChartView, DisplayDescription, DocumentGalleryView,
  ImageGalleryView, ListView, MasterDetailView, PdfViewerView,
  QueryTableView, ServiceModelTableView, UnifiedPageDataView, WorkListView,
} from './AntdDisplay';
import { WorkActionView } from './modeltypes/WorkActionView';
import {
  EMPTY_PAGE_CONTEXT, PageContext, resolveExpression, resolveParameters,
} from '../formspike/pageUnify';
import {
  antdButtonProps, componentClassName, componentCssStyle, styleClassName,
} from '../formspike/styling';
import { assignmentApi } from './assignment/api';
import {
  AttachmentField, type PendingUploader,
} from './AttachmentField';
import {
  runtimeScopeFrom, type AttachmentRef, type RuntimeScope,
} from '../formspike/attachment';
import {
  KEY_TARGET_TYPES, parseAssignmentTarget,
} from './assignment/assignmentTarget';

export { AntdPageView } from './AntdDisplay';

// Renderer antd + ProComponents cho schema riêng (thay antd hoàn toàn).
// Schema/backend/builder giữ nguyên; file này + AntdDisplay là lớp renderer.

interface Ctx {
  identity: Identity;
  locale: Locale;
  schema: FormSchema;
  values: Values;
  form: FormInstance;
  handlers?: FormHandlers;
  errors: { name: string; errors: string[] }[];
  setValues: (updater: (prev: Values) => Values) => void;
  pageContext: PageContext;
  userGroups: string[];
  reloadKeys: Record<string, number>;
  /** Chạy chuỗi action của nút/input; trả lỗi nếu dừng giữa chừng. */
  runActions: (
    component: FormComponent, actions: FormAction[],
  ) => Promise<{ ok: boolean; error?: string; results: unknown[] }>;
  /** Validate toàn bộ field trước action gọi API trên page. */
  validateBeforeAction: () => Promise<FieldValidationError[]>;
  /** DOC-06: task/case/process scope for upload + gallery. */
  runtimeScope: RuntimeScope;
  registerPendingUploader: (
    componentId: string, uploader: PendingUploader | null,
  ) => void;
}

const t = (locale: Locale, vi: string, en: string) => (locale === 'vi' ? vi : en);

function useOptions(
  _identity: Identity,
  load: () => Promise<{ label: string; value: string }[]>,
  deps: unknown[],
) {
  const [options, setOptions] = useState<{ label: string; value: string }[]>([]);
  const loadRef = useRef(load);
  loadRef.current = load;
  useEffect(() => {
    let alive = true;
    loadRef.current()
      .then((result) => { if (alive) setOptions(result); })
      .catch(() => { if (alive) setOptions([]); });
    return () => { alive = false; };
  }, deps);
  return options;
}

function datasourceOptions(ctx: Ctx, c: FormComponent) {
  const rawDs = effectiveDatasource(c);
  const ds = rawDs && rawDs.type === 'serviceRegistry'
    ? { ...rawDs, parameters: resolveParameters(
        { ...(rawDs.parameters ?? {}), ...(c.parameters ?? {}) },
        { ...ctx.pageContext, temp: ctx.values }) }
    : rawDs;
  return useOptions(ctx.identity, async () => {
    if (!ds || !isDatasourceComplete(ds)) return [];
    if (ds.type === 'static') return staticOptions(ds, ctx.locale);
    const url = ds.type === 'masterData'
      ? masterDataDatasourceUrl(ds.collectionKey)
      : ds.type === 'serviceRegistry'
        ? SERVICE_REGISTRY_DATASOURCE_URL
        : DATA_OBJECT_DATASOURCE_URL;
    const body = await requestJson<{ items: { label: unknown; value: unknown }[] }>(
      ctx.identity, url,
      ds.type === 'masterData' ? {} : { method: 'POST', body: JSON.stringify(ds) });
    return (body.items ?? []).map((item) => ({
      label: String(item.label ?? item.value ?? ''),
      value: String(item.value ?? ''),
    }));
    }, [ctx.identity, ctx.locale, JSON.stringify(c.datasource ?? {}),
    JSON.stringify(c.parameters ?? {}), JSON.stringify(ctx.values),
    ctx.reloadKeys[c.id] ?? 0]);
}

function PickerField(props: {
  ctx: Ctx; kind: string; multiple?: boolean; disabled?: boolean;
  tabIndex?: number;
  assignmentTarget?: string;
  value?: string | string[]; onChange?: (v: string | string[]) => void;
}) {
  const { ctx } = props;
  const [options, setOptions] = useState<{ label: string; value: string }[]>([]);
  const [page, setPage] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [query, setQuery] = useState('');
  const timer = useRef<number | undefined>(undefined);

  const fetchPage = useCallback(async (q: string, pageNo: number,
    append: boolean) => {
    const target = parseAssignmentTarget(props.assignmentTarget);
    if (target && KEY_TARGET_TYPES.includes(target.type)) {
      const found = await assignmentApi.options(ctx.identity, target.type)
        .catch(() => []);
      const scoped = target.key
        ? found.filter((option) => option.key === target.key) : found;
      const list = scoped.length ? scoped
        : target.key ? [{ key: target.key, label: target.key }] : [];
      setOptions(list.map((option) => ({
        label: option.label,
        value: target.type === 'user' || props.multiple
          ? option.key : `group:${option.key}`,
      })));
      setHasMore(false);
      return;
    }
    const kinds: ('user' | 'group')[] = props.kind === 'group' ? ['group']
      : props.kind === 'user' ? ['user'] : ['user', 'group'];
    const all: { label: string; value: string }[] = [];
    let more = false;
    for (const kind of kinds) {
      const params = new URLSearchParams({
        q, page: String(pageNo), size: '20',
        ...(kind === 'user' ? { activeOnly: 'true' } : {}),
      });
      const body = await requestJson<{ hasMore?: boolean }>(
        ctx.identity,
        `${kind === 'user' ? '/api/identity/users' : '/api/identity/groups'}?${params}`)
        .catch(() => null);
      if (body?.hasMore) more = true;
      const opts = identityItemsToOptions(body, kind);
      all.push(...(props.multiple
        ? opts.map((o) => ({ ...o, value: o.value.replace(/^group:/, '') }))
        : opts));
    }
    setHasMore(more);
    setOptions((prev) => {
      if (!append) return all;
      const seen = new Set(prev.map((o) => o.value));
      return [...prev, ...all.filter((o) => !seen.has(o.value))];
    });
  }, [ctx.identity, props.kind, props.multiple, props.assignmentTarget]);

  useEffect(() => { void fetchPage('', 0, false); }, [fetchPage]);

  return (
    <Select
      showSearch allowClear disabled={props.disabled} tabIndex={props.tabIndex}
      mode={props.multiple ? 'multiple' : undefined}
      options={options} value={props.value} onChange={props.onChange}
      filterOption={false}
      onSearch={(value) => {
        setQuery(value);
        window.clearTimeout(timer.current);
        timer.current = window.setTimeout(() => {
          setPage(0);
          void fetchPage(value, 0, false);
        }, 300);
      }}
      dropdownRender={(menu) => (
        <>
          {menu}
          {hasMore && (
            <Button type="link" block onMouseDown={(e) => e.preventDefault()}
              onClick={() => {
                const next = page + 1;
                setPage(next);
                void fetchPage(query, next, true);
              }}>
              {t(ctx.locale, 'Tải thêm', 'Load more')}
            </Button>
          )}
        </>
      )}
      placeholder={t(ctx.locale, 'Vui lòng chọn', 'Please select')}
      data-testid="antd-user-picker"
    />
  );
}

function RichTextField(props: {
  value?: string; onChange?: (v: string) => void; disabled?: boolean;
}) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (ref.current && document.activeElement !== ref.current
      && ref.current.innerHTML !== (props.value ?? '')) {
      ref.current.innerHTML = props.value ?? '';
    }
  }, [props.value]);
  const exec = (command: string) => {
    document.execCommand(command);
    props.onChange?.(ref.current?.innerHTML ?? '');
  };
  return (
    <div>
      <Space size={4}>
        <Button size="small" disabled={props.disabled} onClick={() => exec('bold')}><b>B</b></Button>
        <Button size="small" disabled={props.disabled} onClick={() => exec('italic')}><i>I</i></Button>
        <Button size="small" disabled={props.disabled} onClick={() => exec('underline')}><u>U</u></Button>
        <Button size="small" disabled={props.disabled} onClick={() => exec('insertUnorderedList')}>• List</Button>
      </Space>
      <div
        ref={ref} contentEditable={!props.disabled} suppressContentEditableWarning
        data-testid="antd-rich-text" role="textbox" aria-multiline="true"
        style={{
          border: '1px solid rgba(128,128,128,.45)', borderRadius: 6,
          minHeight: 80, padding: 8, marginTop: 6,
        }}
        onInput={() => props.onChange?.(ref.current?.innerHTML ?? '')}
        onPaste={(event) => {
          event.preventDefault();
          const text = event.clipboardData.getData('text/plain');
          document.execCommand('insertText', false, text);
        }}
      />
    </div>
  );
}

function SignatureField(props: {
  value?: string; onChange?: (v: string) => void; disabled?: boolean; locale: Locale;
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  const drawing = useRef(false);
  useEffect(() => {
    const canvas = ref.current;
    if (!canvas || !props.value?.startsWith('data:image')) return;
    const img = new window.Image();
    img.onload = () => canvas.getContext('2d')?.drawImage(img, 0, 0);
    img.src = props.value;
  }, []);
  const pos = (e: React.PointerEvent) => {
    const rect = ref.current!.getBoundingClientRect();
    return {
      x: (e.clientX - rect.left) * (ref.current!.width / rect.width),
      y: (e.clientY - rect.top) * (ref.current!.height / rect.height),
    };
  };
  return (
    <div>
      <canvas
        ref={ref} width={420} height={140} data-testid="antd-signature"
        style={{
          border: '1px solid rgba(128,128,128,.45)', borderRadius: 6,
          touchAction: 'none', background: '#fff', maxWidth: '100%',
        }}
        onPointerDown={(e) => {
          if (props.disabled) return;
          drawing.current = true;
          const context = ref.current!.getContext('2d')!;
          const p = pos(e);
          context.beginPath();
          context.moveTo(p.x, p.y);
        }}
        onPointerMove={(e) => {
          if (!drawing.current) return;
          const context = ref.current!.getContext('2d')!;
          const p = pos(e);
          context.lineTo(p.x, p.y);
          context.stroke();
        }}
        onPointerUp={() => {
          drawing.current = false;
          props.onChange?.(ref.current!.toDataURL('image/png'));
        }}
      />
      <div>
        <Button
          size="small" disabled={props.disabled}
          onClick={() => {
            const canvas = ref.current!;
            canvas.getContext('2d')!.clearRect(0, 0, canvas.width, canvas.height);
            props.onChange?.('');
          }}
        >
          {t(props.locale, 'Xóa chữ ký', 'Clear signature')}
        </Button>
      </div>
    </div>
  );
}

function FileField(props: {
  ctx: Ctx; component: FormComponent; disabled?: boolean;
  value?: unknown; onChange?: (v: unknown) => void;
}) {
  const { ctx, component: c } = props;
  return (
    <AttachmentField
      identity={ctx.identity}
      component={c}
      formKey={ctx.schema.key}
      locale={ctx.locale}
      disabled={props.disabled}
      value={props.value}
      onChange={props.onChange}
      runtimeScope={ctx.runtimeScope}
      handlers={ctx.handlers}
      registerPendingUploader={ctx.registerPendingUploader}
      renderMetadataForm={(schema, initial, onChange) => (
        <AntdFormView
          identity={ctx.identity}
          schema={schema}
          locale={ctx.locale}
          initialData={initial}
          onDataChange={onChange}
        />
      )}
    />
  );
}

/** Action thiếu cấu hình / script không hỗ trợ -> nút disabled. */
function actionConfigProblem(
  component: FormComponent, actions: FormAction[],
): 'unsupported' | 'missing' | null {
  if (component.type === 'expressionButton' && actions.length === 0) {
    return 'missing';
  }
  if (component.type === 'userEventListenerButton'
    && !component.planItemDefinitionId?.trim()) {
    return 'missing';
  }
  for (const action of actions) {
    switch (action.kind) {
      case 'script':
        if (!action.script?.trim()) return 'missing';
        if (!parseAssignments(action.script, {})) return 'unsupported';
        break;
      case 'assign':
        if (!action.targetVariable?.trim() || !action.expression?.trim()) {
          return 'missing';
        }
        if (!isValidExpression(action.expression)) return 'unsupported';
        break;
      case 'service':
        if (!action.serviceKey?.trim() || !action.operationKey?.trim()) {
          return 'missing';
        }
        break;
      case 'event':
        if (!action.channelKey?.trim()) return 'missing';
        break;
      case 'createInstance':
        if (!(action.definitionKey ?? component.definitionKey)?.trim()) {
          return 'missing';
        }
        break;
      case 'navigation':
        if (!action.navigationUrl?.trim()) return 'missing';
        break;
      case 'reload':
        if (!action.targetComponentId?.trim()) return 'missing';
        break;
      default:
        return 'unsupported';
    }
  }
  return null;
}

const API_ACTION_KINDS = new Set(['service', 'event', 'createInstance']);

/** Nút hành động dùng chung: actions[] tuần tự (assign/script/service/
 *  event/createInstance/navigation/reload) hoặc cấu hình cũ một action
 *  (action/expression/definitionKey/datasource service). Confirm dialog,
 *  permissionGroups, responseMapping, validate trước API trên page. */
function ActionButtonView(props: {
  ctx: Ctx; component: FormComponent; scope: Values;
}) {
  const { ctx, component: c, scope } = props;
  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState<
    { type: 'success' | 'error'; text: string } | null>(null);
  const actions = componentActions(c);
  const problem = actionConfigProblem(c, actions);
  const tooltip = problem === 'unsupported'
    ? t(ctx.locale,
      'Script/biểu thức không hỗ trợ.',
      'Unsupported script/expression.')
    : problem === 'missing'
      ? t(ctx.locale,
        'Chưa cấu hình đủ cho nút này.',
        'This button is not fully configured.')
      : c.tooltip === undefined
        ? undefined : resolveLabel(c.tooltip, ctx.locale);
  const fail = (error: unknown) => {
    const text = error instanceof Error ? error.message : String(error);
    setStatus({ type: 'error', text });
    ctx.handlers?.onApiError?.(text);
  };

  const runUserEvent = async () => {
    const values = { ...ctx.values, ...ctx.form.getFieldsValue(true), ...scope };
    const payload = userEventPayload(c, values);
    if (!payload) {
      fail(new Error(t(ctx.locale,
        'Thiếu caseInstanceId (biến cấu hình hoặc biến caseInstanceId) hoặc planItemDefinitionId.',
        'Missing caseInstanceId (configured variable or caseInstanceId variable) or planItemDefinitionId.')));
      return;
    }
    await requestJson(ctx.identity, USER_EVENT_ACTION_URL, {
      method: 'POST',
      body: JSON.stringify({
        ...payload,
        componentRef: {
          definitionKey: ctx.schema.key,
          modelType: ctx.schema.modelType ?? 'form',
          componentId: c.id,
        },
      }),
    });
    setStatus({
      type: 'success',
      text: t(ctx.locale,
        'Đã kích hoạt user event listener.',
        'User event listener triggered.'),
    });
  };

  const validateFirst = async (): Promise<boolean> => {
    // Page: validate toàn bộ required/validations trước confirm/API.
    const callsApi = c.type === 'userEventListenerButton'
      || actions.some((action) => API_ACTION_KINDS.has(action.kind));
    if (ctx.schema.modelType === 'page' && callsApi) {
      const errors = await ctx.validateBeforeAction();
      if (errors.length > 0) {
        setStatus({
          type: 'error',
          text: errors.map((error) => error.message).join(' '),
        });
        return false;
      }
    }
    return true;
  };

  const run = async () => {
    setBusy(true);
    setStatus(null);
    try {
      if (c.type === 'userEventListenerButton' && actions.length === 0) {
        await runUserEvent();
        return;
      }
      const result = await ctx.runActions(c, actions);
      if (!result.ok) {
        fail(new Error(result.error ?? 'Action failed.'));
        return;
      }
      const successText = successMessage(ctx.locale, c, actions, result.results);
      if (successText) setStatus({ type: 'success', text: successText });
    } catch (error) {
      fail(error);
    } finally {
      setBusy(false);
    }
  };

  const onClick = async () => {
    if (!(await validateFirst())) return;
    if (c.confirm) {
      const values = { ...ctx.values, ...ctx.form.getFieldsValue(true), ...scope };
      const resolveText = (text: string) => resolveExpression(text,
        { ...ctx.pageContext, temp: values }, values);
      Modal.confirm({
        title: resolveText(resolveLabel(c.confirm.title, ctx.locale))
          || t(ctx.locale, 'Xác nhận', 'Confirm'),
        content: resolveText(resolveLabel(c.confirm.message, ctx.locale))
          || undefined,
        okText: t(ctx.locale, 'Đồng ý', 'OK'),
        cancelText: t(ctx.locale, 'Hủy', 'Cancel'),
        onOk: () => run(),
      });
      return;
    }
    void run();
  };

  return (
    <div>
      <Button
        {...antdButtonProps(c)}
        className={componentClassName(c, 'flw-action-btn')}
        style={componentCssStyle(c.style)}
        loading={busy} tabIndex={c.tabIndex}
        disabled={problem !== null || isDisabled(c, scope)}
        title={tooltip}
        onClick={onClick}
      >
        {resolveLabel(c.label, ctx.locale)}
      </Button>
      {status ? (
        <Alert
          type={status.type} showIcon message={status.text}
          style={{ marginTop: 8 }}
        />
      ) : null}
      <DisplayDescription component={c} locale={ctx.locale} />
    </div>
  );
}

function successMessage(
  locale: Locale,
  component: FormComponent,
  actions: FormAction[],
  results: unknown[],
): string | null {
  for (let index = actions.length - 1; index >= 0; index -= 1) {
    const action = actions[index];
    const body: Record<string, unknown> = isRecord(results[index])
      ? results[index] as Record<string, unknown> : {};
    if (action.kind === 'createInstance') {
      const id = body.instanceId ?? body.processInstanceId
        ?? body.caseInstanceId ?? body.id;
      const kind = (action.instanceKind ?? component.instanceKind) === 'case'
        ? 'case' : 'process';
      return t(locale,
        `Đã tạo ${kind} instance${id ? ` ${String(id)}` : ''}.`,
        `Created ${kind} instance${id ? ` ${String(id)}` : ''}.`);
    }
    if (action.kind === 'event') {
      return t(locale,
        `Đã publish event ${String(body.eventKey ?? action.eventKey ?? '')} (${String(body.status ?? '')}).`,
        `Published event ${String(body.eventKey ?? action.eventKey ?? '')} (${String(body.status ?? '')}).`);
    }
    if (action.kind === 'service' && component.type === 'serviceButton') {
      return t(locale, 'Đã gọi service.', 'Service called.');
    }
  }
  return null;
}

/** link: chỉ href an toàn (safeHref); href nguy hiểm/rỗng hiển thị dạng
 *  disabled kèm thông báo, không render anchor bấm được. */
function LinkView(props: { ctx: Ctx; component: FormComponent; scope: Values }) {
  const { ctx, component: c, scope } = props;
  const href = safeHref(resolveExpression(c.href ?? '',
    { ...ctx.pageContext, temp: scope }, scope), scope);
  const label = resolveExpression(resolveLabel(c.label, ctx.locale),
    { ...ctx.pageContext, temp: scope }, scope);
  const disabled = !href || isDisabled(c, scope);
  return (
    <div>
      {disabled ? (
        <Typography.Text
          type="secondary" tabIndex={c.tabIndex}
          title={href ? undefined : t(ctx.locale,
            'Chưa cấu hình href hợp lệ (http/https/mailto/tel hoặc đường dẫn tương đối).',
            'No valid href configured (http/https/mailto/tel or a relative path).')}
        >
          {label}
        </Typography.Text>
      ) : (
        <Typography.Link
          href={href} tabIndex={c.tabIndex}
          title={c.tooltip === undefined
            ? undefined : resolveLabel(c.tooltip, ctx.locale)}
          {...(/^https?:\/\//i.test(href)
            ? { target: '_blank', rel: 'noreferrer' } : {})}
        >
          {label}
        </Typography.Link>
      )}
      <DisplayDescription component={c} locale={ctx.locale} />
    </div>
  );
}

function WizardView(props: {
  ctx: Ctx; component: FormComponent;
  renderList: (list: FormComponent[], scope: Values) => React.ReactNode;
}) {
  const { ctx, component: c } = props;
  const [step, setStep] = useState(0);
  const [stepErrors, setStepErrors] = useState<string[]>([]);
  const steps = c.steps ?? [];
  if (steps.length === 0) return null;
  const current = Math.min(step, steps.length - 1);
  return (
    <Card size="small" title={resolveLabel(c.label, ctx.locale)}
      className={componentClassName(c)} style={componentCssStyle(c.style)}>
      <Steps
        current={current} size="small" style={{ marginBottom: 16 }}
        items={steps.map((s) => ({ title: resolveLabel(s.label, ctx.locale) }))}
      />
      {stepErrors.length > 0 ? (
        <Alert type="error" showIcon style={{ marginBottom: 12 }}
          message={stepErrors.join(' ')} />
      ) : null}
      <div key={current}>{props.renderList(steps[current].components, ctx.values)}</div>
      <Space style={{ marginTop: 12 }}>
        <Button disabled={current === 0} onClick={() => setStep(current - 1)}>
          {t(ctx.locale, 'Quay lại', 'Back')}
        </Button>
        {current < steps.length - 1 ? (
          <Button
            type="primary"
            onClick={async () => {
              const errors = validateWizardStep(
                steps[current].components, ctx.values, ctx.locale);
              if (errors.length > 0) {
                setStepErrors(errors.map((e) => e.message));
                return;
              }
              try {
                await ctx.form.validateFields(
                  fieldNames(steps[current].components, ctx.values));
                setStepErrors([]);
                setStep(current + 1);
              } catch {
                setStepErrors([t(ctx.locale,
                  'Bước hiện tại còn lỗi validation.',
                  'Current step has validation errors.')]);
              }
            }}
          >
            {t(ctx.locale, 'Tiếp theo', 'Next')}
          </Button>
        ) : null}
      </Space>
    </Card>
  );
}

function ModalView(props: {
  ctx: Ctx; component: FormComponent;
  renderList: (list: FormComponent[], scope: Values) => React.ReactNode;
}) {
  const { ctx, component: c } = props;
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button {...antdButtonProps(c)}
        className={componentClassName(c)} style={componentCssStyle(c.style)}
        onClick={() => setOpen(true)}>
        {resolveLabel(c.triggerLabel ?? c.label, ctx.locale)}
      </Button>
      <Modal
        open={open} forceRender
        title={resolveLabel(c.label, ctx.locale)}
        onOk={() => setOpen(false)} onCancel={() => setOpen(false)}
        okText={t(ctx.locale, 'Lưu', 'Save')}
        cancelText={t(ctx.locale, 'Đóng', 'Close')}
      >
        {props.renderList(c.components ?? [], ctx.values)}
      </Modal>
    </>
  );
}

function FieldControl(props: {
  ctx: Ctx; component: FormComponent; disabled: boolean;
  // Form.Item tiêm value/onChange/id vào child trực tiếp: phải forward
  // xuống control thật, nếu không onValuesChange không bao giờ bắn và
  // $temp/visibleWhen/payload đều không thấy giá trị nhập.
  value?: unknown;
  checked?: boolean;
  onChange?: (value: unknown) => void;
  id?: string;
}) {
  const { ctx, component: c } = props;
  const options = datasourceOptions(ctx, c);
  const placeholder = c.placeholder === undefined
    ? undefined : resolveLabel(c.placeholder, ctx.locale);
  const common = {
    disabled: props.disabled,
    placeholder,
    tabIndex: c.tabIndex,
    style: { width: '100%' } as React.CSSProperties,
    value: props.value as never,
    onChange: props.onChange as never,
    id: props.id,
  };
  switch (c.type) {
    case 'text': return <Input {...common} />;
    case 'password': return <Input.Password {...common} />;
    case 'textarea': return <Input.TextArea {...common} rows={3} />;
    case 'number': {
      const bounds = numericBounds(c);
      return <InputNumber {...common} min={bounds.min} max={bounds.max} />;
    }
    case 'date':
      return (
        <DatePicker
          {...common} format="YYYY-MM-DD"
          // Giá trị lưu chuỗi YYYY-MM-DD như contract backend.
          value={undefined}
        />
      );
    case 'select':
      return <Select {...common} showSearch allowClear options={options} />;
    case 'multiSelect':
      return <Select {...common} mode="multiple" allowClear options={options} />;
    case 'radio': return <Radio.Group options={options} disabled={props.disabled} value={props.value as never} onChange={props.onChange as never} />;
    case 'checkboxGroup':
      return <Checkbox.Group options={options} disabled={props.disabled} value={props.value as never} onChange={props.onChange as never} />;
    case 'checkbox':
      return (
        <Checkbox disabled={props.disabled} checked={Boolean(props.checked ?? props.value)} onChange={(e) => props.onChange?.(e.target.checked)}>
          {resolveLabel(c.label, ctx.locale)}
        </Checkbox>
      );
    case 'switch': return <Switch disabled={props.disabled} checked={Boolean(props.checked ?? props.value)} onChange={(v) => props.onChange?.(v)} />;
    case 'slider':
      return (
        <Slider
          disabled={props.disabled} value={props.value as number | undefined}
          onChange={(v) => props.onChange?.(v)}
          min={c.min ?? 0} max={c.max ?? 100}
          step={c.step ?? 1} tooltip={{ open: true }}
        />
      );
    case 'file':
      return <FileField ctx={ctx} component={c} disabled={props.disabled} value={props.value} onChange={props.onChange} />;
    case 'userPicker':
      return <PickerField ctx={ctx} kind={c.pickerKind ?? 'userGroup'} assignmentTarget={c.assignmentTarget} disabled={props.disabled} tabIndex={c.tabIndex} value={props.value as never} onChange={props.onChange as never} />;
    case 'person':
      // Một user duy nhất; Select hiển thị nhãn của user đã chọn.
      return <PickerField ctx={ctx} kind="user" assignmentTarget={c.assignmentTarget} disabled={props.disabled} tabIndex={c.tabIndex} value={props.value as never} onChange={props.onChange as never} />;
    case 'dataObjectSelect':
    case 'serviceModelSelect':
      return <Select {...common} showSearch allowClear options={options} />;
    case 'groupOfPeople':
      return <PickerField ctx={ctx} kind="group" multiple assignmentTarget={c.assignmentTarget} disabled={props.disabled} tabIndex={c.tabIndex} value={props.value as never} onChange={props.onChange as never} />;
    case 'richText': return <RichTextField disabled={props.disabled} value={props.value as string | undefined} onChange={props.onChange as never} />;
    case 'signature':
      return <SignatureField disabled={props.disabled} locale={ctx.locale} value={props.value as string | undefined} onChange={props.onChange as never} />;
    default: return <Input {...common} />;
  }
}

/** DatePicker cần value dayjs nhưng biến form là chuỗi: bọc chuyển đổi. */
function DateField(props: {
  value?: string; onChange?: (v: string | undefined) => void;
  disabled: boolean; placeholder?: string;
}) {
  return (
    <DatePicker
      style={{ width: '100%' }} format="YYYY-MM-DD" disabled={props.disabled}
      placeholder={props.placeholder}
      value={props.value ? dayjs(props.value) : null}
      onChange={(date) => props.onChange?.(date ? date.format('YYYY-MM-DD') : undefined)}
    />
  );
}

function renderComponent(
  ctx: Ctx,
  c: FormComponent,
  scope: Values,
  namePath: (string | number)[] | null,
): React.ReactNode {
  if (!isVisible(c, scope, ctx.identity.user)) return null;
  const label = resolveExpression(resolveLabel(c.label, ctx.locale),
    { ...ctx.pageContext, temp: scope }, scope);
  const renderList = (list: FormComponent[], childScope: Values) => (
    <Row gutter={[16, 4]}>
      {list.map((child) => (
        <Col
          key={child.id}
          xs={24}
          md={layoutSpan(child) * 2}
          offset={0}
          style={layoutOffset(child) > 0
            ? { marginLeft: `${(layoutOffset(child) / 12) * 100}%` } : undefined}
        >
          {renderComponent(ctx, child, childScope, null)}
        </Col>
      ))}
    </Row>
  );

  switch (c.type) {
    case 'heading':
      return (
        <Typography.Title level={4}
          className={componentClassName(c)}
          style={{ margin: '8px 0', ...componentCssStyle(c.style) }}>
          {label}
        </Typography.Title>
      );
    case 'label':
      return (
        <Typography.Paragraph className={componentClassName(c)}
          style={componentCssStyle(c.style)}>{label}</Typography.Paragraph>
      );
    case 'divider':
      return <Divider>{label || undefined}</Divider>;
    case 'blankSpace':
      return <div aria-hidden="true" style={{ height: c.height ?? 24 }} />;
    case 'image':
      // Ảnh lấp đầy bề rộng cột theo span (12 = đủ ngang), không giữ
      // kích thước tự nhiên của file.
      return (
        <Image src={c.src ?? ''} alt={label}
          wrapperStyle={{ display: 'block', width: '100%' }}
          style={{ width: '100%', height: 'auto', display: 'block' }} />
      );
    case 'badge': {
      const colors = { info: 'blue', success: 'green', warning: 'orange', danger: 'red' } as const;
      return (
        <Space>
          {label ? <Typography.Text>{label}</Typography.Text> : null}
          <Tag color={colors[c.level ?? 'info']}
            className={componentClassName(c)} style={componentCssStyle(c.style)}>
            {resolveExpression(resolveLabel(c.text ?? c.label, ctx.locale), { ...ctx.pageContext, temp: scope }, scope)}
          </Tag>
        </Space>
      );
    }
    case 'progress': {
      const raw = c.variable ? scope[c.variable] : c.value;
      const percent = Math.max(0, Math.min(100, Number(raw ?? 0) || 0));
      return (
        <div>
          {label ? <Typography.Text>{label}</Typography.Text> : null}
          <Progress percent={percent} />
        </div>
      );
    }
    case 'alert': {
      const text = resolveExpression(resolveLabel(c.text ?? c.label, ctx.locale), { ...ctx.pageContext, temp: scope }, scope);
      const title = c.text ? label : '';
      return (
        <Alert
          className={componentClassName(c)} style={componentCssStyle(c.style)}
          type={c.level === 'danger' ? 'error' : (c.level ?? 'info')}
          showIcon message={title && title !== text ? title : text}
          description={title && title !== text ? text : undefined}
        />
      );
    }
    case 'textDisplay': {
      const value = c.variable && scope[c.variable] !== undefined
        ? String(scope[c.variable])
        : c.text === undefined ? '' : resolveLabel(c.text, ctx.locale);
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
          {label ? <Typography.Text strong>{label}: </Typography.Text> : null}
          <Typography.Text>{value}</Typography.Text>
        </div>
      );
    }
    case 'textList':
      return (
        <div>
          {label ? <Typography.Text strong>{label}</Typography.Text> : null}
          <ul>
            {(c.items ?? []).map((item, index) => (
              <li key={index}>{resolveLabel(item, ctx.locale)}</li>
            ))}
          </ul>
        </div>
      );
    case 'iframe': {
      const valid = /^https?:\/\//i.test(c.src ?? '');
      return valid ? (
        <iframe
          title={label} src={c.src} sandbox="allow-scripts"
          referrerPolicy="no-referrer"
          style={{ width: '100%', height: c.height ?? 400, border: 0 }}
        />
      ) : (
        <Alert type="warning" message={t(ctx.locale,
          'Chưa cấu hình URL iframe hợp lệ (http/https).',
          'No valid iframe URL configured (http/https).')} />
      );
    }
    case 'datatable':
    case 'kpi':
    case 'scopeDetail':
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
        <UnifiedPageDataView
          identity={ctx.identity} pageKey={ctx.schema.key} component={c}
          locale={ctx.locale} handlers={ctx.handlers}
          reloadKey={ctx.reloadKeys[c.id] ?? 0}
          parameters={resolveParameters(
            { ...(c.pageDatasource?.parameters ?? {}), ...(c.parameters ?? {}) },
            { ...ctx.pageContext, temp: scope })}
          keyword={typeof scope.keyword === 'string' ? scope.keyword : undefined}
          scopeId={typeof scope.scopeId === 'string' ? scope.scopeId : undefined}
          onSelection={(rows) => {
            const variable = c.selectionVariable ?? c.variable;
            if (variable) {
              ctx.form.setFieldsValue({
                [variable]: c.selectable === 'single' ? rows[0] : rows,
              });
            }
          }}
        />
        </div>
      );
    case 'chart':
      return c.pageDatasource ? (
        <UnifiedPageDataView
          identity={ctx.identity} pageKey={ctx.schema.key} component={c}
          locale={ctx.locale} handlers={ctx.handlers}
          reloadKey={ctx.reloadKeys[c.id] ?? 0}
          parameters={resolveParameters(
            { ...(c.pageDatasource.parameters ?? {}), ...(c.parameters ?? {}) },
            { ...ctx.pageContext, temp: scope })}
          keyword={typeof scope.keyword === 'string' ? scope.keyword : undefined}
        />
      ) : <ChartView component={c} locale={ctx.locale} />;
    case 'validationPanel': {
      const live = validateComponents(ctx.schema.components, scope, ctx.locale)
        .filter((error) => error.variable
          && !isEmptyValue(scope[error.variable]))
        .map((error) => error.message);
      const messages = [...new Set([
        ...ctx.errors.flatMap((e) => e.errors), ...live,
      ])];
      return (
        <Alert
          type={messages.length > 0 ? 'error' : 'info'} showIcon
          message={label || t(ctx.locale, 'Lỗi validation', 'Validation errors')}
          description={messages.length > 0
            ? messages.join(' ')
            : t(ctx.locale, 'Chưa có lỗi validation.', 'No validation errors.')}
        />
      );
    }
    case 'work-action':
      return (
        <WorkActionView identity={ctx.identity} component={c}
          locale={ctx.locale} values={scope} />
      );
    case 'actionButton':
    case 'button':
    case 'createInstanceButton':
    case 'userEventListenerButton':
    case 'expressionButton':
    case 'serviceButton':
      if (!hasButtonPermission(c, ctx.userGroups)) return null;
      return <ActionButtonView ctx={ctx} component={c} scope={scope} />;
    case 'link':
      return <LinkView ctx={ctx} component={c} scope={scope} />;
    case 'list':
      if (c.pageDatasource) {
        return (
          <UnifiedPageDataView
            identity={ctx.identity} pageKey={ctx.schema.key} component={c}
            locale={ctx.locale} handlers={ctx.handlers}
            reloadKey={ctx.reloadKeys[c.id] ?? 0}
            parameters={resolveParameters(
              { ...(c.pageDatasource.parameters ?? {}), ...(c.parameters ?? {}) },
              { ...ctx.pageContext, temp: scope })}
            keyword={typeof scope.keyword === 'string' ? scope.keyword : undefined}
          />
        );
      }
      return (
        <div title={c.tooltip === undefined
          ? undefined : resolveLabel(c.tooltip, ctx.locale)}
          tabIndex={c.tabIndex}>
        <ListView
          identity={ctx.identity} component={c} locale={ctx.locale}
          values={scope}
        />
        </div>
      );
    case 'dataObjectTable':
    case 'serviceModelTable':
    case 'attachmentList':
    case 'imageGallery':
      return (
        <div title={c.tooltip === undefined
          ? undefined : resolveLabel(c.tooltip, ctx.locale)}
          tabIndex={c.tabIndex}>
          {c.type === 'dataObjectTable' ? (
            <QueryTableView
              identity={ctx.identity} component={c} locale={ctx.locale} />
          ) : c.type === 'serviceModelTable' ? (
            <ServiceModelTableView
              identity={ctx.identity} component={c} locale={ctx.locale} />
          ) : c.type === 'attachmentList' ? (
            <AttachmentListView
              identity={ctx.identity} component={c} locale={ctx.locale}
              values={scope} />
          ) : (
            <ImageGalleryView
              identity={ctx.identity} component={c} locale={ctx.locale}
              values={scope} />
          )}
        </div>
      );
    case 'taskList':
    case 'processList':
    case 'caseList':
      return (
        <WorkListView
          identity={ctx.identity} component={c} locale={ctx.locale}
          handlers={ctx.handlers}
        />
      );
    case 'queryTable':
      return <QueryTableView identity={ctx.identity} component={c} locale={ctx.locale} />;
    case 'documentGallery':
      return (
        <DocumentGalleryView
          identity={ctx.identity} component={c} locale={ctx.locale} values={scope}
          runtimeScope={ctx.runtimeScope}
        />
      );
    case 'pdfViewer':
      return (
        <PdfViewerView
          identity={ctx.identity} component={c} locale={ctx.locale} values={scope}
          runtimeScope={ctx.runtimeScope}
        />
      );
    case 'masterDetail':
      return <MasterDetailView identity={ctx.identity} component={c} locale={ctx.locale} />;
    case 'panel':
      return (
        <Card size="small" title={label || undefined}
          className={componentClassName(c)} style={componentCssStyle(c.style)}>
          {renderList(c.components ?? [], scope)}
        </Card>
      );
    case 'tabs':
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
        <Tabs
          items={(c.tabs ?? []).map((tab, index) => ({
            key: String(index),
            label: resolveLabel(tab.label, ctx.locale),
            forceRender: true,
            children: renderList(tab.components, scope),
          }))}
        />
        </div>
      );
    case 'accordion':
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
        <Collapse
          items={(c.sections ?? []).map((section, index) => ({
            key: String(index),
            label: resolveLabel(section.label, ctx.locale),
            forceRender: true,
            children: renderList(section.components, scope),
          }))}
        />
        </div>
      );
    case 'wizard':
      return <WizardView ctx={ctx} component={c} renderList={renderList} />;
    case 'modal':
      return <ModalView ctx={ctx} component={c} renderList={renderList} />;
    case 'subform': {
      if (!c.variable) return null;
      if (!c.repeat) {
        const rowScope = isRecord(scope[c.variable])
          ? { ...scope, ...(scope[c.variable] as Values) } : scope;
        return (
          <Card size="small" title={label || undefined}
            className={componentClassName(c)} style={componentCssStyle(c.style)}>
            <Row gutter={[16, 4]}>
              {(c.components ?? []).map((child) => (
                <Col key={child.id} xs={24} md={layoutSpan(child) * 2}>
                  {renderComponent(ctx, child, rowScope,
                    [c.variable as string, child.variable ?? child.id])}
                </Col>
              ))}
            </Row>
          </Card>
        );
      }
      return (
        <Card size="small" title={label || undefined}
          className={componentClassName(c)} style={componentCssStyle(c.style)}>
          <Form.List name={c.variable}>
            {(fields, { add, remove }) => (
              <Space orientation="vertical" style={{ width: '100%' }}>
                {fields.map((field) => {
                  const rows = Array.isArray(scope[c.variable as string])
                    ? (scope[c.variable as string] as unknown[]) : [];
                  const row: Values = isRecord(rows[field.name]) ? rows[field.name] as Values : {};
                  const rowScope = { ...scope, ...row };
                  return (
                    <Card
                      key={field.key} size="small"
                      extra={(
                        <Button size="small" danger type="link"
                          onClick={() => remove(field.name)}>
                          {t(ctx.locale, 'Xóa dòng', 'Remove row')}
                        </Button>
                      )}
                    >
                      <Row gutter={[16, 4]}>
                        {(c.components ?? []).map((child) => (
                          <Col key={child.id} xs={24} md={layoutSpan(child) * 2}>
                            {renderComponent(ctx, child, rowScope,
                              [c.variable as string, field.name, child.variable ?? child.id])}
                          </Col>
                        ))}
                      </Row>
                    </Card>
                  );
                })}
                <Button type="dashed" onClick={() => add({})}>
                  {t(ctx.locale, 'Thêm dòng', 'Add row')}
                </Button>
              </Space>
            )}
          </Form.List>
        </Card>
      );
    }
    case 'hidden':
      return c.variable ? (
        <Form.Item name={namePath ?? c.variable} hidden>
          <Input />
        </Form.Item>
      ) : null;
    default: {
      if (!c.variable) return null;
      const required = isRequired(c, scope);
      const disabled = isDisabled(c, scope) || Boolean(c.computed);
      const rules = required || c.validations?.length || c.type === 'file' ? [{
        validator: async (_rule: unknown, value: unknown) => {
          const errors = validateValue(c, value, scope, ctx.locale,
            { required });
          if (errors.length > 0) {
            throw new Error(errors[0]);
          }
        },
      }] : [];
      const control = c.type === 'date' ? (
        <DateField
          disabled={disabled}
          placeholder={c.placeholder === undefined
            ? undefined : resolveLabel(c.placeholder, ctx.locale)}
        />
      ) : (
        <FieldControl ctx={ctx} component={c} disabled={disabled} />
      );
      return (
        <Form.Item
          name={namePath ?? c.variable}
          label={c.type === 'checkbox' ? undefined : label}
          tooltip={c.tooltip === undefined
            ? undefined : resolveLabel(c.tooltip, ctx.locale)}
          extra={c.description === undefined
            ? undefined : resolveLabel(c.description, ctx.locale)}
          required={required}
          rules={rules}
          validateTrigger={['onBlur', 'onChange']}
          valuePropName={c.type === 'checkbox' || c.type === 'switch'
            ? 'checked' : 'value'}
          labelCol={c.labelPosition === 'left' ? { span: 8 } : undefined}
          wrapperCol={c.labelPosition === 'left' ? { span: 16 } : undefined}
        >
          {control}
        </Form.Item>
      );
    }
  }
}

export interface AntdFormViewProps {
  identity: Identity;
  schema: FormSchema;
  locale: Locale;
  submitUrl?: string;
  initialData?: Record<string, unknown>;
  handlers?: FormHandlers;
  onDataChange?: (values: Record<string, unknown>) => void;
  /** Ngữ cảnh page hợp nhất: $temp/$currentUser/$route. */
  pageContext?: PageContext;
}

export const AntdFormView = memo(function AntdFormView(props: AntdFormViewProps) {
  const [form] = Form.useForm();
  const userGroups = useMemo(
    () => props.identity.groups.split(',').map((g) => g.trim()).filter(Boolean),
    [props.identity.groups],
  );
  const pageContext: PageContext = props.pageContext ?? {
    ...EMPTY_PAGE_CONTEXT,
    currentUser: { id: props.identity.user, groups: userGroups },
  };
  const extraScope = {
    $currentUser: pageContext.currentUser,
    $route: pageContext.route,
  };
  const initial = useMemo(() => {
    const base = props.initialData
      ? normalizeInitialVariables(props.schema, props.initialData) : {};
    // defaultValue chỉ điền chỗ chưa có giá trị; computed tính ngay.
    const withDefaults = applyDefaultValues(
      props.schema.components, base, extraScope);
    return {
      ...withDefaults,
      ...computeComputedValues(props.schema.components, withDefaults, extraScope),
    };
    // extraScope suy từ identity/pageContext, không đưa vào deps để
    // tránh reset form khi object ngữ cảnh đổi identity.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.schema, props.initialData]);
  const [values, setValuesState] = useState<Values>(initial);
  const [errors, setErrors] = useState<{ name: string; errors: string[] }[]>([]);
  const [submitting, setSubmitting] = useState('');
  const [reloadKeys, setReloadKeys] = useState<Record<string, number>>({});
  const handlersRef = useRef(props.handlers);
  handlersRef.current = props.handlers;
  const onDataChangeRef = useRef(props.onDataChange);
  onDataChangeRef.current = props.onDataChange;
  const valuesRef = useRef<Values>(initial);
  const onChangeGuardRef = useRef(new OnChangeGuard());

  const setValues = useCallback((next: Values) => {
    valuesRef.current = next;
    setValuesState(next);
    onDataChangeRef.current?.(next);
  }, []);

  useEffect(() => {
    form.setFieldsValue(initial);
    setValues(initial);
  }, [form, initial, setValues]);

  // computed: tự cập nhật khi biến nguồn đổi, không vòng lặp (diff rỗng
  // thì dừng).
  useEffect(() => {
    const diff = computeComputedValues(
      props.schema.components, values, extraScope);
    if (Object.keys(diff).length > 0) {
      form.setFieldsValue(diff);
      setValues({ ...valuesRef.current, ...diff });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [values, props.schema, form, setValues]);

  const currentValues = useCallback((): Values => ({
    ...valuesRef.current, ...form.getFieldsValue(true),
  }), [form]);

  const scopeOf = useCallback((vals: Values): Values => ({
    ...vals,
    $temp: vals,
    $currentUser: pageContext.currentUser,
    $route: pageContext.route,
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }), [props.pageContext, props.identity]);

  const componentRefOf = useCallback((component: FormComponent) => ({
    definitionKey: props.schema.key,
    modelType: props.schema.modelType ?? 'form',
    componentId: component.id,
  }), [props.schema]);

  // Khai báo vòng: executeAction -> applyAssignments -> triggerOnChange
  // -> runActions -> executeAction. Dùng ref để tránh phụ thuộc vòng.
  const runActionsRef = useRef<Ctx['runActions']>(
    async () => ({ ok: true, results: [] }));

  const triggerOnChangeFor = useCallback(async (
    variables: string[], sourceComponentId?: string,
  ): Promise<void> => {
    const targets = flatFormComponents(props.schema.components).filter(
      (component) => component.variable
        && variables.includes(component.variable)
        && component.id !== sourceComponentId
        && component.onChange && component.onChange.length > 0);
    for (const target of targets) {
      if (!onChangeGuardRef.current.tryEnter(target.id)) continue;
      try {
        const result = await runActionsRef.current(
          target, target.onChange ?? []);
        if (!result.ok && result.error) {
          handlersRef.current?.onApiError?.(result.error);
        }
      } finally {
        onChangeGuardRef.current.exit(target.id);
      }
    }
  }, [props.schema]);

  const applyAssignments = useCallback(async (
    assignments: Record<string, unknown>, sourceComponentId?: string,
  ): Promise<void> => {
    if (Object.keys(assignments).length === 0) return;
    form.setFieldsValue(assignments);
    setValues({ ...currentValues(), ...assignments });
    await triggerOnChangeFor(Object.keys(assignments), sourceComponentId);
  }, [form, currentValues, setValues, triggerOnChangeFor]);

  const navigate = useCallback((rawUrl: string, vals: Values,
    response?: unknown): void => {
    const resolved = resolveTemplateValue(rawUrl, {
      ...scopeOf(vals),
      ...(response !== undefined ? { $response: response } : {}),
    });
    const target = safeNavigationUrl(
      typeof resolved === 'string' ? resolved : undefined);
    if (!target) return;
    if (target.startsWith('#/')) window.location.hash = target.slice(1);
    else window.location.assign(target);
  }, [scopeOf]);

  const executeAction = useCallback(async (
    component: FormComponent, action: FormAction,
  ): Promise<unknown> => {
    const vals = currentValues();
    const scope = scopeOf(vals);
    const resolveParams = (
      parameters: Record<string, unknown> | undefined,
    ): Record<string, unknown> => Object.fromEntries(
      Object.entries(parameters ?? {}).map(([key, value]) => [
        key, resolveTemplateValue(value, scope),
      ]));
    const mappingOf = () => action.responseMapping
      ?? component.responseMapping;
    switch (action.kind) {
      case 'script': {
        const assignments = parseAssignments(action.script, scope);
        if (!assignments) {
          throw new Error(t(props.locale,
            'Script không hỗ trợ.', 'Unsupported script.'));
        }
        await applyAssignments(assignments, component.id);
        return assignments;
      }
      case 'assign': {
        const target = (action.targetVariable ?? '').replace(/^\$temp\./, '');
        if (!/^[A-Za-z_$][A-Za-z0-9_$]*$/.test(target)
          || target.startsWith('$') || !action.expression) {
          throw new Error(t(props.locale,
            'Assign chưa cấu hình đủ.', 'Assign is not fully configured.'));
        }
        const value = evaluateExpression(action.expression, scope);
        await applyAssignments({ [target]: value }, component.id);
        return value;
      }
      case 'service': {
        if (!action.serviceKey?.trim() || !action.operationKey?.trim()) {
          throw new Error(t(props.locale,
            'Chưa cấu hình service/operation.', 'Service/operation not configured.'));
        }
        const body = await requestJson<Record<string, unknown>>(
          props.identity, SERVICE_REGISTRY_DATASOURCE_URL, {
            method: 'POST',
            body: JSON.stringify({
              serviceKey: action.serviceKey,
              operationKey: action.operationKey,
              parameters: resolveParams(action.parameters),
              variables: collectPayload(
                props.schema, vals, props.identity.user),
              componentRef: componentRefOf(component),
            }),
          });
        await applyAssignments(
          applyResponseMapping(mappingOf(), body), component.id);
        return body;
      }
      case 'event': {
        if (!action.channelKey?.trim()) {
          throw new Error(t(props.locale,
            'Chưa cấu hình channel.', 'Channel not configured.'));
        }
        const variables = collectPayload(
          props.schema, vals, props.identity.user);
        delete variables.outcome;
        const body = await requestJson<Record<string, unknown>>(
          props.identity, EVENT_PUBLISH_URL, {
            method: 'POST',
            body: JSON.stringify({
              channelKey: action.channelKey,
              eventKey: action.eventKey,
              payload: { ...resolveParams(action.parameters), ...variables },
              componentRef: componentRefOf(component),
            }),
          });
        if (body?.status === 'FAILED') {
          throw new Error(t(props.locale,
            `Publish event thất bại (${String(body.eventKey ?? action.eventKey ?? '')}).`,
            `Event publish failed (${String(body.eventKey ?? action.eventKey ?? '')}).`));
        }
        await applyAssignments(
          applyResponseMapping(mappingOf(), body), component.id);
        return body;
      }
      case 'createInstance': {
        const definitionKey = (action.definitionKey
          ?? component.definitionKey)?.trim();
        if (!definitionKey) {
          throw new Error(t(props.locale,
            'Chưa cấu hình definitionKey.', 'definitionKey not configured.'));
        }
        const variables = collectPayload(
          props.schema, vals, props.identity.user);
        delete variables.outcome;
        const body = await requestJson<Record<string, unknown>>(
          props.identity, CREATE_INSTANCE_ACTION_URL, {
            method: 'POST',
            body: JSON.stringify({
              kind: (action.instanceKind ?? component.instanceKind) === 'case'
                ? 'case' : 'process',
              key: definitionKey,
              variables,
              componentRef: componentRefOf(component),
            }),
          });
        await applyAssignments(
          applyResponseMapping(mappingOf(), body), component.id);
        const navigationUrl = action.navigationUrl ?? component.navigationUrl;
        if (navigationUrl) navigate(navigationUrl, currentValues(), body);
        return body;
      }
      case 'navigation': {
        if (!action.navigationUrl) {
          throw new Error(t(props.locale,
            'Chưa cấu hình URL.', 'URL not configured.'));
        }
        navigate(action.navigationUrl, vals);
        return action.navigationUrl;
      }
      case 'reload': {
        const targetId = action.targetComponentId?.trim();
        if (!targetId) {
          throw new Error(t(props.locale,
            'Chưa cấu hình component đích.', 'Target component not configured.'));
        }
        setReloadKeys((prev) => ({
          ...prev, [targetId]: (prev[targetId] ?? 0) + 1,
        }));
        return targetId;
      }
      default:
        throw new Error(t(props.locale,
          'Action không hỗ trợ.', 'Unsupported action.'));
    }
  }, [applyAssignments, componentRefOf, currentValues, navigate,
    props.identity, props.locale, props.schema, scopeOf]);

  const runActions = useCallback<Ctx['runActions']>(
    async (component, actions) => {
      const result = await runActionChain(actions,
        (action) => executeAction(component, action));
      return {
        ok: result.error === undefined,
        error: result.error,
        results: result.results,
      };
    }, [executeAction]);
  runActionsRef.current = runActions;

  const validateBeforeAction = useCallback(
    async (): Promise<FieldValidationError[]> => {
      const vals = currentValues();
      const fieldErrors = validateComponents(
        props.schema.components, vals, props.locale);
      // Hiện lỗi dưới field qua rules antd + validationPanel.
      await form.validateFields().catch(() => undefined);
      if (fieldErrors.length > 0) {
        const grouped = new Map<string, string[]>();
        for (const error of fieldErrors) {
          const name = error.variable ?? error.componentId ?? '';
          grouped.set(name, [...(grouped.get(name) ?? []), error.message]);
        }
        setErrors([...grouped.entries()]
          .map(([name, messages]) => ({ name, errors: messages })));
        const first = fieldErrors.find((error) => error.variable);
        if (first?.variable) {
          try {
            form.scrollToField(first.variable, { behavior: 'smooth' });
            form.focusField?.(first.variable);
          } catch { /* field trong wizard/tab chưa render */ }
        }
      } else {
        setErrors([]);
      }
      return fieldErrors;
    }, [currentValues, form, props.locale, props.schema]);

  const pendingUploadersRef = useRef(new Map<string, PendingUploader>());
  const registerPendingUploader = useCallback((
    componentId: string, uploader: PendingUploader | null,
  ) => {
    if (uploader) pendingUploadersRef.current.set(componentId, uploader);
    else pendingUploadersRef.current.delete(componentId);
  }, []);
  const runtimeScope = runtimeScopeFrom(
    props.submitUrl, { ...initial, ...values }, props.identity.user);

  const ctx: Ctx = {
    identity: props.identity,
    locale: props.locale,
    schema: props.schema,
    values,
    form,
    handlers: props.handlers,
    errors,
    setValues: (updater) => setValues(updater(valuesRef.current)),
    pageContext,
    userGroups,
    reloadKeys,
    runActions,
    validateBeforeAction,
    runtimeScope,
    registerPendingUploader,
  };
  const rootScope: Values = {
    ...values,
    $temp: values,
    $currentUser: pageContext.currentUser,
    $route: pageContext.route,
  };

  const submittingRef = useRef(false);
  const submit = useCallback(async (outcome: FormOutcome) => {
    if (submittingRef.current) return;
    submittingRef.current = true;
    try {
    const url = props.submitUrl ?? formSubmitUrl(props.schema.key);
    if (!outcome.ignoreValidation) {
      try {
        await form.validateFields();
        setErrors([]);
      } catch (error) {
        const fields = (error as {
          errorFields?: { name: (string | number)[]; errors: string[] }[];
        }).errorFields ?? [];
        setErrors(fields.map((f) => ({
          name: f.name.join('.'), errors: f.errors,
        })));
        if (fields[0]) {
          form.scrollToField(fields[0].name, { behavior: 'smooth' });
        }
        return;
      }
    }
    let current = { ...values, ...form.getFieldsValue(true) };
    setSubmitting(outcome.value);
    // DOC-06 autoupload=false: upload staged files before submit and
    // swap pending refs for real references anywhere in the values.
    if (!outcome.ignorePayload && pendingUploadersRef.current.size > 0) {
      try {
        const uploaded = new Map<string, AttachmentRef>();
        for (const uploader of pendingUploadersRef.current.values()) {
          for (const [localId, ref] of await uploader()) {
            uploaded.set(localId, ref);
          }
        }
        if (uploaded.size > 0) {
          const replacePending = (node: unknown): unknown => {
            if (Array.isArray(node)) return node.map(replacePending);
            if (isRecord(node)) {
              if (node.pending === true
                && typeof node.localId === 'string'
                && uploaded.has(node.localId)) {
                return uploaded.get(node.localId);
              }
              return Object.fromEntries(Object.entries(node)
                .map(([key, value]) => [key, replacePending(value)]));
            }
            return node;
          };
          current = replacePending(current) as Values;
          form.setFieldsValue(current);
          setValues(current);
        }
      } catch (error) {
        setSubmitting('');
        handlersRef.current?.onApiError?.(
          error instanceof Error ? error.message : String(error));
        return;
      }
    }
    const variables = outcome.ignorePayload ? {} : collectPayload(props.schema, current, props.identity.user);
    try {
      const response = await fetch(url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          ...identityHeaders(props.identity),
        },
        body: JSON.stringify({ outcome: outcome.value, variables }),
      });
      const text = await response.text().catch(() => '');
      let body: unknown = null;
      try { body = text ? JSON.parse(text) : null; } catch { body = text; }
      const problems = extractProblems(body);
      if (response.ok && outcome.navigationUrl) {
        window.location.assign(outcome.navigationUrl);
      }
      handlersRef.current?.onSubmit?.({
        kind: classifySubmitUrl(url) ?? 'form',
        url,
        ok: response.ok,
        status: response.status,
        body,
        problems: response.ok ? [] : (problems.length > 0 ? problems : [{
          problemId: `HTTP_${response.status}`,
          description: isRecord(body) && typeof body.message === 'string'
            ? body.message : `Request thất bại (HTTP ${response.status})`,
        }]),
      });
    } catch {
      handlersRef.current?.onSubmit?.({
        kind: classifySubmitUrl(url) ?? 'form',
        url, ok: false, status: 0, body: null,
        problems: [{
          problemId: 'NETWORK_ERROR',
          description: 'Không kết nối được backend. Kiểm tra ứng dụng Spring Boot ở cổng 8080.',
        }],
      });
    } finally {
      setSubmitting('');
    }
    } finally {
      submittingRef.current = false;
    }
  }, [form, props.identity, props.schema, props.submitUrl, values]);

  return (
    <ConfigProvider
      locale={props.locale === 'vi' ? viVN : enUS}
      theme={{ algorithm: theme.defaultAlgorithm, token: { colorPrimary: '#0e7490', borderRadius: 4 } }}
    >
      <Form
        form={form}
        layout="vertical"
        initialValues={initial}
        onValuesChange={(changed, all) => {
          setValues(all as Values);
          // onChange của input vừa đổi (guard chống loop/đệ quy).
          void triggerOnChangeFor(Object.keys(changed ?? {}));
        }}
      >
        <Row gutter={[16, 4]}>
          {props.schema.components.map((component) => (
            <Col
              key={component.id} xs={24} md={layoutSpan(component) * 2}
              style={layoutOffset(component) > 0
                ? { marginLeft: `${(layoutOffset(component) / 12) * 100}%` }
                : undefined}
            >
              {renderComponent(ctx, component, rootScope, null)}
            </Col>
          ))}
        </Row>
        {props.schema.modelType !== 'page' && props.schema.outcomes.length > 0 ? (
          <Space style={{ marginTop: 16 }} wrap>
            {props.schema.outcomes
              .filter((outcome) => evaluateCondition(outcome.visibleWhen, values, true))
              .map((outcome) => (
              <Button
                key={outcome.value}
                className={['flw-outcome-btn', styleClassName(outcome.styleClass)]
                  .filter(Boolean).join(' ')}
                type={outcome.primary ? 'primary' : 'default'}
                danger={outcome.ignoreValidation}
                disabled={!evaluateCondition(outcome.enabledWhen, values, true)}
                data-optional-form={outcome.optionalOutcomeFormKey}
                loading={submitting === outcome.value}
                aria-label={resolveLabel(outcome.label, props.locale)}
                onClick={() => void submit(outcome)}
              >
                {resolveLabel(outcome.label, props.locale)}
              </Button>
            ))}
          </Space>
        ) : null}
      </Form>
    </ConfigProvider>
  );
}, (prev, next) => prev.identity === next.identity
  && prev.schema === next.schema
  && prev.locale === next.locale
  && prev.submitUrl === next.submitUrl
  && prev.initialData === next.initialData);
