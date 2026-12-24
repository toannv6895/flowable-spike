import { useRef, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  recordExcelApi,
  type ExcelImportPreview,
  type ExcelImportResult,
} from '../../api/recordExcel';
import { sanitizeErrorForUi } from '../../api/errorSanitize';
import type { Identity } from '../../api/types';
import { Btn, SelectField } from '../../ui';
import {
  excelText,
  groupErrorsByRow,
  validateImportFile,
  type ExcelImportMode,
  type ExcelLocale,
} from './excelLogic';

/**
 * Panel nhập Excel preview→confirm (GĐ6 đội C): tải mẫu theo
 * quyền ghi, kiểm file hiện lỗi theo dòng/cột chưa ghi, xác nhận
 * mới ghi. Chạy lại cùng bản kiểm tra không nhân đôi phía server.
 */
export interface ExcelImportPanelProps {
  identity: Identity;
  typeKey: string;
  onImported?: (result: ExcelImportResult) => void;
}

export function ExcelImportPanel({
  identity,
  typeKey,
  onImported,
}: ExcelImportPanelProps) {
  const locale = useLocale() as ExcelLocale;
  const [mode, setMode] = useState<ExcelImportMode>('create');
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<ExcelImportPreview | null>(null);
  const [result, setResult] = useState<ExcelImportResult | null>(null);
  const [busy, setBusy] = useState<'template' | 'preview' | 'confirm' | null>(
    null,
  );
  const [error, setError] = useState<string | null>(null);
  const fileInput = useRef<HTMLInputElement | null>(null);

  const run = async (
    kind: 'template' | 'preview' | 'confirm',
    action: () => Promise<void>,
  ) => {
    setBusy(kind);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(sanitizeErrorForUi(e));
    } finally {
      setBusy(null);
    }
  };

  const downloadTemplate = () =>
    run('template', async () => {
      await recordExcelApi.downloadTemplate(identity, typeKey, locale, mode);
    });

  const previewFile = () =>
    run('preview', async () => {
      const problem = validateImportFile(locale, file);
      if (problem || !file) {
        setError(problem);
        return;
      }
      setResult(null);
      setPreview(
        await recordExcelApi.previewImport(identity, typeKey, mode, file),
      );
    });

  const confirmImport = () =>
    run('confirm', async () => {
      if (!preview) {
        return;
      }
      const imported = await recordExcelApi.confirmImport(
        identity,
        typeKey,
        preview.previewId,
        preview.fileHash,
      );
      setResult(imported);
      onImported?.(imported);
    });

  const errors = result ? result.errors : (preview?.errors ?? []);

  return (
    <section aria-label={excelText(locale, 'importTitle')}>
      <h3>{excelText(locale, 'importTitle')}</h3>
      <p>{excelText(locale, 'importHint')}</p>
      <SelectField
        label={excelText(locale, 'importTitle')}
        value={mode}
        options={[
          { value: 'create', label: excelText(locale, 'modeCreate') },
          { value: 'update', label: excelText(locale, 'modeUpdate') },
        ]}
        onChange={(event) => {
          setMode(event.target.value as ExcelImportMode);
          setPreview(null);
          setResult(null);
        }}
      />
      <Btn
        loading={busy === 'template'}
        disabled={busy != null}
        onClick={() => void downloadTemplate()}
      >
        {excelText(locale, 'template')}
      </Btn>
      <div>
        <input
          ref={fileInput}
          type="file"
          accept=".xlsx"
          aria-label={excelText(locale, 'chooseFile')}
          onChange={(event) => {
            setFile(event.target.files?.[0] ?? null);
            setPreview(null);
            setResult(null);
          }}
        />
      </div>
      <Btn
        loading={busy === 'preview'}
        disabled={busy != null || !file}
        onClick={() => void previewFile()}
      >
        {busy === 'preview'
          ? excelText(locale, 'previewing')
          : excelText(locale, 'preview')}
      </Btn>
      {preview && !result ? (
        <p role="status">
          {preview.validRows} {excelText(locale, 'validRows')} ·{' '}
          {preview.errorRows} {excelText(locale, 'errorRows')}
        </p>
      ) : null}
      {preview && !result ? (
        <Btn
          variant="primary"
          loading={busy === 'confirm'}
          disabled={busy != null || preview.validRows === 0}
          onClick={() => void confirmImport()}
        >
          {busy === 'confirm'
            ? excelText(locale, 'confirming')
            : excelText(locale, 'confirm')}
        </Btn>
      ) : null}
      {result ? (
        <p role="status">
          {result.createdRows} {excelText(locale, 'created')} ·{' '}
          {result.updatedRows} {excelText(locale, 'updated')} ·{' '}
          {result.replayedRows} {excelText(locale, 'replayed')} ·{' '}
          {result.childCreatedRows} {excelText(locale, 'childCreated')} ·{' '}
          {result.errorRows + result.childErrorRows}{' '}
          {excelText(locale, 'errorRows')}
        </p>
      ) : null}
      {errors.length > 0 ? (
        <table>
          <thead>
            <tr>
              <th>{excelText(locale, 'sheet')}</th>
              <th>{excelText(locale, 'row')}</th>
              <th>{excelText(locale, 'problem')}</th>
            </tr>
          </thead>
          <tbody>
            {groupErrorsByRow(errors).map((group) => (
              <tr key={`${group.sheet}-${group.rowNumber}`}>
                <td>{group.sheet}</td>
                <td>{group.rowNumber}</td>
                <td>{group.messages.join('; ')}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
      {error ? <p role="alert">{error}</p> : null}
    </section>
  );
}
