import { useEffect, useState } from 'react';
import {
  FileImageOutlined, FileOutlined, FilePdfOutlined, FolderOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import type { DocumentItem } from '../../formspike/api';
import { cachedBlobUrl } from './blob';
import { fileKind, thumbnailSource } from './logic';

// DOC-08: small rendition thumbnail in the Documents list; the mime
// icon shows while loading, when no thumbnail exists, and on 404.

export function ItemIcon({ item }: { item: DocumentItem }) {
  const kind = fileKind(item);
  if (kind === 'folder') return <FolderOutlined aria-hidden />;
  if (kind === 'pdf') return <FilePdfOutlined aria-hidden />;
  if (kind === 'image') return <FileImageOutlined aria-hidden />;
  return <FileOutlined aria-hidden />;
}

export function ItemThumbnail({ identity, item, size = 28 }: {
  identity: Identity;
  item: DocumentItem;
  size?: number;
}) {
  const source = thumbnailSource(item);
  const [url, setUrl] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    setUrl(null);
    setFailed(false);
    if (!source) return undefined;
    let alive = true;
    cachedBlobUrl(identity, source)
      .then((objectUrl) => { if (alive) setUrl(objectUrl); })
      .catch(() => { if (alive) setFailed(true); });
    return () => { alive = false; };
  }, [identity, source]);
  if (!source || failed || !url) {
    return (
      <span className="doc-thumb" style={{ width: size, height: size }}
        aria-hidden>
        <ItemIcon item={item} />
      </span>
    );
  }
  return (
    <img className="doc-thumb" src={url} alt="" aria-hidden
      style={{ width: size, height: size }}
      onError={() => setFailed(true)} />
  );
}
