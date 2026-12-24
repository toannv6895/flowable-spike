import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  Btn, CheckboxField, SelectField, TextField,
} from '../../ui';
import { CanonicalIcon } from '../../icons';
import {
  recordBuilderApi,
  type DictionarySummary,
  type RecordTypeDefinition,
  type TypeValidation,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import {
  definitionDiff, designerAccess, emptyField, slugifyCode,
} from './builderLogic';
import { builderLabel, localizedLabel } from './labels';
import { FieldEditor } from './FieldEditor';
import { LifecycleEditor } from './LifecycleEditor';
import { GroupMultiPicker } from './shared/SubjectPicker';
import './recordbuilder.css';

/**
 * Soạn loại bản ghi (§4.2/§4.6): draft tự lưu qua API GĐ1,
 * validate hiện lỗi tại trường, publish breaking cần xác nhận
 * tường minh, xem trước form + dữ liệu mẫu tách dữ liệu thật,
 * lịch sử version diff dạng bảng.
 */
export interface RecordTypeBuilderPanelProps {
  identity: Identity;
  typeKey: string;
  onPublished?: (definition: RecordTypeDefinition) => void;
}

export function RecordTypeBuilderPanel({
  identity, typeKey, onPublished,
}: RecordTypeBuilderPanelProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [definition, setDefinition] = useState<RecordTypeDefinition | null>(null);
  const [types, setTypes] = useState<RecordTypeDefinition[]>([]);
  const [dictionaries, setDictionaries] = useState<DictionarySummary[]>([]);
  const [validation, setValidation] = useState<TypeValidation | null>(null);
  const [versions, setVersions] = useState<RecordTypeDefinition[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [confirmBreaking, setConfirmBreaking] = useState(false);
  const [showPreview, setShowPreview] = useState(false);
  const saveTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const { isAdmin, isDesigner } = designerAccess(identity.groups);

  const load = useCallback(async () => {
    setError(null);
    try {
      const [current, all, dicts, history] = await Promise.all([
        recordBuilderApi.getType(identity, typeKey),
        recordBuilderApi.listTypes(identity),
        recordBuilderApi.dictionaries(identity).catch(() => []),
        recordBuilderApi.typeVersions(identity, typeKey).catch(() => []),
      ]);
      setDefinition(current);
      setTypes(all);
      setDictionaries(dicts);
      setVersions(history);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [identity, typeKey]);

  useEffect(() => { void load(); }, [load]);

  /** Draft tự lưu (debounce); lỗi hiện, không nuốt lặng. */
  const edit = useCallback((next: RecordTypeDefinition) => {
    setDefinition(next);
    setValidation(null);
    setConfirmBreaking(false);
    if (saveTimer.current) clearTimeout(saveTimer.current);
    saveTimer.current = setTimeout(() => {
      recordBuilderApi.saveTypeDraft(identity, next)
        .then((saved) => {
          setDefinition((current) =>
            current && current.typeKey === saved.typeKey
              ? { ...current, version: saved.version, status: saved.status }
              : current);
          setNotice(builderLabel(locale, 'saved'));
        })
        .catch((e) => setError(e instanceof Error ? e.message : String(e)));
    }, 800);
  }, [identity, locale]);

  if (!definition) {
    return (
      <section className="rb-panel">
        {error
          ? <p className="rb-error" role="alert">{error}</p>
          : <p className="rb-muted">{t('loading')}</p>}
      </section>
    );
  }

  const validate = async () => {
    setError(null);
    try {
      await recordBuilderApi.saveTypeDraft(identity, definition);
      setValidation(await recordBuilderApi.validateType(identity, typeKey));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const breaking = validation?.compatibility.breakingChanges ?? [];
  const publish = async () => {
    setError(null);
    try {
      await recordBuilderApi.saveTypeDraft(identity, definition);
      const published = await recordBuilderApi.publishType(identity, typeKey);
      setDefinition(published);
      setNotice(t('published'));
      setVersions(await recordBuilderApi.typeVersions(identity, typeKey)
        .catch(() => versions));
      onPublished?.(published);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const issuesByField = new Map<string, string[]>();
  for (const issue of validation?.issues ?? []) {
    const key = issue.field ?? '';
    issuesByField.set(key, [...(issuesByField.get(key) ?? []), issue.message]);
  }

  return (
    <section className="rb-panel" aria-label={t('types')}>
      <div className="rb-row">
        <h3 className="rb-grow">
          {localizedLabel(definition.labels, locale, definition.typeKey)}
          <span className="rb-muted">
            {' '}· {definition.typeKey} · {t('version')} {definition.version}
          </span>
        </h3>
        <Btn variant="secondary" onClick={() => void validate()}>
          {t('validate')}
        </Btn>
        <Btn variant="ghost" onClick={() => setShowPreview(!showPreview)}>
          {t('preview')}
        </Btn>
        <Btn
          variant="primary" dataIcon="check"
          icon={<CanonicalIcon action="check" context="primary" />}
          disabled={!isDesigner
            || (breaking.length > 0 && !confirmBreaking)}
          onClick={() => void publish()}
        >
          {t('publish')}
        </Btn>
      </div>
      {!isDesigner && <p className="rb-muted">{t('designerOnly')}</p>}
      {notice && <p className="rb-ok">{notice}</p>}
      {error && <p className="rb-error" role="alert">{error}</p>}
      <div className="rb-grid">
        <TextField
          label={t('nameVi')} value={definition.labels.vi ?? ''}
          onChange={(event) => edit({
            ...definition,
            labels: { ...definition.labels, vi: event.target.value },
          })}
        />
        <TextField
          label={t('nameEn')} value={definition.labels.en ?? ''}
          onChange={(event) => edit({
            ...definition,
            labels: { ...definition.labels, en: event.target.value },
          })}
        />
        <SelectField
          label={t('dictionary')} value={definition.dictionaryKey ?? ''}
          options={[
            { value: '', label: t('none') },
            ...dictionaries.map((d) => ({
              value: d.key, label: d.name || d.key,
            })),
          ]}
          onChange={(event) => edit({
            ...definition,
            dictionaryKey: event.target.value || null,
          })}
        />
      </div>
      <div>
        <GroupMultiPicker
          identity={identity}
          label={`${t('allowedGroups')} — ${t('allowedGroupsHint')}`}
          value={definition.allowedGroups ?? []}
          onChange={(groups) => {
            if (!isAdmin) {
              setError(t('designerOnly'));
              return;
            }
            edit({ ...definition, allowedGroups: groups });
          }}
        />
      </div>

      {validation && (
        <div className="rb-card" aria-label={t('issues')}>
          {validation.issues.length === 0
            ? <p className="rb-ok">{t('noIssues')}</p>
            : validation.issues.map((issue, index) => (
              <p key={index} className={issue.severity === 'ERROR'
                ? 'rb-error' : 'rb-warn'}>
                {issue.field ? `${issue.field}: ` : ''}{issue.message}
              </p>
            ))}
          {breaking.length > 0 && (
            <>
              <p className="rb-warn">
                {t('breaking')}: {breaking.join('; ')}
                {validation.compatibility.instanceCount >= 0
                  ? ` (${validation.compatibility.instanceCount})` : ''}
              </p>
              <CheckboxField
                label={t('confirmPublish')}
                checked={confirmBreaking}
                onChange={(event) => setConfirmBreaking(event.target.checked)}
              />
            </>
          )}
        </div>
      )}

      {definition.fields.map((field, index) => (
        <div key={`${field.name}-${index}`}>
          <FieldEditor
            field={field}
            types={types}
            dictionaries={dictionaries}
            dictionaryKey={definition.dictionaryKey}
            canDesign={isDesigner}
            onChange={(next) => edit({
              ...definition,
              fields: definition.fields.map((item, i) =>
                i === index ? next : item),
            })}
            onRemove={() => edit({
              ...definition,
              fields: definition.fields.filter((_, i) => i !== index),
            })}
            onMove={(direction) => {
              const target = index + direction;
              if (target < 0 || target >= definition.fields.length) return;
              const fields = [...definition.fields];
              [fields[index], fields[target]] = [fields[target], fields[index]];
              edit({
                ...definition,
                fields: fields.map((item, i) => ({ ...item, order: i })),
              });
            }}
          />
          {(issuesByField.get(field.name) ?? []).map((message) => (
            <p key={message} className="rb-error">{message}</p>
          ))}
        </div>
      ))}
      <div>
        <Btn
          variant="secondary"
          onClick={() => {
            const name = slugifyCode(
              `${t('field')} ${definition.fields.length + 1}`);
            edit({
              ...definition,
              fields: [...definition.fields,
                emptyField(name, definition.fields.length)],
            });
          }}
        >
          {t('addField')}
        </Btn>
      </div>

      <LifecycleEditor
        identity={identity} definition={definition} onChange={edit}
      />

      {showPreview && (
        <div className="rb-card" aria-label={t('preview')}>
          <h4>{t('preview')} · {t('sampleData')}</h4>
          <div className="rb-grid">
            {definition.fields
              .filter((field) => field.kind === 'SCALAR')
              .map((field) => (
                <TextField
                  key={field.name}
                  label={localizedLabel(field.labels, locale, field.name)}
                  required={field.required}
                  type={field.typeRef === 'date' ? 'date' : 'text'}
                  placeholder={field.typeRef === 'decimal' ? '0.00' : ''}
                  readOnly
                />
              ))}
          </div>
        </div>
      )}

      {versions.length > 1 && (
        <div className="rb-card" aria-label={t('versions')}>
          <h4>{t('versions')}</h4>
          {versions.slice(1).map((version, index) => (
            <div key={version.version}>
              <p>
                {t('version')} {versions[index].version}
                {' → '}{version.version}
              </p>
              <div className="rb-table-wrap">
                <table className="rb-table">
                  <tbody>
                    {definitionDiff(versions[index], version).map((row) => (
                      <tr key={`${row.name}-${row.change}`}>
                        <td>{row.name}</td>
                        <td>{row.change}</td>
                        <td>{row.detail}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          ))}
        </div>
      )}
    </section>
  );
}
