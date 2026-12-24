import { useCallback, useEffect, useState } from 'react';
import { useLocale } from '../../i18n';
import { Btn, Chip, IconBtn, SelectField, TextField } from '../../ui';
import { CanonicalIcon } from '../../icons';
import {
  recordBuilderApi, type RecordTypeDefinition,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import {
  designerAccess, slugifyCode, starterDefinition,
  type StarterTemplate,
} from './builderLogic';
import { builderLabel, localizedLabel } from './labels';
import './recordbuilder.css';

/**
 * Danh sách loại bản ghi lọc theo quyền thiết kế (§4.1): server đã
 * lọc theo allowedGroups/admin; tạo loại với tên VI/EN, mã tự sinh
 * sửa được trước publish đầu, mẫu khởi đầu.
 */
export interface RecordTypeListPanelProps {
  identity: Identity;
  onSelect?: (typeKey: string) => void;
}

export function RecordTypeListPanel({
  identity, onSelect,
}: RecordTypeListPanelProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [types, setTypes] = useState<RecordTypeDefinition[]>([]);
  const [query, setQuery] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [creating, setCreating] = useState(false);
  const [nameVi, setNameVi] = useState('');
  const [nameEn, setNameEn] = useState('');
  const [code, setCode] = useState('');
  const [template, setTemplate] = useState<StarterTemplate>('blank');
  const { isDesigner } = designerAccess(identity.groups);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setTypes(await recordBuilderApi.listTypes(identity));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  const visible = types.filter((type) => {
    const hay = `${type.typeKey} ${localizedLabel(type.labels, locale, '')}`
      .toLowerCase();
    return hay.includes(query.trim().toLowerCase());
  });

  const create = async () => {
    setError(null);
    try {
      const definition = starterDefinition(template, code, {
        vi: nameVi, en: nameEn || nameVi,
      });
      const saved = await recordBuilderApi.createTypeDraft(identity, definition);
      setCreating(false);
      await load();
      onSelect?.(saved.typeKey);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  return (
    <section className="rb-panel" aria-label={t('types')}>
      <div className="rb-row">
        <div className="rb-grow">
          <TextField
            label={t('search')} type="search" value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </div>
        <IconBtn
          label={t('refresh')} dataIcon="refresh"
          icon={<CanonicalIcon action="refresh" />}
          onClick={() => void load()}
        />
        {isDesigner && (
          <Btn
            variant="primary" dataIcon="plus"
            icon={<CanonicalIcon action="plus" context="primary" />}
            onClick={() => setCreating(!creating)}
          >
            {t('newType')}
          </Btn>
        )}
      </div>
      {creating && (
        <div className="rb-card">
          <div className="rb-grid">
            <TextField
              label={t('nameVi')} value={nameVi}
              onChange={(event) => {
                setNameVi(event.target.value);
                if (!code) setCode(slugifyCode(event.target.value));
              }}
            />
            <TextField
              label={t('nameEn')} value={nameEn}
              onChange={(event) => setNameEn(event.target.value)}
            />
            <TextField
              label={t('code')} value={code}
              onChange={(event) => setCode(slugifyCode(event.target.value))}
            />
            <SelectField
              label={t('template')} value={template}
              options={[
                { value: 'blank', label: t('blank') },
                { value: 'catalog', label: t('catalog') },
                { value: 'document', label: t('document') },
                { value: 'movement', label: t('movementType') },
              ]}
              onChange={(event) =>
                setTemplate(event.target.value as StarterTemplate)}
            />
          </div>
          <div className="rb-row">
            <Btn
              variant="primary" disabled={!code || !nameVi}
              onClick={() => void create()}
            >
              {t('create')}
            </Btn>
            <Btn variant="ghost" onClick={() => setCreating(false)}>
              {t('cancel')}
            </Btn>
          </div>
        </div>
      )}
      {error && <p className="rb-error" role="alert">{error}</p>}
      {loading && <p className="rb-muted">{t('loading')}</p>}
      {!loading && visible.length === 0 && (
        <p className="rb-muted">{t('emptyTypes')}</p>
      )}
      <div className="rb-list">
        {visible.map((type) => (
          <div key={type.typeKey} className="rb-item">
            <span>
              <strong>{localizedLabel(type.labels, locale, type.typeKey)}</strong>
              <span className="rb-muted">
                {' '}· {type.typeKey} · {t('version')} {type.version}
                {' '}· {type.fields.length} {t('field').toLowerCase()}
              </span>
            </span>
            <span className="rb-row">
              <Chip active={type.status === 'PUBLISHED'}>
                {type.status === 'PUBLISHED' ? t('publishedStatus')
                  : type.status === 'RETIRED' ? t('retired') : t('draft')}
              </Chip>
              <Btn variant="secondary" onClick={() => onSelect?.(type.typeKey)}>
                {t('edit')}
              </Btn>
            </span>
          </div>
        ))}
      </div>
    </section>
  );
}
