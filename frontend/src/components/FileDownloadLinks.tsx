import { useState } from 'react';
import { Identity } from '../api/types';
import { describeError, downloadFile } from '../formspike/api';
import { FileRef } from '../formspike/normalize';

// Link download cho file đã upload (GET /api/forms/files/{fileId} qua
// fetch để gắn identity header). Lỗi tải hiển thị tại chỗ.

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
    <div style={{ marginTop: 8 }}>
      <span className="muted">File đã upload: </span>
      {files.map((file) => (
        <button
          key={file.fileId}
          type="button"
          className="btn secondary"
          style={{ marginRight: 8 }}
          disabled={busyId === file.fileId}
          onClick={() => void download(file)}
        >
          ⬇ {file.name ?? file.fileId}
          {file.size !== undefined ? ` (${file.size} bytes)` : ''}
        </button>
      ))}
      {error && <div className="alert error" style={{ marginTop: 8 }}>{error}</div>}
    </div>
  );
}
