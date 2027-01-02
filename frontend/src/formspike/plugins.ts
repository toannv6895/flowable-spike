import { FormComponent } from './schema';

/**
 * R51 plugin code prototype (frontend, mock — backend chờ Olivia).
 * Contract đề xuất cho Olivia khớp phía server:
 *   Manifest {id, version, name, description,
 *     propsSchema[{key,label,type text|number|boolean|select,
 *       default,options?}], events[{type,label}],
 *     dataPermissions[], sampleData, thumbnail, code}
 *   API: GET /api/plugins?category=mine|workspace|prebuilt
 *        GET /api/plugins/{id}/versions/{version}  (manifest+code)
 *        POST /api/plugins (gửi duyệt), POST /{id}/approve,
 *        POST /{id}/rollback {version}
 *   Definition pin {pluginId, version, props{}} — nâng version
 *   tường minh như Custom block, không tự nhảy version.
 * Runtime: iframe sandbox="allow-scripts" (KHÔNG allow-same-origin),
 * srcdoc, postMessage hai chiều. Host gửi model {props, data} trong
 * đó data chỉ gồm khóa thuộc dataPermissions đã khai báo; plugin
 * phát event {type, payload}, host quyết định action (gán biến,
 * phát sự kiện trang). Plugin không chạm DOM host/token và không
 * gọi API tuỳ ý — muốn dữ liệu phải khai quyền, host cấp qua model.
 */
export type PluginPropType = 'text' | 'number' | 'boolean' | 'select';
export interface PluginPropSchema {
  key: string;
  label: { vi: string; en: string };
  type: PluginPropType;
  default: string | number | boolean;
  options?: Array<{ value: string; label: { vi: string; en: string } }>;
}
export interface PluginManifest {
  id: string;
  version: number;
  latestVersion?: number;
  name: { vi: string; en: string };
  description?: { vi: string; en: string };
  category: 'mine' | 'workspace' | 'prebuilt';
  propsSchema: PluginPropSchema[];
  events: Array<{ type: string; label: { vi: string; en: string } }>;
  dataPermissions: string[];
  sampleData: Record<string, unknown>;
  thumbnail?: string | null;
  /** JS chạy trong sandbox, dùng window.PluginSDK (onModel/emit). */
  code: string;
}

const ID_RE = /^[a-z][a-z0-9-]{2,63}$/;
const PERMISSION_RE = /^[a-z][a-zA-Z0-9]*(\.[a-z][a-zA-Z0-9]*)*$/;
export const PLUGIN_CODE_MAX = 200_000;

/** Validate manifest, trả danh sách lỗi đọc được (rỗng = hợp lệ). */
export function validatePluginManifest(
  raw: Partial<PluginManifest> | null | undefined,
): string[] {
  const errors: string[] = [];
  if (!raw) return ['manifest trống'];
  if (!raw.id || !ID_RE.test(raw.id)) {
    errors.push('id phải là slug chữ thường/gạch nối, 3-64 ký tự');
  }
  if (!Number.isInteger(raw.version) || (raw.version ?? 0) < 1) {
    errors.push('version phải là số nguyên >= 1');
  }
  if (!raw.name?.vi) errors.push('thiếu name.vi');
  const keys = new Set<string>();
  for (const prop of raw.propsSchema ?? []) {
    if (!prop.key || keys.has(prop.key)) {
      errors.push(`propsSchema key trùng/trống: ${prop.key ?? ''}`);
    }
    keys.add(prop.key);
    if (!['text', 'number', 'boolean', 'select'].includes(prop.type)) {
      errors.push(`prop ${prop.key}: type không hỗ trợ ${prop.type}`);
    }
    if (prop.type === 'select' && !(prop.options?.length)) {
      errors.push(`prop ${prop.key}: select cần options`);
    }
    if (prop.type === 'boolean' && typeof prop.default !== 'boolean') {
      errors.push(`prop ${prop.key}: default phải boolean`);
    }
    if (prop.type === 'number' && typeof prop.default !== 'number') {
      errors.push(`prop ${prop.key}: default phải number`);
    }
  }
  for (const event of raw.events ?? []) {
    if (!event.type) errors.push('event thiếu type');
  }
  for (const permission of raw.dataPermissions ?? []) {
    if (!PERMISSION_RE.test(permission)) {
      errors.push(`dataPermission sai dạng: ${permission}`);
    }
  }
  if (!raw.sampleData || typeof raw.sampleData !== 'object') {
    errors.push('thiếu sampleData (object)');
  }
  if (!raw.code || raw.code.length > PLUGIN_CODE_MAX) {
    errors.push(`code trống hoặc vượt ${PLUGIN_CODE_MAX} ký tự`);
  }
  return errors;
}

/** Chỉ cấp dữ liệu thuộc quyền đã khai báo (khóa cấp 1 của quyền). */
export function filterDataByPermissions(
  data: Record<string, unknown>,
  permissions: string[],
): Record<string, unknown> {
  const allowed = new Set(permissions.map((p) => p.split('.')[0]));
  return Object.fromEntries(Object.entries(data)
    .filter(([key]) => allowed.has(key)));
}

const SDK = `
window.PluginSDK = (function () {
  var handler = null, pending = null;
  window.addEventListener('message', function (e) {
    var d = e.data;
    if (!d || d.source !== 'flowable-host' || d.type !== 'plugin:model') return;
    if (handler) handler(d.model); else pending = d.model;
  });
  return {
    onModel: function (cb) {
      handler = cb;
      if (pending) { cb(pending); pending = null; }
    },
    emit: function (type, payload) {
      parent.postMessage({ source: 'flowable-plugin',
        type: 'plugin:event', event: type, payload: payload || {} }, '*');
    },
    ready: function () {
      parent.postMessage({ source: 'flowable-plugin',
        type: 'plugin:ready' }, '*');
    },
  };
})();`;

/** srcdoc sandbox: SDK + code plugin bọc try/catch báo lỗi về host. */
export function buildPluginSrcdoc(plugin: PluginManifest): string {
  const safeCode = plugin.code.replace(/<\/script/gi, '<\\/script');
  return '<!doctype html><html><head><meta charset="utf-8"><style>'
    + 'body{margin:0;font:14px system-ui;color:#1c2b33}'
    + '</style></head><body><div id="root"></div>'
    + `<script>${SDK}<\/script>`
    + '<script>try{\n' + safeCode + '\n}catch(err){'
    + "parent.postMessage({source:'flowable-plugin',"
    + "type:'plugin:error',message:String(err&&err.message||err)},'*');}"
    + '<\/script></body></html>';
}

const RECORD_CODE = `
var root = document.getElementById('root');
PluginSDK.onModel(function (model) {
  var p = model.props || {}, d = (model.data || {}).record || {};
  var rows = [
    ['Mã hồ sơ', d.code || 'HS-001'],
    ['Người vay', d.borrower || 'Nguyễn Văn A'],
    ['Số tiền', d.amount || '250.000.000'],
    ['Trạng thái', d.status || 'Đang xử lý'],
  ].slice(0, Math.max(1, Math.min(4, Number(p.maxRows) || 4)));
  root.innerHTML =
    '<div style="padding:10px 12px">'
    + '<div style="display:flex;justify-content:space-between;'
    + 'align-items:center"><strong>' + (p.title || 'Hồ sơ') + '</strong>'
    + (p.showBadge
      ? '<span style="background:#e6f4f1;color:#0d6e5f;border-radius:999px;'
        + 'padding:2px 10px;font-size:12px">' + (p.badgeText || 'Ưu tiên')
        + '</span>' : '')
    + '</div>'
    + rows.map(function (r) {
        return '<div style="display:flex;justify-content:space-between;'
          + 'padding:5px 0;border-bottom:1px solid #eef2f4">'
          + '<span style="color:#5b6b73">' + r[0] + '</span>'
          + '<span>' + r[1] + '</span></div>';
      }).join('')
    + '<button id="approve" style="margin-top:10px;background:#0d5468;'
    + 'color:#fff;border:0;border-radius:8px;padding:7px 16px;'
    + 'cursor:pointer">Duyệt hồ sơ</button></div>';
  document.getElementById('approve').addEventListener('click', function () {
    PluginSDK.emit('approve', { variable: 'pluginStatus',
      value: 'approved', code: d.code || 'HS-001' });
  });
});
PluginSDK.ready();`;

const BROKEN_CODE = `
throw new Error('Plugin mẫu lỗi: không khởi tạo được');`;

/**
 * Catalog Làm sẵn (mock frontend). Hồ sơ tóm tắt pin v1 khi chèn,
 * latestVersion 2 để demo nâng version tường minh. Plugin lỗi là
 * mẫu kiểm tra trạng thái lỗi, ghi rõ trong tên/mô tả.
 */
export const PLUGIN_CATALOG: PluginManifest[] = [
  {
    id: 'record-summary',
    version: 1,
    latestVersion: 2,
    name: { vi: 'Hồ sơ tóm tắt (plugin)', en: 'Record summary (plugin)' },
    description: {
      vi: 'Code plugin mẫu Làm sẵn — sandbox iframe, props tự sinh inspector',
      en: 'Prebuilt sample code plugin — sandboxed iframe, generated inspector',
    },
    category: 'prebuilt',
    propsSchema: [
      { key: 'title', label: { vi: 'Tiêu đề', en: 'Title' },
        type: 'text', default: 'Hồ sơ tóm tắt' },
      { key: 'maxRows', label: { vi: 'Số dòng tối đa', en: 'Max rows' },
        type: 'number', default: 4 },
      { key: 'showBadge', label: { vi: 'Hiện badge', en: 'Show badge' },
        type: 'boolean', default: true },
      { key: 'badgeText', label: { vi: 'Chữ badge', en: 'Badge text' },
        type: 'select', default: 'Ưu tiên',
        options: [
          { value: 'Ưu tiên', label: { vi: 'Ưu tiên', en: 'Priority' } },
          { value: 'Thường', label: { vi: 'Thường', en: 'Normal' } },
          { value: 'Khẩn', label: { vi: 'Khẩn', en: 'Urgent' } },
        ] },
    ],
    events: [{ type: 'approve',
      label: { vi: 'Khi duyệt hồ sơ', en: 'On approve' } }],
    dataPermissions: ['record.summary'],
    sampleData: { record: { code: 'HS-001', borrower: 'Nguyễn Văn A',
      amount: '250.000.000', status: 'Đang xử lý' },
      secret: 'không được cấp cho plugin' },
    thumbnail: null,
    code: RECORD_CODE,
  },
  {
    id: 'broken-sample',
    version: 1,
    name: { vi: 'Plugin lỗi (mẫu kiểm tra)', en: 'Broken plugin (sample)' },
    description: {
      vi: 'Mẫu cố tình lỗi để kiểm tra trạng thái lỗi không vỡ designer',
      en: 'Intentionally broken sample for error-state checks',
    },
    category: 'prebuilt',
    propsSchema: [],
    events: [],
    dataPermissions: [],
    sampleData: {},
    thumbnail: null,
    code: BROKEN_CODE,
  },
];

export function findPlugin(id: string): PluginManifest | undefined {
  return PLUGIN_CATALOG.find((plugin) => plugin.id === id);
}

/** Chèn plugin vào canvas: panel + pluginRef pin version + props. */
export function instantiatePlugin(
  plugin: PluginManifest,
  existing: FormComponent[] = [],
): FormComponent {
  const taken = new Set<string>();
  const collect = (list: FormComponent[]) => {
    for (const entry of list) {
      taken.add(entry.id);
      if (entry.components) collect(entry.components);
    }
  };
  collect(existing);
  let n = 1;
  while (taken.has(`c${n}`)) n += 1;
  return {
    id: `c${n}`,
    type: 'panel',
    label: plugin.name,
    span: 12,
    customBlock: true,
    components: [],
    pluginRef: {
      pluginId: plugin.id,
      version: plugin.version,
      props: Object.fromEntries(plugin.propsSchema
        .map((prop) => [prop.key, prop.default])),
    },
  } as FormComponent;
}

/** Nâng version tường minh: giữ props đã đặt, bổ sung default mới. */
export function upgradePluginInstance(
  instance: FormComponent,
  plugin: PluginManifest,
): FormComponent {
  const clone = JSON.parse(JSON.stringify(instance)) as FormComponent;
  const props: Record<string, unknown> = {};
  for (const prop of plugin.propsSchema) {
    props[prop.key] = clone.pluginRef?.props?.[prop.key] ?? prop.default;
  }
  clone.pluginRef = {
    pluginId: plugin.id,
    version: plugin.latestVersion ?? plugin.version,
    props,
  };
  return clone;
}
