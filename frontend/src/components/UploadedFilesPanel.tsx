import { useCallback, useEffect, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { FileRef } from '../formspike/normalize';
import { FileDownloadLinks } from './FileDownloadLinks';

// Danh sách file đã upload (GET /api/forms/files) + xoá (DELETE
// /api/forms/files/{fileId}) + download qua fetch gắn identity header.
// refreshNonce tăng khi có upload mới để tải lại danh sách.

export function UploadedFilesPanel({ identity, refreshNonce = 0 }: {
  identity: Identity;
  refreshNonce?: number;
}) {
  const [files, setFiles] = useState<FileRef[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<string | null>(null);

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      setFiles(await workApi.listFiles(identity));
      setError(null);
    } catch (loadError) {
      setError(`Tải danh sách file (GET /api/forms/files) thất bại: `
        + describeError(loadError));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => {
    void refresh();
  }, [refresh, refreshNonce]);

  const deleteFile = async (file: FileRef) => {
    setDeletingId(file.fileId);
    setError(null);
    setNotice(null);
    try {
      await workApi.deleteFile(identity, file.fileId);
      setFiles((current) => current.filter((item) => item.fileId !== file.fileId));
      setNotice(`Đã xoá file ${file.name ?? file.fileId}.`);
    } catch (deleteError) {
      setError(`Xoá file ${file.name ?? file.fileId} thất bại: `
        + describeError(deleteError));
    } finally {
      setDeletingId(null);
    }
  };

  return (
    <section className="card" style={{ marginBottom: 16 }}>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2 style={{ margin: 0 }}>File đã upload ({files.length})</h2>
        <button type="button" className="btn secondary" disabled={loading}
          onClick={() => void refresh()}>
          {loading ? 'Đang tải…' : 'Refresh file'}
        </button>
      </div>
      <p className="muted">
        GET /api/forms/files · download GET /api/forms/files/{'{fileId}'} ·
        xoá DELETE /api/forms/files/{'{fileId}'}.
      </p>
      {notice && <div className="alert success">{notice}</div>}
      {error && <div className="alert error">{error}</div>}
      {files.length === 0 && !loading && (
        <p className="muted">Chưa có file nào được upload.</p>
      )}
      {files.map((file) => (
        <div key={file.fileId} className="row" style={{ marginBottom: 8 }}>
          <span>
            <strong>{file.name ?? file.fileId}</strong>{' '}
            <code className="muted">{file.fileId}</code>
            {file.size !== undefined && (
              <span className="muted"> · {file.size} bytes</span>
            )}
            {file.contentType && <span className="muted"> · {file.contentType}</span>}
            {file.uploadedBy && <span className="muted"> · {file.uploadedBy}</span>}
            {file.createdAt && (
              <span className="muted">
                {' '}· {new Date(file.createdAt).toLocaleString('vi-VN')}
              </span>
            )}
          </span>
          <FileDownloadLinks identity={identity} files={[file]} />
          <button type="button" className="btn danger builder-mini"
            disabled={deletingId === file.fileId}
            onClick={() => void deleteFile(file)}>
            {deletingId === file.fileId ? 'Đang xoá…' : 'Xoá'}
          </button>
        </div>
      ))}
    </section>
  );
}
