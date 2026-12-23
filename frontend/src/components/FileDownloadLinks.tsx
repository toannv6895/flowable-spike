import { useState } from 'react';
import { DownloadOutlined } from '@ant-design/icons';
import { Identity } from '../api/types';
import { describeError, downloadFile } from '../formspike/api';
import { FileRef } from '../formspike/normalize';
import { InlineError } from './ui';
import { Btn } from '../ui';
// Link download cho file đã upload (GET /api/forms/files/{fileId} qua
// fetch để gắn identity header). Lỗi tải hiển thị tại chỗ.

function sizeLabel(size?: number): string {
  if (size === undefined) return '';
  if (size < 1024) return ` (${size} B)`;
  return ` (${(size / 1024).toFixed(size < 10240 ? 1 : 0)} KB)`;
}

export function FileDownloadLinks({
  identity,
  files,
}: {
  identity: Identity;
  files: FileRef[];
}) {
  const [error, setError] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);

  if (files.length === 0) {
    return null;
  }

  const download = async (file: FileRef) => {
    setBusyId(file.fileId);
    setError(null);
    try {
      await downloadFile(identity, file);
    } catch (downloadError) {
      setError(describeError(downloadError));
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div className="work-uploaded-files">
      {files.map((file) => (
        <Btn variant="secondary"
          key={file.fileId}
          type="button"
         
          disabled={busyId === file.fileId}
          onClick={() => void download(file)}
        >
          <DownloadOutlined aria-hidden /> {file.name ?? 'File'}
          {sizeLabel(file.size)}
        </Btn>
      ))}
      {error && (
        <InlineError error={error} onDismiss={() => setError(null)} />
      )}
    </div>
  );
}
