import { t as tr } from '../../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, Dropdown, Modal } from 'antd';
import { MoreOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError, workApi } from '../../formspike/api';
import { normalizeFormDefinition } from '../../formspike/normalize';
import { FormSchema, Locale } from '../../formspike/schema';
import { AntdFormView } from '../AntdFormView';
import { toastError, toastSuccess } from '../ui';
import { modelTypesApi } from './api';
import { WorkAction } from './logic';

// Work action menu/quick-menu theo scope (GET /api/work/actions).
// Execute: form mở trước nếu action.form.key, confirm nếu
// ignoreConfirmationMessage=false.

export function useActionExecutor(identity: Identity, locale: Locale,
  onExecuted?: (result: Record<string, unknown>) => void) {
  const [formAction, setFormAction] = useState<WorkAction | null>(null);
  const [formSchema, setFormSchema] = useState<FormSchema | null>(null);
  const [busy, setBusy] = useState(false);
  const valuesRef = useRef<Record<string, unknown>>({});
  const scopeRef = useRef<{ scopeType?: string; scopeId?: string }>({});

  const execute = useCallback(async (action: WorkAction,
    scope: { scopeType?: string; scopeId?: string },
    formValues?: Record<string, unknown>) => {
    setBusy(true);
    try {
      const result = await modelTypesApi.executeAction(
        identity, action.key, { ...scope, formValues });
      toastSuccess(action.name);
      onExecuted?.(result);
      return result;
    } catch (e) {
      toastError(describeError(e));
      throw e;
    } finally {
      setBusy(false);
    }
  }, [identity, onExecuted]);

  const run = useCallback(async (action: WorkAction,
    scope: { scopeType?: string; scopeId?: string } = {}) => {
    scopeRef.current = scope;
    if (action.form?.key) {
      try {
        const raw = await workApi.getFormDefinition(identity, action.form.key);
        const schema = normalizeFormDefinition(raw, action.form.key);
        if (schema) {
          valuesRef.current = {};
          setFormSchema({ ...schema, outcomes: [] });
          setFormAction(action);
          return;
        }
      } catch (e) {
        toastError(describeError(e));
        return;
      }
    }
    if (action.ignoreConfirmationMessage === false) {
      const labels = action.content?.labels?.[locale];
      Modal.confirm({
        title: labels?.name || action.name,
        content: labels?.confirmation
          || action.content?.confirmationMessage || undefined,
        okText: tr('modelTypes.run'),
        cancelText: tr('common.cancela4b6'),
        onOk: () => execute(action, scope).catch(() => undefined),
      });
      return;
    }
    await execute(action, scope).catch(() => undefined);
  }, [identity, locale, execute]);

  const formModal = (
    <Modal open={Boolean(formAction)} title={formAction?.name}
      okText={tr('modelTypes.run')}
      cancelText={tr('common.cancela4b6')}
      confirmLoading={busy}
      onCancel={() => { setFormAction(null); setFormSchema(null); }}
      onOk={() => {
        if (!formAction) return;
        void execute(formAction, scopeRef.current, valuesRef.current)
          .then(() => { setFormAction(null); setFormSchema(null); })
          .catch(() => undefined);
      }}>
      {formSchema && (
        <AntdFormView identity={identity} schema={formSchema}
          locale={locale}
          onDataChange={(values) => { valuesRef.current = values; }} />
      )}
    </Modal>
  );

  return { run, execute, formModal, busy };
}

export function WorkActions({ identity, locale, scopeType, scopeId,
  definitionKey, state, excludeKeys, onExecuted }: {
  identity: Identity; locale: Locale;
  scopeType?: string; scopeId?: string; definitionKey?: string;
  state?: string;
  /** Action keys the host surface already offers itself (no duplicate). */
  excludeKeys?: string[];
  onExecuted?: (result: Record<string, unknown>) => void;
}) {
  const [menu, setMenu] = useState<WorkAction[]>([]);
  const [quick, setQuick] = useState<WorkAction[]>([]);
  const { run, formModal } = useActionExecutor(identity, locale, onExecuted);

  const load = useCallback(async () => {
    const base = { scopeType, scopeId, definitionKey, state };
    const [menuItems, quickItems] = await Promise.all([
      modelTypesApi.workActions(identity, { ...base, channel: 'menu' })
        .catch(() => []),
      modelTypesApi.workActions(
        identity, { ...base, channel: 'quick-menu' }).catch(() => []),
    ]);
    // Action khai cả hai channel hiện ở quick-menu, không lặp ở menu.
    // Không có scope instance thì ẩn action gắn scopeType (vd cancel).
    const excluded = new Set(excludeKeys ?? []);
    const visible = (items: WorkAction[]) => items.filter((a) =>
      !excluded.has(a.key) && (scopeId || !a.content?.scopeType));
    const quickVisible = visible(quickItems);
    const quickKeys = new Set(quickVisible.map((a) => a.key));
    setQuick(quickVisible);
    setMenu(visible(menuItems).filter((a) => !quickKeys.has(a.key)));
    // excludeKeys is a literal at call sites; join keeps deps stable.
  }, [identity, scopeType, scopeId, definitionKey, state,
    (excludeKeys ?? []).join(',')]);

  useEffect(() => { void load(); }, [load]);

  if (menu.length === 0 && quick.length === 0) return formModal;
  const scope = { scopeType, scopeId };
  return (
    <span className="work-actions-row" aria-label={tr('common.actions')}>
      {quick.map((action) => (
        <Button key={action.key} size="small"
          icon={<ThunderboltOutlined aria-hidden />}
          disabled={action.supported === false}
          onClick={() => void run(action, scope).then(load)}>
          {action.name}
        </Button>
      ))}
      {menu.length > 0 && (
        <Dropdown trigger={['click']} placement="bottomRight" menu={{
          items: menu.map((action) => ({
            key: action.key, label: action.name,
            disabled: action.supported === false,
          })),
          onClick: ({ key }) => {
            const action = menu.find((a) => a.key === key);
            if (action) void run(action, scope).then(load);
          },
        }}>
          <Button size="small" aria-label={tr('modelTypes.actionMenu')}
            icon={<MoreOutlined aria-hidden />} />
        </Dropdown>
      )}
      {formModal}
    </span>
  );
}
