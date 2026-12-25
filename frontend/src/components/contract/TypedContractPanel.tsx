import { t as tr } from '../../i18n';
import { ReactNode, useCallback, useEffect, useState } from 'react';
import { Input, Segmented, Tag } from 'antd';
import { SaveOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError, requestJson } from '../../formspike/api';
import { RefreshBtn, toastError, toastSuccess } from '../ui';
import { Btn } from '../../ui';
import {
  ContractImpact, ContractSaveResult, ContractView, fieldError,
  formatFields, parseFields,
} from './contractLogic';

// Design → model BPMN/CMMN/DMN → Hợp đồng (P1): input/output có
// kiểu, version pin của consumer, breaking/impact. Dữ liệu thật
// từ /api/modeling/definitions/{type}/{key}/contract.

const enc = encodeURIComponent;

export function TypedContractPanel({ identity, modelType, modelKey }: {
  identity: Identity; modelType: string; modelKey: string;
}) {
  const [contract, setContract] = useState<ContractView | null>(null);
  const [inputsText, setInputsText] = useState('');
  const [outputsText, setOutputsText] = useState('');
  const [impact, setImpact] = useState<ContractImpact | null>(null);
  const [changes, setChanges] = useState<string[]>([]);
  const [breaking, setBreaking] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const base = `/api/modeling/definitions/${enc(modelType)}/`
    + `${enc(modelKey)}/contract`;

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const view = await requestJson<ContractView>(identity, base);
      setContract(view);
      setInputsText(formatFields(view.inputs));
      setOutputsText(formatFields(view.outputs));
      setImpact(await requestJson<ContractImpact>(
        identity, `${base}/impact`));
    } catch {
      setContract(null);
      setImpact(null);
    } finally {
      setLoading(false);
    }
  }, [identity, base]);

  useEffect(() => { void load(); }, [load]);

  const save = async () => {
    const inputs = parseFields(inputsText);
    const outputs = parseFields(outputsText);
    if (fieldError(inputs) || fieldError(outputs)) {
      toastError(tr('contract.invalid'));
      return;
    }
    setBusy(true);
    try {
      const result = await requestJson<ContractSaveResult>(
        identity, base, {
          method: 'PUT',
          body: JSON.stringify({
            inputs, outputs,
            expectedVersion: contract?.contractVersion ?? 0,
          }),
        });
      setContract(result.contract);
      setChanges(result.changes);
      setBreaking(result.breaking);
      toastSuccess(tr('contract.saved'));
      setImpact(await requestJson<ContractImpact>(
        identity, `${base}/impact`));
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div style={{ padding: 16, minHeight: 'calc(100vh - 230px)' }}>
      <div style={{
        display: 'flex', gap: 8, alignItems: 'center',
        marginBottom: 12,
      }}>
        <strong>{tr('contract.title')}</strong>
        {contract && (
          <Tag color="blue">
            v{contract.contractVersion} · model v{contract.modelVersion}
          </Tag>
        )}
        {breaking && <Tag color="red">{tr('contract.breaking')}</Tag>}
        <RefreshBtn loading={loading} onClick={() => void load()} />
      </div>
      <div style={{
        display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 16,
      }}>
        <label>{tr('contract.inputs')}
          <Input.TextArea value={inputsText} rows={8}
            placeholder={'amount:double*\nnote:string'}
            onChange={(event) => setInputsText(event.target.value)} />
        </label>
        <label>{tr('contract.outputs')}
          <Input.TextArea value={outputsText} rows={8}
            placeholder={'approved:boolean*'}
            onChange={(event) => setOutputsText(event.target.value)} />
        </label>
      </div>
      <div style={{ marginTop: 12 }}>
        <Btn variant="primary" icon={<SaveOutlined aria-hidden />}
          dataIcon="save" loading={busy}
          onClick={() => void save()}>
          {tr('common.save')}
        </Btn>
      </div>
      {changes.length > 0 && (
        <div style={{
          display: 'flex', gap: 6, flexWrap: 'wrap', marginTop: 12,
        }}>
          {changes.map((change) => (
            <Tag key={change}
              color={change.startsWith('breaking:') ? 'red' : 'green'}>
              {change}
            </Tag>
          ))}
        </div>
      )}
      {impact && (
        <div style={{ marginTop: 16 }}>
          <strong>{tr('contract.consumers')}</strong>
          <div style={{
            display: 'flex', gap: 6, flexWrap: 'wrap', marginTop: 6,
          }}>
            {impact.consumers.map((consumer) => (
              <Tag key={`${consumer.consumerType}/${consumer.consumerKey}`}
                color={impact.affectedConsumers.includes(
                  `${consumer.consumerType}/${consumer.consumerKey}`)
                  ? 'orange' : 'default'}>
                {consumer.consumerType}/{consumer.consumerKey}
                {' · '}{consumer.bindingMode}
                {consumer.pinnedContractVersion
                  ? ` v${consumer.pinnedContractVersion}` : ''}
              </Tag>
            ))}
            {impact.consumers.length === 0 && (
              <span className="muted">{tr('contract.noConsumer')}</span>
            )}
          </div>
        </div>
      )}
    </div>
  );
}

/** Bọc editor engine với tab Sơ đồ | Hợp đồng. */
export function EngineModelWithContract({ identity, modelType,
  modelKey, children }: {
  identity: Identity; modelType: string; modelKey: string;
  children: ReactNode;
}) {
  const [tab, setTab] = useState<'diagram' | 'contract'>('diagram');
  return (
    <div style={{
      display: 'flex', flexDirection: 'column', height: '100%',
      minHeight: 0,
    }}>
      <div style={{ padding: '8px 12px 0' }}>
        <Segmented value={tab}
          aria-label={tr('contract.title')}
          onChange={(value) => setTab(value as typeof tab)}
          options={[
            { value: 'diagram', label: tr('contract.diagram') },
            { value: 'contract', label: tr('contract.title') },
          ]} />
      </div>
      <div style={{ flex: 1, minHeight: 0, overflow: 'auto' }}>
        {tab === 'diagram' ? children : (
          <TypedContractPanel identity={identity}
            modelType={modelType} modelKey={modelKey} />
        )}
      </div>
    </div>
  );
}
