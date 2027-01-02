import {
  CustomBlock, CustomBlockAccess, normalizeCustomBlock, STARTER_BLOCKS,
} from './builder';
import { FormComponent } from './schema';

/**
 * R50 adapter Custom declarative — MỘT chỗ duy nhất gọi backend.
 * Contract đề xuất (chờ Olivia khớp phía server):
 *   GET    /api/custom-blocks?category=mine|workspace|prebuilt
 *   GET    /api/custom-blocks/{id}
 *   POST   /api/custom-blocks
 *   PUT    /api/custom-blocks/{id}            (tạo version mới)
 *   DELETE /api/custom-blocks/{id}
 *   POST   /api/custom-blocks/{id}/share      {access: view|use|edit}
 *   GET    /api/custom-blocks/{id}/versions
 * Block: {id,name,description,category,version,
 *   definition:{elements[]},exposedProps[{key,label,type,default,
 *   target}],thumbnail,updatedAt,owner,permissions{scope,access}}
 *
 * Chưa có backend: adapter thử REST một lần, lỗi/404 thì fallback
 * mock/local (localStorage) và báo source='mock' để UI ghi rõ
 * "đang mock/local, chưa lưu server" — không giả vờ đã lưu server.
 */
export const CUSTOM_BLOCKS_URL = '/api/custom-blocks';
const LOCAL_KEY = 'builder-custom-blocks-v2';
const LEGACY_KEY = 'builder-custom-blocks';

export type CustomBlockSource = 'server' | 'mock';
export interface CustomBlockListResult {
  blocks: CustomBlock[];
  source: CustomBlockSource;
}

interface ContractBlock {
  id: string;
  name: CustomBlock['name'];
  description?: CustomBlock['description'];
  category: CustomBlock['category'];
  version: number;
  definition: { elements: FormComponent[];
    rootLabel?: FormComponent['label'] };
  exposedProps: CustomBlock['exposedProps'];
  thumbnail?: string | null;
  updatedAt: string;
  owner: string;
  permissions: CustomBlock['permissions'];
}

export function blockToContract(block: CustomBlock): ContractBlock {
  return {
    id: block.id, name: block.name, description: block.description,
    category: block.category, version: block.version,
    definition: {
      elements: JSON.parse(JSON.stringify(
        block.root.components ?? [block.root])) as FormComponent[],
      rootLabel: block.root.label,
    },
    exposedProps: block.exposedProps, thumbnail: block.thumbnail ?? null,
    updatedAt: block.updatedAt, owner: block.owner,
    permissions: block.permissions,
  };
}
export function blockFromContract(raw: ContractBlock): CustomBlock {
  return normalizeCustomBlock({
    ...raw,
    root: {
      id: `block-root-${raw.id}`, type: 'panel',
      label: raw.definition?.rootLabel ?? raw.name,
      components: raw.definition?.elements ?? [],
    },
  });
}

function readLocal(): CustomBlock[] {
  try {
    const raw = window.localStorage.getItem(LOCAL_KEY)
      ?? window.localStorage.getItem(LEGACY_KEY);
    const saved = raw ? JSON.parse(raw) as Array<Partial<CustomBlock>
      & { root: FormComponent }> : [];
    return saved.filter((entry) => entry.root)
      .map((entry) => normalizeCustomBlock(entry));
  } catch { return []; }
}
function writeLocal(blocks: CustomBlock[]): void {
  try {
    window.localStorage.setItem(LOCAL_KEY, JSON.stringify(
      blocks.filter((block) => block.category !== 'prebuilt')));
  } catch { /* localStorage đầy/khoá: block vẫn dùng trong phiên */ }
}

let serverAvailable: boolean | null = null;
async function rest<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`${CUSTOM_BLOCKS_URL}${path}`, {
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    ...init,
  });
  if (!response.ok) {
    throw new Error(`custom-blocks ${response.status}`);
  }
  return response.json() as Promise<T>;
}

export interface CustomBlockAdapter {
  list(): Promise<CustomBlockListResult>;
  get(id: string): Promise<CustomBlock | null>;
  create(block: CustomBlock): Promise<CustomBlockListResult>;
  /** Sửa block = version mới; instance đã pin giữ version cũ. */
  update(block: CustomBlock): Promise<CustomBlockListResult>;
  remove(id: string): Promise<CustomBlockListResult>;
  share(id: string, access: CustomBlockAccess):
    Promise<CustomBlockListResult>;
  versions(id: string): Promise<number[]>;
}

export function createCustomBlockAdapter(
  fetchImpl: typeof fetch = (...args) => fetch(...args),
): CustomBlockAdapter {
  void fetchImpl;
  const withPrebuilt = (blocks: CustomBlock[]) => [
    ...blocks.filter((block) => block.category !== 'prebuilt'),
    ...STARTER_BLOCKS,
  ];
  const mockList = (): CustomBlockListResult => ({
    blocks: withPrebuilt(readLocal()), source: 'mock',
  });
  const tryServer = async <T>(run: () => Promise<T>): Promise<T | null> => {
    if (serverAvailable === false) return null;
    try {
      const result = await run();
      serverAvailable = true;
      return result;
    } catch {
      serverAvailable = false;
      return null;
    }
  };
  return {
    async list() {
      const remote = await tryServer(async () => {
        const data = await rest<unknown>('');
        if (!Array.isArray(data)) throw new Error('bad shape');
        return data as ContractBlock[];
      });
      if (remote) {
        return { blocks: withPrebuilt(remote.map(blockFromContract)),
          source: 'server' };
      }
      return mockList();
    },
    async get(id) {
      const remote = await tryServer(async () => {
        const data = await rest<Partial<ContractBlock>>(
          `/${encodeURIComponent(id)}`);
        if (!data?.id) throw new Error('bad shape');
        return data as ContractBlock;
      });
      if (remote) return blockFromContract(remote);
      return mockList().blocks.find((block) => block.id === id) ?? null;
    },
    async create(block) {
      const remote = await tryServer(async () => {
        const data = await rest<Partial<ContractBlock>>('', {
          method: 'POST', body: JSON.stringify(blockToContract(block)),
        });
        if (!data?.id) throw new Error('bad shape');
        return data as ContractBlock;
      });
      if (remote) return this.list();
      const next = [...readLocal(), block];
      writeLocal(next);
      return { blocks: withPrebuilt(next), source: 'mock' };
    },
    async update(block) {
      const bumped = { ...block, version: block.version + 1,
        updatedAt: new Date().toISOString() };
      const remote = await tryServer(async () => {
        const data = await rest<Partial<ContractBlock>>(
          `/${encodeURIComponent(block.id)}`, {
            method: 'PUT', body: JSON.stringify(blockToContract(bumped)),
          });
        if (!data?.id) throw new Error('bad shape');
        return data as ContractBlock;
      });
      if (remote) return this.list();
      const next = readLocal().map((entry) =>
        entry.id === block.id ? bumped : entry);
      writeLocal(next);
      return { blocks: withPrebuilt(next), source: 'mock' };
    },
    async remove(id) {
      const remote = await tryServer(() => rest<unknown>(
        `/${encodeURIComponent(id)}`, { method: 'DELETE' }));
      if (remote !== null) return this.list();
      const next = readLocal().filter((block) => block.id !== id);
      writeLocal(next);
      return { blocks: withPrebuilt(next), source: 'mock' };
    },
    async share(id, access) {
      const remote = await tryServer(async () => {
        const data = await rest<Partial<ContractBlock>>(
          `/${encodeURIComponent(id)}/share`, {
            method: 'POST', body: JSON.stringify({ access }),
          });
        if (!data?.id) throw new Error('bad shape');
        return data as ContractBlock;
      });
      if (remote) return this.list();
      const next = readLocal().map((block) => block.id === id
        ? { ...block, category: 'workspace' as const,
            permissions: { scope: 'workspace' as const, access } }
        : block);
      writeLocal(next);
      return { blocks: withPrebuilt(next), source: 'mock' };
    },
    async versions(id) {
      const remote = await tryServer(async () => {
        const data = await rest<unknown>(
          `/${encodeURIComponent(id)}/versions`);
        if (!Array.isArray(data)) throw new Error('bad shape');
        return data as number[];
      });
      if (remote) return remote;
      const block = mockList().blocks.find((entry) => entry.id === id);
      return block ? [block.version] : [];
    },
  };
}
export const customBlockAdapter = createCustomBlockAdapter();
