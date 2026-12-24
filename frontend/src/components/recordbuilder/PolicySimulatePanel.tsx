import { useState } from 'react';
import { useLocale } from '../../i18n';
import { Btn, SelectField } from '../../ui';
import {
  recordBuilderApi,
  type DirectoryItem,
  type PolicySimulateResult,
  type RecordTypeDefinition,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import { POLICY_OPERATIONS } from './builderLogic';
import { builderLabel, localizedLabel } from './labels';
import { SubjectPicker } from './shared/SubjectPicker';
import './recordbuilder.css';

/**
 * Mô phỏng chính sách (§4.5): actor mẫu × loại × thao tác qua
 * cổng GĐ5 phía server, hiện trường thấy/ẩn và so sánh trước/sau
 * (ai thêm/mất quyền) giữa hai lần mô phỏng.
 */
export interface PolicySimulatePanelProps {
  identity: Identity;
  types: RecordTypeDefinition[];
  onSimulated?: (result: PolicySimulateResult) => void;
}

export function PolicySimulatePanel({
  identity, types, onSimulated,
}: PolicySimulatePanelProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [userId, setUserId] = useState('');
  const [groups, setGroups] = useState<string[]>([]);
  const [typeKey, setTypeKey] = useState(types[0]?.typeKey ?? '');
  const [operation, setOperation] = useState<string>('read');
  const [result, setResult] = useState<PolicySimulateResult | null>(null);
  const [previous, setPrevious] = useState<PolicySimulateResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  const simulate = async () => {
    setError(null);
    try {
      const next = await recordBuilderApi.simulatePolicy(identity, {
        userId, groups, typeKey, operation,
      });
      setPrevious(result);
      setResult(next);
      onSimulated?.(next);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const gained = result && previous
    ? result.readableFields.filter(
      (field) => !previous.readableFields.includes(field))
    : [];
  const lost = result && previous
    ? previous.readableFields.filter(
      (field) => !result.readableFields.includes(field))
    : [];

  return (
    <div className="rb-card" aria-label={t('simulate')}>
      <h4>{t('simulate')}</h4>
      <div className="rb-grid">
        <SubjectPicker
          identity={identity} kind="user" label={t('sampleUser')}
          value={userId}
          onChange={(key, item?: DirectoryItem) => {
            setUserId(key);
            setGroups([...(item?.groups ?? []), ...(item?.roles ?? [])]);
          }}
        />
        <SelectField
          label={t('types')} value={typeKey}
          placeholder={t('selectType')}
          options={types.map((type) => ({
            value: type.typeKey,
            label: localizedLabel(type.labels, locale, type.typeKey),
          }))}
          onChange={(event) => setTypeKey(event.target.value)}
        />
        <SelectField
          label={t('operations')} value={operation}
          options={POLICY_OPERATIONS.map((op) => ({
            value: op,
            label: t(op === 'read' ? 'readOp'
              : op === 'create' ? 'createOp'
                : op === 'update' ? 'updateOp'
                  : op === 'delete' ? 'deleteOp'
                    : op === 'transition' ? 'transitionOp'
                      : op === 'export' ? 'exportOp'
                        : op === 'aggregate' ? 'aggregateOp' : 'searchOp'),
          }))}
          onChange={(event) => setOperation(event.target.value)}
        />
      </div>
      {groups.length > 0 && (
        <p className="rb-muted">{t('groups')}: {groups.join(', ')}</p>
      )}
      <div>
        <Btn
          variant="secondary" disabled={!userId || !typeKey}
          onClick={() => void simulate()}
        >
          {t('simulate')}
        </Btn>
      </div>
      {error && <p className="rb-error" role="alert">{error}</p>}
      {result && (
        <div>
          <p className={result.allowed ? 'rb-ok' : 'rb-error'}>
            {result.allowed ? t('allowed') : t('denied')}
            {result.policyVersion != null
              ? ` · ${t('version')} ${result.policyVersion}` : ''}
          </p>
          <p>
            {t('readableFields')}: {result.readableFields.join(', ') || '—'}
          </p>
          <p>
            {t('hiddenFields')}: {result.hiddenFields.join(', ') || '—'}
          </p>
          {previous && (gained.length > 0 || lost.length > 0) && (
            <p className="rb-muted">
              {t('compareSimulate')}: {t('gained')} {gained.join(', ') || '—'}
              {' · '}{t('lost')} {lost.join(', ') || '—'}
            </p>
          )}
        </div>
      )}
    </div>
  );
}
