import { Identity } from '../../api/types';
import { fetchBlob } from '../../formspike/api';

/** Trigger a browser download for an already-fetched blob. */
export function saveBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(url);
}

// Rendition/preview bytes need identity headers, so <img>/<iframe> get
// object URLs. Cache per identity+url for the session: list thumbnails
// remount often (sort/filter/search) and the backend rendition is
// itself cached; failures are evicted so a later mount can retry.
const blobUrlCache = new Map<string, Promise<string>>();

export function cachedBlobUrl(identity: Identity, url: string): Promise<string> {
  const key = `${identity.tenant}:${identity.user}:${url}`;
  let promise = blobUrlCache.get(key);
  if (!promise) {
    promise = fetchBlob(identity, url)
      .then((blob) => URL.createObjectURL(blob));
    promise.catch(() => blobUrlCache.delete(key));
    blobUrlCache.set(key, promise);
  }
  return promise;
}
