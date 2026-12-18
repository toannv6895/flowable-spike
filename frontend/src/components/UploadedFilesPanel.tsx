import { useCallback, useEffect, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { FileRef } from '../formspike/normalize';
import { FileDownloadLinks } from './FileDownloadLinks';
import { DeleteOutlined, ReloadOutlined } from '@ant-design/icons';
import { Hint, IconBtn } from './ui';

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
      setError(`Tải file thất bại: `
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
      setNotice(`Đã xoá ${file.name ?? file.fileId}.`);
    } catch (deleteError) {
      setError(`Xoá ${file.name ?? file.fileId} thất bại: `
        + describeError(deleteError));
    } finally {
      setDeletingId(null);
    }
  };

  return (
    <section className="card" style={{ marginBottom: 16 }}>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2 style={{ margin: 0 }}>Files ({files.length})
          <Hint text="GET/DELETE /api/forms/files/{fileId}" /></h2>
        <IconBtn label="Tải lại" disabled={loading} onClick={() => void refresh()}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
      </div>
      {notice && <div className="alert success">{notice}</div>}
      {error && <div className="alert error">{error}</div>}
      {files.length === 0 && !loading && (
        <p className="muted">Chưa có file.</p>
      )}
      {files.map((file) => (
        <div key={file.fileId} className="row" style={{ marginBottom: 8 }}>
          <span>
            <strong>{file.name ?? 'File'}</strong>{' '}
            {file.size !== undefined && (
              <span className="muted"> · {file.size} B</span>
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
          {/* Submitted files: form-files delete is newOnly by default;
              library delete lives in Work > Documents (content API). */}
          <IconBtn label={file.submitted
              ? `Đã gửi, xoá trong Documents: ${file.name ?? file.fileId}`
              : `Xoá ${file.name ?? file.fileId}`} danger
            disabled={deletingId === file.fileId || file.submitted === true}
            onClick={() => void deleteFile(file)}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </section>
  );
}
