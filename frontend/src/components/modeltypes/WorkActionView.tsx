import { useEffect, useState } from 'react';
import { Button } from 'antd';
import { ThunderboltOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { FormComponent, Locale, resolveLabel } from '../../formspike/schema';
import { modelTypesApi } from './api';
import { ActionContent, WorkAction } from './logic';
import { useActionExecutor } from './WorkActions';

// Renderer component work-action trong form/page: nút chạy action model
// theo actionKey / actiondefinitionkey.key, form + confirm theo action.

export function WorkActionView({ identity, component, locale, values,
  componentRef }: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
  componentRef?: { definitionKey: string; modelType: string;
    componentId: string };
}) {
  const actionKey = component.actionKey
    ?? component.actiondefinitionkey?.key ?? '';
  const [action, setAction] = useState<WorkAction | null>(null);
  const { run, formModal, busy } = useActionExecutor(identity, locale);

  useEffect(() => {
    if (!actionKey) { setAction(null); return; }
    let alive = true;
    modelTypesApi.get<ActionContent>(identity, 'action', actionKey)
      .then((view) => {
        if (!alive) return;
        setAction({
          key: view.key, name: view.name, supported: view.supported,
          ignoreConfirmationMessage:
            view.content.ignoreConfirmationMessage,
          form: view.content.form?.key ? view.content.form : null,
          content: view.content,
        });
      })
      .catch(() => { if (alive) setAction(null); });
    return () => { alive = false; };
  }, [identity, actionKey]);

  const label = resolveLabel(component.label, locale)
    || action?.name || actionKey;
  const scope = typeof values.caseInstanceId === 'string'
    ? { scopeType: 'cmmn', scopeId: values.caseInstanceId }
    : typeof values.processInstanceId === 'string'
      ? { scopeType: 'bpmn', scopeId: values.processInstanceId }
      : typeof values.taskId === 'string'
        ? { scopeType: 'task', scopeId: values.taskId }
        : {};
  return (
    <>
      <Button icon={<ThunderboltOutlined aria-hidden />} loading={busy}
        disabled={!action || action.supported === false}
        type={component.variant === 'primary' ? 'primary' : 'default'}
        danger={component.variant === 'danger'}
        size={component.size}
        onClick={() => { if (action) void run(action, scope, componentRef); }}>
        {label}
      </Button>
      {formModal}
    </>
  );
}
