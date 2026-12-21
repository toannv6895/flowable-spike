// Deep-link hash for an open Design model: #/design/<type>/<key>.
// One parser/builder shared by the app shell (area routing) and the
// Design shell (opening the model), so a hash pasted into an already
// open tab, back/forward, and a cold reload all land on the same model
// (style guide §5.7; NN/g #1 visibility, #3 user control).

export interface DesignModelLink {
  type: string;
  key: string;
}

const DESIGN_MODEL_HASH = /^#\/design\/([^/]+)\/(.+)$/;

export function parseDesignHash(hash: string): DesignModelLink | null {
  const match = DESIGN_MODEL_HASH.exec(hash);
  if (!match) return null;
  try {
    const key = decodeURIComponent(match[2]);
    return key ? { type: match[1], key } : null;
  } catch {
    return null;
  }
}

export function designModelHash(type: string, key: string): string {
  return `#/design/${type}/${encodeURIComponent(key)}`;
}
