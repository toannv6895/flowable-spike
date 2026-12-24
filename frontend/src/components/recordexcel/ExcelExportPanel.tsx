import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocale } from '../../i18n';
import { recordExcelApi, type ExcelJobView } from '../../api/recordExcel';
import { sanitizeErrorForUi } from '../../api/errorSanitize';
import type { Identity } from '../../api/types';
import { Btn, CheckboxField } from '../../ui';
import {
  excelText,
  isJobFinished,
  jobStatusLabel,
  type ExcelLocale,
} from './excelLogic';

/**
 * Panel xuất Excel một loại bản ghi (GĐ6 đội C). Cột chào chọn chỉ
 * gồm trường nơi gọi đã lọc theo quyền đọc đồng nhất; server kiểm
 * lại qua cổng EXPORT và tải lại kiểm quyền hiện tại. Không hiện
 * mã lỗi/UUID/tên công nghệ.
 */
export interface ExcelExportField {
  name: string;
  label: string;
}

export interface ExcelExportPanelProps {
  identity: Identity;
  typeKey: string;
  /** Trường được phép xuất; bỏ trống = mọi cột được phép xem. */
  fields?: ExcelExportField[];
  filter?: unknown;
}

export function ExcelExportPanel({
  identity,
  typeKey,
  fields,
  filter,
}: ExcelExportPanelProps) {
  const locale = useLocale() as ExcelLocale;
  const [selected, setSelected] = useState<Set<string>>(
    () => new Set((fields ?? []).map((field) => field.name)),
  );
  const [job, setJob] = useState<ExcelJobView | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const pollTimer = useRef<number | null>(null);

  useEffect(() => {
    setSelected(new Set((fields ?? []).map((field) => field.name)));
  }, [fields]);

  useEffect(
    () => () => {
      if (pollTimer.current != null) {
        window.clearTimeout(pollTimer.current);
      }
    },
    [],
  );

  const poll = useCallback(
    (jobId: string) => {
      pollTimer.current = window.setTimeout(() => {
        recordExcelApi
          .job(identity, typeKey, jobId)
          .then((next) => {
            setJob(next);
            if (!isJobFinished(next.status)) {
              poll(jobId);
            }
          })
          .catch((e: unknown) => setError(sanitizeErrorForUi(e)));
      }, 1500);
    },
    [identity, typeKey],
  );

  const startExport = async () => {
    setBusy(true);
    setError(null);
    setJob(null);
    try {
      const created = await recordExcelApi.createExportJob(
        identity,
        typeKey,
        {
          columns: fields ? [...selected] : undefined,
          filter,
          locale,
        },
      );
      setJob(created);
      if (!isJobFinished(created.status)) {
        poll(created.jobId);
      }
    } catch (e) {
      setError(sanitizeErrorForUi(e));
    } finally {
      setBusy(false);
    }
  };

  const download = async () => {
    if (!job) {
      return;
    }
    setError(null);
    try {
      await recordExcelApi.downloadExport(identity, typeKey, job.jobId);
    } catch (e) {
      setError(sanitizeErrorForUi(e));
    }
  };

  const toggle = (name: string, checked: boolean) => {
    setSelected((current) => {
      const next = new Set(current);
      if (checked) {
        next.add(name);
      } else {
        next.delete(name);
      }
      return next;
    });
  };

  return (
    <section aria-label={excelText(locale, 'exportTitle')}>
      <h3>{excelText(locale, 'exportTitle')}</h3>
      <p>{excelText(locale, 'exportHint')}</p>
      {fields && fields.length > 0 ? (
        <div>
          {fields.map((field) => (
            <CheckboxField
              key={field.name}
              label={field.label}
              checked={selected.has(field.name)}
              onChange={(event) => toggle(field.name, event.target.checked)}
            />
          ))}
        </div>
      ) : (
        <p>{excelText(locale, 'allColumns')}</p>
      )}
      <Btn
        variant="primary"
        loading={busy}
        disabled={busy || (fields != null && fields.length > 0 && selected.size === 0)}
        onClick={() => void startExport()}
      >
        {busy
          ? excelText(locale, 'exporting')
          : excelText(locale, 'exportButton')}
      </Btn>
      {job ? (
        <p role="status">
          {jobStatusLabel(locale, job.status)}
          {job.status === 'DONE'
            ? ` · ${job.rowCount} ${excelText(locale, 'rows')}`
            : ''}
          {job.truncated ? ` · ${excelText(locale, 'truncated')}` : ''}
          {job.status === 'FAILED' && job.errorMessage
            ? ` · ${job.errorMessage}`
            : ''}
        </p>
      ) : null}
      {job?.status === 'DONE' ? (
        <Btn onClick={() => void download()}>
          {excelText(locale, 'download')}
        </Btn>
      ) : null}
      {error ? <p role="alert">{error}</p> : null}
    </section>
  );
}
